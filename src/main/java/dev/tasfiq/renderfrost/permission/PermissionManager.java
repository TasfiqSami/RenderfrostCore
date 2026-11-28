package dev.tasfiq.renderfrost.permission;

import dev.tasfiq.renderfrost.RenderfrostCore;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.scheduler.BukkitTask;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LuckPerms style permissions: groups with weights, parents, prefixes, suffixes, permission nodes
 * (allow or deny, permanent or temporary) and per-player nodes. Everything is held in memory and
 * written through to the database.
 *
 * <p>Precedence, lowest to highest: the {@code default} group, the player's groups ordered by weight
 * (parents apply before the group that inherits them), then the player's own nodes. Inside one layer
 * an exact node beats a wildcard. Wildcards ({@code *} and {@code plugin.*}) expand over permissions
 * that plugins have registered with Bukkit.</p>
 */
public final class PermissionManager implements Listener {

    public static final String DEFAULT_GROUP = "default";

    public record Node(boolean allowed, long expiry) {
        public boolean isExpired(long now) {
            return expiry > 0 && expiry <= now;
        }
    }

    public static final class Group {
        public final String name;
        public int weight;
        public String prefix = "";
        public String suffix = "";
        public final Set<String> parents = new LinkedHashSet<>();
        public final Map<String, Node> nodes = new ConcurrentHashMap<>();

        Group(String name, int weight) {
            this.name = name;
            this.weight = weight;
        }
    }

    public static final class User {
        public final UUID uuid;
        /** group name to expiry (0 = permanent) */
        public final Map<String, Long> groups = new ConcurrentHashMap<>();
        public final Map<String, Node> nodes = new ConcurrentHashMap<>();

        User(UUID uuid) {
            this.uuid = uuid;
        }
    }

    private final RenderfrostCore plugin;
    private final Map<String, Group> groups = new ConcurrentHashMap<>();
    private final Map<UUID, User> users = new ConcurrentHashMap<>();
    private final Map<UUID, PermissionAttachment> attachments = new HashMap<>();
    private BukkitTask sweepTask;

    public PermissionManager(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ lifecycle

    public void load() throws SQLException {
        plugin.database().query(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT name, weight, prefix, suffix FROM rf_groups");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Group g = new Group(rs.getString(1), rs.getInt(2));
                    g.prefix = rs.getString(3) == null ? "" : rs.getString(3);
                    g.suffix = rs.getString(4) == null ? "" : rs.getString(4);
                    groups.put(g.name, g);
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT group_name, parent FROM rf_group_parents");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Group g = groups.get(rs.getString(1));
                    if (g != null) {
                        g.parents.add(rs.getString(2));
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT group_name, node, allowed, expiry FROM rf_group_nodes");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Group g = groups.get(rs.getString(1));
                    if (g != null) {
                        g.nodes.put(rs.getString(2), new Node(rs.getInt(3) == 1, rs.getLong(4)));
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid, group_name, expiry FROM rf_user_groups");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    user(UUID.fromString(rs.getString(1))).groups.put(rs.getString(2), rs.getLong(3));
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid, node, allowed, expiry FROM rf_user_nodes");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    user(UUID.fromString(rs.getString(1))).nodes.put(rs.getString(2),
                            new Node(rs.getInt(3) == 1, rs.getLong(4)));
                }
            }
            return null;
        });

        if (!groups.containsKey(DEFAULT_GROUP)) {
            Group def = new Group(DEFAULT_GROUP, 0);
            groups.put(DEFAULT_GROUP, def);
            saveGroup(def);
        }
        sweepTask = Bukkit.getScheduler().runTaskTimer(plugin, this::sweep, 600L, 600L);
        plugin.getLogger().info("Loaded " + groups.size() + " permission groups and " + users.size() + " users.");
    }

    public void shutdown() {
        if (sweepTask != null) {
            sweepTask.cancel();
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            detach(player);
        }
    }

    private User user(UUID uuid) {
        return users.computeIfAbsent(uuid, User::new);
    }

    // ------------------------------------------------------------------ lookups

    public Group group(String name) {
        return name == null ? null : groups.get(name.toLowerCase(Locale.ROOT));
    }

    public List<Group> allGroups() {
        List<Group> list = new ArrayList<>(groups.values());
        list.sort(Comparator.comparingInt((Group g) -> g.weight).reversed().thenComparing(g -> g.name));
        return list;
    }

    public User userData(UUID uuid) {
        return user(uuid);
    }

    public int groupCount() {
        return groups.size();
    }

    // ------------------------------------------------------------------ resolution

    /** Groups that apply to a player, lowest precedence first. */
    public List<Group> effectiveGroups(UUID uuid) {
        long now = System.currentTimeMillis();
        List<Group> direct = new ArrayList<>();
        User u = users.get(uuid);
        if (u != null) {
            for (Map.Entry<String, Long> e : u.groups.entrySet()) {
                Group g = groups.get(e.getKey());
                long expiry = e.getValue();
                if (g != null && (expiry <= 0 || expiry > now)) {
                    direct.add(g);
                }
            }
        }
        direct.sort(Comparator.comparingInt((Group g) -> g.weight).thenComparing(g -> g.name));

        LinkedHashSet<Group> ordered = new LinkedHashSet<>();
        Group def = groups.get(DEFAULT_GROUP);
        if (def != null) {
            visit(def, ordered, new HashSet<>());
        }
        for (Group g : direct) {
            visit(g, ordered, new HashSet<>());
        }
        return new ArrayList<>(ordered);
    }

    private void visit(Group group, LinkedHashSet<Group> ordered, Set<String> visiting) {
        if (ordered.contains(group) || !visiting.add(group.name)) {
            return;
        }
        for (String parentName : group.parents) {
            Group parent = groups.get(parentName);
            if (parent != null) {
                visit(parent, ordered, visiting);
            }
        }
        ordered.add(group);
        visiting.remove(group.name);
    }

    /** Final permission map for a player. Main thread only (wildcards read the Bukkit registry). */
    public Map<String, Boolean> resolve(UUID uuid) {
        long now = System.currentTimeMillis();
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (Group g : effectiveGroups(uuid)) {
            layer(out, g.nodes, now);
        }
        User u = users.get(uuid);
        if (u != null) {
            layer(out, u.nodes, now);
        }
        return out;
    }

    private void layer(Map<String, Boolean> out, Map<String, Node> nodes, long now) {
        for (Map.Entry<String, Node> e : nodes.entrySet()) {
            String key = e.getKey();
            if (e.getValue().isExpired(now)) {
                continue;
            }
            if (key.equals("*") || key.endsWith(".*")) {
                out.put(key, e.getValue().allowed());
                String prefix = key.equals("*") ? "" : key.substring(0, key.length() - 1);
                for (Permission permission : Bukkit.getPluginManager().getPermissions()) {
                    String name = permission.getName().toLowerCase(Locale.ROOT);
                    if (prefix.isEmpty() || name.startsWith(prefix)) {
                        out.put(name, e.getValue().allowed());
                    }
                }
            }
        }
        for (Map.Entry<String, Node> e : nodes.entrySet()) {
            String key = e.getKey();
            if (!e.getValue().isExpired(now) && !(key.equals("*") || key.endsWith(".*"))) {
                out.put(key, e.getValue().allowed());
            }
        }
    }

    public String prefix(UUID uuid) {
        return meta(uuid, true);
    }

    public String suffix(UUID uuid) {
        return meta(uuid, false);
    }

    private String meta(UUID uuid, boolean prefix) {
        Group best = null;
        for (Group g : effectiveGroups(uuid)) {
            String value = prefix ? g.prefix : g.suffix;
            if (!value.isEmpty() && (best == null || g.weight >= best.weight)) {
                best = g;
            }
        }
        return best == null ? "" : (prefix ? best.prefix : best.suffix);
    }

    // ------------------------------------------------------------------ applying to players

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        apply(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        attachments.remove(event.getPlayer().getUniqueId());
    }

    public void apply(Player player) {
        detach(player);
        PermissionAttachment attachment = player.addAttachment(plugin);
        for (Map.Entry<String, Boolean> e : resolve(player.getUniqueId()).entrySet()) {
            attachment.setPermission(e.getKey(), e.getValue());
        }
        attachments.put(player.getUniqueId(), attachment);
        player.updateCommands();
    }

    private void detach(Player player) {
        PermissionAttachment old = attachments.remove(player.getUniqueId());
        if (old != null) {
            try {
                player.removeAttachment(old);
            } catch (IllegalArgumentException ignored) {
                // attachment was already removed
            }
        }
    }

    public void refresh(UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) {
            apply(player);
        }
    }

    public void refreshAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            apply(player);
        }
    }

    private void sweep() {
        long now = System.currentTimeMillis();
        Set<UUID> changed = new HashSet<>();
        boolean groupChanged = false;

        for (Group g : groups.values()) {
            for (Map.Entry<String, Node> e : new ArrayList<>(g.nodes.entrySet())) {
                if (e.getValue().isExpired(now)) {
                    g.nodes.remove(e.getKey());
                    deleteGroupNode(g.name, e.getKey());
                    groupChanged = true;
                }
            }
        }
        for (User u : users.values()) {
            boolean touched = false;
            for (Map.Entry<String, Node> e : new ArrayList<>(u.nodes.entrySet())) {
                if (e.getValue().isExpired(now)) {
                    u.nodes.remove(e.getKey());
                    deleteUserNode(u.uuid, e.getKey());
                    touched = true;
                }
            }
            for (Map.Entry<String, Long> e : new ArrayList<>(u.groups.entrySet())) {
                if (e.getValue() > 0 && e.getValue() <= now) {
                    u.groups.remove(e.getKey());
                    deleteUserGroup(u.uuid, e.getKey());
                    touched = true;
                }
            }
            if (touched) {
                changed.add(u.uuid);
            }
        }
        if (groupChanged) {
            refreshAll();
        } else {
            changed.forEach(this::refresh);
        }
    }

    // ------------------------------------------------------------------ mutations (callers refresh afterwards)

    public Group createGroup(String name, int weight) {
        Group g = new Group(name.toLowerCase(Locale.ROOT), weight);
        groups.put(g.name, g);
        saveGroup(g);
        return g;
    }

    public void deleteGroup(String name) {
        groups.remove(name);
        for (Group g : groups.values()) {
            if (g.parents.remove(name)) {
                deleteGroupParent(g.name, name);
            }
        }
        for (User u : users.values()) {
            u.groups.remove(name);
        }
        run("DELETE FROM rf_groups WHERE name=?", name);
        run("DELETE FROM rf_group_nodes WHERE group_name=?", name);
        run("DELETE FROM rf_group_parents WHERE group_name=? OR parent=?", name, name);
        run("DELETE FROM rf_user_groups WHERE group_name=?", name);
    }

    public void saveGroup(Group g) {
        run("REPLACE INTO rf_groups (name, weight, prefix, suffix) VALUES (?,?,?,?)",
                g.name, g.weight, g.prefix, g.suffix);
    }

    public void saveGroupParent(String group, String parent) {
        run("REPLACE INTO rf_group_parents (group_name, parent) VALUES (?,?)", group, parent);
    }

    public void deleteGroupParent(String group, String parent) {
        run("DELETE FROM rf_group_parents WHERE group_name=? AND parent=?", group, parent);
    }

    public void saveGroupNode(String group, String node, Node n) {
        run("REPLACE INTO rf_group_nodes (group_name, node, allowed, expiry) VALUES (?,?,?,?)",
                group, node, n.allowed() ? 1 : 0, n.expiry());
    }

    public void deleteGroupNode(String group, String node) {
        run("DELETE FROM rf_group_nodes WHERE group_name=? AND node=?", group, node);
    }

    public void saveUserGroup(UUID uuid, String group, long expiry) {
        run("REPLACE INTO rf_user_groups (uuid, group_name, expiry) VALUES (?,?,?)", uuid.toString(), group, expiry);
    }

    public void deleteUserGroup(UUID uuid, String group) {
        run("DELETE FROM rf_user_groups WHERE uuid=? AND group_name=?", uuid.toString(), group);
    }

    public void saveUserNode(UUID uuid, String node, Node n) {
        run("REPLACE INTO rf_user_nodes (uuid, node, allowed, expiry) VALUES (?,?,?,?)",
                uuid.toString(), node, n.allowed() ? 1 : 0, n.expiry());
    }

    public void deleteUserNode(UUID uuid, String node) {
        run("DELETE FROM rf_user_nodes WHERE uuid=? AND node=?", uuid.toString(), node);
    }

    private void run(String sql, Object... params) {
        plugin.database().asyncRun(c -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                for (int i = 0; i < params.length; i++) {
                    Object p = params[i];
                    if (p instanceof Integer n) {
                        ps.setInt(i + 1, n);
                    } else if (p instanceof Long n) {
                        ps.setLong(i + 1, n);
                    } else {
                        ps.setString(i + 1, p == null ? null : p.toString());
                    }
                }
                ps.executeUpdate();
            }
        }).exceptionally(ex -> {
            plugin.getLogger().warning("Permission database write failed: " + ex.getMessage());
            return null;
        });
    }

    /** Registered permission nodes, sorted. Used for tab completion. */
    public List<String> knownNodes() {
        TreeMap<String, Boolean> names = new TreeMap<>();
        for (Permission permission : Bukkit.getPluginManager().getPermissions()) {
            names.put(permission.getName(), true);
        }
        return new ArrayList<>(names.keySet());
    }
}

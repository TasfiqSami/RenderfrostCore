package dev.tasfiq.renderfrost.permission;

import dev.tasfiq.renderfrost.RenderfrostCore;
import dev.tasfiq.renderfrost.config.Messages;
import dev.tasfiq.renderfrost.permission.PermissionManager.Group;
import dev.tasfiq.renderfrost.permission.PermissionManager.Node;
import dev.tasfiq.renderfrost.permission.PermissionManager.User;
import dev.tasfiq.renderfrost.util.Durations;
import dev.tasfiq.renderfrost.util.ProfileResolver.Profile;
import dev.tasfiq.renderfrost.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.regex.Pattern;

/** /rfperms - groups and permission nodes, modelled on LuckPerms' command layout. */
public final class PermissionCommand implements CommandExecutor, TabCompleter {

    private static final Pattern GROUP_NAME = Pattern.compile("^[a-z0-9_\\-]{1,32}$");
    private static final List<String> ROOT = List.of("help", "group", "user");
    private static final List<String> GROUP_ACTIONS = List.of("info", "delete", "setweight", "setprefix", "setsuffix",
            "addparent", "removeparent", "permission");
    private static final List<String> USER_ACTIONS = List.of("info", "addgroup", "removegroup", "setgroup",
            "permission", "check");

    private final RenderfrostCore plugin;
    private final PermissionManager perms;

    public PermissionCommand(RenderfrostCore plugin, PermissionManager perms) {
        this.plugin = plugin;
        this.perms = perms;
    }

    // ------------------------------------------------------------------ output helpers

    /** The text may contain & colour codes, so it is inserted as a component rather than plain text. */
    private void out(CommandSender s, String key, String text) {
        Messages m = plugin.messages();
        s.sendMessage(m.render(m.raw(key), Map.of(), Map.of("text", m.legacy(text))));
    }

    private void ok(CommandSender s, String text) {
        out(s, "renderfrost.perms.ok", text);
    }

    private void fail(CommandSender s, String text) {
        out(s, "renderfrost.perms.error", text);
    }

    private void line(CommandSender s, String text) {
        out(s, "renderfrost.perms.line", text);
    }

    private void help(CommandSender s) {
        for (String raw : plugin.messages().raw("renderfrost.perms.help").split("\n")) {
            s.sendMessage(plugin.messages().legacy(raw));
        }
    }

    // ------------------------------------------------------------------ dispatch

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            help(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "group" -> group(sender, args);
            case "user" -> user(sender, args);
            default -> help(sender);
        }
        return true;
    }

    // ------------------------------------------------------------------ groups

    private void group(CommandSender s, String[] a) {
        if (a.length < 2) {
            help(s);
            return;
        }
        String second = a[1].toLowerCase(Locale.ROOT);
        if (second.equals("list")) {
            for (Group g : perms.allGroups()) {
                line(s, g.name + " &8(weight &f" + g.weight + "&8, &f" + g.nodes.size() + "&8 nodes, parents: &f"
                        + (g.parents.isEmpty() ? "none" : String.join(", ", g.parents)) + "&8)");
            }
            return;
        }
        if (second.equals("create")) {
            if (a.length < 3) {
                fail(s, "Usage: /rfperms group create <name> [weight]");
                return;
            }
            String name = a[2].toLowerCase(Locale.ROOT);
            if (!GROUP_NAME.matcher(name).matches()) {
                fail(s, "Group names may only use a-z, 0-9, _ and -.");
                return;
            }
            if (perms.group(name) != null) {
                fail(s, "Group " + name + " already exists.");
                return;
            }
            int weight = 0;
            if (a.length > 3) {
                try {
                    weight = Integer.parseInt(a[3]);
                } catch (NumberFormatException ex) {
                    fail(s, "Weight must be a whole number.");
                    return;
                }
            }
            perms.createGroup(name, weight);
            ok(s, "Created group " + name + " with weight " + weight + ".");
            return;
        }

        Group g = perms.group(a[1]);
        if (g == null) {
            fail(s, "Group " + a[1] + " does not exist. Use /rfperms group list.");
            return;
        }
        if (a.length < 3) {
            fail(s, "Usage: /rfperms group " + g.name + " <" + String.join("|", GROUP_ACTIONS) + ">");
            return;
        }
        switch (a[2].toLowerCase(Locale.ROOT)) {
            case "info" -> groupInfo(s, g);
            case "delete" -> {
                if (g.name.equals(PermissionManager.DEFAULT_GROUP)) {
                    fail(s, "The default group cannot be deleted.");
                    return;
                }
                perms.deleteGroup(g.name);
                perms.refreshAll();
                ok(s, "Deleted group " + g.name + ".");
            }
            case "setweight" -> {
                if (a.length < 4) {
                    fail(s, "Usage: /rfperms group " + g.name + " setweight <number>");
                    return;
                }
                try {
                    g.weight = Integer.parseInt(a[3]);
                } catch (NumberFormatException ex) {
                    fail(s, "Weight must be a whole number.");
                    return;
                }
                perms.saveGroup(g);
                perms.refreshAll();
                ok(s, "Set weight of " + g.name + " to " + g.weight + ".");
            }
            case "setprefix", "setsuffix" -> {
                boolean prefix = a[2].equalsIgnoreCase("setprefix");
                String value = Text.join(a, 3);
                if (value.equalsIgnoreCase("none") || value.isEmpty()) {
                    value = "";
                }
                if (prefix) {
                    g.prefix = value;
                } else {
                    g.suffix = value;
                }
                perms.saveGroup(g);
                ok(s, (prefix ? "Prefix" : "Suffix") + " of " + g.name + (value.isEmpty() ? " cleared." : " set to &r" + value));
            }
            case "addparent" -> {
                Group parent = a.length > 3 ? perms.group(a[3]) : null;
                if (parent == null) {
                    fail(s, "Usage: /rfperms group " + g.name + " addparent <existing group>");
                    return;
                }
                if (parent == g || createsLoop(g, parent)) {
                    fail(s, "That would create an inheritance loop.");
                    return;
                }
                g.parents.add(parent.name);
                perms.saveGroupParent(g.name, parent.name);
                perms.refreshAll();
                ok(s, g.name + " now inherits from " + parent.name + ".");
            }
            case "removeparent" -> {
                if (a.length < 4 || !g.parents.remove(a[3].toLowerCase(Locale.ROOT))) {
                    fail(s, g.name + " does not inherit from that group.");
                    return;
                }
                perms.deleteGroupParent(g.name, a[3].toLowerCase(Locale.ROOT));
                perms.refreshAll();
                ok(s, g.name + " no longer inherits from " + a[3].toLowerCase(Locale.ROOT) + ".");
            }
            case "permission" -> {
                String[] rest = slice(a, 3);
                nodeCommand(s, rest, g.nodes,
                        (node, n) -> perms.saveGroupNode(g.name, node, n),
                        node -> perms.deleteGroupNode(g.name, node),
                        perms::refreshAll, "group " + g.name);
            }
            default -> fail(s, "Unknown group action. Use /rfperms help.");
        }
    }

    private boolean createsLoop(Group group, Group newParent) {
        List<Group> queue = new ArrayList<>(List.of(newParent));
        List<String> seen = new ArrayList<>();
        while (!queue.isEmpty()) {
            Group current = queue.remove(0);
            if (current == group) {
                return true;
            }
            if (seen.contains(current.name)) {
                continue;
            }
            seen.add(current.name);
            for (String parent : current.parents) {
                Group next = perms.group(parent);
                if (next != null) {
                    queue.add(next);
                }
            }
        }
        return false;
    }

    private void groupInfo(CommandSender s, Group g) {
        long now = System.currentTimeMillis();
        line(s, "&bGroup &f" + g.name + " &8| &7weight &f" + g.weight);
        line(s, "&7Prefix: &r" + (g.prefix.isEmpty() ? "&8none" : g.prefix) + " &8| &7Suffix: &r"
                + (g.suffix.isEmpty() ? "&8none" : g.suffix));
        line(s, "&7Parents: &f" + (g.parents.isEmpty() ? "none" : String.join(", ", g.parents)));
        if (g.nodes.isEmpty()) {
            line(s, "&7Nodes: &8none");
        }
        for (Map.Entry<String, Node> e : new java.util.TreeMap<>(g.nodes).entrySet()) {
            line(s, describe(e.getKey(), e.getValue(), now));
        }
    }

    private String describe(String node, Node n, long now) {
        String state = n.allowed() ? "&atrue" : "&cfalse";
        String time = n.expiry() > 0 ? " &8(expires in &f" + Durations.format(n.expiry() - now) + "&8)" : "";
        return "&8- &f" + node + " &8= " + state + time;
    }

    // ------------------------------------------------------------------ users

    private void user(CommandSender s, String[] a) {
        if (a.length < 3) {
            fail(s, "Usage: /rfperms user <player> <" + String.join("|", USER_ACTIONS) + ">");
            return;
        }
        plugin.profiles().resolve(a[1]).thenAcceptAsync(found -> {
            if (found.isEmpty()) {
                fail(s, "Unknown player " + a[1] + ". They must have joined this server before.");
                return;
            }
            userAction(s, found.get(), a);
        }, plugin.mainThread());
    }

    private void userAction(CommandSender s, Profile target, String[] a) {
        UUID uuid = target.uuid();
        User u = perms.userData(uuid);
        long now = System.currentTimeMillis();
        switch (a[2].toLowerCase(Locale.ROOT)) {
            case "info" -> {
                line(s, "&bUser &f" + target.name() + " &8| &7" + uuid);
                StringBuilder groupsText = new StringBuilder();
                for (Map.Entry<String, Long> e : u.groups.entrySet()) {
                    if (e.getValue() > 0 && e.getValue() <= now) {
                        continue;
                    }
                    if (groupsText.length() > 0) {
                        groupsText.append("&7, ");
                    }
                    groupsText.append("&f").append(e.getKey());
                    if (e.getValue() > 0) {
                        groupsText.append(" &8(").append(Durations.format(e.getValue() - now)).append(")");
                    }
                }
                line(s, "&7Groups: " + (groupsText.length() == 0 ? "&8none &7(default applies)" : groupsText));
                line(s, "&7Prefix: &r" + orNone(perms.prefix(uuid)) + " &8| &7Suffix: &r" + orNone(perms.suffix(uuid)));
                if (u.nodes.isEmpty()) {
                    line(s, "&7Nodes: &8none");
                }
                for (Map.Entry<String, Node> e : new java.util.TreeMap<>(u.nodes).entrySet()) {
                    line(s, describe(e.getKey(), e.getValue(), now));
                }
            }
            case "addgroup" -> {
                Group g = a.length > 3 ? perms.group(a[3]) : null;
                if (g == null) {
                    fail(s, "Usage: /rfperms user " + target.name() + " addgroup <group> [duration]");
                    return;
                }
                long expiry = 0;
                if (a.length > 4) {
                    OptionalLong d = Durations.parse(a[4]);
                    if (d.isEmpty()) {
                        fail(s, "Invalid duration. Examples: 30m, 7d, 1y.");
                        return;
                    }
                    expiry = now + d.getAsLong();
                }
                u.groups.put(g.name, expiry);
                perms.saveUserGroup(uuid, g.name, expiry);
                perms.refresh(uuid);
                ok(s, target.name() + " is now in group " + g.name + (expiry > 0 ? " for " + Durations.format(expiry - now) : "") + ".");
            }
            case "removegroup" -> {
                String name = a.length > 3 ? a[3].toLowerCase(Locale.ROOT) : "";
                if (u.groups.remove(name) == null) {
                    fail(s, target.name() + " is not in group " + name + ".");
                    return;
                }
                perms.deleteUserGroup(uuid, name);
                perms.refresh(uuid);
                ok(s, "Removed " + target.name() + " from group " + name + ".");
            }
            case "setgroup" -> {
                Group g = a.length > 3 ? perms.group(a[3]) : null;
                if (g == null) {
                    fail(s, "Usage: /rfperms user " + target.name() + " setgroup <group>");
                    return;
                }
                for (String old : new ArrayList<>(u.groups.keySet())) {
                    u.groups.remove(old);
                    perms.deleteUserGroup(uuid, old);
                }
                if (!g.name.equals(PermissionManager.DEFAULT_GROUP)) {
                    u.groups.put(g.name, 0L);
                    perms.saveUserGroup(uuid, g.name, 0L);
                }
                perms.refresh(uuid);
                ok(s, target.name() + " is now only in group " + g.name + ".");
            }
            case "permission" -> nodeCommand(s, slice(a, 3), u.nodes,
                    (node, n) -> perms.saveUserNode(uuid, node, n),
                    node -> perms.deleteUserNode(uuid, node),
                    () -> perms.refresh(uuid), "user " + target.name());
            case "check" -> {
                String node = a.length > 3 ? a[3].toLowerCase(Locale.ROOT) : "";
                if (node.isEmpty()) {
                    fail(s, "Usage: /rfperms user " + target.name() + " check <node>");
                    return;
                }
                Boolean value = perms.resolve(uuid).get(node);
                Player online = Bukkit.getPlayer(uuid);
                String live = online == null ? "offline" : String.valueOf(online.hasPermission(node));
                line(s, "&f" + node + " &8= &f" + (value == null ? "unset" : value) + " &8(live check: &f" + live + "&8)");
            }
            default -> fail(s, "Unknown user action. Use /rfperms help.");
        }
    }

    private static String orNone(String value) {
        return value.isEmpty() ? "&8none" : value;
    }

    // ------------------------------------------------------------------ shared node editing

    private interface NodeSaver {
        void save(String node, Node value);
    }

    private interface NodeDeleter {
        void delete(String node);
    }

    private void nodeCommand(CommandSender s, String[] a, Map<String, Node> nodes, NodeSaver saver,
                             NodeDeleter deleter, Runnable refresh, String who) {
        if (a.length < 2) {
            fail(s, "Usage: permission <set|unset> <node> [true|false] [duration]");
            return;
        }
        String node = a[1].toLowerCase(Locale.ROOT);
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "set" -> {
                boolean allowed = true;
                long expiry = 0;
                for (int i = 2; i < a.length; i++) {
                    if (a[i].equalsIgnoreCase("true") || a[i].equalsIgnoreCase("false")) {
                        allowed = Boolean.parseBoolean(a[i]);
                    } else {
                        OptionalLong d = Durations.parse(a[i]);
                        if (d.isEmpty()) {
                            fail(s, "'" + a[i] + "' is not true, false or a duration like 7d.");
                            return;
                        }
                        expiry = System.currentTimeMillis() + d.getAsLong();
                    }
                }
                Node value = new Node(allowed, expiry);
                nodes.put(node, value);
                saver.save(node, value);
                refresh.run();
                ok(s, "Set " + node + " to " + allowed + " for " + who
                        + (expiry > 0 ? " (expires in " + Durations.format(expiry - System.currentTimeMillis()) + ")" : "") + ".");
            }
            case "unset" -> {
                if (nodes.remove(node) == null) {
                    fail(s, who + " does not have " + node + " set.");
                    return;
                }
                deleter.delete(node);
                refresh.run();
                ok(s, "Unset " + node + " for " + who + ".");
            }
            default -> fail(s, "Usage: permission <set|unset> <node> [true|false] [duration]");
        }
    }

    private static String[] slice(String[] a, int from) {
        if (from >= a.length) {
            return new String[0];
        }
        String[] out = new String[a.length - from];
        System.arraycopy(a, from, out, 0, out.length);
        return out;
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        String current = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> options = new ArrayList<>();

        if (args.length == 1) {
            options.addAll(ROOT);
        } else if (args[0].equalsIgnoreCase("group")) {
            if (args.length == 2) {
                options.addAll(List.of("list", "create"));
                perms.allGroups().forEach(g -> options.add(g.name));
            } else if (args.length == 3 && perms.group(args[1]) != null) {
                options.addAll(GROUP_ACTIONS);
            } else if (args.length == 4 && args[2].equalsIgnoreCase("permission")) {
                options.addAll(List.of("set", "unset"));
            } else if (args.length == 4 && (args[2].equalsIgnoreCase("addparent") || args[2].equalsIgnoreCase("removeparent"))) {
                perms.allGroups().forEach(g -> options.add(g.name));
            } else if (args.length == 5 && args[2].equalsIgnoreCase("permission")) {
                options.addAll(perms.knownNodes());
            }
        } else if (args[0].equalsIgnoreCase("user")) {
            if (args.length == 2) {
                options.addAll(plugin.profiles().onlineNames());
            } else if (args.length == 3) {
                options.addAll(USER_ACTIONS);
            } else if (args.length == 4 && args[2].equalsIgnoreCase("permission")) {
                options.addAll(List.of("set", "unset"));
            } else if (args.length == 4 && List.of("addgroup", "removegroup", "setgroup").contains(args[2].toLowerCase(Locale.ROOT))) {
                perms.allGroups().forEach(g -> options.add(g.name));
            } else if (args.length == 5 && args[2].equalsIgnoreCase("permission")) {
                options.addAll(perms.knownNodes());
            } else if (args.length == 4 && args[2].equalsIgnoreCase("check")) {
                options.addAll(perms.knownNodes());
            }
        }
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(current) && out.size() < 60) {
                out.add(option);
            }
        }
        return out;
    }
}

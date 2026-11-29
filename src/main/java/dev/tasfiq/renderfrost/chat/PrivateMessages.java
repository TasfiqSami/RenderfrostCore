package dev.tasfiq.renderfrost.chat;

import dev.tasfiq.renderfrost.RenderfrostCore;
import dev.tasfiq.renderfrost.config.Messages;
import dev.tasfiq.renderfrost.punish.Punishment;
import dev.tasfiq.renderfrost.util.ProfileResolver;
import dev.tasfiq.renderfrost.util.Text;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** /msg /r /ignore /socialspy /togglemsg, with ignore lists and toggles saved in the database. */
public final class PrivateMessages implements CommandExecutor, TabCompleter, Listener {

    private static final String FLAG_OFF = "messages_off";
    private static final String FLAG_SPY = "socialspy";
    private static final int PAGE_SIZE = 8;

    private final RenderfrostCore plugin;
    private final ChatListener chat;
    private final ProfanityFilter profanity;

    private final Map<UUID, UUID> lastContact = new ConcurrentHashMap<>();
    private final Set<UUID> messagesOff = ConcurrentHashMap.newKeySet();
    private final Set<UUID> spies = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Map<UUID, String>> ignores = new ConcurrentHashMap<>();

    public PrivateMessages(RenderfrostCore plugin, ChatListener chat, ProfanityFilter profanity) {
        this.plugin = plugin;
        this.chat = chat;
        this.profanity = profanity;
    }

    private Messages m() {
        return plugin.messages();
    }

    // ------------------------------------------------------------------ persistence

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        plugin.database().async(c -> {
            Set<String> flags = new java.util.HashSet<>();
            Map<UUID, String> ignored = new LinkedHashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT flag FROM rf_flags WHERE uuid=?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        flags.add(rs.getString(1));
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT target_uuid, target_name FROM rf_ignores WHERE uuid=? ORDER BY target_name")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        ignored.put(UUID.fromString(rs.getString(1)), rs.getString(2));
                    }
                }
            }
            return new Object[]{flags, ignored};
        }).thenAccept(result -> {
            @SuppressWarnings("unchecked")
            Set<String> flags = (Set<String>) result[0];
            @SuppressWarnings("unchecked")
            Map<UUID, String> ignored = (Map<UUID, String>) result[1];
            if (flags.contains(FLAG_OFF)) {
                messagesOff.add(uuid);
            }
            if (flags.contains(FLAG_SPY)) {
                spies.add(uuid);
            }
            ignores.put(uuid, new ConcurrentHashMap<>(ignored));
        }).exceptionally(ex -> {
            plugin.getLogger().warning("Could not load message settings for " + uuid + ": " + ex.getMessage());
            return null;
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        lastContact.remove(uuid);
        messagesOff.remove(uuid);
        spies.remove(uuid);
        ignores.remove(uuid);
    }

    private void setFlag(UUID uuid, String flag, boolean on) {
        plugin.database().asyncRun(c -> {
            String sql = on ? "REPLACE INTO rf_flags (uuid, flag) VALUES (?, ?)"
                    : "DELETE FROM rf_flags WHERE uuid=? AND flag=?";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, flag);
                ps.executeUpdate();
            }
        }).exceptionally(ex -> null);
    }

    // ------------------------------------------------------------------ dispatch

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "msg" -> message(sender, args);
            case "reply" -> reply(sender, args);
            case "ignore" -> ignore(sender, args);
            case "socialspy" -> socialSpy(sender);
            case "togglemsg" -> toggleMessages(sender);
            default -> {
                return false;
            }
        }
        return true;
    }

    private Player player(CommandSender sender) {
        if (sender instanceof Player p) {
            return p;
        }
        m().send(sender, "no-console");
        return null;
    }

    // ------------------------------------------------------------------ /msg and /r

    private void message(CommandSender sender, String[] args) {
        Player from = player(sender);
        if (from == null) {
            return;
        }
        if (args.length < 2) {
            m().send(from, "commands.message.usage");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null || !from.canSee(target)) {
            m().send(from, "commands.message.player-not-online", Messages.vars("target", args[0]));
            return;
        }
        deliver(from, target, Text.join(args, 1), "commands.message");
    }

    private void reply(CommandSender sender, String[] args) {
        Player from = player(sender);
        if (from == null) {
            return;
        }
        if (args.length < 1) {
            m().send(from, "commands.reply.usage");
            return;
        }
        UUID last = lastContact.get(from.getUniqueId());
        if (last == null) {
            m().send(from, "commands.reply.not-in-conversation");
            return;
        }
        Player target = Bukkit.getPlayer(last);
        if (target == null || !from.canSee(target)) {
            m().send(from, "commands.reply.player-not-online");
            return;
        }
        deliver(from, target, Text.join(args, 0), "commands.reply");
    }

    /** Every check, then delivery. {@code base} is "commands.message" or "commands.reply". */
    private void deliver(Player from, Player to, String text, String base) {
        Map<String, String> vars = Messages.vars("target", to.getName(), "player", from.getName(), "message", text);
        boolean bypass = from.hasPermission("renderfrost.msg.bypass");

        if (messagesOff.contains(from.getUniqueId())) {
            m().send(from, base + ".messages-disabled", vars);
            return;
        }
        if (from.equals(to)) {
            m().send(from, "commands.message.self-disabled", vars);
            return;
        }
        if (plugin.getConfig().getBoolean("messaging.block-when-muted", true)) {
            Punishment mute = plugin.punishments().activeMute(from.getUniqueId());
            if (mute != null) {
                m().send(from, "commands.message.muted", plugin.punishments().vars(mute));
                return;
            }
        }
        if (plugin.getConfig().getBoolean("messaging.filter", true) && !from.hasPermission("renderfrost.bypass.profanity")
                && plugin.getConfig().getBoolean("chat.profanity.enabled", true)) {
            Optional<String> hit = profanity.find(text);
            if (hit.isPresent()) {
                chat.blocked(from, text, hit.get(), "Private message", "commands.message.blocked");
                return;
            }
        }
        if (isIgnoring(from.getUniqueId(), to.getUniqueId())) {
            m().send(from, base + ".player-ignored", vars);
            return;
        }
        if (!bypass) {
            if (isIgnoring(to.getUniqueId(), from.getUniqueId())) {
                m().send(from, base + ".target-ignored", vars);
                return;
            }
            if (messagesOff.contains(to.getUniqueId())) {
                m().send(from, base + ".target-messages-disabled", vars);
                return;
            }
        }

        boolean colours = from.hasPermission("renderfrost.chat.color");
        Component body = colours ? m().parse(text) : Component.text(text);
        Map<String, Component> comps = Map.of("message", body);
        Map<String, String> toSender = Messages.vars("target", to.getName(), "player", from.getName());
        Map<String, String> toTarget = Messages.vars("target", from.getName(), "player", to.getName());
        from.sendMessage(m().render(m().raw(base + ".sender-format"), toSender, comps));
        to.sendMessage(m().render(m().raw(base + ".target-format"), toTarget, comps));
        playSound(to);

        lastContact.put(from.getUniqueId(), to.getUniqueId());
        lastContact.put(to.getUniqueId(), from.getUniqueId());

        if (plugin.punishments().activeMute(to.getUniqueId()) != null) {
            m().send(from, "commands.reply.litebans-target-muted", vars);
        }

        Component spy = m().render(m().raw("commands.social-spy.format"),
                Messages.vars("player", from.getName(), "target", to.getName()), comps);
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (spies.contains(staff.getUniqueId()) && !staff.equals(from) && !staff.equals(to)
                    && staff.hasPermission("renderfrost.socialspy")) {
                staff.sendMessage(spy);
            }
        }
        if (plugin.getConfig().getBoolean("messaging.log-to-console", false)) {
            Bukkit.getConsoleSender().sendMessage(spy);
        }
    }

    private void playSound(Player to) {
        String name = m().raw("commands.message.sound");
        if (name.isBlank() || !plugin.getConfig().getBoolean("messaging.sound", true)) {
            return;
        }
        try {
            to.playSound(to.getLocation(), Sound.valueOf(name.toUpperCase(Locale.ROOT)), 0.6f, 1.4f);
        } catch (IllegalArgumentException ignored) {
            // an unknown sound name in messages.yml is simply skipped
        }
    }

    private boolean isIgnoring(UUID who, UUID target) {
        Map<UUID, String> list = ignores.get(who);
        return list != null && list.containsKey(target);
    }

    // ------------------------------------------------------------------ toggles

    private void socialSpy(CommandSender sender) {
        Player player = player(sender);
        if (player == null) {
            return;
        }
        boolean on = !spies.contains(player.getUniqueId());
        if (on) {
            spies.add(player.getUniqueId());
        } else {
            spies.remove(player.getUniqueId());
        }
        setFlag(player.getUniqueId(), FLAG_SPY, on);
        m().send(player, on ? "commands.social-spy.toggle-on" : "commands.social-spy.toggle-off");
    }

    private void toggleMessages(CommandSender sender) {
        Player player = player(sender);
        if (player == null) {
            return;
        }
        boolean off = !messagesOff.contains(player.getUniqueId());
        if (off) {
            messagesOff.add(player.getUniqueId());
        } else {
            messagesOff.remove(player.getUniqueId());
        }
        setFlag(player.getUniqueId(), FLAG_OFF, off);
        m().send(player, off ? "commands.toggle-messages.toggle-off" : "commands.toggle-messages.toggle-on");
    }

    // ------------------------------------------------------------------ /ignore

    private void ignore(CommandSender sender, String[] args) {
        Player player = player(sender);
        if (player == null) {
            return;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            m().send(player, "commands.ignore.usage");
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "add" -> ignoreAdd(player, args);
            case "remove", "del", "delete" -> ignoreRemove(player, args);
            case "list" -> ignoreList(player, args);
            default -> m().send(player, "commands.ignore.usage");
        }
    }

    private void ignoreAdd(Player player, String[] args) {
        if (args.length < 2) {
            m().send(player, "commands.ignore.add.usage");
            return;
        }
        if (args[1].equalsIgnoreCase(player.getName())) {
            m().send(player, "commands.ignore.add.self-disabled");
            return;
        }
        plugin.profiles().resolve(args[1]).thenAcceptAsync(found -> {
            if (found.isEmpty()) {
                m().send(player, "player-not-found", Messages.vars("player", args[1]));
                return;
            }
            ProfileResolver.Profile target = found.get();
            Vars v = new Vars(target.name());
            Player online = Bukkit.getPlayer(target.uuid());
            if (online != null && online.hasPermission("renderfrost.msg.bypass")) {
                m().send(player, "commands.ignore.add.staff", v.map);
                return;
            }
            Map<UUID, String> list = ignores.computeIfAbsent(player.getUniqueId(), id -> new ConcurrentHashMap<>());
            if (list.putIfAbsent(target.uuid(), target.name()) != null) {
                m().send(player, "commands.ignore.add.player-already-ignored", v.map);
                return;
            }
            plugin.database().asyncRun(c -> {
                try (PreparedStatement ps = c.prepareStatement(
                        "REPLACE INTO rf_ignores (uuid, target_uuid, target_name) VALUES (?, ?, ?)")) {
                    ps.setString(1, player.getUniqueId().toString());
                    ps.setString(2, target.uuid().toString());
                    ps.setString(3, target.name());
                    ps.executeUpdate();
                }
            }).exceptionally(ex -> null);
            m().send(player, "commands.ignore.add.player-added", v.map);
        }, plugin.mainThread());
    }

    private void ignoreRemove(Player player, String[] args) {
        if (args.length < 2) {
            m().send(player, "commands.ignore.remove.usage");
            return;
        }
        if (args[1].equalsIgnoreCase(player.getName())) {
            m().send(player, "commands.ignore.remove.self-disabled");
            return;
        }
        Map<UUID, String> list = ignores.getOrDefault(player.getUniqueId(), Map.of());
        UUID found = null;
        String shownName = args[1];
        for (Map.Entry<UUID, String> e : list.entrySet()) {
            if (e.getValue().equalsIgnoreCase(args[1])) {
                found = e.getKey();
                shownName = e.getValue();
            }
        }
        Vars v = new Vars(shownName);
        if (found == null) {
            m().send(player, "commands.ignore.remove.player-not-ignored", v.map);
            return;
        }
        final UUID target = found;
        list.remove(target);
        plugin.database().asyncRun(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM rf_ignores WHERE uuid=? AND target_uuid=?")) {
                ps.setString(1, player.getUniqueId().toString());
                ps.setString(2, target.toString());
                ps.executeUpdate();
            }
        }).exceptionally(ex -> null);
        m().send(player, "commands.ignore.remove.player-removed", v.map);
    }

    private void ignoreList(Player player, String[] args) {
        int page = 1;
        if (args.length > 1) {
            try {
                page = Integer.parseInt(args[1]);
                if (page < 1) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException ex) {
                m().send(player, "commands.ignore.list.not-a-number");
                return;
            }
        }
        List<String> names = new ArrayList<>(ignores.getOrDefault(player.getUniqueId(), Map.of()).values());
        if (names.isEmpty()) {
            m().send(player, "commands.ignore.list.empty");
            return;
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        int maxPage = (names.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        if (page > maxPage) {
            m().send(player, "commands.ignore.list.page-not-exist", Messages.vars("page", String.valueOf(page)));
            return;
        }
        Map<String, String> pageVars = Messages.vars("page", String.valueOf(page), "max-page", String.valueOf(maxPage));
        m().send(player, "commands.ignore.list.header", pageVars);
        for (int i = (page - 1) * PAGE_SIZE; i < Math.min(names.size(), page * PAGE_SIZE); i++) {
            m().send(player, "commands.ignore.list.line",
                    Messages.vars("index", String.valueOf(i + 1), "player", names.get(i)));
        }
        if (maxPage > 1) {
            m().send(player, "commands.ignore.list.footer", pageVars);
        }
    }

    private record Vars(Map<String, String> map) {
        Vars(String target) {
            this(Messages.vars("target", target, "player", target));
        }
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        String current = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        if (name.equals("msg") && args.length == 1) {
            addOnline(out, current);
        } else if (name.equals("ignore")) {
            if (args.length == 1) {
                for (String sub : List.of("help", "list", "add", "remove")) {
                    if (sub.startsWith(current)) {
                        out.add(sub);
                    }
                }
            } else if (args.length == 2 && args[0].equalsIgnoreCase("add")) {
                addOnline(out, current);
            } else if (args.length == 2 && args[0].equalsIgnoreCase("remove") && sender instanceof Player p) {
                for (String n : ignores.getOrDefault(p.getUniqueId(), Map.of()).values()) {
                    if (n.toLowerCase(Locale.ROOT).startsWith(current)) {
                        out.add(n);
                    }
                }
            }
        }
        return out;
    }

    private void addOnline(List<String> out, String current) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getName().toLowerCase(Locale.ROOT).startsWith(current)) {
                out.add(p.getName());
            }
        }
    }
}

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
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * /rfperms and /rank. A clickable dashboard on top of groups and permission nodes:
 * <pre>
 *   /rfperms                                      dashboard
 *   /rfperms group &lt;g&gt; info [page]                 clickable group page
 *   /rfperms group &lt;g&gt; allow|deny|unset &lt;node&gt;    short forms of "permission set/unset"
 *   /rfperms user &lt;p&gt; info | check | allow | deny | unset | addgroup | removegroup | setgroup
 *   /rfperms search &lt;text&gt;                         find nodes and which groups have them
 *   /rank &lt;player&gt; &lt;group&gt; [duration]              one step rank change
 * </pre>
 */
public final class PermissionCommand implements CommandExecutor, TabCompleter {

    private static final Pattern GROUP_NAME = Pattern.compile("^[a-z0-9_\\-]{1,32}$");
    private static final List<String> ROOT = List.of("help", "group", "user", "search");
    private static final List<String> GROUP_ACTIONS = List.of("info", "delete", "setweight", "setprefix", "setsuffix",
            "addparent", "removeparent", "allow", "deny", "unset", "permission");
    private static final List<String> USER_ACTIONS = List.of("info", "addgroup", "removegroup", "setgroup",
            "allow", "deny", "unset", "permission", "check");
    private static final int PAGE_SIZE = 10;

    private final RenderfrostCore plugin;
    private final PermissionManager perms;

    public PermissionCommand(RenderfrostCore plugin, PermissionManager perms) {
        this.plugin = plugin;
        this.perms = perms;
    }

    // ------------------------------------------------------------------ output helpers

    private Messages m() {
        return plugin.messages();
    }

    /** Escapes text that came from a command argument so it is shown literally. */
    private static String esc(String text) {
        return text.replace("\\", "\\\\").replace("<", "\\<");
    }

    private void out(CommandSender s, String key, String text) {
        s.sendMessage(m().render(m().raw(key), Map.of(), Map.of("text", m().parse(text))));
    }

    private void ok(CommandSender s, String text) {
        out(s, "perms.ok", text);
    }

    private void fail(CommandSender s, String text) {
        out(s, "perms.error", text);
    }

    private void line(CommandSender s, String text) {
        out(s, "perms.line", text);
    }

    private void raw(CommandSender s, String text) {
        s.sendMessage(m().parse(text));
    }

    private void title(CommandSender s, String title) {
        s.sendMessage(m().message("perms.title", Messages.vars("title", title)));
    }

    private void footer(CommandSender s) {
        s.sendMessage(m().message("perms.footer"));
    }

    private static String button(String label, String command, String hover, boolean run) {
        return "<click:" + (run ? "run_command" : "suggest_command") + ":\"" + command.replace("\"", "") + "\">"
                + "<hover:show_text:\"<muted>" + hover + "</muted>\"><primary>[" + label + "]</primary></hover></click>";
    }

    // ------------------------------------------------------------------ dispatch

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("rank")) {
            rank(sender, args);
            return true;
        }
        if (args.length == 0) {
            dashboard(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "help" -> help(sender);
            case "group", "g" -> group(sender, args);
            case "user", "u" -> user(sender, args);
            case "search" -> search(sender, args);
            default -> help(sender);
        }
        return true;
    }

    // ------------------------------------------------------------------ dashboard and help

    private void dashboard(CommandSender s) {
        title(s, "Permissions");
        List<Group> groups = new ArrayList<>(perms.allGroups());
        groups.sort((a, b) -> Integer.compare(b.weight, a.weight));
        for (Group g : groups) {
            String prefix = g.prefix.isEmpty() ? "<muted>no prefix</muted>" : g.prefix + "<reset>";
            raw(s, "<click:run_command:\"/rfperms group " + g.name + " info\"><hover:show_text:\"<muted>Open</muted> <primary>"
                    + g.name + "</primary>\"><dark> ▸</dark> <primary>" + g.name + "</primary></hover></click>"
                    + " <muted>weight</muted> <text>" + g.weight + "</text> <dark>•</dark> <text>" + g.nodes.size()
                    + "</text> <muted>nodes</muted> <dark>•</dark> " + prefix);
        }
        raw(s, "");
        raw(s, button("new group", "/rfperms group create ", "Create a group", false) + " "
                + button("set rank", "/rank ", "Change a player's rank", false) + " "
                + button("search", "/rfperms search ", "Search permission nodes", false) + " "
                + button("help", "/rfperms help", "All commands", true));
        footer(s);
    }

    private void help(CommandSender s) {
        title(s, "Permissions help");
        String[][] rows = {
                {"/rank <player> <group> [duration]", "set a player's rank in one step"},
                {"/rfperms group list", "all groups"},
                {"/rfperms group create <name> [weight]", "new group"},
                {"/rfperms group <name> info [page]", "inspect a group"},
                {"/rfperms group <name> allow|deny <node> [duration]", "give or deny a node"},
                {"/rfperms group <name> unset <node>", "remove a node"},
                {"/rfperms group <name> setprefix|setsuffix <text>", "chat prefix (& codes, #hex, MiniMessage)"},
                {"/rfperms group <name> setweight <n>", "higher weight wins"},
                {"/rfperms group <name> addparent|removeparent <group>", "inheritance"},
                {"/rfperms user <player> info", "ranks and nodes"},
                {"/rfperms user <player> addgroup|removegroup|setgroup <group> [duration]", "e.g. 30d for a temporary rank"},
                {"/rfperms user <player> allow|deny|unset <node> [duration]", "personal nodes"},
                {"/rfperms user <player> check <node>", "why can (not) they do this"},
                {"/rfperms search <text>", "find a node and who has it"},
        };
        for (String[] row : rows) {
            String cmd = row[0];
            String suggest = cmd.replaceAll(" [<\\[].*$", "") + " ";
            raw(s, "<click:suggest_command:\"" + suggest + "\"><hover:show_text:\"<muted>Click to type</muted>\"><dark> ▸</dark> <primary>"
                    + esc(cmd) + "</primary></hover></click> <dark>–</dark> <muted>" + row[1] + "</muted>");
        }
        footer(s);
    }

    // ------------------------------------------------------------------ /rank

    private void rank(CommandSender s, String[] a) {
        if (a.length < 2) {
            fail(s, "Usage: <primary>/rank \\<player> \\<group> [duration]</primary>");
            return;
        }
        Group g = perms.group(a[1]);
        if (g == null) {
            fail(s, "Group <warn>" + esc(a[1]) + "</warn> does not exist. <muted>Groups:</muted> <text>"
                    + String.join(", ", perms.allGroups().stream().map(x -> x.name).toList()) + "</text>");
            return;
        }
        long expiry = 0;
        if (a.length > 2) {
            OptionalLong d = Durations.parse(a[2]);
            if (d.isEmpty()) {
                fail(s, "Invalid duration. Try <primary>30m</primary>, <primary>7d</primary> or <primary>1y</primary>.");
                return;
            }
            expiry = System.currentTimeMillis() + d.getAsLong();
        }
        final long until = expiry;
        plugin.profiles().resolve(a[0]).thenAcceptAsync(found -> {
            if (found.isEmpty()) {
                fail(s, "Unknown player <warn>" + esc(a[0]) + "</warn>. They must have joined before.");
                return;
            }
            Profile target = found.get();
            User u = perms.userData(target.uuid());
            for (String old : new ArrayList<>(u.groups.keySet())) {
                u.groups.remove(old);
                perms.deleteUserGroup(target.uuid(), old);
            }
            if (!g.name.equals(PermissionManager.DEFAULT_GROUP) || until > 0) {
                u.groups.put(g.name, until);
                perms.saveUserGroup(target.uuid(), g.name, until);
            }
            perms.refresh(target.uuid());
            ok(s, "<accent>" + target.name() + "</accent> is now <primary>" + g.name + "</primary>"
                    + (until > 0 ? " <muted>for</muted> <warn>" + Durations.format(until - System.currentTimeMillis()) + "</warn>" : "")
                    + "<text>.</text>");
        }, plugin.mainThread());
    }

    // ------------------------------------------------------------------ groups

    private void group(CommandSender s, String[] a) {
        if (a.length < 2) {
            help(s);
            return;
        }
        String second = a[1].toLowerCase(Locale.ROOT);
        if (second.equals("list")) {
            dashboard(s);
            return;
        }
        if (second.equals("create")) {
            if (a.length < 3) {
                fail(s, "Usage: <primary>/rfperms group create \\<name> [weight]</primary>");
                return;
            }
            String name = a[2].toLowerCase(Locale.ROOT);
            if (!GROUP_NAME.matcher(name).matches()) {
                fail(s, "Group names may only use <primary>a-z 0-9 _ -</primary>.");
                return;
            }
            if (perms.group(name) != null) {
                fail(s, "Group <warn>" + name + "</warn> already exists.");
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
            ok(s, "Created group <primary>" + name + "</primary> <muted>(weight " + weight + ")</muted> "
                    + button("open", "/rfperms group " + name + " info", "Open the group", true));
            return;
        }

        Group g = perms.group(a[1]);
        if (g == null) {
            fail(s, "Group <warn>" + esc(a[1]) + "</warn> does not exist. " + button("groups", "/rfperms", "Show all groups", true));
            return;
        }
        if (a.length < 3) {
            groupInfo(s, g, 1);
            return;
        }
        switch (a[2].toLowerCase(Locale.ROOT)) {
            case "info" -> {
                int page = 1;
                if (a.length > 3) {
                    try {
                        page = Math.max(1, Integer.parseInt(a[3]));
                    } catch (NumberFormatException ignored) {
                        page = 1;
                    }
                }
                groupInfo(s, g, page);
            }
            case "delete" -> {
                if (g.name.equals(PermissionManager.DEFAULT_GROUP)) {
                    fail(s, "The default group cannot be deleted.");
                    return;
                }
                perms.deleteGroup(g.name);
                perms.refreshAll();
                ok(s, "Deleted group <primary>" + g.name + "</primary>.");
            }
            case "setweight" -> {
                if (a.length < 4) {
                    fail(s, "Usage: <primary>/rfperms group " + g.name + " setweight \\<number></primary>");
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
                ok(s, "Weight of <primary>" + g.name + "</primary> is now <text>" + g.weight + "</text>.");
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
                ok(s, (prefix ? "Prefix" : "Suffix") + " of <primary>" + g.name + "</primary> "
                        + (value.isEmpty() ? "cleared." : "set to " + value + "<reset>"));
            }
            case "addparent" -> {
                Group parent = a.length > 3 ? perms.group(a[3]) : null;
                if (parent == null) {
                    fail(s, "Usage: <primary>/rfperms group " + g.name + " addparent \\<existing group></primary>");
                    return;
                }
                if (parent == g || createsLoop(g, parent)) {
                    fail(s, "That would create an inheritance loop.");
                    return;
                }
                g.parents.add(parent.name);
                perms.saveGroupParent(g.name, parent.name);
                perms.refreshAll();
                ok(s, "<primary>" + g.name + "</primary> now inherits from <primary>" + parent.name + "</primary>.");
            }
            case "removeparent" -> {
                if (a.length < 4 || !g.parents.remove(a[3].toLowerCase(Locale.ROOT))) {
                    fail(s, "<primary>" + g.name + "</primary> does not inherit from that group.");
                    return;
                }
                perms.deleteGroupParent(g.name, a[3].toLowerCase(Locale.ROOT));
                perms.refreshAll();
                ok(s, "<primary>" + g.name + "</primary> no longer inherits from <primary>" + esc(a[3].toLowerCase(Locale.ROOT)) + "</primary>.");
            }
            case "allow", "deny", "unset" -> nodeCommand(s, shortcut(a, 2), g.nodes,
                    (node, n) -> perms.saveGroupNode(g.name, node, n),
                    node -> perms.deleteGroupNode(g.name, node),
                    perms::refreshAll, "group <primary>" + g.name + "</primary>");
            case "permission" -> nodeCommand(s, slice(a, 3), g.nodes,
                    (node, n) -> perms.saveGroupNode(g.name, node, n),
                    node -> perms.deleteGroupNode(g.name, node),
                    perms::refreshAll, "group <primary>" + g.name + "</primary>");
            default -> fail(s, "Unknown action. Try <primary>/rfperms help</primary>.");
        }
    }

    /** allow/deny/unset shortcuts become the long "permission set/unset" form. */
    private static String[] shortcut(String[] a, int actionIndex) {
        String action = a[actionIndex].toLowerCase(Locale.ROOT);
        if (a.length <= actionIndex + 1) {
            return new String[0];
        }
        String node = a[actionIndex + 1];
        String[] extra = slice(a, actionIndex + 2);
        if (action.equals("unset")) {
            return new String[]{"unset", node};
        }
        String[] result = new String[3 + extra.length];
        result[0] = "set";
        result[1] = node;
        result[2] = action.equals("allow") ? "true" : "false";
        System.arraycopy(extra, 0, result, 3, extra.length);
        return result;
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

    private void groupInfo(CommandSender s, Group g, int page) {
        long now = System.currentTimeMillis();
        title(s, g.name);
        raw(s, "<muted>Weight</muted> <text>" + g.weight + "</text>  <dark>•</dark>  <muted>Prefix</muted> "
                + (g.prefix.isEmpty() ? "<dark>none</dark>" : g.prefix + "<reset>")
                + "  <dark>•</dark>  <muted>Suffix</muted> " + (g.suffix.isEmpty() ? "<dark>none</dark>" : g.suffix + "<reset>"));
        StringBuilder parents = new StringBuilder();
        for (String parent : g.parents) {
            parents.append("<click:run_command:\"/rfperms group ").append(parent).append(" info\"><primary>")
                    .append(parent).append("</primary></click> ");
        }
        raw(s, "<muted>Inherits</muted> " + (g.parents.isEmpty() ? "<dark>nothing</dark>" : parents.toString().trim()));

        Map<String, Node> sorted = new TreeMap<>(g.nodes);
        List<Map.Entry<String, Node>> entries = new ArrayList<>(sorted.entrySet());
        int maxPage = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int current = Math.min(page, maxPage);
        if (entries.isEmpty()) {
            raw(s, "<muted>No permission nodes yet.</muted>");
        }
        for (int i = (current - 1) * PAGE_SIZE; i < Math.min(entries.size(), current * PAGE_SIZE); i++) {
            Map.Entry<String, Node> e = entries.get(i);
            String removeCommand = "/rfperms group " + g.name + " unset " + e.getKey();
            raw(s, describe(e.getKey(), e.getValue(), now, removeCommand));
        }
        StringBuilder nav = new StringBuilder();
        nav.append(button("+ allow", "/rfperms group " + g.name + " allow ", "Give a permission", false)).append(' ');
        nav.append(button("+ deny", "/rfperms group " + g.name + " deny ", "Deny a permission", false)).append(' ');
        nav.append(button("+ parent", "/rfperms group " + g.name + " addparent ", "Inherit from a group", false));
        if (maxPage > 1) {
            nav.append("  <muted>page ").append(current).append('/').append(maxPage).append("</muted> ");
            if (current > 1) {
                nav.append(button("«", "/rfperms group " + g.name + " info " + (current - 1), "Previous page", true)).append(' ');
            }
            if (current < maxPage) {
                nav.append(button("»", "/rfperms group " + g.name + " info " + (current + 1), "Next page", true));
            }
        }
        raw(s, nav.toString());
        footer(s);
    }

    private String describe(String node, Node n, long now, String removeCommand) {
        String state = n.allowed() ? m().raw("perms.allow") : m().raw("perms.deny");
        String time = n.expiry() > 0 ? " <warn>⏱ " + Durations.format(n.expiry() - now) + "</warn>" : "";
        return "<dark> ▸</dark> <text>" + esc(node) + "</text> " + state + time
                + " <click:run_command:\"" + removeCommand.replace("\"", "").replace("<", "") + "\"><hover:show_text:\"<muted>Remove this node</muted>\">"
                + "<error>[✖]</error></hover></click>";
    }

    // ------------------------------------------------------------------ users

    private void user(CommandSender s, String[] a) {
        if (a.length < 3) {
            if (a.length == 2) {
                a = new String[]{a[0], a[1], "info"};
            } else {
                fail(s, "Usage: <primary>/rfperms user \\<player> \\<" + String.join("|", USER_ACTIONS) + "></primary>");
                return;
            }
        }
        final String[] args = a;
        plugin.profiles().resolve(args[1]).thenAcceptAsync(found -> {
            if (found.isEmpty()) {
                fail(s, "Unknown player <warn>" + esc(args[1]) + "</warn>. They must have joined this server before.");
                return;
            }
            userAction(s, found.get(), args);
        }, plugin.mainThread());
    }

    private void userAction(CommandSender s, Profile target, String[] a) {
        UUID uuid = target.uuid();
        User u = perms.userData(uuid);
        long now = System.currentTimeMillis();
        String who = "<accent>" + target.name() + "</accent>";
        switch (a[2].toLowerCase(Locale.ROOT)) {
            case "info" -> {
                title(s, target.name());
                raw(s, "<muted>UUID</muted> <text>" + uuid + "</text>");
                StringBuilder groupsText = new StringBuilder();
                for (Map.Entry<String, Long> e : u.groups.entrySet()) {
                    if (e.getValue() > 0 && e.getValue() <= now) {
                        continue;
                    }
                    if (groupsText.length() > 0) {
                        groupsText.append("<dark>,</dark> ");
                    }
                    groupsText.append("<click:run_command:\"/rfperms group ").append(e.getKey()).append(" info\"><primary>")
                            .append(e.getKey()).append("</primary></click>");
                    if (e.getValue() > 0) {
                        groupsText.append(" <warn>⏱ ").append(Durations.format(e.getValue() - now)).append("</warn>");
                    }
                    groupsText.append(" <click:run_command:\"/rfperms user ").append(target.name()).append(" removegroup ")
                            .append(e.getKey()).append("\"><error>[✖]</error></click>");
                }
                raw(s, "<muted>Ranks</muted> " + (groupsText.length() == 0
                        ? "<dark>none</dark> <muted>(default applies)</muted>" : groupsText));
                raw(s, "<muted>Prefix</muted> " + orNone(perms.prefix(uuid)) + "  <dark>•</dark>  <muted>Suffix</muted> " + orNone(perms.suffix(uuid)));
                if (u.nodes.isEmpty()) {
                    raw(s, "<muted>No personal nodes.</muted>");
                }
                for (Map.Entry<String, Node> e : new TreeMap<>(u.nodes).entrySet()) {
                    raw(s, describe(e.getKey(), e.getValue(), now,
                            "/rfperms user " + target.name() + " unset " + e.getKey()));
                }
                raw(s, button("+ rank", "/rank " + target.name() + " ", "Change rank", false) + " "
                        + button("+ allow", "/rfperms user " + target.name() + " allow ", "Give a personal node", false) + " "
                        + button("check", "/rfperms user " + target.name() + " check ", "Check a node", false));
                footer(s);
            }
            case "addgroup" -> {
                Group g = a.length > 3 ? perms.group(a[3]) : null;
                if (g == null) {
                    fail(s, "Usage: <primary>/rfperms user " + target.name() + " addgroup \\<group> [duration]</primary>");
                    return;
                }
                long expiry = 0;
                if (a.length > 4) {
                    OptionalLong d = Durations.parse(a[4]);
                    if (d.isEmpty()) {
                        fail(s, "Invalid duration. Try <primary>30m</primary>, <primary>7d</primary> or <primary>1y</primary>.");
                        return;
                    }
                    expiry = now + d.getAsLong();
                }
                u.groups.put(g.name, expiry);
                perms.saveUserGroup(uuid, g.name, expiry);
                perms.refresh(uuid);
                ok(s, who + " is now in <primary>" + g.name + "</primary>"
                        + (expiry > 0 ? " <muted>for</muted> <warn>" + Durations.format(expiry - now) + "</warn>" : "") + ".");
            }
            case "removegroup" -> {
                String name = a.length > 3 ? a[3].toLowerCase(Locale.ROOT) : "";
                if (u.groups.remove(name) == null) {
                    fail(s, who + " is not in <primary>" + esc(name) + "</primary>.");
                    return;
                }
                perms.deleteUserGroup(uuid, name);
                perms.refresh(uuid);
                ok(s, "Removed " + who + " from <primary>" + esc(name) + "</primary>.");
            }
            case "setgroup" -> {
                Group g = a.length > 3 ? perms.group(a[3]) : null;
                if (g == null) {
                    fail(s, "Usage: <primary>/rfperms user " + target.name() + " setgroup \\<group></primary>");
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
                ok(s, who + " is now only in <primary>" + g.name + "</primary>.");
            }
            case "allow", "deny", "unset" -> nodeCommand(s, shortcut(a, 2), u.nodes,
                    (node, n) -> perms.saveUserNode(uuid, node, n),
                    node -> perms.deleteUserNode(uuid, node),
                    () -> perms.refresh(uuid), "user " + who);
            case "permission" -> nodeCommand(s, slice(a, 3), u.nodes,
                    (node, n) -> perms.saveUserNode(uuid, node, n),
                    node -> perms.deleteUserNode(uuid, node),
                    () -> perms.refresh(uuid), "user " + who);
            case "check" -> {
                String node = a.length > 3 ? a[3].toLowerCase(Locale.ROOT) : "";
                if (node.isEmpty()) {
                    fail(s, "Usage: <primary>/rfperms user " + target.name() + " check \\<node></primary>");
                    return;
                }
                Boolean value = perms.resolve(uuid).get(node);
                Player online = Bukkit.getPlayer(uuid);
                String resolved = value == null ? "<muted>unset</muted>" : value ? m().raw("perms.allow") : m().raw("perms.deny");
                String live = online == null ? "<muted>offline</muted>"
                        : online.hasPermission(node) ? "<success>yes</success>" : "<error>no</error>";
                line(s, "<text>" + esc(node) + "</text> <dark>→</dark> " + resolved + " <dark>•</dark> <muted>can use it now:</muted> " + live);
            }
            default -> fail(s, "Unknown action. Try <primary>/rfperms help</primary>.");
        }
    }

    private static String orNone(String value) {
        return value.isEmpty() ? "<dark>none</dark>" : value + "<reset>";
    }

    // ------------------------------------------------------------------ search

    private void search(CommandSender s, String[] a) {
        if (a.length < 2) {
            fail(s, "Usage: <primary>/rfperms search \\<text></primary>");
            return;
        }
        String needle = a[1].toLowerCase(Locale.ROOT);
        title(s, "Search: " + esc(needle));
        int shown = 0;
        for (Group g : perms.allGroups()) {
            for (Map.Entry<String, Node> e : new TreeMap<>(g.nodes).entrySet()) {
                if (e.getKey().contains(needle) && shown < 30) {
                    shown++;
                    raw(s, "<dark> ▸</dark> <primary>" + g.name + "</primary> <dark>→</dark> <text>" + esc(e.getKey()) + "</text> "
                            + (e.getValue().allowed() ? m().raw("perms.allow") : m().raw("perms.deny")));
                }
            }
        }
        int known = 0;
        for (String node : perms.knownNodes()) {
            if (node.contains(needle) && known < 15) {
                known++;
                raw(s, "<dark> ▹</dark> <muted>" + esc(node) + "</muted> "
                        + "<click:suggest_command:\"/rfperms group  allow " + node.replace("\"", "").replace("<", "") + "\"><primary>[use]</primary></click>");
            }
        }
        if (shown == 0 && known == 0) {
            raw(s, "<muted>Nothing matches.</muted>");
        }
        footer(s);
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
            fail(s, "Usage: <primary>allow|deny|unset \\<node> [duration]</primary>");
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
                            fail(s, "<warn>" + esc(a[i]) + "</warn> is not true, false or a duration like <primary>7d</primary>.");
                            return;
                        }
                        expiry = System.currentTimeMillis() + d.getAsLong();
                    }
                }
                Node value = new Node(allowed, expiry);
                nodes.put(node, value);
                saver.save(node, value);
                refresh.run();
                ok(s, (allowed ? "<success>Allowed</success>" : "<error>Denied</error>") + " <text>" + esc(node) + "</text> <muted>for</muted> " + who
                        + (expiry > 0 ? " <muted>for</muted> <warn>" + Durations.format(expiry - System.currentTimeMillis()) + "</warn>" : "") + ".");
            }
            case "unset" -> {
                if (nodes.remove(node) == null) {
                    fail(s, who + " does not have <text>" + esc(node) + "</text> set.");
                    return;
                }
                deleter.delete(node);
                refresh.run();
                ok(s, "Removed <text>" + esc(node) + "</text> <muted>from</muted> " + who + ".");
            }
            default -> fail(s, "Usage: <primary>allow|deny|unset \\<node> [duration]</primary>");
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

        if (command.getName().equalsIgnoreCase("rank")) {
            if (args.length == 1) {
                options.addAll(plugin.profiles().onlineNames());
            } else if (args.length == 2) {
                perms.allGroups().forEach(g -> options.add(g.name));
            } else if (args.length == 3) {
                options.addAll(List.of("7d", "30d", "1y"));
            }
        } else if (args.length == 1) {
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
            } else if (args.length == 4 && List.of("allow", "deny", "unset").contains(args[2].toLowerCase(Locale.ROOT))) {
                options.addAll(perms.knownNodes());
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
            } else if (args.length == 4 && List.of("allow", "deny", "unset", "check").contains(args[2].toLowerCase(Locale.ROOT))) {
                options.addAll(perms.knownNodes());
            } else if (args.length == 5 && args[2].equalsIgnoreCase("permission")) {
                options.addAll(perms.knownNodes());
            }
        } else if (args[0].equalsIgnoreCase("search") && args.length == 2) {
            options.addAll(perms.knownNodes());
        }
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(current) && out.size() < 60) {
                out.add(option);
            }
        }
        return out;
    }
}

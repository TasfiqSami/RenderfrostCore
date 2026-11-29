package dev.tasfiq.renderfrost;

import dev.tasfiq.renderfrost.config.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * /help, a clickable command browser that only lists what the viewer may use. The same registry feeds the Discord
 * /help command, so both stay in sync.
 */
public final class HelpCommand implements CommandExecutor, TabCompleter {

    /** One command in the help registry. {@code permission} null means everyone. */
    public record Entry(String category, String command, String usage, String permission, boolean discord) {
    }

    public static final List<String> CATEGORIES = List.of("general", "moderation", "permissions", "utility", "admin");

    public static final List<Entry> ENTRIES = List.of(
            new Entry("general", "help", "/help [category]", null, true),
            new Entry("general", "msg", "/msg <player> <message>", null, false),
            new Entry("general", "r", "/r <message>", null, false),
            new Entry("general", "ignore", "/ignore <add|remove|list> [player]", null, false),
            new Entry("general", "togglemsg", "/togglemsg", null, false),
            new Entry("general", "socialspy", "/socialspy", "renderfrost.socialspy", false),
            new Entry("general", "ping", "/ping [player]", "renderfrost.essentials.ping", false),
            new Entry("general", "seen", "/seen <player>", "renderfrost.essentials.seen", false),

            new Entry("moderation", "ban", "/ban [-s] <player> [duration] [reason]", "renderfrost.ban", true),
            new Entry("moderation", "tempban", "/tempban [-s] <player> <duration> [reason]", "renderfrost.tempban", true),
            new Entry("moderation", "unban", "/unban <player> [reason]", "renderfrost.unban", true),
            new Entry("moderation", "mute", "/mute [-s] <player> [duration] [reason]", "renderfrost.mute", true),
            new Entry("moderation", "tempmute", "/tempmute [-s] <player> <duration> [reason]", "renderfrost.tempmute", true),
            new Entry("moderation", "unmute", "/unmute <player> [reason]", "renderfrost.unmute", true),
            new Entry("moderation", "kick", "/kick [-s] <player> [reason]", "renderfrost.kick", true),
            new Entry("moderation", "warn", "/warn [-s] <player> [reason]", "renderfrost.warn", true),
            new Entry("moderation", "history", "/history <player> [amount]", "renderfrost.history", true),
            new Entry("moderation", "lookup", "/lookup <player>", "renderfrost.history", true),
            new Entry("moderation", "clearchat", "/clearchat", "renderfrost.chat.clear", false),
            new Entry("moderation", "chatlock", "/chatlock", "renderfrost.chat.lock", false),

            new Entry("permissions", "rfperms", "/rfperms", "renderfrost.perms", false),
            new Entry("permissions", "rank", "/rank <player> <group> [duration]", "renderfrost.perms", false),

            new Entry("utility", "gamemode", "/gamemode <mode> [player]", "renderfrost.essentials.gamemode", false),
            new Entry("utility", "gmc", "/gmc [player]", "renderfrost.essentials.gamemode", false),
            new Entry("utility", "gms", "/gms [player]", "renderfrost.essentials.gamemode", false),
            new Entry("utility", "gma", "/gma [player]", "renderfrost.essentials.gamemode", false),
            new Entry("utility", "gmsp", "/gmsp [player]", "renderfrost.essentials.gamemode", false),
            new Entry("utility", "fly", "/fly [player]", "renderfrost.essentials.fly", false),
            new Entry("utility", "speed", "/speed [walk|fly] <1-10> [player]", "renderfrost.essentials.speed", false),
            new Entry("utility", "heal", "/heal [player]", "renderfrost.essentials.heal", false),
            new Entry("utility", "feed", "/feed [player]", "renderfrost.essentials.feed", false),
            new Entry("utility", "god", "/god [player]", "renderfrost.essentials.god", false),
            new Entry("utility", "workbench", "/workbench", "renderfrost.essentials.workbench", false),
            new Entry("utility", "enderchest", "/enderchest [player]", "renderfrost.essentials.enderchest", false),
            new Entry("utility", "invsee", "/invsee <player>", "renderfrost.essentials.invsee", false),
            new Entry("utility", "hat", "/hat", "renderfrost.essentials.hat", false),
            new Entry("utility", "repair", "/repair [all]", "renderfrost.essentials.repair", false),
            new Entry("utility", "broadcast", "/broadcast <message>", "renderfrost.essentials.broadcast", false),
            new Entry("utility", "time", "/time <day|noon|night|midnight>", "renderfrost.essentials.time", false),
            new Entry("utility", "weather", "/weather <clear|rain|thunder>", "renderfrost.essentials.weather", false),

            new Entry("admin", "renderfrost", "/renderfrost <reload|info>", "renderfrost.admin", true));

    private final RenderfrostCore plugin;

    public HelpCommand(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    /** Entries of a category the sender may use. */
    public static List<Entry> visible(String category, CommandSender sender) {
        List<Entry> list = new ArrayList<>();
        for (Entry entry : ENTRIES) {
            if (entry.category().equals(category)
                    && (entry.permission() == null || sender.hasPermission(entry.permission()))) {
                list.add(entry);
            }
        }
        return list;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        Messages m = plugin.messages();
        if (args.length == 0) {
            sender.sendMessage(overview(sender));
            return true;
        }
        String category = args[0].toLowerCase(Locale.ROOT);
        if (!CATEGORIES.contains(category)) {
            m.send(sender, "help.unknown", Messages.vars("category", args[0]));
            return true;
        }
        List<Entry> entries = visible(category, sender);
        if (entries.isEmpty()) {
            m.send(sender, "help.empty");
            return true;
        }
        List<Component> lines = new ArrayList<>();
        lines.add(m.message("help.category-header", Messages.vars("name", m.raw("help.categories." + category + ".name"))));
        for (Entry entry : entries) {
            lines.add(m.message("help.entry", Messages.vars(
                    "cmd", entry.command(),
                    "usage", entry.usage(),
                    "description", m.raw("help.entries." + entry.command()))));
        }
        lines.add(m.message("help.back"));
        sender.sendMessage(Component.join(JoinConfiguration.newlines(), lines));
        return true;
    }

    private Component overview(CommandSender sender) {
        Messages m = plugin.messages();
        List<Component> lines = new ArrayList<>();
        lines.add(m.message("help.header"));
        lines.add(m.message("help.intro"));
        for (String category : CATEGORIES) {
            int count = visible(category, sender).size();
            if (count == 0) {
                continue;
            }
            lines.add(m.message("help.category-line", Messages.vars(
                    "id", category,
                    "name", m.raw("help.categories." + category + ".name"),
                    "description", m.raw("help.categories." + category + ".description"),
                    "count", String.valueOf(count))));
        }
        return Component.join(JoinConfiguration.newlines(), lines);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            String current = args[0].toLowerCase(Locale.ROOT);
            for (String category : CATEGORIES) {
                if (category.startsWith(current) && !visible(category, sender).isEmpty()) {
                    out.add(category);
                }
            }
        }
        return out;
    }

}

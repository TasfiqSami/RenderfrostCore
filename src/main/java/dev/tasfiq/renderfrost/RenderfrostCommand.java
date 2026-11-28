package dev.tasfiq.renderfrost;

import dev.tasfiq.renderfrost.config.Messages;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.List;

/** /renderfrost reload | info */
public final class RenderfrostCommand implements CommandExecutor, TabCompleter {

    private final RenderfrostCore plugin;

    public RenderfrostCommand(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            plugin.reloadAll();
            plugin.messages().send(sender, "renderfrost.reloaded");
            return true;
        }
        String discord = plugin.discord() == null ? "off"
                : plugin.discord().isReady() ? "connected as " + plugin.discord().botName()
                : plugin.discord().isRunning() ? "connecting" : "off";
        plugin.messages().send(sender, "renderfrost.info", Messages.vars(
                "version", plugin.getPluginMeta().getVersion(),
                "storage", plugin.database().typeName(),
                "discord", discord,
                "groups", String.valueOf(plugin.permissions().groupCount()),
                "bans", String.valueOf(plugin.punishments().activeBanCount()),
                "mutes", String.valueOf(plugin.punishments().activeMuteCount())));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length == 1 ? List.of("reload", "info") : List.of();
    }
}

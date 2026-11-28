package dev.tasfiq.renderfrost.chat;

import dev.tasfiq.renderfrost.RenderfrostCore;
import dev.tasfiq.renderfrost.config.Messages;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;

/** /clearchat and /chatlock (the lock uses the LiteBans "mutechat" messages). */
public final class ChatCommands implements CommandExecutor {

    private final RenderfrostCore plugin;
    private final ChatListener chat;

    public ChatCommands(RenderfrostCore plugin, ChatListener chat) {
        this.plugin = plugin;
        this.chat = chat;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String executor = sender instanceof Player player ? player.getName() : "Console";
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "clearchat" -> {
                Component blank = Component.text(" ");
                for (Player online : Bukkit.getOnlinePlayers()) {
                    if (online.hasPermission("renderfrost.bypass.clearchat")) {
                        continue;
                    }
                    for (int i = 0; i < 120; i++) {
                        online.sendMessage(blank);
                    }
                }
                Component notice = plugin.messages().message("command.clearchat.broadcast", Messages.vars("executor", executor));
                if (!plugin.messages().isDisabled("command.clearchat.broadcast")) {
                    Bukkit.broadcast(notice);
                }
            }
            case "chatlock" -> {
                boolean nowLocked = !chat.isLocked();
                chat.setLocked(nowLocked);
                String key = nowLocked ? "command.mutechat.broadcast_disabled" : "command.mutechat.broadcast_enabled";
                if (!plugin.messages().isDisabled(key)) {
                    Bukkit.broadcast(plugin.messages().message(key, Messages.vars("executor", executor)));
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }
}

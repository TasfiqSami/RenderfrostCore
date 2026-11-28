package dev.tasfiq.renderfrost.punish;

import dev.tasfiq.renderfrost.RenderfrostCore;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class PunishmentListener implements Listener {

    private final RenderfrostCore plugin;

    public PunishmentListener(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        Punishment ban = plugin.punishments().activeBan(event.getUniqueId());
        if (ban == null) {
            return;
        }
        event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, plugin.punishments().banScreen(ban));

        Map<String, String> vars = new HashMap<>(plugin.punishments().vars(ban));
        vars.put("player", event.getName());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (plugin.messages().isDisabled("notify.banned_player_join")) {
                return;
            }
            var message = plugin.messages().message("notify.banned_player_join", vars);
            for (Player staff : Bukkit.getOnlinePlayers()) {
                if (staff.hasPermission("renderfrost.notify.banned_join")) {
                    staff.sendMessage(message);
                }
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        Punishment mute = plugin.punishments().activeMute(player.getUniqueId());
        if (mute == null) {
            return;
        }
        String message = event.getMessage();
        if (message.length() < 2) {
            return;
        }
        String base = message.substring(1).split(" ", 2)[0].toLowerCase(Locale.ROOT);
        int colon = base.indexOf(':');
        if (colon >= 0) {
            base = base.substring(colon + 1);
        }
        List<String> blocked = plugin.getConfig().getStringList("punishments.muted-blocked-commands");
        for (String entry : blocked) {
            if (entry.equalsIgnoreCase(base)) {
                event.setCancelled(true);
                plugin.punishments().sendMutedNotice(player, mute);
                return;
            }
        }
    }
}

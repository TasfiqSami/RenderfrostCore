package dev.tasfiq.renderfrost.punish;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.UUID;

/** Whoever issued a punishment: a player, the console or a Discord user. */
public record Actor(String name, UUID uuid, Source source) {

    public enum Source { GAME, CONSOLE, DISCORD }

    public static Actor console() {
        return new Actor("Console", null, Source.CONSOLE);
    }

    public static Actor discord(String username) {
        return new Actor(username, null, Source.DISCORD);
    }

    public static Actor of(CommandSender sender) {
        if (sender instanceof Player player) {
            return new Actor(player.getName(), player.getUniqueId(), Source.GAME);
        }
        return console();
    }
}

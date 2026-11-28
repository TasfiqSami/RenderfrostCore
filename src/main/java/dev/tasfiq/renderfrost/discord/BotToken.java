package dev.tasfiq.renderfrost.discord;

import org.bukkit.configuration.file.FileConfiguration;

/**
 * Where the Discord bot token comes from.
 *
 * <p>Priority: {@link #TOKEN} (hardcoded) &gt; the {@code RENDERFROST_DISCORD_TOKEN} environment variable &gt;
 * {@code discord.token} in config.yml.</p>
 *
 * <p>If you hardcode it, paste it between the quotes below and rebuild. Do NOT commit the file with a real
 * token to a public repository: Discord scans GitHub and revokes leaked tokens within minutes.</p>
 */
public final class BotToken {

    /** Paste your bot token here if you want it hardcoded. Leave empty to use the environment or config.yml. */
    private static final String TOKEN = "";

    private BotToken() {
    }

    public static String resolve(FileConfiguration config) {
        if (!TOKEN.isBlank()) {
            return TOKEN.trim();
        }
        String env = System.getenv("RENDERFROST_DISCORD_TOKEN");
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        String configured = config.getString("discord.token", "");
        return configured == null ? "" : configured.trim();
    }
}

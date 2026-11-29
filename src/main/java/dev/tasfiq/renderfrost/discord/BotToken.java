package dev.tasfiq.renderfrost.discord;

import org.bukkit.configuration.file.FileConfiguration;

/**
 * Where the Discord bot token comes from.
 *
 * <p>Priority (first one that is set wins):</p>
 * <ol>
 *   <li>{@link #TOKEN}, hardcoded in this file (for developers building their own jar)</li>
 *   <li>the {@code RENDERFROST_DISCORD_TOKEN} environment variable</li>
 *   <li>the {@code -Drenderfrost.discord.token=...} Java system property</li>
 *   <li>{@code discord.token} in config.yml (easiest for server owners)</li>
 * </ol>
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
        return pick(config)[0];
    }

    /** Human readable origin of the token that {@link #resolve} returns, for the startup log. Never the token itself. */
    public static String source(FileConfiguration config) {
        return pick(config)[1];
    }

    private static String[] pick(FileConfiguration config) {
        if (!TOKEN.isBlank()) {
            return new String[]{TOKEN.trim(), "hardcoded in BotToken.java"};
        }
        String env = System.getenv("RENDERFROST_DISCORD_TOKEN");
        if (env != null && !env.isBlank()) {
            return new String[]{env.trim(), "RENDERFROST_DISCORD_TOKEN environment variable"};
        }
        String property = System.getProperty("renderfrost.discord.token");
        if (property != null && !property.isBlank()) {
            return new String[]{property.trim(), "renderfrost.discord.token system property"};
        }
        String configured = config.getString("discord.token", "");
        if (configured != null && !configured.isBlank()) {
            return new String[]{configured.trim(), "discord.token in config.yml"};
        }
        return new String[]{"", "none"};
    }
}

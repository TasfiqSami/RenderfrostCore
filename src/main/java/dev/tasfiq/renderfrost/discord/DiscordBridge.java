package dev.tasfiq.renderfrost.discord;

import com.google.gson.JsonObject;
import dev.tasfiq.renderfrost.RenderfrostCore;
import dev.tasfiq.renderfrost.config.Messages;
import dev.tasfiq.renderfrost.punish.Punishment;
import dev.tasfiq.renderfrost.punish.PunishmentType;
import dev.tasfiq.renderfrost.util.Text;

import java.util.Locale;
import java.util.UUID;

/** Builds the Components V2 messages for punishments and chat filter hits and posts them to the configured channels. */
public final class DiscordBridge {

    private static final int RED = 0xED4245;
    private static final int DARK_RED = 0xA12D2F;
    private static final int ORANGE = 0xFAA61A;
    private static final int YELLOW = 0xFEE75C;
    private static final int GREEN = 0x57F287;
    private static final int PINK = 0xEB459E;

    private final RenderfrostCore plugin;

    public DiscordBridge(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    private Messages m() {
        return plugin.messages();
    }

    private String label(String key) {
        return m().raw("renderfrost.discord.label." + key);
    }

    private String avatar(UUID uuid) {
        String template = plugin.getConfig().getString("discord.avatar-url", "https://mc-heads.net/avatar/{uuid}/128");
        return template.replace("{uuid}", uuid.toString());
    }

    private static String source(String actorSource) {
        return switch (actorSource) {
            case "DISCORD" -> "Discord";
            case "CONSOLE" -> "Console";
            default -> "In-game";
        };
    }

    // ------------------------------------------------------------------ punishments

    public void punishment(Punishment p) {
        if (p.silent && !plugin.getConfig().getBoolean("discord.announce-silent", true)) {
            return;
        }
        post("discord.channels.punishments", build(p, false, p.silent));
    }

    public void removal(Punishment p, boolean silent) {
        if (silent && !plugin.getConfig().getBoolean("discord.announce-silent", true)) {
            return;
        }
        post("discord.channels.punishments", build(p, true, silent));
    }

    private JsonObject build(Punishment p, boolean removal, boolean silent) {
        String titleKey;
        int color;
        if (removal) {
            titleKey = p.type == PunishmentType.BAN ? "unban" : "unmute";
            color = GREEN;
        } else {
            boolean temp = !p.isPermanent();
            switch (p.type) {
                case BAN -> {
                    titleKey = temp ? "tempban" : "ban";
                    color = temp ? DARK_RED : RED;
                }
                case MUTE -> {
                    titleKey = temp ? "tempmute" : "mute";
                    color = ORANGE;
                }
                case KICK -> {
                    titleKey = "kick";
                    color = YELLOW;
                }
                default -> {
                    titleKey = "warn";
                    color = YELLOW;
                }
            }
        }

        String staff = removal ? p.removedBy : p.actorName;
        String reason = removal ? p.removedReason : p.reason;
        if (reason == null || reason.isBlank()) {
            reason = label("no_reason");
        }

        StringBuilder details = new StringBuilder();
        details.append("**").append(label("staff")).append("**\n").append(Text.escapeDiscord(staff)).append("\n\n");
        details.append("**").append(label("reason")).append("**\n> ").append(Text.escapeDiscord(reason));

        JsonObject head = DiscordComponents.section(avatar(p.uuid),
                "## " + m().raw("renderfrost.discord.title." + titleKey),
                "**" + label("player") + "**\n`" + p.name + "`");

        String footer = "-# RenderfrostCore • " + source(p.actorSource) + (silent ? " • " + label("silent") : "")
                + " • " + label("id") + " #" + p.id;

        JsonObject container;
        if (!removal && p.type.isRemovable()) {
            StringBuilder timing = new StringBuilder();
            if (p.isPermanent()) {
                timing.append("**").append(label("duration")).append("**\n").append(label("permanent"));
            } else {
                timing.append("**").append(label("duration")).append("**\n")
                        .append(m().duration(p.expires - p.created)).append("\n\n")
                        .append("**").append(label("expires")).append("**\n<t:").append(p.expires / 1000)
                        .append(":F> (<t:").append(p.expires / 1000).append(":R>)");
            }
            container = DiscordComponents.container(color, head, DiscordComponents.separator(true),
                    DiscordComponents.text(details.toString()), DiscordComponents.text(timing.toString()),
                    DiscordComponents.separator(false), DiscordComponents.text(footer));
        } else {
            container = DiscordComponents.container(color, head, DiscordComponents.separator(true),
                    DiscordComponents.text(details.toString()),
                    DiscordComponents.separator(false), DiscordComponents.text(footer));
        }
        return DiscordComponents.message(false, container);
    }

    // ------------------------------------------------------------------ chat filter

    public void profanity(String playerName, UUID uuid, String message, String word, String filter) {
        long now = System.currentTimeMillis() / 1000;
        JsonObject head = DiscordComponents.section(avatar(uuid),
                "## " + m().raw("renderfrost.discord.title.profanity"),
                "**" + label("player") + "**\n`" + playerName + "`");
        String info = "**" + label("word") + "**\n`" + word.replace("`", "'") + "`\n\n**" + label("filter") + "**\n" + filter;
        String said = "**" + label("message") + "**\n> " + Text.escapeDiscord(Text.truncate(message, 600));
        String footer = "-# RenderfrostCore • " + label("blocked") + " • <t:" + now + ":R>";
        JsonObject container = DiscordComponents.container(PINK, head, DiscordComponents.separator(true),
                DiscordComponents.text(info), DiscordComponents.text(said),
                DiscordComponents.separator(false), DiscordComponents.text(footer));
        post("discord.channels.profanity-log", DiscordComponents.message(false, container));
    }

    // ------------------------------------------------------------------ transport

    private void post(String configKey, JsonObject body) {
        DiscordBot bot = plugin.discord();
        if (bot == null || !bot.isRunning()) {
            return;
        }
        String channel = plugin.getConfig().getString(configKey, "");
        bot.sendMessage(channel == null ? "" : channel.trim().toLowerCase(Locale.ROOT), body);
    }
}

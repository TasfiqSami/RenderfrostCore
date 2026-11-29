package dev.tasfiq.renderfrost.discord;

import com.google.gson.JsonObject;
import dev.tasfiq.renderfrost.RenderfrostCore;
import dev.tasfiq.renderfrost.config.Messages;
import dev.tasfiq.renderfrost.punish.Punishment;
import dev.tasfiq.renderfrost.punish.PunishmentType;
import dev.tasfiq.renderfrost.util.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Builds the Components V2 messages for punishments and chat filter hits and posts them to the configured channels.
 * Every card has the player's head (from {@link dev.tasfiq.renderfrost.util.AvatarService}, with a fallback head for
 * cracked names) and, when {@code discord.buttons.enabled} is true, quick action buttons for staff.
 */
public final class DiscordBridge {

    /** custom_id prefix for every button this plugin creates. */
    public static final String BUTTON_PREFIX = "rf";

    private static final int RED = 0xFF5C7A;
    private static final int DARK_RED = 0xC2415D;
    private static final int ORANGE = 0xFFB84D;
    private static final int YELLOW = 0xFDE68A;
    private static final int GREEN = 0x4ADE80;
    private static final int PINK = 0xF472B6;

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

    private boolean buttonsEnabled() {
        return plugin.getConfig().getBoolean("discord.buttons.enabled", true);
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
        plugin.avatars().avatar(p.uuid, p.name)
                .thenAccept(url -> post("discord.channels.punishments", build(p, false, p.silent, url)));
    }

    public void removal(Punishment p, boolean silent) {
        if (silent && !plugin.getConfig().getBoolean("discord.announce-silent", true)) {
            return;
        }
        plugin.avatars().avatar(p.uuid, p.name)
                .thenAccept(url -> post("discord.channels.punishments", build(p, true, silent, url)));
    }

    private JsonObject build(Punishment p, boolean removal, boolean silent, String avatar) {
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
        long when = (removal && p.removedAt > 0 ? p.removedAt : p.created) / 1000;

        StringBuilder facts = new StringBuilder();
        facts.append(label("staff_icon")).append(" **").append(label("staff")).append("**  ")
                .append(Text.escapeDiscord(staff == null ? "-" : staff)).append('\n');
        facts.append(label("time_icon")).append(" **").append(label("when")).append("**  <t:").append(when)
                .append(":f> • <t:").append(when).append(":R>");
        if (!removal && p.type.isRemovable()) {
            facts.append('\n').append(label("duration_icon")).append(" **").append(label("duration")).append("**  ");
            if (p.isPermanent()) {
                facts.append(label("permanent"));
            } else {
                facts.append(m().duration(p.expires - p.created)).append("  •  ").append(label("expires"))
                        .append(" <t:").append(p.expires / 1000).append(":R>");
            }
        }

        JsonObject head = DiscordComponents.section(avatar,
                "## " + m().raw("renderfrost.discord.title." + titleKey),
                "**" + Text.escapeDiscord(p.name) + "**\n-# `" + p.uuid + "`");

        String footer = "-# RenderfrostCore • " + source(p.actorSource) + (silent ? " • " + label("silent") : "")
                + " • " + label("id") + " #" + p.id;

        List<JsonObject> children = new ArrayList<>();
        children.add(head);
        children.add(DiscordComponents.separator(true));
        children.add(DiscordComponents.text(facts.toString()));
        children.add(DiscordComponents.text("**" + label("reason_icon") + " " + label("reason") + "**\n> "
                + Text.escapeDiscord(reason)));
        children.add(DiscordComponents.separator(false));
        children.add(DiscordComponents.text(footer));

        if (buttonsEnabled()) {
            List<JsonObject> buttons = new ArrayList<>();
            buttons.add(DiscordComponents.button(2, m().raw("renderfrost.discord.button.history"), "📜",
                    BUTTON_PREFIX + ":history:" + p.name));
            if (!removal && p.type.isRemovable() && p.isActive(System.currentTimeMillis())) {
                buttons.add(DiscordComponents.button(4, m().raw("renderfrost.discord.button.revoke_"
                                + p.type.name().toLowerCase(Locale.ROOT)), "↩️",
                        BUTTON_PREFIX + ":revoke:" + p.type.name().toLowerCase(Locale.ROOT) + ":" + p.name));
            }
            children.add(DiscordComponents.actionRow(buttons.toArray(new JsonObject[0])));
        }
        return DiscordComponents.message(false, DiscordComponents.container(color, children.toArray(new JsonObject[0])));
    }

    // ------------------------------------------------------------------ chat filter

    public void profanity(String playerName, UUID uuid, String message, String word, String filter) {
        plugin.avatars().avatar(uuid, playerName)
                .thenAccept(url -> post("discord.channels.profanity-log", buildProfanity(playerName, uuid, message, word, filter, url)));
    }

    private JsonObject buildProfanity(String playerName, UUID uuid, String message, String word, String filter, String avatar) {
        long now = System.currentTimeMillis() / 1000;
        JsonObject head = DiscordComponents.section(avatar,
                "## " + m().raw("renderfrost.discord.title.profanity"),
                "**" + Text.escapeDiscord(playerName) + "**\n-# `" + uuid + "`");
        String info = label("word_icon") + " **" + label("word") + "**  `" + word.replace("`", "'") + "`\n"
                + label("filter_icon") + " **" + label("filter") + "**  " + filter + "\n"
                + label("time_icon") + " **" + label("when") + "**  <t:" + now + ":R>";
        String said = "**" + label("message_icon") + " " + label("message") + "**\n> "
                + Text.escapeDiscord(Text.truncate(message, 600));
        String footer = "-# RenderfrostCore • " + label("blocked");

        List<JsonObject> children = new ArrayList<>();
        children.add(head);
        children.add(DiscordComponents.separator(true));
        children.add(DiscordComponents.text(info));
        children.add(DiscordComponents.text(said));
        children.add(DiscordComponents.separator(false));
        children.add(DiscordComponents.text(footer));
        if (buttonsEnabled()) {
            String quick = plugin.getConfig().getString("discord.buttons.quick-mute-duration", "10m");
            children.add(DiscordComponents.actionRow(
                    DiscordComponents.button(2, m().raw("renderfrost.discord.button.history"), "📜",
                            BUTTON_PREFIX + ":history:" + playerName),
                    DiscordComponents.button(3, m().raw("renderfrost.discord.button.warn"), "⚠️",
                            BUTTON_PREFIX + ":warn:" + playerName),
                    DiscordComponents.button(4, m().raw("renderfrost.discord.button.quickmute").replace("{duration}", quick),
                            "🔇", BUTTON_PREFIX + ":mute:" + playerName + ":" + quick)));
        }
        return DiscordComponents.message(false, DiscordComponents.container(PINK, children.toArray(new JsonObject[0])));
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

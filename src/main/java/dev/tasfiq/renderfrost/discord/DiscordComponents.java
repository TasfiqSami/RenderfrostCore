package dev.tasfiq.renderfrost.discord;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Builders for Discord Components V2 (message flag IS_COMPONENTS_V2). A V2 message has no
 * {@code content} or {@code embeds}; everything is a component: containers, sections, text displays,
 * separators and thumbnails.
 */
public final class DiscordComponents {

    public static final int FLAG_EPHEMERAL = 1 << 6;
    public static final int FLAG_COMPONENTS_V2 = 1 << 15;

    /** Text displays across one message share a 4000 character budget. */
    private static final int TEXT_LIMIT = 900;

    private DiscordComponents() {
    }

    public static JsonObject text(String content) {
        JsonObject o = new JsonObject();
        o.addProperty("type", 10);
        o.addProperty("content", limit(content));
        return o;
    }

    public static JsonObject separator(boolean divider) {
        JsonObject o = new JsonObject();
        o.addProperty("type", 14);
        o.addProperty("divider", divider);
        o.addProperty("spacing", 1);
        return o;
    }

    /** Text on the left, a small image on the right. */
    public static JsonObject section(String thumbnailUrl, String... texts) {
        JsonObject o = new JsonObject();
        o.addProperty("type", 9);
        JsonArray components = new JsonArray();
        for (String t : texts) {
            components.add(text(t));
        }
        o.add("components", components);
        JsonObject accessory = new JsonObject();
        accessory.addProperty("type", 11);
        JsonObject media = new JsonObject();
        media.addProperty("url", thumbnailUrl);
        accessory.add("media", media);
        o.add("accessory", accessory);
        return o;
    }

    public static JsonObject container(int accentColor, JsonObject... children) {
        JsonObject o = new JsonObject();
        o.addProperty("type", 17);
        o.addProperty("accent_color", accentColor);
        JsonArray components = new JsonArray();
        for (JsonObject child : children) {
            components.add(child);
        }
        o.add("components", components);
        return o;
    }

    /** A complete message body. Mentions are disabled so user text can never ping anyone. */
    public static JsonObject message(boolean ephemeral, JsonObject... topLevel) {
        JsonObject o = new JsonObject();
        o.addProperty("flags", FLAG_COMPONENTS_V2 | (ephemeral ? FLAG_EPHEMERAL : 0));
        JsonArray components = new JsonArray();
        for (JsonObject c : topLevel) {
            components.add(c);
        }
        o.add("components", components);
        JsonObject mentions = new JsonObject();
        mentions.add("parse", new JsonArray());
        o.add("allowed_mentions", mentions);
        return o;
    }

    /** A row of up to five buttons. {@code style}: 1 primary, 2 secondary, 3 success, 4 danger. */
    public static JsonObject actionRow(JsonObject... buttons) {
        JsonObject o = new JsonObject();
        o.addProperty("type", 1);
        JsonArray components = new JsonArray();
        for (JsonObject b : buttons) {
            components.add(b);
        }
        o.add("components", components);
        return o;
    }

    public static JsonObject button(int style, String label, String emoji, String customId) {
        JsonObject o = new JsonObject();
        o.addProperty("type", 2);
        o.addProperty("style", style);
        o.addProperty("label", label.length() > 80 ? label.substring(0, 80) : label);
        o.addProperty("custom_id", customId.length() > 100 ? customId.substring(0, 100) : customId);
        if (emoji != null && !emoji.isBlank()) {
            JsonObject e = new JsonObject();
            e.addProperty("name", emoji);
            o.add("emoji", e);
        }
        return o;
    }

    /** Parses "#RRGGBB" into an int, or returns the fallback. */
    public static int color(String hex, int fallback) {
        if (hex == null) {
            return fallback;
        }
        String h = hex.startsWith("#") ? hex.substring(1) : hex;
        try {
            return Integer.parseInt(h, 16) & 0xFFFFFF;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static String limit(String s) {
        if (s == null || s.isEmpty()) {
            return "​";
        }
        return s.length() <= TEXT_LIMIT ? s : s.substring(0, TEXT_LIMIT - 1) + "…";
    }
}

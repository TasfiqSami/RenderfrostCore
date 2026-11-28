package dev.tasfiq.renderfrost.config;

import dev.tasfiq.renderfrost.RenderfrostCore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Renders messages in the LiteBans format so a LiteBans {@code messages.yml} works as it is:
 * <ul>
 *   <li>{@code &} colour codes, {@code &#RRGGBB} and bare {@code #RRGGBB} hex colours</li>
 *   <li>{@code $variables} (replaced as plain text, so player supplied text can never inject colours)</li>
 *   <li>{@code \n} as a line break</li>
 *   <li>{@code $base} and {@code $appealMessage} references</li>
 * </ul>
 * Keys missing from the server's file fall back to the file bundled in the jar.
 */
public final class Messages {

    private static final Pattern BARE_HEX = Pattern.compile("(?<![&\\w])#([0-9A-Fa-f]{6})");
    private static final Pattern HOVER_RUN = Pattern.compile("\\{(?:hoverText|run):[^}]*}");
    private static final LegacyComponentSerializer LEGACY =
            LegacyComponentSerializer.builder().character('&').hexColors().build();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final RenderfrostCore plugin;
    private YamlConfiguration yaml = new YamlConfiguration();

    public Messages(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    public void load() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        YamlConfiguration loaded = YamlConfiguration.loadConfiguration(file);
        try (InputStream in = plugin.getResource("messages.yml")) {
            if (in != null) {
                try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    loaded.setDefaults(YamlConfiguration.loadConfiguration(reader));
                }
            }
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not read bundled messages.yml defaults: " + ex.getMessage());
        }
        this.yaml = loaded;
    }

    // ------------------------------------------------------------------ raw access

    public String raw(String key) {
        String value = yaml.getString(key);
        return value == null ? "&cMissing message: " + key : value;
    }

    public boolean has(String key) {
        return yaml.getString(key) != null;
    }

    /** True when the message is configured as an empty string (LiteBans uses "" to disable a message). */
    public boolean isDisabled(String key) {
        String value = yaml.getString(key);
        return value != null && value.trim().isEmpty();
    }

    // ------------------------------------------------------------------ rendering

    /** Legacy {@code &} text (with hex) to a component, no variables. */
    public Component legacy(String text) {
        return LEGACY.deserialize(BARE_HEX.matcher(text == null ? "" : text).replaceAll("&#$1"));
    }

    public Component render(String template, Map<String, String> vars) {
        return render(template, vars, Map.of());
    }

    public Component render(String template, Map<String, String> vars, Map<String, Component> components) {
        String s = template
                .replace("$base", stripNewline(raw("banned_message_base")))
                .replace("$appealMessage", stripNewline(raw("banned_message_appeal_message")));
        s = HOVER_RUN.matcher(s).replaceAll("");
        s = s.replace("\\n", "\n");
        s = stripNewline(s);
        Component result = legacy(s);

        if (vars.isEmpty() && components.isEmpty()) {
            return result;
        }
        String names = java.util.stream.Stream.concat(vars.keySet().stream(), components.keySet().stream())
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote)
                .collect(Collectors.joining("|"));
        Pattern pattern = Pattern.compile("\\$(" + names + ")");
        return result.replaceText(TextReplacementConfig.builder()
                .match(pattern)
                .replacement((match, builder) -> {
                    String name = match.group(1);
                    Component component = components.get(name);
                    if (component != null) {
                        return component;
                    }
                    String value = vars.get(name);
                    return Component.text(value == null ? "" : value);
                })
                .build());
    }

    public Component message(String key, Map<String, String> vars) {
        return render(raw(key), vars);
    }

    public Component message(String key) {
        return render(raw(key), Map.of());
    }

    /** Sends a message unless it was disabled with an empty string. */
    public void send(CommandSender target, String key, Map<String, String> vars) {
        if (isDisabled(key)) {
            return;
        }
        target.sendMessage(message(key, vars));
    }

    public void send(CommandSender target, String key) {
        send(target, key, Map.of());
    }

    public String plain(Component component) {
        return PLAIN.serialize(component);
    }

    /** Message as plain text, colours removed. Used for console logs and Discord. */
    public String plain(String key, Map<String, String> vars) {
        return plain(message(key, vars));
    }

    private static String stripNewline(String text) {
        String s = text;
        while (s.endsWith("\n")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    // ------------------------------------------------------------------ durations and dates

    public String forever() {
        return yaml.getString("duration.forever", "forever");
    }

    public String expired() {
        return yaml.getString("duration.expired", "expired");
    }

    /** Formats a length of time the way LiteBans does: "20 days, 5 hours, 2 minutes". */
    public String duration(long millis) {
        if (millis <= 0) {
            return expired();
        }
        long seconds = millis / 1000L;
        long[] sizes = {31536000L, 2592000L, 604800L, 86400L, 3600L, 60L, 1L};
        String[] names = {"year", "month", "week", "day", "hour", "minute", "second"};
        String format = yaml.getString("duration.format", "%d %s");
        String separator = yaml.getString("duration.separator", ", ");
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < sizes.length; i++) {
            long amount = seconds / sizes[i];
            if (amount > 0) {
                seconds -= amount * sizes[i];
                String unit = yaml.getString("duration." + names[i] + (amount == 1 ? "" : "s"),
                        names[i] + (amount == 1 ? "" : "s"));
                parts.add(String.format(format, amount, unit));
            }
        }
        return parts.isEmpty() ? String.format(format, 0L, yaml.getString("duration.seconds", "seconds"))
                : String.join(separator, parts);
    }

    public String date(long millis) {
        return date(millis, yaml.getString("time_format", "yyyy-MM-dd"));
    }

    public String historyDate(long millis) {
        return date(millis, yaml.getString("history_time_format", "yyyy-MM-dd"));
    }

    private String date(long millis, String pattern) {
        SimpleDateFormat format;
        try {
            format = new SimpleDateFormat(pattern);
        } catch (IllegalArgumentException ex) {
            format = new SimpleDateFormat("yyyy-MM-dd");
        }
        String zone = plugin.getConfig().getString("timezone", "UTC");
        try {
            format.setTimeZone(TimeZone.getTimeZone(ZoneId.of(zone)));
        } catch (Exception ex) {
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
        }
        return format.format(new Date(millis));
    }

    /** Convenience for building variable maps. */
    public static Map<String, String> vars(String... keyValues) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return map;
    }
}

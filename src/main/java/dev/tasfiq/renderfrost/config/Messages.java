package dev.tasfiq.renderfrost.config;

import dev.tasfiq.renderfrost.RenderfrostCore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The message engine. One renderer understands every common format at the same time, so messages.yml can mix them:
 * <ul>
 *   <li>MiniMessage: {@code <gradient:#6EE7F9:#8B7BFF>Hi</gradient>}, {@code <hover>}, {@code <click>}, {@code <rainbow>}</li>
 *   <li>Legacy: {@code &c}, {@code &l}, {@code &r} (and {@code §})</li>
 *   <li>Hex: {@code &#RRGGBB}, {@code #RRGGBB}, {@code {#RRGGBB}}, {@code &x&R&R&G&G&B&B}, {@code <#RRGGBB>}</li>
 *   <li>Placeholders: {@code {name}}, {@code %name%}, {@code $name} and {@code <rfv_name>}. They are inserted as
 *       plain text, so player supplied text can never inject colours or click events.</li>
 *   <li>Palette tags defined in messages.yml: {@code <primary>}, {@code <secondary>}, {@code <success>}, {@code <error>},
 *       {@code <warn>}, {@code <info>}, {@code <accent>}, {@code <muted>}, {@code <text>}, {@code <dark>}</li>
 * </ul>
 * {@code messages-type} in config.yml: {@code auto} (everything, default), {@code minimessage} (no legacy codes) or
 * {@code legacy} (only {@code &} codes, MiniMessage tags are shown as text).
 */
public final class Messages {

    public enum Mode { AUTO, MINIMESSAGE, LEGACY }

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private static final Pattern HEX_X = Pattern.compile("(?i)&x(?:&[0-9a-f]){6}");
    private static final Pattern HEX_AMP = Pattern.compile("(?i)&#([0-9a-f]{6})");
    private static final Pattern HEX_BRACE = Pattern.compile("(?i)\\{#([0-9a-f]{6})}");
    private static final Pattern HEX_BARE = Pattern.compile("(?<![<&:\\w#])#([0-9a-fA-F]{6})(?![0-9a-zA-Z])");
    private static final Pattern LEGACY_CODE = Pattern.compile("(?i)&([0-9a-fk-or])");

    private static final Pattern SAFE_VALUE = Pattern.compile("[A-Za-z0-9_.\\-]{1,40}");

    private static final Map<String, String> DEFAULT_PALETTE = new LinkedHashMap<>();

    static {
        DEFAULT_PALETTE.put("primary", "#6EE7F9");
        DEFAULT_PALETTE.put("secondary", "#8B7BFF");
        DEFAULT_PALETTE.put("accent", "#F472B6");
        DEFAULT_PALETTE.put("success", "#4ADE80");
        DEFAULT_PALETTE.put("error", "#FF5C7A");
        DEFAULT_PALETTE.put("warn", "#FFB84D");
        DEFAULT_PALETTE.put("info", "#60A5FA");
        DEFAULT_PALETTE.put("muted", "#7C8499");
        DEFAULT_PALETTE.put("text", "#E6EAF5");
        DEFAULT_PALETTE.put("dark", "#3B4256");
    }

    private final RenderfrostCore plugin;
    private YamlConfiguration yaml = new YamlConfiguration();
    private TagResolver palette = TagResolver.empty();
    private Component prefix = Component.empty();
    private Mode mode = Mode.AUTO;

    public Messages(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ loading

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

        String type = plugin.getConfig().getString("messages-type", "auto").toLowerCase(Locale.ROOT);
        this.mode = switch (type) {
            case "minimessage", "mini" -> Mode.MINIMESSAGE;
            case "legacy", "ampersand" -> Mode.LEGACY;
            default -> Mode.AUTO;
        };

        List<TagResolver> tags = new ArrayList<>();
        for (Map.Entry<String, String> e : DEFAULT_PALETTE.entrySet()) {
            TextColor color = TextColor.fromHexString(yaml.getString("palette." + e.getKey(), e.getValue()));
            if (color == null) {
                color = TextColor.fromHexString(e.getValue());
            }
            tags.add(TagResolver.resolver(e.getKey(), Tag.styling(color)));
        }
        this.palette = TagResolver.resolver(tags);
        this.prefix = Component.empty();
        this.prefix = render(raw("prefix"), Map.of(), Map.of());
    }

    /** Kept for callers that pass user or group supplied text (prefixes, suffixes). */
    public Component legacy(String text) {
        return parse(text);
    }

    public Mode mode() {
        return mode;
    }

    // ------------------------------------------------------------------ raw access

    public String raw(String key) {
        String value = yaml.getString(key);
        return value == null ? "<error>Missing message:</error> " + key : value;
    }

    public boolean has(String key) {
        return yaml.getString(key) != null || yaml.isList(key);
    }

    /** A message set to an empty string is disabled and never sent. */
    public boolean isDisabled(String key) {
        String value = yaml.getString(key);
        return value != null && value.trim().isEmpty() && !yaml.isList(key);
    }

    public List<String> rawList(String key) {
        if (yaml.isList(key)) {
            return yaml.getStringList(key);
        }
        List<String> single = new ArrayList<>();
        single.add(raw(key));
        return single;
    }

    // ------------------------------------------------------------------ rendering

    /** Any supported format to a component, no placeholders. */
    public Component parse(String text) {
        return render(text, Map.of(), Map.of());
    }

    public Component render(String template, Map<String, String> vars) {
        return render(template, vars, Map.of());
    }

    public Component render(String template, Map<String, String> vars, Map<String, Component> components) {
        String s = template == null ? "" : template;
        if (mode == Mode.LEGACY) {
            s = s.replace("<", "\\<");
        }

        List<String> names = new ArrayList<>(vars.keySet());
        names.addAll(components.keySet());
        names.sort(Comparator.comparingInt(String::length).reversed());

        if (!names.isEmpty()) {
            StringBuilder alternation = new StringBuilder();
            for (String name : names) {
                String tag = "<rfv_" + sanitize(name) + ">";
                s = s.replace("{" + name + "}", tag).replace("%" + name + "%", tag);
                if (alternation.length() > 0) {
                    alternation.append('|');
                }
                alternation.append(Pattern.quote(name));
            }
            Matcher dollar = Pattern.compile("\\$(" + alternation + ")").matcher(s);
            s = dollar.replaceAll(r -> Matcher.quoteReplacement("<rfv_" + sanitize(r.group(1)) + ">"));
        }
        s = s.replace("{prefix}", "<prefix>").replace("%prefix%", "<prefix>");
        s = s.replace("\\n", "\n");

        if (mode != Mode.MINIMESSAGE) {
            s = convertLegacy(s);
        }

        TagResolver.Builder builder = TagResolver.builder();
        builder.resolver(palette);
        builder.resolver(Placeholder.component("prefix", prefix));
        for (Map.Entry<String, String> e : vars.entrySet()) {
            String value = e.getValue() == null ? "" : e.getValue();
            String tagName = "rfv_" + sanitize(e.getKey());
            // Plain identifiers (names, ids, numbers) are inserted as parsed text so they also work inside tag
            // arguments such as <click:run_command:"/ignore remove %target%">. Everything else stays unparsed.
            builder.resolver(SAFE_VALUE.matcher(value).matches()
                    ? Placeholder.parsed(tagName, value) : Placeholder.unparsed(tagName, value));
        }
        for (Map.Entry<String, Component> e : components.entrySet()) {
            builder.resolver(Placeholder.component("rfv_" + sanitize(e.getKey()), e.getValue()));
        }
        return MM.deserialize(s, builder.build());
    }

    private static String sanitize(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
    }

    /** Rewrites & codes and every hex notation as MiniMessage so one parser handles the whole string. */
    private static String convertLegacy(String input) {
        String s = input.replace('§', '&');
        s = HEX_X.matcher(s).replaceAll(r -> "<#" + r.group().replaceAll("[^0-9a-fA-F]", "") + ">");
        s = HEX_AMP.matcher(s).replaceAll("<#$1>");
        s = HEX_BRACE.matcher(s).replaceAll("<#$1>");
        s = HEX_BARE.matcher(s).replaceAll("<#$1>");
        return LEGACY_CODE.matcher(s).replaceAll(r -> {
            char c = Character.toLowerCase(r.group(1).charAt(0));
            String tag = switch (c) {
                case '0' -> "<reset><black>";
                case '1' -> "<reset><dark_blue>";
                case '2' -> "<reset><dark_green>";
                case '3' -> "<reset><dark_aqua>";
                case '4' -> "<reset><dark_red>";
                case '5' -> "<reset><dark_purple>";
                case '6' -> "<reset><gold>";
                case '7' -> "<reset><gray>";
                case '8' -> "<reset><dark_gray>";
                case '9' -> "<reset><blue>";
                case 'a' -> "<reset><green>";
                case 'b' -> "<reset><aqua>";
                case 'c' -> "<reset><red>";
                case 'd' -> "<reset><light_purple>";
                case 'e' -> "<reset><yellow>";
                case 'f' -> "<reset><white>";
                case 'k' -> "<obfuscated>";
                case 'l' -> "<bold>";
                case 'm' -> "<strikethrough>";
                case 'n' -> "<underlined>";
                case 'o' -> "<italic>";
                default -> "<reset>";
            };
            return Matcher.quoteReplacement(tag);
        });
    }

    // ------------------------------------------------------------------ convenience

    public Component message(String key, Map<String, String> vars) {
        return render(raw(key), vars, Map.of());
    }

    public Component message(String key) {
        return render(raw(key), Map.of(), Map.of());
    }

    public Component message(String key, Map<String, String> vars, Map<String, Component> components) {
        return render(raw(key), vars, components);
    }

    /** A list message joined into one multi line component. */
    public Component lines(String key, Map<String, String> vars) {
        List<Component> parts = new ArrayList<>();
        for (String line : rawList(key)) {
            parts.add(render(line, vars, Map.of()));
        }
        return Component.join(JoinConfiguration.newlines(), parts);
    }

    public Component lines(String key, Map<String, String> vars, Map<String, Component> components) {
        List<Component> parts = new ArrayList<>();
        for (String line : rawList(key)) {
            parts.add(render(line, vars, components));
        }
        return Component.join(JoinConfiguration.newlines(), parts);
    }

    public void send(CommandSender target, String key, Map<String, String> vars) {
        if (isDisabled(key)) {
            return;
        }
        target.sendMessage(yaml.isList(key) ? lines(key, vars) : message(key, vars));
    }

    public void send(CommandSender target, String key) {
        send(target, key, Map.of());
    }

    public String plain(Component component) {
        return PLAIN.serialize(component);
    }

    /** Plain {placeholder} replacement for Discord text (Discord markdown, not game formatting). */
    public String discord(String key, Map<String, String> vars) {
        String out = raw(key);
        for (Map.Entry<String, String> e : vars.entrySet()) {
            out = out.replace("{" + e.getKey() + "}", e.getValue() == null ? "" : e.getValue());
        }
        return out;
    }

    public String word(String key, String fallback) {
        return yaml.getString("words." + key, fallback);
    }

    // ------------------------------------------------------------------ durations and dates

    public String forever() {
        return word("permanent", "Permanent");
    }

    public String expired() {
        return word("expired", "Expired");
    }

    /** Compact duration: "2d 5h 3m". Shows at most three units. */
    public String duration(long millis) {
        if (millis <= 0) {
            return expired();
        }
        long seconds = millis / 1000L;
        long[] sizes = {31536000L, 2592000L, 604800L, 86400L, 3600L, 60L, 1L};
        String[] keys = {"year", "month", "week", "day", "hour", "minute", "second"};
        String[] defaults = {"y", "mo", "w", "d", "h", "m", "s"};
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < sizes.length && parts.size() < 3; i++) {
            long amount = seconds / sizes[i];
            if (amount > 0) {
                seconds -= amount * sizes[i];
                parts.add(amount + yaml.getString("units." + keys[i], defaults[i]));
            }
        }
        return parts.isEmpty() ? "0" + yaml.getString("units.second", "s") : String.join(" ", parts);
    }

    public String date(long millis) {
        String pattern = yaml.getString("words.date-format", "yyyy-MM-dd HH:mm z");
        SimpleDateFormat format;
        try {
            format = new SimpleDateFormat(pattern);
        } catch (IllegalArgumentException ex) {
            format = new SimpleDateFormat("yyyy-MM-dd HH:mm z");
        }
        try {
            format.setTimeZone(TimeZone.getTimeZone(ZoneId.of(plugin.getConfig().getString("timezone", "UTC"))));
        } catch (Exception ex) {
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
        }
        return format.format(new Date(millis));
    }

    public static Map<String, String> vars(String... keyValues) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return map;
    }
}

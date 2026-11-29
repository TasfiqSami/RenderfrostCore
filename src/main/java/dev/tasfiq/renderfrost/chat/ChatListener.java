package dev.tasfiq.renderfrost.chat;

import dev.tasfiq.renderfrost.RenderfrostCore;
import dev.tasfiq.renderfrost.config.Messages;
import dev.tasfiq.renderfrost.punish.Actor;
import dev.tasfiq.renderfrost.punish.Punishment;
import dev.tasfiq.renderfrost.punish.PunishmentType;
import dev.tasfiq.renderfrost.util.Durations;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Public chat pipeline: chat lock, mutes, profanity, spam, caps, advertising, then formatting.
 */
public final class ChatListener implements Listener {

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final Pattern IP = Pattern.compile("\\b(?:\\d{1,3}\\s?[.,]\\s?){3}\\d{1,3}(?::\\d{1,5})?\\b");
    private static final Pattern DOMAIN = Pattern.compile(
            "\\b[a-z0-9-]{2,}(?:\\s?(?:\\.|\\(dot\\)|\\[dot])\\s?[a-z0-9-]{2,})*\\s?(?:\\.|\\(dot\\)|\\[dot])\\s?"
                    + "(?:com|net|org|gg|xyz|io|me|tk|cc|co|us|eu|uk|ru|de|fun|top|site|online|club|pro|lol|world|host|link|ly)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final class SpamState {
        long lastMessageAt;
        String lastMessage = "";
        long lastMessageText;
    }

    private final RenderfrostCore plugin;
    private final ProfanityFilter profanity;
    private final Map<UUID, SpamState> spam = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<Long>> violations = new ConcurrentHashMap<>();
    private volatile boolean locked;

    public ChatListener(RenderfrostCore plugin, ProfanityFilter profanity) {
        this.plugin = plugin;
        this.profanity = profanity;
    }

    public boolean isLocked() {
        return locked;
    }

    public void setLocked(boolean locked) {
        this.locked = locked;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        spam.remove(event.getPlayer().getUniqueId());
        violations.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        Messages messages = plugin.messages();
        FileConfiguration config = plugin.getConfig();

        if (locked && !player.hasPermission("renderfrost.bypass.chatlock")) {
            event.setCancelled(true);
            messages.send(player, "command.mutechat.response");
            return;
        }

        Punishment mute = plugin.punishments().activeMute(player.getUniqueId());
        if (mute != null) {
            event.setCancelled(true);
            plugin.punishments().sendMutedNotice(player, mute);
            return;
        }

        String text = PLAIN.serialize(event.message());
        long now = System.currentTimeMillis();

        // ---- profanity
        if (config.getBoolean("chat.profanity.enabled", true) && !player.hasPermission("renderfrost.bypass.profanity")) {
            Optional<String> hit = profanity.find(text);
            if (hit.isPresent()) {
                event.setCancelled(true);
                blocked(player, text, hit.get(), "Profanity", null);
                return;
            }
        }

        // ---- spam
        if (config.getBoolean("chat.spam.enabled", true) && !player.hasPermission("renderfrost.bypass.spam")) {
            SpamState state = spam.computeIfAbsent(player.getUniqueId(), id -> new SpamState());
            long cooldown = config.getLong("chat.spam.cooldown-ms", 1000L);
            if (now - state.lastMessageAt < cooldown) {
                event.setCancelled(true);
                double wait = (cooldown - (now - state.lastMessageAt)) / 1000.0;
                messages.send(player, "renderfrost.filter.spam_cooldown",
                        Messages.vars("seconds", String.format(Locale.ROOT, "%.1f", Math.max(0.1, wait))));
                return;
            }
            String normalized = text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
            long window = config.getLong("chat.spam.repeat-window-seconds", 15L) * 1000L;
            if (config.getBoolean("chat.spam.block-repeats", true) && normalized.equals(state.lastMessage)
                    && now - state.lastMessageText < window) {
                event.setCancelled(true);
                messages.send(player, "renderfrost.filter.spam_repeat");
                return;
            }
            state.lastMessageAt = now;
            state.lastMessage = normalized;
            state.lastMessageText = now;
        }

        // ---- advertising
        if (config.getBoolean("chat.advertising.enabled", true) && !player.hasPermission("renderfrost.bypass.advertising")
                && advertises(text, config.getStringList("chat.advertising.whitelist"))) {
            event.setCancelled(true);
            messages.send(player, "renderfrost.filter.advert_blocked");
            alertStaff(player, text, "Advertising", "advertising");
            return;
        }

        // ---- caps
        if (config.getBoolean("chat.caps.enabled", true) && !player.hasPermission("renderfrost.bypass.caps")) {
            int minLength = config.getInt("chat.caps.min-length", 8);
            int maxPercent = config.getInt("chat.caps.max-percent", 60);
            int letters = 0;
            int upper = 0;
            for (char c : text.toCharArray()) {
                if (Character.isLetter(c)) {
                    letters++;
                    if (Character.isUpperCase(c)) {
                        upper++;
                    }
                }
            }
            if (letters >= minLength && upper * 100 / letters > maxPercent) {
                if (config.getString("chat.caps.action", "LOWERCASE").equalsIgnoreCase("BLOCK")) {
                    event.setCancelled(true);
                    messages.send(player, "renderfrost.filter.caps_blocked");
                    return;
                }
                text = text.toLowerCase(Locale.ROOT);
                event.message(Component.text(text));
            }
        }

        // ---- formatting
        if (config.getBoolean("chat.format-enabled", true)) {
            final String template = messages.raw("renderfrost.chat.format");
            final String prefix = plugin.permissions().prefix(player.getUniqueId());
            final String suffix = plugin.permissions().suffix(player.getUniqueId());
            final boolean colours = player.hasPermission("renderfrost.chat.color");
            event.renderer(ChatRenderer.viewerUnaware((source, displayName, message) -> {
                Component body = colours ? messages.legacy(PLAIN.serialize(message)) : message;
                return messages.render(template,
                        Messages.vars("player", source.getName()),
                        Map.of("prefix", messages.legacy(prefix),
                                "suffix", messages.legacy(suffix),
                                "message", body));
            }));
        }
    }

    // ------------------------------------------------------------------ helpers

    private boolean advertises(String text, List<String> whitelist) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String allowed : whitelist) {
            lower = lower.replace(allowed.toLowerCase(Locale.ROOT), "");
        }
        return IP.matcher(lower).find() || DOMAIN.matcher(lower).find();
    }

    /** A message was blocked for containing {@code word}. Tells the player, alerts staff, logs to Discord. */
    void blocked(Player player, String message, String word, String filter, String messageKey) {
        Messages messages = plugin.messages();
        FileConfiguration config = plugin.getConfig();
        Map<String, String> vars = Messages.vars("player", player.getName(), "message", message, "word", word,
                "filter", filter);

        if (config.getBoolean("chat.profanity.tell-player", true)) {
            if (messageKey != null) {
                messages.send(player, messageKey, vars);
            } else {
                messages.send(player, "renderfrost.filter.blocked_player", vars);
                messages.send(player, "renderfrost.filter.blocked_player_message", vars);
            }
        }
        if (config.getBoolean("chat.profanity.notify-staff", true)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                Component alert = messages.message("renderfrost.filter.staff_alert", vars);
                for (Player staff : Bukkit.getOnlinePlayers()) {
                    if (staff.isOp() || staff.hasPermission("renderfrost.filter.notify")) {
                        staff.sendMessage(alert);
                    }
                }
                Bukkit.getConsoleSender().sendMessage(alert);
            });
        }
        plugin.discordBridge().profanity(player.getName(), player.getUniqueId(), message, word, filter);
        autoMute(player);
    }

    private void alertStaff(Player player, String message, String word, String filter) {
        Map<String, String> vars = Messages.vars("player", player.getName(), "message", message, "word", word,
                "filter", filter);
        Bukkit.getScheduler().runTask(plugin, () -> {
            Component alert = plugin.messages().message("renderfrost.filter.staff_alert_other", vars);
            for (Player staff : Bukkit.getOnlinePlayers()) {
                if (staff.isOp() || staff.hasPermission("renderfrost.filter.notify")) {
                    staff.sendMessage(alert);
                }
            }
        });
        plugin.discordBridge().profanity(player.getName(), player.getUniqueId(), message, word, filter);
    }

    private void autoMute(Player player) {
        FileConfiguration config = plugin.getConfig();
        if (!config.getBoolean("chat.profanity.auto-mute.enabled", false)) {
            return;
        }
        int limit = config.getInt("chat.profanity.auto-mute.violations", 3);
        long window = config.getLong("chat.profanity.auto-mute.within-seconds", 60L) * 1000L;
        long now = System.currentTimeMillis();
        Deque<Long> queue = violations.computeIfAbsent(player.getUniqueId(), id -> new ArrayDeque<>());
        int count;
        synchronized (queue) {
            queue.addLast(now);
            while (!queue.isEmpty() && now - queue.peekFirst() > window) {
                queue.pollFirst();
            }
            count = queue.size();
            if (count >= limit) {
                queue.clear();
            }
        }
        if (count >= limit) {
            long duration = Durations.parse(config.getString("chat.profanity.auto-mute.duration", "10m")).orElse(Durations.MINUTE * 10);
            plugin.punishments().punish(new Actor("AutoMod", null, Actor.Source.CONSOLE), player.getName(),
                    PunishmentType.MUTE, duration, plugin.messages().raw("renderfrost.filter.auto_mute_reason"), false);
        }
    }
}

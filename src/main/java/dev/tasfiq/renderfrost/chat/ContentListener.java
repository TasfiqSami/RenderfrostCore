package dev.tasfiq.renderfrost.chat;

import dev.tasfiq.renderfrost.RenderfrostCore;
import dev.tasfiq.renderfrost.config.Messages;
import dev.tasfiq.renderfrost.punish.Punishment;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.inventory.meta.BookMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Applies mutes and the profanity filter to everything a player can write besides chat: signs (including hanging
 * signs), writable and signed books, and anvil renames.
 */
public final class ContentListener implements Listener {

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final RenderfrostCore plugin;
    private final ProfanityFilter profanity;
    private final ChatListener chat;

    public ContentListener(RenderfrostCore plugin, ProfanityFilter profanity, ChatListener chat) {
        this.plugin = plugin;
        this.profanity = profanity;
        this.chat = chat;
    }

    // ------------------------------------------------------------------ signs

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSign(SignChangeEvent event) {
        Player player = event.getPlayer();
        if (plugin.getConfig().getBoolean("punishments.muted-block-signs", true)
                && deniedByMute(player, "content.muted-sign")) {
            event.setCancelled(true);
            return;
        }
        if (!filterEnabled("signs", player)) {
            return;
        }
        List<String> lines = new ArrayList<>();
        for (Component line : event.lines()) {
            lines.add(PLAIN.serialize(line));
        }
        Optional<String> hit = scan(lines);
        if (hit.isPresent()) {
            event.setCancelled(true);
            chat.blocked(player, String.join(" | ", lines).strip(), hit.get(), "Sign", "content.blocked-sign");
        }
    }

    // ------------------------------------------------------------------ books

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBook(PlayerEditBookEvent event) {
        Player player = event.getPlayer();
        if (plugin.getConfig().getBoolean("punishments.muted-block-books", true)
                && deniedByMute(player, "content.muted-book")) {
            event.setCancelled(true);
            return;
        }
        if (!filterEnabled("books", player)) {
            return;
        }
        BookMeta meta = event.getNewBookMeta();
        List<String> parts = new ArrayList<>();
        for (Component page : meta.pages()) {
            parts.add(PLAIN.serialize(page));
        }
        if (meta.title() != null) {
            parts.add(PLAIN.serialize(meta.title()));
        }
        Optional<String> hit = scan(parts);
        if (hit.isPresent()) {
            event.setCancelled(true);
            String text = String.join(" ", parts).replaceAll("\\s+", " ").strip();
            chat.blocked(player, text.length() > 200 ? text.substring(0, 200) + "…" : text, hit.get(), "Book",
                    "content.blocked-book");
        }
    }

    // ------------------------------------------------------------------ anvil renames

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAnvil(PrepareAnvilEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player) || event.getResult() == null) {
            return;
        }
        if (!filterEnabled("anvil", player)) {
            return;
        }
        String name = event.getView().getRenameText();
        if (name == null || name.isBlank()) {
            return;
        }
        if (profanity.find(name).isPresent()) {
            event.setResult(null);
            player.sendActionBar(plugin.messages().message("content.blocked-rename"));
        }
    }

    // ------------------------------------------------------------------ helpers

    private boolean filterEnabled(String section, Player player) {
        return plugin.getConfig().getBoolean("chat.profanity.enabled", true)
                && plugin.getConfig().getBoolean("chat." + section + ".enabled", true)
                && !player.hasPermission("renderfrost.bypass.profanity");
    }

    /** Checks each part on its own and then everything joined, so a word split over lines or pages is still caught. */
    private Optional<String> scan(List<String> parts) {
        for (String part : parts) {
            Optional<String> hit = profanity.find(part);
            if (hit.isPresent()) {
                return hit;
            }
        }
        return profanity.find(String.join(" ", parts));
    }

    private boolean deniedByMute(Player player, String key) {
        Punishment mute = plugin.punishments().activeMute(player.getUniqueId());
        if (mute == null) {
            return false;
        }
        Messages messages = plugin.messages();
        messages.send(player, key, plugin.punishments().vars(mute));
        return true;
    }
}

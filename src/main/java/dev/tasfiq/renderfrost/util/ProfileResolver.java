package dev.tasfiq.renderfrost.util;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.tasfiq.renderfrost.RenderfrostCore;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Turns a name into a UUID. Order: online players, players this server has seen, then Mojang.
 * Everything here is safe to call from any thread.
 */
public final class ProfileResolver implements Listener {

    public record Profile(UUID uuid, String name) {
    }

    private static final Pattern VALID_NAME = Pattern.compile("^[.A-Za-z0-9_]{1,32}$");

    private final RenderfrostCore plugin;
    private final Map<String, Profile> online = new ConcurrentHashMap<>();
    private final Map<String, Profile> mojangCache = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public ProfileResolver(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    public List<String> onlineNames() {
        List<String> names = new ArrayList<>();
        for (Profile profile : online.values()) {
            names.add(profile.name());
        }
        return names;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        online.put(name.toLowerCase(Locale.ROOT), new Profile(uuid, name));
        String ip = player.getAddress() != null && player.getAddress().getAddress() != null
                ? player.getAddress().getAddress().getHostAddress() : null;
        long now = System.currentTimeMillis();
        plugin.database().asyncRun(c -> {
            try (PreparedStatement update = c.prepareStatement(
                    "UPDATE rf_players SET name=?, name_lower=?, last_ip=?, last_seen=? WHERE uuid=?")) {
                update.setString(1, name);
                update.setString(2, name.toLowerCase(Locale.ROOT));
                update.setString(3, ip);
                update.setLong(4, now);
                update.setString(5, uuid.toString());
                if (update.executeUpdate() > 0) {
                    return;
                }
            }
            try (PreparedStatement insert = c.prepareStatement(
                    "INSERT INTO rf_players (uuid, name, name_lower, last_ip, first_seen, last_seen) VALUES (?,?,?,?,?,?)")) {
                insert.setString(1, uuid.toString());
                insert.setString(2, name);
                insert.setString(3, name.toLowerCase(Locale.ROOT));
                insert.setString(4, ip);
                insert.setLong(5, now);
                insert.setLong(6, now);
                insert.executeUpdate();
            }
        }).exceptionally(ex -> {
            plugin.getLogger().warning("Could not record player " + name + ": " + ex.getMessage());
            return null;
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        online.remove(player.getName().toLowerCase(Locale.ROOT));
        String uuid = player.getUniqueId().toString();
        long now = System.currentTimeMillis();
        plugin.database().asyncRun(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE rf_players SET last_seen=? WHERE uuid=?")) {
                ps.setLong(1, now);
                ps.setString(2, uuid);
                ps.executeUpdate();
            }
        }).exceptionally(ex -> null);
    }

    public CompletableFuture<Optional<Profile>> resolve(String name) {
        if (name == null || !VALID_NAME.matcher(name).matches()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        String lower = name.toLowerCase(Locale.ROOT);
        Profile onlineProfile = online.get(lower);
        if (onlineProfile != null) {
            return CompletableFuture.completedFuture(Optional.of(onlineProfile));
        }
        return plugin.database().async(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT uuid, name FROM rf_players WHERE name_lower=? ORDER BY last_seen DESC LIMIT 1")) {
                ps.setString(1, lower);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return Optional.of(new Profile(UUID.fromString(rs.getString(1)), rs.getString(2)));
                    }
                }
            }
            return Optional.<Profile>empty();
        }).thenCompose(found -> {
            if (found.isPresent() || !plugin.getConfig().getBoolean("punishments.mojang-lookup", true)) {
                return CompletableFuture.completedFuture(found);
            }
            return CompletableFuture.supplyAsync(() -> mojang(name));
        });
    }

    private Optional<Profile> mojang(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        Profile cached = mojangCache.get(lower);
        if (cached != null) {
            return Optional.of(cached);
        }
        if (name.startsWith(".")) {
            return Optional.empty(); // Bedrock/Floodgate names only exist once they have joined
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create("https://api.mojang.com/users/profiles/minecraft/" + name))
                    .timeout(Duration.ofSeconds(6)).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return Optional.empty();
            }
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            String raw = json.get("id").getAsString();
            UUID uuid = UUID.fromString(raw.replaceFirst(
                    "(\\p{XDigit}{8})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}+)", "$1-$2-$3-$4-$5"));
            Profile profile = new Profile(uuid, json.get("name").getAsString());
            mojangCache.put(lower, profile);
            return Optional.of(profile);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception ex) {
            plugin.getLogger().fine("Mojang lookup failed for " + name + ": " + ex.getMessage());
            return Optional.empty();
        }
    }

    /** Looks a name up among online players only. Safe from any thread. */
    public Optional<Profile> online(String name) {
        return Optional.ofNullable(online.get(name.toLowerCase(Locale.ROOT)));
    }

    public static boolean isOnlineOnMain(UUID uuid) {
        return Bukkit.getPlayer(uuid) != null;
    }
}

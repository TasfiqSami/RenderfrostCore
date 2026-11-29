package dev.tasfiq.renderfrost.util;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.tasfiq.renderfrost.RenderfrostCore;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Finds a working head image URL for a player, because Components V2 cannot render a player head by itself.
 *
 * <ol>
 *   <li>Premium (online mode) players: the UUID goes through a chain of avatar APIs until one answers with an image.</li>
 *   <li>Cracked, Floodgate (Bedrock) and unknown names: the Mojang API is asked whether a premium account with that
 *       name exists. If yes, that account's head is used.</li>
 *   <li>No premium account: a stable pseudo random head from {@code discord.avatar.fallback-heads} is used, chosen by
 *       hashing the name so the same player always gets the same head.</li>
 *   <li>If every API is down, {@code discord.avatar.default} is returned.</li>
 * </ol>
 * Results are cached, so each player costs at most a few requests per cache period.
 */
public final class AvatarService {

    private record Cached(String url, long expires) {
    }

    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9_.]{1,16}$");
    private static final List<String> DEFAULT_UUID_PROVIDERS = List.of(
            "https://mc-heads.net/avatar/{uuid}/128.png",
            "https://crafatar.com/avatars/{uuid}?size=128&overlay",
            "https://minotar.net/helm/{uuid}/128.png");
    private static final List<String> DEFAULT_NAME_PROVIDERS = List.of(
            "https://mc-heads.net/avatar/{name}/128.png",
            "https://minotar.net/helm/{name}/128.png");
    private static final List<String> DEFAULT_HEADS = List.of(
            "MHF_Steve", "MHF_Alex", "MHF_Creeper", "MHF_Zombie", "MHF_Enderman", "MHF_Villager",
            "MHF_Pig", "MHF_Cow", "MHF_Chicken", "MHF_Golem", "MHF_Blaze", "MHF_Slime");

    private final RenderfrostCore plugin;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<String>> inFlight = new ConcurrentHashMap<>();

    public AvatarService(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    /** True for an online mode (Mojang) UUID: version 4 and not a Floodgate/Bedrock one (those start with zeros). */
    public static boolean looksPremium(UUID uuid) {
        return uuid != null && uuid.version() == 4 && uuid.getMostSignificantBits() != 0L;
    }

    /** Resolves a head image URL. Never fails: the future always completes with some URL. */
    public CompletableFuture<String> avatar(UUID uuid, String name) {
        if (!plugin.getConfig().getBoolean("discord.avatar.enabled", true)) {
            return CompletableFuture.completedFuture(fallbackStatic());
        }
        String key = (uuid == null ? "" : uuid.toString()) + "|" + (name == null ? "" : name.toLowerCase(Locale.ROOT));
        Cached hit = cache.get(key);
        if (hit != null && hit.expires > System.currentTimeMillis()) {
            return CompletableFuture.completedFuture(hit.url);
        }
        return inFlight.computeIfAbsent(key, k -> CompletableFuture.supplyAsync(() -> resolve(uuid, name))
                .whenComplete((url, error) -> inFlight.remove(k))
                .thenApply(url -> {
                    long ttl = plugin.getConfig().getLong("discord.avatar.cache-minutes", 360L) * 60_000L;
                    cache.put(k, new Cached(url, System.currentTimeMillis() + ttl));
                    return url;
                }).exceptionally(error -> fallbackStatic()));
    }

    private String resolve(UUID uuid, String name) {
        try {
            if (looksPremium(uuid)) {
                String url = firstWorking(uuidProviders(), "{uuid}", uuid.toString().replace("-", ""));
                if (url != null) {
                    return url;
                }
            }
            if (name != null && NAME.matcher(name).matches()) {
                UUID premium = mojangUuid(name);
                if (premium != null) {
                    String url = firstWorking(uuidProviders(), "{uuid}", premium.toString().replace("-", ""));
                    if (url != null) {
                        return url;
                    }
                }
            }
            // No premium account with this name: a stable pseudo random head.
            List<String> heads = plugin.getConfig().getStringList("discord.avatar.fallback-heads");
            if (heads.isEmpty()) {
                heads = DEFAULT_HEADS;
            }
            String seed = name == null ? String.valueOf(uuid) : name.toLowerCase(Locale.ROOT);
            String head = heads.get(Math.floorMod(seed.hashCode(), heads.size()));
            String url = firstWorking(nameProviders(), "{name}", head);
            if (url != null) {
                return url;
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().fine("Avatar lookup failed for " + name + ": " + ex.getMessage());
        }
        return fallbackStatic();
    }

    private List<String> uuidProviders() {
        List<String> list = plugin.getConfig().getStringList("discord.avatar.uuid-providers");
        return list.isEmpty() ? DEFAULT_UUID_PROVIDERS : list;
    }

    private List<String> nameProviders() {
        List<String> list = plugin.getConfig().getStringList("discord.avatar.name-providers");
        return list.isEmpty() ? DEFAULT_NAME_PROVIDERS : list;
    }

    private String fallbackStatic() {
        return plugin.getConfig().getString("discord.avatar.default", "https://mc-heads.net/avatar/MHF_Steve/128.png");
    }

    private String firstWorking(List<String> templates, String placeholder, String value) {
        String encoded = URLEncoder.encode(value, StandardCharsets.UTF_8);
        for (String template : templates) {
            if (!template.contains(placeholder)) {
                continue;
            }
            String url = template.replace(placeholder, encoded);
            if (isImage(url)) {
                return url;
            }
        }
        return null;
    }

    private boolean isImage(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(4))
                    .header("User-Agent", "RenderfrostCore").GET().build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            String type = response.headers().firstValue("content-type").orElse("");
            return response.statusCode() == 200 && type.toLowerCase(Locale.ROOT).startsWith("image/");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception ex) {
            return false;
        }
    }

    /** Mojang UUID for a premium username, or null when no such account exists (or Mojang is unreachable). */
    private UUID mojangUuid(String name) {
        try {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create("https://api.mojang.com/users/profiles/minecraft/" + URLEncoder.encode(name, StandardCharsets.UTF_8)))
                    .timeout(Duration.ofSeconds(4)).header("User-Agent", "RenderfrostCore").GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return null;
            }
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            String id = json.get("id").getAsString();
            return UUID.fromString(id.replaceFirst("(\\p{XDigit}{8})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}+)",
                    "$1-$2-$3-$4-$5"));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception ex) {
            return null;
        }
    }
}

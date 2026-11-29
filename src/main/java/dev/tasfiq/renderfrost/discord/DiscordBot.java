package dev.tasfiq.renderfrost.discord;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.tasfiq.renderfrost.RenderfrostCore;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Minimal Discord client built on the JDK's HttpClient and WebSocket: gateway connection (heartbeat, resume,
 * reconnect), REST calls with rate limit retry, and slash command interaction delivery.
 * No third party library, so there is nothing to shade or keep updated.
 */
public final class DiscordBot {

    private static final String API = "https://discord.com/api/v10";
    private static final String GATEWAY = "wss://gateway.discord.gg/?v=10&encoding=json";
    private static final int MAX_QUEUED = 100;

    private final RenderfrostCore plugin;
    private final Gson gson = new Gson();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, daemon("RenderfrostCore-Discord"));
    private final ExecutorService worker = Executors.newFixedThreadPool(2, daemon("RenderfrostCore-Discord-Worker"));
    private final ConcurrentLinkedQueue<Object[]> pending = new ConcurrentLinkedQueue<>();
    private final Object sendLock = new Object();

    private DiscordCommandHandler handler;
    private String token = "";
    private volatile boolean running;
    private volatile boolean ready;
    private volatile WebSocket socket;
    private volatile String sessionId;
    private volatile String resumeUrl;
    private volatile Integer sequence;
    private volatile boolean acked = true;
    private volatile String applicationId;
    private volatile String botName = "";
    private ScheduledFuture<?> heartbeat;
    private CompletableFuture<Object> sendChain = CompletableFuture.completedFuture(null);
    private int attempts;

    public DiscordBot(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    private static java.util.concurrent.ThreadFactory daemon(String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    public boolean isReady() {
        return ready;
    }

    public boolean isRunning() {
        return running;
    }

    public String botName() {
        return botName;
    }

    // ------------------------------------------------------------------ lifecycle

    public void start() {
        if (!plugin.getConfig().getBoolean("discord.enabled", true)) {
            plugin.getLogger().info("Discord integration is disabled in config.yml.");
            return;
        }
        token = BotToken.resolve(plugin.getConfig());
        if (!token.isEmpty()) {
            plugin.getLogger().info("Discord bot token loaded from " + BotToken.source(plugin.getConfig()) + ".");
        }
        if (token.isEmpty()) {
            plugin.getLogger().warning("No Discord bot token set. Put it in BotToken.java, the "
                    + "RENDERFROST_DISCORD_TOKEN environment variable or discord.token in config.yml.");
            return;
        }
        handler = new DiscordCommandHandler(plugin, this);
        running = true;
        connect();
    }

    public void shutdown() {
        running = false;
        ready = false;
        if (heartbeat != null) {
            heartbeat.cancel(true);
        }
        WebSocket ws = socket;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "shutdown");
            } catch (Exception ignored) {
                // closing anyway
            }
        }
        scheduler.shutdownNow();
        worker.shutdownNow();
    }

    // ------------------------------------------------------------------ REST

    public CompletableFuture<JsonElement> request(String method, String path, JsonObject body) {
        CompletableFuture<JsonElement> result = new CompletableFuture<>();
        send(method, path, body == null ? null : gson.toJson(body), 0, result);
        return result;
    }

    public CompletableFuture<JsonElement> request(String method, String path, JsonArray body) {
        CompletableFuture<JsonElement> result = new CompletableFuture<>();
        send(method, path, gson.toJson(body), 0, result);
        return result;
    }

    private void send(String method, String path, String json, int attempt, CompletableFuture<JsonElement> result) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(API + path))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bot " + token)
                .header("Content-Type", "application/json")
                .header("User-Agent", "DiscordBot (https://github.com/TasfiqSami/RenderfrostCore, 1.0.0)");
        builder.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));

        http.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString()).whenComplete((response, error) -> {
            if (error != null) {
                result.completeExceptionally(error);
                return;
            }
            int status = response.statusCode();
            if (status == 429 && attempt < 3) {
                double retryAfter = 1.0;
                try {
                    retryAfter = JsonParser.parseString(response.body()).getAsJsonObject().get("retry_after").getAsDouble();
                } catch (Exception ignored) {
                    // default delay
                }
                scheduler.schedule(() -> send(method, path, json, attempt + 1, result),
                        (long) (retryAfter * 1000) + 100, TimeUnit.MILLISECONDS);
                return;
            }
            if (status >= 400) {
                result.completeExceptionally(new IllegalStateException(
                        "Discord " + method + " " + path + " failed with " + status + ": " + response.body()));
                return;
            }
            String text = response.body();
            result.complete(text == null || text.isBlank() ? JsonNull.INSTANCE : JsonParser.parseString(text));
        });
    }

    /** Posts a message to a channel. Queued until the gateway is ready. */
    public void sendMessage(String channelId, JsonObject body) {
        if (channelId == null || channelId.isBlank() || !running) {
            return;
        }
        if (!ready) {
            if (pending.size() < MAX_QUEUED) {
                pending.add(new Object[]{channelId, body});
            }
            return;
        }
        request("POST", "/channels/" + channelId + "/messages", body).exceptionally(error -> {
            plugin.getLogger().warning("Could not post to Discord channel " + channelId + ": " + rootMessage(error));
            return null;
        });
    }

    private void flushPending() {
        Object[] item;
        while ((item = pending.poll()) != null) {
            sendMessage((String) item[0], (JsonObject) item[1]);
        }
    }

    static String rootMessage(Throwable error) {
        Throwable t = error;
        while ((t instanceof CompletionException || t instanceof java.util.concurrent.ExecutionException) && t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage();
    }

    public String applicationId() {
        return applicationId;
    }

    // ------------------------------------------------------------------ gateway

    private void connect() {
        if (!running) {
            return;
        }
        String url = sessionId != null && resumeUrl != null ? resumeUrl + "/?v=10&encoding=json" : GATEWAY;
        http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(15))
                .buildAsync(URI.create(url), new GatewayListener())
                .whenComplete((ws, error) -> {
                    if (error != null) {
                        plugin.getLogger().warning("Discord gateway connection failed: " + rootMessage(error));
                        scheduleReconnect();
                    } else {
                        socket = ws;
                    }
                });
    }

    private void scheduleReconnect() {
        if (!running) {
            return;
        }
        long delay = Math.min(60, 1L << Math.min(attempts, 6));
        attempts++;
        plugin.getLogger().info("Reconnecting to Discord in " + delay + "s.");
        scheduler.schedule(this::connect, delay, TimeUnit.SECONDS);
    }

    private final class GatewayListener implements WebSocket.Listener {
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String text = buffer.toString();
                buffer.setLength(0);
                try {
                    handlePayload(webSocket, JsonParser.parseString(text).getAsJsonObject());
                } catch (Exception ex) {
                    plugin.getLogger().warning("Bad Discord gateway payload: " + ex.getMessage());
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            handleClosed(webSocket, statusCode, reason);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            handleClosed(webSocket, -1, String.valueOf(error.getMessage()));
        }
    }

    private void handleClosed(WebSocket ws, int code, String reason) {
        if (ws != socket) {
            return;
        }
        ready = false;
        if (heartbeat != null) {
            heartbeat.cancel(false);
        }
        if (!running) {
            return;
        }
        // 4004 authentication failed, 4010-4014 invalid shard/intents/version: reconnecting cannot fix these.
        if (code == 4004 || (code >= 4010 && code <= 4014)) {
            plugin.getLogger().severe("Discord rejected the connection (code " + code + "): " + reason
                    + ". Check the bot token. Discord integration stopped.");
            running = false;
            return;
        }
        if (code == 4007 || code == 4009 || code == 1000 || code == 1001) {
            sessionId = null;
            sequence = null;
        }
        plugin.getLogger().info("Discord gateway closed (" + code + ")");
        scheduleReconnect();
    }

    private void handlePayload(WebSocket ws, JsonObject payload) {
        JsonElement s = payload.get("s");
        if (s != null && !s.isJsonNull()) {
            sequence = s.getAsInt();
        }
        int op = payload.get("op").getAsInt();
        JsonElement data = payload.get("d");

        switch (op) {
            case 10 -> {
                long interval = data.getAsJsonObject().get("heartbeat_interval").getAsLong();
                startHeartbeat(ws, interval);
                if (sessionId != null) {
                    JsonObject d = new JsonObject();
                    d.addProperty("token", token);
                    d.addProperty("session_id", sessionId);
                    d.addProperty("seq", sequence == null ? 0 : sequence);
                    sendGateway(ws, 6, d);
                } else {
                    sendGateway(ws, 2, identify());
                }
            }
            case 11 -> acked = true;
            case 1 -> sendHeartbeat(ws);
            case 7 -> ws.sendClose(4000, "reconnect requested");
            case 9 -> {
                boolean resumable = data != null && data.isJsonPrimitive() && data.getAsBoolean();
                if (!resumable) {
                    sessionId = null;
                    sequence = null;
                }
                ws.sendClose(4000, "invalid session");
            }
            case 0 -> dispatch(payload.get("t").getAsString(), data);
            default -> {
            }
        }
    }

    private JsonObject identify() {
        JsonObject d = new JsonObject();
        d.addProperty("token", token);
        d.addProperty("intents", 0);
        JsonObject properties = new JsonObject();
        properties.addProperty("os", "linux");
        properties.addProperty("browser", "RenderfrostCore");
        properties.addProperty("device", "RenderfrostCore");
        d.add("properties", properties);

        String activity = plugin.getConfig().getString("discord.activity", "");
        if (activity != null && !activity.isBlank()) {
            JsonObject presence = new JsonObject();
            presence.addProperty("status", "online");
            presence.addProperty("afk", false);
            JsonArray activities = new JsonArray();
            JsonObject a = new JsonObject();
            a.addProperty("name", activity);
            a.addProperty("type", 3);
            activities.add(a);
            presence.add("activities", activities);
            d.add("presence", presence);
        }
        return d;
    }

    private void dispatch(String type, JsonElement data) {
        switch (type) {
            case "READY" -> {
                JsonObject d = data.getAsJsonObject();
                sessionId = d.get("session_id").getAsString();
                resumeUrl = d.get("resume_gateway_url").getAsString();
                applicationId = d.getAsJsonObject("application").get("id").getAsString();
                botName = d.getAsJsonObject("user").get("username").getAsString();
                ready = true;
                attempts = 0;
                plugin.getLogger().info("Discord bot connected as " + botName + ".");
                registerCommands();
                flushPending();
            }
            case "RESUMED" -> {
                ready = true;
                attempts = 0;
                plugin.getLogger().info("Discord gateway session resumed.");
                flushPending();
            }
            case "INTERACTION_CREATE" -> {
                JsonObject interaction = data.getAsJsonObject();
                worker.execute(() -> {
                    try {
                        handler.handle(interaction);
                    } catch (Exception ex) {
                        plugin.getLogger().warning("Discord interaction failed: " + ex);
                    }
                });
            }
            default -> {
            }
        }
    }

    private void startHeartbeat(WebSocket ws, long interval) {
        if (heartbeat != null) {
            heartbeat.cancel(false);
        }
        acked = true;
        heartbeat = scheduler.scheduleAtFixedRate(() -> {
            try {
                if (!acked) {
                    plugin.getLogger().warning("Discord heartbeat was not acknowledged, reconnecting.");
                    ws.sendClose(4000, "zombie connection");
                    return;
                }
                acked = false;
                sendHeartbeat(ws);
            } catch (Exception ex) {
                plugin.getLogger().fine("Heartbeat error: " + ex.getMessage());
            }
        }, (long) (interval * Math.random()), interval, TimeUnit.MILLISECONDS);
    }

    private void sendHeartbeat(WebSocket ws) {
        JsonObject o = new JsonObject();
        o.addProperty("op", 1);
        if (sequence == null) {
            o.add("d", JsonNull.INSTANCE);
        } else {
            o.addProperty("d", sequence);
        }
        sendRaw(ws, gson.toJson(o));
    }

    private void sendGateway(WebSocket ws, int op, JsonObject d) {
        JsonObject o = new JsonObject();
        o.addProperty("op", op);
        o.add("d", d);
        sendRaw(ws, gson.toJson(o));
    }

    /** WebSocket sends must not overlap, so they are chained. */
    private void sendRaw(WebSocket ws, String text) {
        synchronized (sendLock) {
            sendChain = sendChain
                    .thenCompose(ignored -> ws.sendText(text, true).thenApply(w -> (Object) null))
                    .exceptionally(error -> null);
        }
    }

    // ------------------------------------------------------------------ slash commands

    private void registerCommands() {
        String guild = plugin.getConfig().getString("discord.guild-id", "").trim();
        String path = guild.isEmpty()
                ? "/applications/" + applicationId + "/commands"
                : "/applications/" + applicationId + "/guilds/" + guild + "/commands";
        JsonArray definitions = DiscordCommandHandler.definitions(
                plugin.getConfig().getBoolean("discord.console-command.enabled", false));
        request("PUT", path, definitions).whenComplete((ok, error) -> {
            if (error != null) {
                plugin.getLogger().warning("Could not register Discord slash commands: " + rootMessage(error));
            } else {
                plugin.getLogger().info("Registered " + definitions.size() + " Discord slash commands"
                        + (guild.isEmpty() ? " globally (can take up to an hour to appear)." : " in guild " + guild + "."));
            }
        });
    }
}

package dev.tasfiq.renderfrost.punish;

import dev.tasfiq.renderfrost.RenderfrostCore;
import dev.tasfiq.renderfrost.config.Messages;
import dev.tasfiq.renderfrost.util.ProfileResolver.Profile;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Bans, mutes, kicks and warnings. Active bans/mutes are cached in memory, so the login and chat
 * checks never touch the database.
 */
public final class PunishmentManager {

    public enum Error { UNKNOWN_PLAYER, ALREADY_PUNISHED, NOT_PUNISHED, EXEMPT, NOT_ONLINE, SELF, INTERNAL }

    public record Result(Punishment punishment, Error error, String player) {
        public boolean ok() {
            return error == null;
        }

        static Result success(Punishment punishment) {
            return new Result(punishment, null, punishment.name);
        }

        static Result fail(Error error, String player) {
            return new Result(null, error, player);
        }
    }

    private final RenderfrostCore plugin;
    private final Map<UUID, Punishment> bans = new ConcurrentHashMap<>();
    private final Map<UUID, Punishment> mutes = new ConcurrentHashMap<>();
    private BukkitTask sweepTask;

    public PunishmentManager(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    private Messages messages() {
        return plugin.messages();
    }

    // ------------------------------------------------------------------ lifecycle

    public void load() throws SQLException {
        long now = System.currentTimeMillis();
        List<Punishment> active = plugin.database().query(c -> {
            List<Punishment> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT * FROM rf_punishments WHERE active=1 AND type IN ('BAN','MUTE')");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(read(rs));
                }
            }
            return out;
        });
        for (Punishment p : active) {
            if (p.isExpired(now)) {
                markExpired(p);
            } else {
                cache(p.type).put(p.uuid, p);
            }
        }
        sweepTask = Bukkit.getScheduler().runTaskTimer(plugin, this::sweep, 200L, 200L);
        plugin.getLogger().info("Loaded " + bans.size() + " active bans and " + mutes.size() + " active mutes.");
    }

    public void shutdown() {
        if (sweepTask != null) {
            sweepTask.cancel();
        }
    }

    private static Punishment read(ResultSet rs) throws SQLException {
        String actorUuid = rs.getString("actor_uuid");
        Punishment p = new Punishment(
                PunishmentType.valueOf(rs.getString("type")),
                UUID.fromString(rs.getString("uuid")),
                rs.getString("name"),
                rs.getString("reason"),
                rs.getString("actor_name"),
                actorUuid == null ? null : UUID.fromString(actorUuid),
                rs.getString("actor_source"),
                rs.getLong("created"),
                rs.getLong("expires"),
                rs.getInt("active") == 1,
                rs.getInt("silent") == 1);
        p.id = rs.getLong("id");
        p.removedBy = rs.getString("removed_by");
        p.removedAt = rs.getLong("removed_at");
        p.removedReason = rs.getString("removed_reason");
        return p;
    }

    private Map<UUID, Punishment> cache(PunishmentType type) {
        return type == PunishmentType.BAN ? bans : mutes;
    }

    public int activeBanCount() {
        return bans.size();
    }

    public int activeMuteCount() {
        return mutes.size();
    }

    // ------------------------------------------------------------------ lookups (any thread)

    public Punishment activeBan(UUID uuid) {
        return active(bans, uuid);
    }

    public Punishment activeMute(UUID uuid) {
        return active(mutes, uuid);
    }

    private Punishment active(Map<UUID, Punishment> map, UUID uuid) {
        Punishment p = map.get(uuid);
        if (p == null) {
            return null;
        }
        if (p.isExpired(System.currentTimeMillis())) {
            if (map.remove(uuid, p)) {
                markExpired(p);
            }
            return null;
        }
        return p;
    }

    private void markExpired(Punishment p) {
        p.active = false;
        plugin.database().asyncRun(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE rf_punishments SET active=0 WHERE id=?")) {
                ps.setLong(1, p.id);
                ps.executeUpdate();
            }
        }).exceptionally(ex -> {
            plugin.getLogger().warning("Could not expire punishment #" + p.id + ": " + ex.getMessage());
            return null;
        });
    }

    private void sweep() {
        long now = System.currentTimeMillis();
        for (Punishment p : new ArrayList<>(bans.values())) {
            if (p.isExpired(now) && bans.remove(p.uuid, p)) {
                markExpired(p);
            }
        }
        for (Punishment p : new ArrayList<>(mutes.values())) {
            if (p.isExpired(now) && mutes.remove(p.uuid, p)) {
                markExpired(p);
                Player online = Bukkit.getPlayer(p.uuid);
                if (online != null) {
                    messages().send(online, "renderfrost.mute_expired");
                }
            }
        }
    }

    // ------------------------------------------------------------------ variables and screens

    /** Every LiteBans style variable for a punishment. */
    public Map<String, String> vars(Punishment p) {
        long now = System.currentTimeMillis();
        Messages m = messages();
        Map<String, String> v = new HashMap<>();
        String duration = p.isPermanent() ? m.forever() : m.duration(p.expires - now);
        String original = p.isPermanent() ? m.forever() : m.duration(p.expires - p.created);
        String serverName = plugin.getConfig().getString("server-name", "Server");
        v.put("appeal", plugin.getConfig().getString("punishments.appeal", m.word("appeal-fallback", "")));
        v.put("id", String.valueOf(p.id));
        v.put("idRandom", Long.toString(p.id * 7919L + 104729L, 36));
        v.put("type", p.type.name().toLowerCase());
        v.put("reason", p.reason);
        v.put("executor", p.actorName);
        v.put("executorUUID", p.actorUuid == null ? "" : p.actorUuid.toString());
        v.put("removalReason", p.removedReason == null ? "" : p.removedReason);
        v.put("permanent", String.valueOf(p.isPermanent()));
        v.put("ipban", "false");
        v.put("silent", String.valueOf(p.silent));
        v.put("active", String.valueOf(p.isActive(now)));
        v.put("playerName", p.name);
        v.put("playerDisplayName", p.name);
        v.put("player", p.name);
        v.put("mutedPlayer", p.name);
        v.put("target", p.name);
        v.put("name", p.name);
        v.put("playerUUID", p.uuid.toString());
        v.put("serverScope", m.has("strings.global") ? m.raw("strings.global") : "global");
        v.put("serverOrigin", serverName);
        v.put("dateStart", m.date(p.created));
        v.put("dateEnd", p.isPermanent() ? m.forever() : m.date(p.expires));
        v.put("dateRemoved", p.removedAt > 0 ? m.date(p.removedAt) : "");
        v.put("duration", duration);
        v.put("tempDuration", duration);
        v.put("originalDuration", original);
        v.put("timeSince", m.duration(now - p.created));
        return v;
    }

    public Component banScreen(Punishment p) {
        return messages().message(p.isPermanent() ? "banned_message_permanent" : "banned_message", vars(p));
    }

    private Component kickScreen(Punishment p) {
        boolean blank = p.reason == null || p.reason.isBlank();
        return messages().message(blank ? "command.kick.message_no_reason" : "command.kick.message", vars(p));
    }

    // ------------------------------------------------------------------ issuing

    private <T> CompletableFuture<T> onMain(Supplier<T> supplier) {
        CompletableFuture<T> future = new CompletableFuture<>();
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                future.complete(supplier.get());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return future;
    }

    private Error precheck(Actor actor, Profile target, PunishmentType type) {
        Player online = Bukkit.getPlayer(target.uuid());
        if (actor.uuid() != null && actor.uuid().equals(target.uuid())) {
            return Error.SELF;
        }
        if (online != null && actor.source() != Actor.Source.CONSOLE && online.hasPermission("renderfrost.punish.exempt")) {
            return Error.EXEMPT;
        }
        if (type == PunishmentType.KICK && online == null) {
            return Error.NOT_ONLINE;
        }
        if (type == PunishmentType.BAN && activeBan(target.uuid()) != null) {
            return Error.ALREADY_PUNISHED;
        }
        if (type == PunishmentType.MUTE && activeMute(target.uuid()) != null) {
            return Error.ALREADY_PUNISHED;
        }
        return null;
    }

    /**
     * @param durationMs length in milliseconds, 0 for permanent
     * @return a future that completes on the main thread
     */
    public CompletableFuture<Result> punish(Actor actor, String targetName, PunishmentType type,
                                            long durationMs, String reason, boolean silent) {
        int max = plugin.getConfig().getInt("punishments.max-reason-length", 256);
        String cleanReason = reason == null ? "" : reason.strip();
        if (cleanReason.length() > max) {
            cleanReason = cleanReason.substring(0, max);
        }
        final String finalReason = cleanReason;

        return plugin.profiles().resolve(targetName).thenCompose(found -> {
            if (found.isEmpty()) {
                return CompletableFuture.completedFuture(Result.fail(Error.UNKNOWN_PLAYER, targetName));
            }
            Profile target = found.get();
            return onMain(() -> precheck(actor, target, type)).thenCompose(error -> {
                if (error != null) {
                    return CompletableFuture.completedFuture(Result.fail(error, target.name()));
                }
                long now = System.currentTimeMillis();
                Punishment p = new Punishment(type, target.uuid(), target.name(), finalReason, actor.name(),
                        actor.uuid(), actor.source().name(), now, durationMs > 0 ? now + durationMs : 0,
                        type.isRemovable(), silent);
                return insert(p).thenCompose(saved -> onMain(() -> {
                    apply(saved);
                    return Result.success(saved);
                }));
            });
        }).exceptionally(ex -> {
            plugin.getLogger().severe("Punishment failed: " + ex);
            return Result.fail(Error.INTERNAL, targetName);
        });
    }

    private CompletableFuture<Punishment> insert(Punishment p) {
        return plugin.database().async(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO rf_punishments (type, uuid, name, reason, actor_name, actor_uuid, actor_source,"
                            + " created, expires, active, silent) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, p.type.name());
                ps.setString(2, p.uuid.toString());
                ps.setString(3, p.name);
                ps.setString(4, p.reason);
                ps.setString(5, p.actorName);
                ps.setString(6, p.actorUuid == null ? null : p.actorUuid.toString());
                ps.setString(7, p.actorSource);
                ps.setLong(8, p.created);
                ps.setLong(9, p.expires);
                ps.setInt(10, p.active ? 1 : 0);
                ps.setInt(11, p.silent ? 1 : 0);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        p.id = keys.getLong(1);
                    }
                }
            }
            return p;
        });
    }

    /** Main thread. Applies the punishment to the online player and tells everyone. */
    private void apply(Punishment p) {
        Player online = Bukkit.getPlayer(p.uuid);
        switch (p.type) {
            case BAN -> {
                bans.put(p.uuid, p);
                if (online != null) {
                    online.kick(banScreen(p));
                }
            }
            case MUTE -> {
                mutes.put(p.uuid, p);
                if (online != null) {
                    messages().send(online, p.isPermanent() ? "command.mute.message_permanent" : "command.mute.message",
                            vars(p));
                }
            }
            case KICK -> {
                if (online != null) {
                    online.kick(kickScreen(p));
                }
            }
            case WARN -> {
                if (online != null) {
                    messages().send(online, "command.warn.message", vars(p));
                }
            }
            default -> {
            }
        }
        announce(p);
        plugin.discordBridge().punishment(p);
    }

    private void announce(Punishment p) {
        String key = switch (p.type) {
            case BAN -> p.isPermanent() ? "command.ban.broadcast_ban" : "command.ban.broadcast_tempban";
            case MUTE -> p.isPermanent() ? "command.mute.broadcast" : "command.mute.broadcast_tempmute";
            case KICK -> p.reason == null || p.reason.isBlank()
                    ? "command.kick.broadcast_no_reason" : "command.kick.broadcast";
            case WARN -> "command.warn.broadcast";
        };
        broadcast(key, vars(p), p.silent);
    }

    private void broadcast(String key, Map<String, String> vars, boolean silent) {
        if (messages().isDisabled(key)) {
            return;
        }
        Component body = messages().message(key, vars);
        if (!silent) {
            Bukkit.broadcast(body);
            return;
        }
        Component tagged = messages().legacy(messages().raw("command.ban.silent_prefix") + " ").append(body);
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.hasPermission("renderfrost.notify.silent")) {
                player.sendMessage(tagged);
            }
        }
        Bukkit.getConsoleSender().sendMessage(tagged);
    }

    // ------------------------------------------------------------------ removing

    /** Removes an active ban or mute. Completes on the main thread. */
    public CompletableFuture<Result> unpunish(Actor actor, String targetName, PunishmentType type,
                                              String reason, boolean silent) {
        if (!type.isRemovable()) {
            return CompletableFuture.completedFuture(Result.fail(Error.INTERNAL, targetName));
        }
        return plugin.profiles().resolve(targetName).thenCompose(found -> {
            if (found.isEmpty()) {
                return CompletableFuture.completedFuture(Result.fail(Error.UNKNOWN_PLAYER, targetName));
            }
            Profile target = found.get();
            return onMain(() -> {
                Punishment p = type == PunishmentType.BAN ? activeBan(target.uuid()) : activeMute(target.uuid());
                if (p == null) {
                    return Result.fail(Error.NOT_PUNISHED, target.name());
                }
                cache(type).remove(target.uuid(), p);
                p.active = false;
                p.removedBy = actor.name();
                p.removedAt = System.currentTimeMillis();
                p.removedReason = reason;
                return Result.success(p);
            }).thenCompose(result -> {
                if (!result.ok()) {
                    return CompletableFuture.completedFuture(result);
                }
                Punishment p = result.punishment();
                return plugin.database().asyncRun(c -> {
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE rf_punishments SET active=0, removed_by=?, removed_at=?, removed_reason=? WHERE id=?")) {
                        ps.setString(1, p.removedBy);
                        ps.setLong(2, p.removedAt);
                        ps.setString(3, p.removedReason);
                        ps.setLong(4, p.id);
                        ps.executeUpdate();
                    }
                }).thenCompose(v -> onMain(() -> {
                    Map<String, String> vars = vars(p);
                    vars.put("executor", p.removedBy);
                    vars.put("reason", p.removedReason);
                    broadcast(type == PunishmentType.BAN ? "command.ban.broadcast_unban"
                            : "command.mute.broadcast_unmute", vars, silent);
                    plugin.discordBridge().removal(p, silent);
                    return result;
                }));
            });
        }).exceptionally(ex -> {
            plugin.getLogger().severe("Removing punishment failed: " + ex);
            return Result.fail(Error.INTERNAL, targetName);
        });
    }

    // ------------------------------------------------------------------ muted player feedback

    /** Tells a muted player they are muted and tells staff they tried to talk. Safe from any thread. */
    public void sendMutedNotice(Player player, Punishment mute) {
        Map<String, String> vars = vars(mute);
        messages().send(player, mute.isPermanent() ? "muted_permanent" : "muted", vars);
        if (messages().isDisabled("command.mute.notification")) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            Component notice = messages().message("command.mute.notification", vars);
            for (Player staff : Bukkit.getOnlinePlayers()) {
                if (staff.hasPermission("renderfrost.notify.muted")) {
                    staff.sendMessage(notice);
                }
            }
        });
    }

    // ------------------------------------------------------------------ history

    public CompletableFuture<List<Punishment>> history(UUID uuid, int limit) {
        return plugin.database().async(c -> {
            List<Punishment> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT * FROM rf_punishments WHERE uuid=? ORDER BY id DESC LIMIT ?")) {
                ps.setString(1, uuid.toString());
                ps.setInt(2, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(read(rs));
                    }
                }
            }
            return out;
        });
    }
}

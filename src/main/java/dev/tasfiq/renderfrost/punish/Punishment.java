package dev.tasfiq.renderfrost.punish;

import java.util.UUID;

public final class Punishment {

    public long id;
    public final PunishmentType type;
    public final UUID uuid;
    public final String name;
    public final String reason;
    public final String actorName;
    public final UUID actorUuid;
    public final String actorSource;
    public final long created;
    /** Epoch millis, 0 means permanent. */
    public final long expires;
    public boolean active;
    public final boolean silent;
    public String removedBy;
    public long removedAt;
    public String removedReason;

    public Punishment(PunishmentType type, UUID uuid, String name, String reason, String actorName, UUID actorUuid,
                      String actorSource, long created, long expires, boolean active, boolean silent) {
        this.type = type;
        this.uuid = uuid;
        this.name = name;
        this.reason = reason;
        this.actorName = actorName;
        this.actorUuid = actorUuid;
        this.actorSource = actorSource;
        this.created = created;
        this.expires = expires;
        this.active = active;
        this.silent = silent;
    }

    public boolean isPermanent() {
        return expires <= 0;
    }

    public boolean isExpired(long now) {
        return expires > 0 && expires <= now;
    }

    public boolean isActive(long now) {
        return active && !isExpired(now);
    }
}

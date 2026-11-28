package dev.tasfiq.renderfrost.punish;

public enum PunishmentType {
    BAN, MUTE, KICK, WARN;

    /** Bans and mutes stay active until they expire or are removed. Kicks and warnings are history only. */
    public boolean isRemovable() {
        return this == BAN || this == MUTE;
    }
}

package dev.tasfiq.renderfrost.punish;

import dev.tasfiq.renderfrost.RenderfrostCore;
import dev.tasfiq.renderfrost.config.Messages;
import dev.tasfiq.renderfrost.punish.PunishmentManager.Result;
import dev.tasfiq.renderfrost.util.Durations;
import dev.tasfiq.renderfrost.util.Text;
import net.kyori.adventure.text.Component;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;

/** /ban /tempban /unban /mute /tempmute /unmute /kick /warn /history */
public final class PunishCommands implements CommandExecutor, TabCompleter {

    private static final List<String> DURATIONS = List.of("1h", "6h", "1d", "7d", "30d", "1y");

    private final RenderfrostCore plugin;

    public PunishCommands(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    private Messages messages() {
        return plugin.messages();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "ban" -> issue(sender, args, PunishmentType.BAN, false, true,
                    "command.ban.usage", "command.ban.example", "default_ban_reason");
            case "tempban" -> issue(sender, args, PunishmentType.BAN, true, false,
                    "command.ban.usage", "command.ban.example", "default_ban_reason");
            case "mute" -> issue(sender, args, PunishmentType.MUTE, false, true,
                    "command.mute.usage", "command.mute.example", "default_mute_reason");
            case "tempmute" -> issue(sender, args, PunishmentType.MUTE, true, false,
                    "command.mute.usage", "command.mute.example", "default_mute_reason");
            case "kick" -> issue(sender, args, PunishmentType.KICK, false, false,
                    "command.kick.usage", null, null);
            case "warn" -> issue(sender, args, PunishmentType.WARN, false, false,
                    "command.warn.usage", "command.warn.example", null);
            case "unban" -> remove(sender, args, PunishmentType.BAN, "command.ban.unban_usage", "default_unban_reason");
            case "unmute" -> remove(sender, args, PunishmentType.MUTE, "command.mute.unmute_usage", "default_unmute_reason");
            case "history" -> history(sender, args);
            case "lookup" -> lookup(sender, args);
            default -> {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ issue

    private void issue(CommandSender sender, String[] args, PunishmentType type, boolean durationRequired,
                       boolean durationOptional, String usageKey, String exampleKey, String defaultReasonKey) {
        List<String> parts = new ArrayList<>();
        boolean silent = false;
        for (String arg : args) {
            if (arg.equalsIgnoreCase("-s")) {
                silent = true;
            } else {
                parts.add(arg);
            }
        }
        if (parts.isEmpty()) {
            usage(sender, usageKey, exampleKey);
            return;
        }
        String target = parts.get(0);
        int index = 1;
        long duration = 0;

        if (durationRequired) {
            if (parts.size() < 2) {
                messages().send(sender, type == PunishmentType.BAN ? "command.ban.error_no_spec" : "error_no_duration");
                usage(sender, usageKey, exampleKey);
                return;
            }
            OptionalLong parsed = Durations.parse(parts.get(1));
            if (parsed.isEmpty()) {
                messages().send(sender, "error_no_duration");
                return;
            }
            duration = parsed.getAsLong();
            index = 2;
        } else if (durationOptional && parts.size() > 1) {
            OptionalLong parsed = Durations.parse(parts.get(1));
            if (parsed.isPresent()) {
                duration = parsed.getAsLong();
                index = 2;
            }
        }

        String reason = Text.join(parts.toArray(new String[0]), index);
        if (reason.isBlank()) {
            if (defaultReasonKey != null) {
                reason = messages().raw(defaultReasonKey);
            } else if (type == PunishmentType.WARN) {
                messages().send(sender, "error_no_reason_provided");
                return;
            }
        }

        final boolean silentFinal = silent;
        plugin.punishments().punish(Actor.of(sender), target, type, duration, reason, silentFinal)
                .thenAcceptAsync(result -> {
                    if (!result.ok()) {
                        error(sender, result, type);
                    }
                }, plugin.mainThread());
    }

    private void remove(CommandSender sender, String[] args, PunishmentType type, String usageKey, String defaultReasonKey) {
        List<String> parts = new ArrayList<>();
        boolean silent = false;
        for (String arg : args) {
            if (arg.equalsIgnoreCase("-s")) {
                silent = true;
            } else {
                parts.add(arg);
            }
        }
        if (parts.isEmpty()) {
            messages().send(sender, usageKey);
            return;
        }
        String reason = Text.join(parts.toArray(new String[0]), 1);
        if (reason.isBlank()) {
            reason = messages().raw(defaultReasonKey);
        }
        plugin.punishments().unpunish(Actor.of(sender), parts.get(0), type, reason, silent)
                .thenAcceptAsync(result -> {
                    if (!result.ok()) {
                        error(sender, result, type);
                    }
                }, plugin.mainThread());
    }

    private void usage(CommandSender sender, String usageKey, String exampleKey) {
        messages().send(sender, usageKey);
        if (exampleKey != null) {
            messages().send(sender, exampleKey);
        }
    }

    private void error(CommandSender sender, Result result, PunishmentType type) {
        String key = switch (result.error()) {
            case UNKNOWN_PLAYER -> "error_no_uuid_found";
            case ALREADY_PUNISHED -> type == PunishmentType.BAN ? "command.ban.no_override" : "command.mute.no_override";
            case NOT_PUNISHED -> type == PunishmentType.BAN ? "command.ban.unban_fail" : "command.mute.unmute_fail";
            case EXEMPT -> switch (type) {
                case BAN -> "command.ban.exempt";
                case MUTE -> "command.mute.exempt";
                case WARN -> "command.warn.exempt";
                case KICK -> "command.kick.exempt";
            };
            case NOT_ONLINE -> "command.kick.no_match";
            case SELF -> "renderfrost.cannot_self";
            case INTERNAL -> "internal_error";
        };
        messages().send(sender, key, Messages.vars("Player", result.player(), "player", result.player()));
    }

    // ------------------------------------------------------------------ history

    private void history(CommandSender sender, String[] args) {
        if (args.length < 1) {
            messages().send(sender, "command.history.usage");
            return;
        }
        int limit = 10;
        if (args.length > 1) {
            try {
                limit = Math.max(1, Math.min(50, Integer.parseInt(args[1])));
            } catch (NumberFormatException ex) {
                messages().send(sender, "command.history.usage");
                return;
            }
        }
        final int finalLimit = limit;
        plugin.profiles().resolve(args[0]).thenCompose(found -> {
            if (found.isEmpty()) {
                return java.util.concurrent.CompletableFuture.completedFuture(
                        new Object[]{null, List.<Punishment>of()});
            }
            return plugin.punishments().history(found.get().uuid(), finalLimit)
                    .thenApply(list -> new Object[]{found.get(), list});
        }).thenAcceptAsync(pair -> {
            if (pair[0] == null) {
                messages().send(sender, "command.history.error_no_user");
                return;
            }
            @SuppressWarnings("unchecked")
            List<Punishment> list = (List<Punishment>) pair[1];
            String name = ((dev.tasfiq.renderfrost.util.ProfileResolver.Profile) pair[0]).name();
            if (list.isEmpty()) {
                messages().send(sender, "command.history.error_no_history");
                return;
            }
            messages().send(sender, "command.history.start",
                    Messages.vars("target", name, "limit", String.valueOf(finalLimit)));
            for (Punishment p : list) {
                sender.sendMessage(historyEntry(p));
            }
        }, plugin.mainThread()).exceptionally(ex -> {
            messages().send(sender, "internal_error");
            return null;
        });
    }

    // ------------------------------------------------------------------ lookup

    private void lookup(CommandSender sender, String[] args) {
        if (args.length < 1) {
            messages().send(sender, "command.lookup.usage");
            return;
        }
        plugin.profiles().resolve(args[0]).thenCompose(found -> {
            if (found.isEmpty()) {
                return java.util.concurrent.CompletableFuture.completedFuture(new Object[]{null, List.<Punishment>of()});
            }
            return plugin.punishments().history(found.get().uuid(), 500)
                    .thenApply(list -> new Object[]{found.get(), list});
        }).thenAcceptAsync(pair -> {
            if (pair[0] == null) {
                messages().send(sender, "command.history.error_no_user");
                return;
            }
            @SuppressWarnings("unchecked")
            List<Punishment> list = (List<Punishment>) pair[1];
            var profile = (dev.tasfiq.renderfrost.util.ProfileResolver.Profile) pair[0];
            int bans = 0;
            int mutes = 0;
            int warns = 0;
            int kicks = 0;
            Punishment activeBan = plugin.punishments().activeBan(profile.uuid());
            Punishment activeMute = plugin.punishments().activeMute(profile.uuid());
            for (Punishment p : list) {
                switch (p.type) {
                    case BAN -> bans++;
                    case MUTE -> mutes++;
                    case WARN -> warns++;
                    case KICK -> kicks++;
                }
            }
            Messages m = messages();
            Map<String, Component> states = Map.of(
                    "banState", stateOf(activeBan),
                    "muteState", stateOf(activeMute));
            sender.sendMessage(m.render(m.raw("command.lookup.card"), Messages.vars(
                    "target", profile.name(),
                    "uuid", profile.uuid().toString(),
                    "bans", String.valueOf(bans),
                    "mutes", String.valueOf(mutes),
                    "warns", String.valueOf(warns),
                    "kicks", String.valueOf(kicks),
                    "online", org.bukkit.Bukkit.getPlayer(profile.uuid()) != null ? m.raw("words.yes") : m.raw("words.no")), states));
            int shown = 0;
            for (Punishment p : list) {
                if (shown++ >= 5) {
                    break;
                }
                sender.sendMessage(historyEntry(p));
            }
            if (!list.isEmpty()) {
                sender.sendMessage(m.render(m.raw("command.lookup.more"), Messages.vars("target", profile.name())));
            }
        }, plugin.mainThread()).exceptionally(ex -> {
            messages().send(sender, "internal_error");
            return null;
        });
    }

    private Component stateOf(Punishment active) {
        Messages m = messages();
        if (active == null) {
            return m.message("command.lookup.state-none");
        }
        return m.message(active.isPermanent() ? "command.lookup.state-permanent" : "command.lookup.state-active",
                plugin.punishments().vars(active));
    }

    private Component historyEntry(Punishment p) {
        Messages m = messages();
        Map<String, String> vars = plugin.punishments().vars(p);
        String entryKey = switch (p.type) {
            case BAN -> "command.history.ban_entry";
            case MUTE -> "command.history.mute_entry";
            case WARN -> "command.history.warn_entry";
            case KICK -> "command.history.kick_entry";
        };
        Component entry = m.message(entryKey, vars);
        long now = System.currentTimeMillis();
        if (p.type.isRemovable()) {
            if (p.isActive(now)) {
                entry = entry.append(m.message(p.isPermanent()
                        ? "command.history.active_suffix" : "command.history.active_suffix_temp", vars));
            } else if (p.removedAt > 0) {
                Map<String, String> removal = new java.util.HashMap<>(vars);
                removal.put("executor", p.removedBy == null ? "" : p.removedBy);
                entry = entry.append(m.message(p.type == PunishmentType.BAN
                        ? "command.history.unban_entry" : "command.history.unmute_entry", removal));
            } else {
                entry = entry.append(m.message("command.history.expired_suffix"));
            }
        }
        return entry;
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        String current = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        boolean timed = name.equals("tempban") || name.equals("tempmute");

        if (args.length == 1) {
            for (String player : plugin.profiles().onlineNames()) {
                if (player.toLowerCase(Locale.ROOT).startsWith(current)) {
                    out.add(player);
                }
            }
            if ("-s".startsWith(current)) {
                out.add("-s");
            }
        } else if (args.length == 2 && (timed || name.equals("ban") || name.equals("mute"))) {
            for (String duration : DURATIONS) {
                if (duration.startsWith(current)) {
                    out.add(duration);
                }
            }
        }
        return out;
    }
}

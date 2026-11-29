package dev.tasfiq.renderfrost.discord;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.tasfiq.renderfrost.RenderfrostCore;
import dev.tasfiq.renderfrost.config.Messages;
import dev.tasfiq.renderfrost.punish.Actor;
import dev.tasfiq.renderfrost.punish.Punishment;
import dev.tasfiq.renderfrost.punish.PunishmentManager.Result;
import dev.tasfiq.renderfrost.punish.PunishmentType;
import dev.tasfiq.renderfrost.util.Durations;
import dev.tasfiq.renderfrost.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;

/**
 * Slash commands: /ban /tempban /unban /mute /tempmute /unmute /kick /warn /history and the optional /console.
 * Every punishment goes through the same PunishmentManager path as the in-game commands.
 */
public final class DiscordCommandHandler {

    private static final int GREEN = 0x4ADE80;
    private static final int RED = 0xFF5C7A;
    private static final int BLURPLE = 0x8B7BFF;

    private final RenderfrostCore plugin;
    private final DiscordBot bot;

    public DiscordCommandHandler(RenderfrostCore plugin, DiscordBot bot) {
        this.plugin = plugin;
        this.bot = bot;
    }

    // ------------------------------------------------------------------ definitions

    public static JsonArray definitions(boolean console) {
        JsonArray all = new JsonArray();
        all.add(command("ban", "Permanently ban a player", player(), reason(false), silent()));
        all.add(command("tempban", "Temporarily ban a player", player(), duration(), reason(false), silent()));
        all.add(command("unban", "Remove a ban", player(), reason(false), silent()));
        all.add(command("mute", "Permanently mute a player", player(), reason(false), silent()));
        all.add(command("tempmute", "Temporarily mute a player", player(), duration(), reason(false), silent()));
        all.add(command("unmute", "Remove a mute", player(), reason(false), silent()));
        all.add(command("kick", "Kick an online player", player(), reason(false), silent()));
        all.add(command("warn", "Warn a player", player(), reason(true), silent()));
        all.add(command("history", "Show a player's punishment history", player()));
        all.add(command("lookup", "Account type, status and active punishments of a player", player()));
        all.add(command("help", "How to use the RenderfrostCore commands"));
        if (console) {
            JsonObject cmd = option("command", "Command to run as the console (no leading slash)", 3, true);
            cmd.addProperty("max_length", 200);
            all.add(command("console", "Run a command as the server console", cmd));
        }
        return all;
    }

    private static JsonObject command(String name, String description, JsonObject... options) {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("description", description);
        o.addProperty("type", 1);
        JsonArray opts = new JsonArray();
        for (JsonObject option : options) {
            opts.add(option);
        }
        o.add("options", opts);
        JsonArray guildOnly = new JsonArray();
        guildOnly.add(0);
        o.add("integration_types", guildOnly);
        o.add("contexts", guildOnly.deepCopy());
        return o;
    }

    private static JsonObject option(String name, String description, int type, boolean required) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        o.addProperty("name", name);
        o.addProperty("description", description);
        o.addProperty("required", required);
        return o;
    }

    private static JsonObject player() {
        JsonObject o = option("player", "Minecraft username", 3, true);
        o.addProperty("autocomplete", true);
        o.addProperty("max_length", 32);
        return o;
    }

    private static JsonObject duration() {
        JsonObject o = option("duration", "How long, e.g. 30m, 7d, 1y or 1d12h", 3, true);
        o.addProperty("max_length", 20);
        return o;
    }

    private static JsonObject reason(boolean required) {
        JsonObject o = option("reason", "Reason", 3, required);
        o.addProperty("max_length", 256);
        return o;
    }

    private static JsonObject silent() {
        return option("silent", "Do not announce in game chat", 5, false);
    }

    // ------------------------------------------------------------------ handling

    public void handle(JsonObject interaction) {
        int type = interaction.get("type").getAsInt();
        if (type == 4) {
            autocomplete(interaction);
            return;
        }
        if (type == 3) {
            component(interaction);
            return;
        }
        if (type != 2) {
            return;
        }
        String id = interaction.get("id").getAsString();
        String token = interaction.get("token").getAsString();
        JsonObject data = interaction.getAsJsonObject("data");
        String name = data.get("name").getAsString();

        JsonObject member = interaction.has("member") && interaction.get("member").isJsonObject()
                ? interaction.getAsJsonObject("member") : null;
        boolean ephemeral = ephemeral(name);

        JsonObject defer = new JsonObject();
        defer.addProperty("type", 5);
        if (ephemeral) {
            JsonObject flags = new JsonObject();
            flags.addProperty("flags", DiscordComponents.FLAG_EPHEMERAL);
            defer.add("data", flags);
        }

        bot.request("POST", "/interactions/" + id + "/" + token + "/callback", defer)
                .thenRun(() -> process(token, name, data, member))
                .exceptionally(error -> {
                    plugin.getLogger().warning("Could not answer Discord interaction: " + DiscordBot.rootMessage(error));
                    return null;
                });
    }

    private void process(String token, String name, JsonObject data, JsonObject member) {
        if (name.equals("help")) {
            help(token);
            return;
        }
        if (member == null || !member.has("user")) {
            reply(token, false, "no_permission", Map.of());
            return;
        }
        JsonObject user = member.getAsJsonObject("user");
        String userId = user.get("id").getAsString();
        String username = user.get("username").getAsString();

        if (!allowed(member, userId)) {
            reply(token, false, "no_permission", Map.of());
            return;
        }
        Map<String, JsonElement> options = options(data);
        Actor actor = Actor.discord(username);

        switch (name) {
            case "ban" -> issue(token, actor, options, PunishmentType.BAN, false);
            case "tempban" -> issue(token, actor, options, PunishmentType.BAN, true);
            case "mute" -> issue(token, actor, options, PunishmentType.MUTE, false);
            case "tempmute" -> issue(token, actor, options, PunishmentType.MUTE, true);
            case "kick" -> issue(token, actor, options, PunishmentType.KICK, false);
            case "warn" -> issue(token, actor, options, PunishmentType.WARN, false);
            case "unban" -> remove(token, actor, options, PunishmentType.BAN);
            case "unmute" -> remove(token, actor, options, PunishmentType.MUTE);
            case "history" -> history(token, options);
            case "lookup" -> lookup(token, options);
            case "console" -> console(token, userId, username, options);
            default -> reply(token, false, "unknown_command", Map.of());
        }
    }

    // ------------------------------------------------------------------ ephemeral + buttons

    /**
     * Whether replies to a command (or to buttons, name "buttons") are only visible to the person who used it.
     * Per command: discord.ephemeral.commands.&lt;name&gt;; otherwise discord.ephemeral.default.
     */
    private boolean ephemeral(String name) {
        FileConfiguration config = plugin.getConfig();
        String path = "discord.ephemeral.commands." + name;
        if (config.contains(path)) {
            return config.getBoolean(path);
        }
        return config.getBoolean("discord.ephemeral.default", config.getBoolean("discord.ephemeral-replies", true));
    }

    /** Message component (button) clicks: rf:history:Name, rf:revoke:ban|mute:Name, rf:warn:Name, rf:mute:Name:10m. */
    private void component(JsonObject interaction) {
        String id = interaction.get("id").getAsString();
        String token = interaction.get("token").getAsString();
        JsonObject data = interaction.getAsJsonObject("data");
        String customId = data.has("custom_id") ? data.get("custom_id").getAsString() : "";
        if (!customId.startsWith(DiscordBridge.BUTTON_PREFIX + ":")) {
            return;
        }
        JsonObject member = interaction.has("member") && interaction.get("member").isJsonObject()
                ? interaction.getAsJsonObject("member") : null;

        JsonObject defer = new JsonObject();
        defer.addProperty("type", 5);
        if (ephemeral("buttons")) {
            JsonObject flags = new JsonObject();
            flags.addProperty("flags", DiscordComponents.FLAG_EPHEMERAL);
            defer.add("data", flags);
        }
        bot.request("POST", "/interactions/" + id + "/" + token + "/callback", defer)
                .thenRun(() -> processButton(token, customId, member))
                .exceptionally(error -> {
                    plugin.getLogger().warning("Could not answer Discord button: " + DiscordBot.rootMessage(error));
                    return null;
                });
    }

    private static Map<String, JsonElement> opts(String... pairs) {
        Map<String, JsonElement> map = new HashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(pairs[i], new com.google.gson.JsonPrimitive(pairs[i + 1]));
        }
        return map;
    }

    private void processButton(String token, String customId, JsonObject member) {
        if (member == null || !member.has("user")) {
            reply(token, false, "no_permission", Map.of());
            return;
        }
        JsonObject user = member.getAsJsonObject("user");
        String userId = user.get("id").getAsString();
        if (!allowed(member, userId)) {
            reply(token, false, "no_permission", Map.of());
            return;
        }
        Actor actor = Actor.discord(user.get("username").getAsString());
        String[] parts = customId.split(":");
        String quickReason = plugin.messages().raw("renderfrost.discord.quick_reason");
        try {
            switch (parts[1]) {
                case "history" -> history(token, opts("player", parts[2]));
                case "revoke" -> remove(token, actor, opts("player", parts[3]),
                        parts[2].equals("ban") ? PunishmentType.BAN : PunishmentType.MUTE);
                case "warn" -> issue(token, actor, opts("player", parts[2], "reason", quickReason), PunishmentType.WARN, false);
                case "mute" -> issue(token, actor, opts("player", parts[2], "duration", parts.length > 3 ? parts[3] : "10m",
                        "reason", quickReason), PunishmentType.MUTE, true);
                default -> reply(token, false, "bad_button", Map.of());
            }
        } catch (ArrayIndexOutOfBoundsException ex) {
            reply(token, false, "bad_button", Map.of());
        }
    }

    // ------------------------------------------------------------------ help + lookup

    private void help(String token) {
        var m = plugin.messages();
        boolean console = plugin.getConfig().getBoolean("discord.console-command.enabled", false);
        JsonArray children = new JsonArray();
        children.add(DiscordComponents.text("## " + m.raw("renderfrost.discord.title.help") + "\n"
                + m.raw("renderfrost.discord.help.intro")));
        children.add(DiscordComponents.separator(true));
        children.add(DiscordComponents.text(m.raw("renderfrost.discord.help.moderation")));
        children.add(DiscordComponents.separator(false));
        children.add(DiscordComponents.text(m.raw("renderfrost.discord.help.info")));
        if (console) {
            children.add(DiscordComponents.separator(false));
            children.add(DiscordComponents.text(m.raw("renderfrost.discord.help.console")));
        }
        children.add(DiscordComponents.separator(true));
        children.add(DiscordComponents.text(m.raw("renderfrost.discord.help.tips")));
        JsonObject container = new JsonObject();
        container.addProperty("type", 17);
        container.addProperty("accent_color", DiscordComponents.color("#6EE7F9", BLURPLE));
        container.add("components", children);
        edit(token, DiscordComponents.message(false, container));
    }

    private void lookup(String token, Map<String, JsonElement> options) {
        String typed = string(options, "player");
        plugin.profiles().resolve(typed).thenCompose(found -> {
            if (found.isEmpty()) {
                return java.util.concurrent.CompletableFuture.completedFuture(new Object[]{null, null, null});
            }
            var profile = found.get();
            var historyFuture = plugin.punishments().history(profile.uuid(), 50);
            var avatarFuture = plugin.avatars().avatar(profile.uuid(), profile.name());
            return historyFuture.thenCombine(avatarFuture, (list, url) -> new Object[]{profile, list, url});
        }).thenAccept(triple -> {
            if (triple[0] == null) {
                reply(token, false, "unknown_player", Messages.vars("player", typed));
                return;
            }
            @SuppressWarnings("unchecked")
            List<Punishment> list = (List<Punishment>) triple[1];
            lookupReply(token, (dev.tasfiq.renderfrost.util.ProfileResolver.Profile) triple[0], list, (String) triple[2]);
        }).exceptionally(error -> {
            reply(token, false, "internal", Map.of());
            return null;
        });
    }

    private void lookupReply(String token, dev.tasfiq.renderfrost.util.ProfileResolver.Profile profile,
                             List<Punishment> list, String avatar) {
        var m = plugin.messages();
        var uuid = profile.uuid();
        String account;
        if (uuid.getMostSignificantBits() == 0L) {
            account = m.raw("renderfrost.discord.lookup.account_bedrock");
        } else if (uuid.version() == 4) {
            account = m.raw("renderfrost.discord.lookup.account_premium");
        } else {
            account = m.raw("renderfrost.discord.lookup.account_offline");
        }
        boolean online = plugin.profiles().onlineNames().stream().anyMatch(n -> n.equalsIgnoreCase(profile.name()));
        String none = m.raw("renderfrost.discord.lookup.none");

        Punishment ban = plugin.punishments().activeBan(uuid);
        Punishment mute = plugin.punishments().activeMute(uuid);
        int bans = 0;
        int mutes = 0;
        int warns = 0;
        int kicks = 0;
        for (Punishment p : list) {
            switch (p.type) {
                case BAN -> bans++;
                case MUTE -> mutes++;
                case WARN -> warns++;
                default -> kicks++;
            }
        }
        JsonObject head = DiscordComponents.section(avatar,
                "## " + m.raw("renderfrost.discord.title.lookup"),
                "**" + Text.escapeDiscord(profile.name()) + "**  " + m.raw("renderfrost.discord.lookup." + (online ? "online" : "offline"))
                        + "\n-# `" + uuid + "`");
        String facts = "🧬 **Account**  " + account + "\n"
                + "⛔ **Ban**  " + activeLine(ban, none) + "\n"
                + "🔇 **Mute**  " + activeLine(mute, none);
        String counts = m.discord("renderfrost.discord.lookup.counts", Messages.vars("bans", String.valueOf(bans),
                "mutes", String.valueOf(mutes), "warns", String.valueOf(warns), "kicks", String.valueOf(kicks)));

        List<JsonObject> children = new java.util.ArrayList<>();
        children.add(head);
        children.add(DiscordComponents.separator(true));
        children.add(DiscordComponents.text(facts));
        children.add(DiscordComponents.text(counts));
        if (plugin.getConfig().getBoolean("discord.buttons.enabled", true)) {
            children.add(DiscordComponents.separator(false));
            children.add(DiscordComponents.actionRow(DiscordComponents.button(2,
                    m.raw("renderfrost.discord.button.history"), "📜", DiscordBridge.BUTTON_PREFIX + ":history:" + profile.name())));
        }
        int color = ban != null ? 0xFF5C7A : mute != null ? 0xFFB84D : 0x6EE7F9;
        edit(token, DiscordComponents.message(false, DiscordComponents.container(color, children.toArray(new JsonObject[0]))));
    }

    private String activeLine(Punishment p, String none) {
        if (p == null) {
            return none;
        }
        String when = p.isPermanent() ? plugin.messages().forever() : "<t:" + (p.expires / 1000) + ":R>";
        return "`#" + p.id + "` " + when + "\n> " + Text.escapeDiscord(Text.truncate(
                p.reason == null || p.reason.isBlank() ? "-" : p.reason, 120));
    }

    // ------------------------------------------------------------------ permission

    private boolean allowed(JsonObject member, String userId) {
        FileConfiguration config = plugin.getConfig();
        if (config.getStringList("discord.permissions.admin-user-ids").contains(userId)) {
            return true;
        }
        if (config.getBoolean("discord.permissions.allow-discord-administrators", true)
                && member.has("permissions") && !member.get("permissions").isJsonNull()) {
            try {
                if ((Long.parseLong(member.get("permissions").getAsString()) & 0x8L) != 0) {
                    return true;
                }
            } catch (NumberFormatException ignored) {
                // fall through to role check
            }
        }
        List<String> staffRoles = config.getStringList("discord.permissions.staff-role-ids");
        if (member.has("roles") && member.get("roles").isJsonArray()) {
            for (JsonElement role : member.getAsJsonArray("roles")) {
                if (staffRoles.contains(role.getAsString())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Map<String, JsonElement> options(JsonObject data) {
        Map<String, JsonElement> map = new HashMap<>();
        if (data.has("options") && data.get("options").isJsonArray()) {
            for (JsonElement e : data.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (o.has("value")) {
                    map.put(o.get("name").getAsString(), o.get("value"));
                }
            }
        }
        return map;
    }

    private static String string(Map<String, JsonElement> options, String key) {
        JsonElement e = options.get(key);
        return e == null || e.isJsonNull() ? "" : e.getAsString().trim();
    }

    // ------------------------------------------------------------------ actions

    private void issue(String token, Actor actor, Map<String, JsonElement> options, PunishmentType type, boolean timed) {
        String player = string(options, "player");
        long durationMs = 0;
        if (timed) {
            OptionalLong parsed = Durations.parse(string(options, "duration"));
            if (parsed.isEmpty()) {
                reply(token, false, "invalid_duration", Map.of());
                return;
            }
            durationMs = parsed.getAsLong();
        }
        String reason = string(options, "reason");
        if (reason.isEmpty()) {
            reason = switch (type) {
                case BAN -> plugin.messages().raw("default_ban_reason");
                case MUTE -> plugin.messages().raw("default_mute_reason");
                default -> "";
            };
        }
        boolean silent = options.containsKey("silent") && options.get("silent").getAsBoolean();
        final long finalDuration = durationMs;
        plugin.punishments().punish(actor, player, type, finalDuration, reason, silent).thenAccept(result -> {
            if (!result.ok()) {
                reply(token, false, errorKey(result), Messages.vars("player", result.player()));
                return;
            }
            Punishment p = result.punishment();
            String action = p.type.name().toLowerCase(Locale.ROOT);
            reply(token, true, "ok." + action, Messages.vars("player", p.name, "id", String.valueOf(p.id),
                    "duration", p.isPermanent() ? plugin.messages().forever() : plugin.messages().duration(p.expires - p.created)));
        });
    }

    private void remove(String token, Actor actor, Map<String, JsonElement> options, PunishmentType type) {
        String reason = string(options, "reason");
        if (reason.isEmpty()) {
            reason = plugin.messages().raw(type == PunishmentType.BAN ? "default_unban_reason" : "default_unmute_reason");
        }
        boolean silent = options.containsKey("silent") && options.get("silent").getAsBoolean();
        plugin.punishments().unpunish(actor, string(options, "player"), type, reason, silent).thenAccept(result -> {
            if (!result.ok()) {
                reply(token, false, errorKey(result), Messages.vars("player", result.player()));
                return;
            }
            reply(token, true, type == PunishmentType.BAN ? "ok.unban" : "ok.unmute",
                    Messages.vars("player", result.punishment().name, "id", String.valueOf(result.punishment().id)));
        });
    }

    private void history(String token, Map<String, JsonElement> options) {
        plugin.profiles().resolve(string(options, "player")).thenCompose(found -> {
            if (found.isEmpty()) {
                return java.util.concurrent.CompletableFuture.completedFuture(
                        new Object[]{null, List.<Punishment>of()});
            }
            return plugin.punishments().history(found.get().uuid(), 10)
                    .thenApply(list -> new Object[]{found.get(), list});
        }).thenAccept(pair -> {
            if (pair[0] == null) {
                reply(token, false, "unknown_player", Messages.vars("player", string(options, "player")));
                return;
            }
            @SuppressWarnings("unchecked")
            List<Punishment> list = (List<Punishment>) pair[1];
            String name = ((dev.tasfiq.renderfrost.util.ProfileResolver.Profile) pair[0]).name();
            if (list.isEmpty()) {
                reply(token, true, "history_empty", Messages.vars("player", name));
                return;
            }
            historyReply(token, name, list);
        }).exceptionally(error -> {
            reply(token, false, "internal", Map.of());
            return null;
        });
    }

    private void historyReply(String token, String name, List<Punishment> list) {
        long now = System.currentTimeMillis();
        JsonArray children = new JsonArray();
        children.add(DiscordComponents.text("## " + plugin.messages().raw("renderfrost.discord.title.history")
                + "\n`" + name + "`"));
        children.add(DiscordComponents.separator(true));

        StringBuilder block = new StringBuilder();
        for (Punishment p : list) {
            String status;
            if (p.type.isRemovable()) {
                status = p.isActive(now) ? "ACTIVE" : (p.removedAt > 0 ? "REMOVED" : "EXPIRED");
            } else {
                status = "-";
            }
            String reason = p.reason == null || p.reason.isBlank() ? "-" : Text.truncate(p.reason, 80);
            String line = "`#" + p.id + "` **" + p.type + "** • <t:" + (p.created / 1000) + ":R> • "
                    + Text.escapeDiscord(p.actorName) + " • " + status + "\n> " + Text.escapeDiscord(reason) + "\n";
            if (block.length() + line.length() > 800) {
                children.add(DiscordComponents.text(block.toString()));
                block.setLength(0);
            }
            block.append(line);
        }
        if (block.length() > 0) {
            children.add(DiscordComponents.text(block.toString()));
        }
        JsonObject container = new JsonObject();
        container.addProperty("type", 17);
        container.addProperty("accent_color", BLURPLE);
        container.add("components", children);
        edit(token, DiscordComponents.message(false, container));
    }

    private void console(String token, String userId, String username, Map<String, JsonElement> options) {
        FileConfiguration config = plugin.getConfig();
        if (!config.getBoolean("discord.console-command.enabled", false)) {
            reply(token, false, "console_disabled", Map.of());
            return;
        }
        if (!config.getStringList("discord.console-command.allowed-user-ids").contains(userId)) {
            reply(token, false, "no_permission", Map.of());
            return;
        }
        String command = string(options, "command");
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        if (command.isEmpty()) {
            reply(token, false, "internal", Map.of());
            return;
        }
        final String finalCommand = command;
        plugin.getLogger().warning("Discord user " + username + " (" + userId + ") ran console command: " + finalCommand);
        Bukkit.getScheduler().runTask(plugin, () -> {
            boolean ok = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), finalCommand);
            reply(token, ok, ok ? "console_ok" : "console_failed", Messages.vars("command", finalCommand));
        });
    }

    private static String errorKey(Result result) {
        return switch (result.error()) {
            case UNKNOWN_PLAYER -> "unknown_player";
            case ALREADY_PUNISHED -> "already_punished";
            case NOT_PUNISHED -> "not_punished";
            case EXEMPT -> "exempt";
            case NOT_ONLINE -> "not_online";
            case SELF -> "self";
            case INTERNAL -> "internal";
        };
    }

    // ------------------------------------------------------------------ replies

    /** Sends a one container result message. The text comes from messages.yml under renderfrost.discord. */
    private void reply(String token, boolean success, String key, Map<String, String> vars) {
        String path = success ? "renderfrost.discord." + key : "renderfrost.discord.error." + key;
        String text = plugin.messages().raw(path);
        for (Map.Entry<String, String> e : vars.entrySet()) {
            text = text.replace("{" + e.getKey() + "}", Text.escapeDiscord(e.getValue()));
        }
        JsonObject container = DiscordComponents.container(success ? GREEN : RED, DiscordComponents.text(text));
        edit(token, DiscordComponents.message(false, container));
    }

    private void edit(String token, JsonObject body) {
        bot.request("PATCH", "/webhooks/" + bot.applicationId() + "/" + token + "/messages/@original", body)
                .exceptionally(error -> {
                    plugin.getLogger().warning("Could not edit Discord reply: " + DiscordBot.rootMessage(error));
                    return null;
                });
    }

    // ------------------------------------------------------------------ autocomplete

    private void autocomplete(JsonObject interaction) {
        String id = interaction.get("id").getAsString();
        String token = interaction.get("token").getAsString();
        String typed = "";
        JsonObject data = interaction.getAsJsonObject("data");
        if (data.has("options") && data.get("options").isJsonArray()) {
            for (JsonElement e : data.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (o.has("focused") && o.get("focused").getAsBoolean() && o.has("value")) {
                    typed = o.get("value").getAsString().toLowerCase(Locale.ROOT);
                }
            }
        }
        JsonArray choices = new JsonArray();
        for (String online : plugin.profiles().onlineNames()) {
            if (choices.size() >= 25) {
                break;
            }
            if (online.toLowerCase(Locale.ROOT).startsWith(typed)) {
                JsonObject choice = new JsonObject();
                choice.addProperty("name", online);
                choice.addProperty("value", online);
                choices.add(choice);
            }
        }
        JsonObject body = new JsonObject();
        body.addProperty("type", 8);
        JsonObject payload = new JsonObject();
        payload.add("choices", choices);
        body.add("data", payload);
        bot.request("POST", "/interactions/" + id + "/" + token + "/callback", body).exceptionally(error -> null);
    }
}

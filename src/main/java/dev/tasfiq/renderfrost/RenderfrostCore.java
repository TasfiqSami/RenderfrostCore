package dev.tasfiq.renderfrost;

import dev.tasfiq.renderfrost.chat.ChatCommands;
import dev.tasfiq.renderfrost.chat.ChatListener;
import dev.tasfiq.renderfrost.chat.ContentListener;
import dev.tasfiq.renderfrost.chat.PrivateMessages;
import dev.tasfiq.renderfrost.essentials.EssentialsCommands;
import dev.tasfiq.renderfrost.chat.ProfanityFilter;
import dev.tasfiq.renderfrost.config.Messages;
import dev.tasfiq.renderfrost.discord.DiscordBot;
import dev.tasfiq.renderfrost.discord.DiscordBridge;
import dev.tasfiq.renderfrost.permission.PermissionCommand;
import dev.tasfiq.renderfrost.permission.PermissionManager;
import dev.tasfiq.renderfrost.punish.PunishCommands;
import dev.tasfiq.renderfrost.punish.PunishmentListener;
import dev.tasfiq.renderfrost.punish.PunishmentManager;
import dev.tasfiq.renderfrost.storage.Database;
import dev.tasfiq.renderfrost.util.ProfileResolver;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * RenderfrostCore by Tasfiq: permission groups, punishments, chat moderation and Discord integration.
 */
public final class RenderfrostCore extends JavaPlugin {

    private Messages messages;
    private Database database;
    private ProfileResolver profiles;
    private PermissionManager permissions;
    private PunishmentManager punishments;
    private ProfanityFilter profanity;
    private ChatListener chat;
    private DiscordBridge discordBridge;
    private dev.tasfiq.renderfrost.util.AvatarService avatars;
    private DiscordBot discord;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        messages = new Messages(this);
        messages.load();

        database = new Database(this);
        try {
            database.connect();
        } catch (Exception ex) {
            getLogger().severe("Could not open the database: " + ex.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        profiles = new ProfileResolver(this);
        permissions = new PermissionManager(this);
        punishments = new PunishmentManager(this);
        try {
            permissions.load();
            punishments.load();
        } catch (Exception ex) {
            getLogger().severe("Could not load data: " + ex.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        profanity = new ProfanityFilter(getLogger());
        profanity.load(getConfig(), wordlist());
        chat = new ChatListener(this, profanity);
        avatars = new dev.tasfiq.renderfrost.util.AvatarService(this);
        discordBridge = new DiscordBridge(this);
        discord = new DiscordBot(this);

        Bukkit.getPluginManager().registerEvents(profiles, this);
        Bukkit.getPluginManager().registerEvents(permissions, this);
        Bukkit.getPluginManager().registerEvents(new PunishmentListener(this), this);
        Bukkit.getPluginManager().registerEvents(chat, this);
        Bukkit.getPluginManager().registerEvents(new ContentListener(this, profanity, chat), this);
        PrivateMessages privateMessages = new PrivateMessages(this, chat, profanity);
        Bukkit.getPluginManager().registerEvents(privateMessages, this);
        EssentialsCommands essentials = new EssentialsCommands(this);
        Bukkit.getPluginManager().registerEvents(essentials, this);

        PunishCommands punishCommands = new PunishCommands(this);
        for (String name : List.of("ban", "tempban", "unban", "mute", "tempmute", "unmute", "kick", "warn", "history", "lookup")) {
            bind(name, punishCommands, punishCommands);
        }
        PermissionCommand permissionCommand = new PermissionCommand(this, permissions);
        bind("rfperms", permissionCommand, permissionCommand);
        bind("rank", permissionCommand, permissionCommand);
        for (String name : List.of("msg", "reply", "ignore", "socialspy", "togglemsg")) {
            bind(name, privateMessages, privateMessages);
        }
        for (String name : List.of("gamemode", "gmc", "gms", "gma", "gmsp", "fly", "speed", "heal", "feed", "god",
                "workbench", "enderchest", "invsee", "hat", "repair", "ping", "seen", "broadcast", "time", "day",
                "night", "weather", "sun", "rain", "thunder")) {
            bind(name, essentials, essentials);
        }
        HelpCommand help = new HelpCommand(this);
        bind("help", help, help);
        ChatCommands chatCommands = new ChatCommands(this, chat);
        bind("clearchat", chatCommands, null);
        bind("chatlock", chatCommands, null);
        RenderfrostCommand main = new RenderfrostCommand(this);
        bind("renderfrost", main, main);

        // Players already online (after a reload) need their permissions attached.
        permissions.refreshAll();
        discord.start();
        getLogger().info("RenderfrostCore " + getPluginMeta().getVersion() + " enabled (" + database.typeName() + ").");
    }

    @Override
    public void onDisable() {
        if (discord != null) {
            discord.shutdown();
        }
        if (punishments != null) {
            punishments.shutdown();
        }
        if (permissions != null) {
            permissions.shutdown();
        }
        if (database != null) {
            database.close();
        }
    }

    private final List<PluginCommand> bound = new java.util.ArrayList<>();

    private void applyPermissionMessage(PluginCommand command) {
        command.permissionMessage(messages.message("no-permission", Messages.vars("permission",
                command.getPermission() == null ? "" : command.getPermission())));
    }

    private void bind(String name, CommandExecutor executor, TabCompleter completer) {
        PluginCommand command = getCommand(name);
        if (command == null) {
            getLogger().warning("Command /" + name + " is missing from plugin.yml");
            return;
        }
        command.setExecutor(executor);
        applyPermissionMessage(command);
        bound.add(command);
        if (completer != null) {
            command.setTabCompleter(completer);
        }
    }

    /** wordlist.yml from the data folder (copied from the jar on first start). */
    public org.bukkit.configuration.file.FileConfiguration wordlist() {
        java.io.File file = new java.io.File(getDataFolder(), "wordlist.yml");
        if (!file.exists()) {
            saveResource("wordlist.yml", false);
        }
        return org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
    }

    /** Reloads config.yml, messages.yml and the profanity lists. The Discord token and storage need a restart. */
    public void reloadAll() {
        reloadConfig();
        messages.load();
        profanity.load(getConfig(), wordlist());
        bound.forEach(this::applyPermissionMessage);
    }

    /** Runs on the server main thread. */
    public Executor mainThread() {
        return runnable -> {
            if (Bukkit.isPrimaryThread()) {
                runnable.run();
            } else if (isEnabled()) {
                Bukkit.getScheduler().runTask(this, runnable);
            }
        };
    }

    public Messages messages() {
        return messages;
    }

    public Database database() {
        return database;
    }

    public ProfileResolver profiles() {
        return profiles;
    }

    public PermissionManager permissions() {
        return permissions;
    }

    public PunishmentManager punishments() {
        return punishments;
    }

    public dev.tasfiq.renderfrost.util.AvatarService avatars() {
        return avatars;
    }

    public DiscordBridge discordBridge() {
        return discordBridge;
    }

    public DiscordBot discord() {
        return discord;
    }
}

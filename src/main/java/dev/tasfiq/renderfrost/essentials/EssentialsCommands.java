package dev.tasfiq.renderfrost.essentials;

import dev.tasfiq.renderfrost.RenderfrostCore;
import dev.tasfiq.renderfrost.config.Messages;
import dev.tasfiq.renderfrost.util.Text;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Vanilla SMP essentials: game modes, flight, speed, heal/feed, god mode, workbench/ender chest/invsee, hat, repair,
 * ping, seen, broadcast, time and weather, plus the join/quit messages. No homes, warps, spawn or teleport requests.
 */
public final class EssentialsCommands implements CommandExecutor, TabCompleter, Listener {

    private static final List<String> MODES = List.of("survival", "creative", "adventure", "spectator");
    private static final String BASE = "renderfrost.essentials.";

    private final RenderfrostCore plugin;
    private final Set<UUID> god = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> joinedAt = new ConcurrentHashMap<>();

    public EssentialsCommands(RenderfrostCore plugin) {
        this.plugin = plugin;
    }

    private Messages m() {
        return plugin.messages();
    }

    // ------------------------------------------------------------------ dispatch

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (!allowed(sender, name)) {
            return true;
        }
        switch (name) {
            case "gamemode" -> gamemode(sender, args);
            case "gmc" -> shortcut(sender, args, GameMode.CREATIVE);
            case "gms" -> shortcut(sender, args, GameMode.SURVIVAL);
            case "gma" -> shortcut(sender, args, GameMode.ADVENTURE);
            case "gmsp" -> shortcut(sender, args, GameMode.SPECTATOR);
            case "fly" -> toggle(sender, args, "fly");
            case "god" -> toggle(sender, args, "god");
            case "speed" -> speed(sender, args);
            case "heal" -> restore(sender, args, true);
            case "feed" -> restore(sender, args, false);
            case "workbench" -> workbench(sender);
            case "enderchest" -> enderchest(sender, args);
            case "invsee" -> invsee(sender, args);
            case "hat" -> hat(sender);
            case "repair" -> repair(sender, args);
            case "ping" -> ping(sender, args);
            case "seen" -> seen(sender, args);
            case "broadcast" -> broadcast(sender, args);
            case "time", "day", "night" -> time(sender, name, args);
            case "weather", "sun", "rain", "thunder" -> weather(sender, name, args);
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean allowed(CommandSender sender, String command) {
        String node = switch (command) {
            case "gmc", "gms", "gma", "gmsp" -> "gamemode";
            case "day", "night" -> "time";
            case "sun", "rain", "thunder" -> "weather";
            default -> command;
        };
        if (sender.hasPermission(BASE + node)) {
            return true;
        }
        m().send(sender, "no-permission", Messages.vars("permission", BASE + node));
        return false;
    }

    private boolean has(CommandSender sender, String node) {
        return sender.hasPermission(BASE + node);
    }

    private Player self(CommandSender sender) {
        if (sender instanceof Player player) {
            return player;
        }
        m().send(sender, "no-console");
        return null;
    }

    /** The player in args[index] (needs the .others permission) or the sender. Null after an error message. */
    private Player targetOrSelf(CommandSender sender, String[] args, int index, String othersNode) {
        if (args.length > index) {
            if (!has(sender, othersNode)) {
                m().send(sender, "no-permission", Messages.vars("permission", BASE + othersNode));
                return null;
            }
            Player target = Bukkit.getPlayerExact(args[index]);
            if (target == null) {
                m().send(sender, "player-offline", Messages.vars("player", args[index]));
                return null;
            }
            return target;
        }
        return self(sender);
    }

    private void usage(CommandSender sender, String usage) {
        m().send(sender, "essentials.usage", Messages.vars("usage", usage));
    }

    private String executorName(CommandSender sender) {
        return sender instanceof Player p ? p.getName() : m().word("console", "Console");
    }

    // ------------------------------------------------------------------ game modes

    private void gamemode(CommandSender sender, String[] args) {
        if (args.length == 0) {
            usage(sender, "/gamemode <survival|creative|adventure|spectator> [player]");
            return;
        }
        GameMode mode = parseMode(args[0]);
        if (mode == null) {
            m().send(sender, "essentials.gamemode.invalid", Messages.vars("value", args[0]));
            return;
        }
        Player target = targetOrSelf(sender, args, 1, "gamemode.others");
        if (target != null) {
            applyMode(sender, target, mode);
        }
    }

    private void shortcut(CommandSender sender, String[] args, GameMode mode) {
        Player target = targetOrSelf(sender, args, 0, "gamemode.others");
        if (target != null) {
            applyMode(sender, target, mode);
        }
    }

    private void applyMode(CommandSender sender, Player target, GameMode mode) {
        target.setGameMode(mode);
        String shown = m().raw("essentials.gamemode.names." + mode.name().toLowerCase(Locale.ROOT));
        Map<String, String> vars = Messages.vars("mode", shown, "player", target.getName(),
                "executor", executorName(sender));
        if (sender.equals(target)) {
            m().send(sender, "essentials.gamemode.self", vars);
        } else {
            m().send(sender, "essentials.gamemode.other", vars);
            m().send(target, "essentials.gamemode.target", vars);
        }
    }

    private static GameMode parseMode(String input) {
        return switch (input.toLowerCase(Locale.ROOT)) {
            case "0", "s", "survival" -> GameMode.SURVIVAL;
            case "1", "c", "creative" -> GameMode.CREATIVE;
            case "2", "a", "adventure" -> GameMode.ADVENTURE;
            case "3", "sp", "spectator" -> GameMode.SPECTATOR;
            default -> null;
        };
    }

    // ------------------------------------------------------------------ fly and god

    private void toggle(CommandSender sender, String[] args, String feature) {
        Player target = targetOrSelf(sender, args, 0, feature + ".others");
        if (target == null) {
            return;
        }
        boolean on;
        if (feature.equals("fly")) {
            on = !target.getAllowFlight();
            target.setAllowFlight(on);
            if (on && !target.isOnGround()) {
                target.setFlying(true);
            }
        } else {
            on = !god.contains(target.getUniqueId());
            if (on) {
                god.add(target.getUniqueId());
            } else {
                god.remove(target.getUniqueId());
            }
        }
        Map<String, String> vars = Messages.vars("feature", m().word("features." + feature, feature),
                "player", target.getName());
        if (sender.equals(target)) {
            m().send(sender, on ? "essentials.toggle.on" : "essentials.toggle.off", vars);
        } else {
            m().send(sender, on ? "essentials.toggle.other-on" : "essentials.toggle.other-off", vars);
            m().send(target, on ? "essentials.toggle.on" : "essentials.toggle.off", vars);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && god.contains(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && god.contains(player.getUniqueId())
                && event.getFoodLevel() < player.getFoodLevel()) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ speed

    private void speed(CommandSender sender, String[] args) {
        if (args.length == 0) {
            usage(sender, "/speed <1-10> [player]   or   /speed <walk|fly> <1-10> [player]");
            return;
        }
        Boolean flyOverride = null;
        int valueIndex = 0;
        if (args[0].equalsIgnoreCase("walk") || args[0].equalsIgnoreCase("fly")) {
            flyOverride = args[0].equalsIgnoreCase("fly");
            valueIndex = 1;
        }
        if (args.length <= valueIndex) {
            usage(sender, "/speed <walk|fly> <1-10> [player]");
            return;
        }
        double value;
        try {
            value = Double.parseDouble(args[valueIndex]);
        } catch (NumberFormatException ex) {
            m().send(sender, "essentials.speed.invalid");
            return;
        }
        if (value < 1 || value > 10) {
            m().send(sender, "essentials.speed.invalid");
            return;
        }
        Player target = targetOrSelf(sender, args, valueIndex + 1, "speed.others");
        if (target == null) {
            return;
        }
        boolean fly = flyOverride != null ? flyOverride : target.isFlying();
        float real = (float) (fly ? scale(value, 0.1) : scale(value, 0.2));
        if (fly) {
            target.setFlySpeed(real);
        } else {
            target.setWalkSpeed(real);
        }
        Map<String, String> vars = Messages.vars("type", m().raw(fly ? "essentials.speed.fly" : "essentials.speed.walk"),
                "value", trim(value), "player", target.getName());
        m().send(sender, sender.equals(target) ? "essentials.speed.set" : "essentials.speed.other", vars);
        if (!sender.equals(target)) {
            m().send(target, "essentials.speed.set", vars);
        }
    }

    /** 1 is the vanilla default speed, 10 is the maximum (1.0). */
    private static double scale(double value, double vanilla) {
        return ((value - 1.0) / 9.0) * (1.0 - vanilla) + vanilla;
    }

    private static String trim(double value) {
        return value == Math.rint(value) ? String.valueOf((int) value) : String.format(Locale.ROOT, "%.1f", value);
    }

    // ------------------------------------------------------------------ heal and feed

    private void restore(CommandSender sender, String[] args, boolean heal) {
        Player target = targetOrSelf(sender, args, 0, (heal ? "heal" : "feed") + ".others");
        if (target == null) {
            return;
        }
        if (heal) {
            AttributeInstance max = target.getAttribute(Attribute.MAX_HEALTH);
            target.setHealth(max == null ? 20.0 : max.getValue());
            target.setFireTicks(0);
        }
        target.setFoodLevel(20);
        target.setSaturation(20f);
        String key = heal ? "essentials.heal." : "essentials.feed.";
        Map<String, String> vars = Messages.vars("player", target.getName());
        m().send(sender, sender.equals(target) ? key + "self" : key + "other", vars);
        if (!sender.equals(target)) {
            m().send(target, key + "self", vars);
        }
    }

    // ------------------------------------------------------------------ containers

    private void workbench(CommandSender sender) {
        Player player = self(sender);
        if (player != null) {
            player.openWorkbench(null, true);
        }
    }

    private void enderchest(CommandSender sender, String[] args) {
        Player viewer = self(sender);
        if (viewer == null) {
            return;
        }
        if (args.length == 0) {
            viewer.openInventory(viewer.getEnderChest());
            return;
        }
        if (!has(viewer, "enderchest.others")) {
            m().send(viewer, "no-permission", Messages.vars("permission", BASE + "enderchest.others"));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            m().send(viewer, "essentials.open.offline", Messages.vars("player", args[0]));
            return;
        }
        viewer.openInventory(target.getEnderChest());
    }

    private void invsee(CommandSender sender, String[] args) {
        Player viewer = self(sender);
        if (viewer == null) {
            return;
        }
        if (args.length == 0) {
            usage(sender, "/invsee <player>");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            m().send(viewer, "essentials.open.offline", Messages.vars("player", args[0]));
            return;
        }
        if (target.equals(viewer)) {
            m().send(viewer, "essentials.open.self-error");
            return;
        }
        if (target.hasPermission(BASE + "invsee.exempt")) {
            m().send(viewer, "essentials.open.protected");
            return;
        }
        viewer.openInventory(target.getInventory());
    }

    /** Without renderfrost.essentials.invsee.modify an opened player inventory is view only. */
    @EventHandler(ignoreCancelled = true)
    public void onInvClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player viewer && isForeignInventory(viewer, event.getView().getTopInventory())
                && !viewer.hasPermission(BASE + "invsee.modify")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInvDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player viewer && isForeignInventory(viewer, event.getView().getTopInventory())
                && !viewer.hasPermission(BASE + "invsee.modify")) {
            event.setCancelled(true);
        }
    }

    private static boolean isForeignInventory(Player viewer, org.bukkit.inventory.Inventory top) {
        return top instanceof PlayerInventory && top.getHolder() instanceof Player owner && !owner.equals(viewer);
    }

    // ------------------------------------------------------------------ hat and repair

    private void hat(CommandSender sender) {
        Player player = self(sender);
        if (player == null) {
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            m().send(player, "essentials.hat.empty");
            return;
        }
        ItemStack previous = player.getInventory().getHelmet();
        player.getInventory().setHelmet(hand.clone());
        player.getInventory().setItemInMainHand(previous);
        m().send(player, "essentials.hat.done");
    }

    private void repair(CommandSender sender, String[] args) {
        Player player = self(sender);
        if (player == null) {
            return;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("all")) {
            if (!has(player, "repair.all")) {
                m().send(player, "no-permission", Messages.vars("permission", BASE + "repair.all"));
                return;
            }
            int count = 0;
            List<ItemStack> items = new ArrayList<>(List.of(player.getInventory().getContents()));
            items.addAll(List.of(player.getInventory().getArmorContents()));
            for (ItemStack item : items) {
                if (fix(item)) {
                    count++;
                }
            }
            m().send(player, count == 0 ? "essentials.repair.none" : "essentials.repair.all",
                    Messages.vars("count", String.valueOf(count)));
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (!fix(hand)) {
            m().send(player, "essentials.repair.none");
            return;
        }
        m().send(player, "essentials.repair.done", Messages.vars("item", prettify(hand.getType().name())));
    }

    private static boolean fix(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof Damageable damageable && damageable.hasDamage()) {
            damageable.setDamage(0);
            item.setItemMeta(meta);
            return true;
        }
        return false;
    }

    private static String prettify(String enumName) {
        StringBuilder sb = new StringBuilder();
        for (String part : enumName.toLowerCase(Locale.ROOT).split("_")) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ ping and seen

    private void ping(CommandSender sender, String[] args) {
        Player target = targetOrSelf(sender, args, 0, "ping.others");
        if (target != null) {
            m().send(sender, "essentials.ping",
                    Messages.vars("player", target.getName(), "ping", String.valueOf(target.getPing())));
        }
    }

    private void seen(CommandSender sender, String[] args) {
        if (args.length == 0) {
            usage(sender, "/seen <player>");
            return;
        }
        plugin.profiles().resolve(args[0]).thenAcceptAsync(found -> {
            if (found.isEmpty()) {
                m().send(sender, "essentials.seen.never", Messages.vars("player", args[0]));
                return;
            }
            Player online = Bukkit.getPlayer(found.get().uuid());
            if (online != null) {
                long since = System.currentTimeMillis() - joinedAt.getOrDefault(online.getUniqueId(), System.currentTimeMillis());
                m().send(sender, "essentials.seen.online",
                        Messages.vars("player", online.getName(), "time", m().duration(since)));
                return;
            }
            long last = Bukkit.getOfflinePlayer(found.get().uuid()).getLastSeen();
            if (last <= 0) {
                m().send(sender, "essentials.seen.never", Messages.vars("player", found.get().name()));
                return;
            }
            m().send(sender, "essentials.seen.offline", Messages.vars("player", found.get().name(),
                    "time", m().duration(System.currentTimeMillis() - last), "date", m().date(last)));
        }, plugin.mainThread());
    }

    // ------------------------------------------------------------------ broadcast, time, weather

    private void broadcast(CommandSender sender, String[] args) {
        if (args.length == 0) {
            usage(sender, "/broadcast <message>");
            return;
        }
        Component body = m().parse(Text.join(args, 0));
        Bukkit.broadcast(m().render(m().raw("essentials.broadcast.format"), Map.of(), Map.of("message", body)));
    }

    private void time(CommandSender sender, String name, String[] args) {
        String choice = name.equals("time") ? (args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "") : name;
        if (choice.equals("set") && args.length > 1) {
            choice = args[1].toLowerCase(Locale.ROOT);
        }
        long ticks;
        switch (choice) {
            case "day" -> ticks = 1000;
            case "noon" -> ticks = 6000;
            case "night" -> ticks = 13000;
            case "midnight" -> ticks = 18000;
            default -> {
                try {
                    ticks = Long.parseLong(choice);
                } catch (NumberFormatException ex) {
                    usage(sender, "/time <day|noon|night|midnight|ticks>");
                    return;
                }
            }
        }
        List<World> worlds = sender instanceof Player p ? List.of(p.getWorld()) : Bukkit.getWorlds();
        for (World world : worlds) {
            world.setTime(ticks);
        }
        m().send(sender, "essentials.time.set", Messages.vars("time", choice));
    }

    private void weather(CommandSender sender, String name, String[] args) {
        String choice = name.equals("weather") ? (args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "") : name;
        int seconds = 600;
        int durationIndex = name.equals("weather") ? 1 : 0;
        if (args.length > durationIndex) {
            try {
                seconds = Math.max(1, Integer.parseInt(args[durationIndex]));
            } catch (NumberFormatException ignored) {
                // keep the default duration
            }
        }
        World world = sender instanceof Player p ? p.getWorld() : Bukkit.getWorlds().get(0);
        switch (choice) {
            case "clear", "sun" -> {
                world.setStorm(false);
                world.setThundering(false);
                world.setClearWeatherDuration(seconds * 20);
                choice = "clear";
            }
            case "rain" -> {
                world.setStorm(true);
                world.setThundering(false);
                world.setWeatherDuration(seconds * 20);
            }
            case "thunder" -> {
                world.setStorm(true);
                world.setThundering(true);
                world.setThunderDuration(seconds * 20);
                world.setWeatherDuration(seconds * 20);
            }
            default -> {
                usage(sender, "/weather <clear|rain|thunder> [seconds]");
                return;
            }
        }
        m().send(sender, "essentials.weather.set", Messages.vars("weather", choice));
    }

    // ------------------------------------------------------------------ join and quit

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        joinedAt.put(player.getUniqueId(), System.currentTimeMillis());
        if (!plugin.getConfig().getBoolean("essentials.join-messages.enabled", true)) {
            return;
        }
        if (player.hasPermission(BASE + "silentjoin")) {
            event.joinMessage(null);
            return;
        }
        boolean first = !player.hasPlayedBefore();
        String key = first && plugin.getConfig().getBoolean("essentials.join-messages.first-join", true)
                ? "essentials.join.first" : "essentials.join.format";
        event.joinMessage(m().render(m().raw(key), Messages.vars("player", player.getName(),
                "count", String.valueOf(first ? Bukkit.getOfflinePlayers().length + 1 : 0))));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        joinedAt.remove(player.getUniqueId());
        god.remove(player.getUniqueId());
        if (!plugin.getConfig().getBoolean("essentials.join-messages.enabled", true)) {
            return;
        }
        if (player.hasPermission(BASE + "silentjoin")) {
            event.quitMessage(null);
            return;
        }
        event.quitMessage(m().render(m().raw("essentials.join.quit"), Messages.vars("player", player.getName())));
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        String current = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> options = new ArrayList<>();
        switch (name) {
            case "gamemode" -> {
                if (args.length == 1) {
                    options.addAll(MODES);
                } else if (args.length == 2) {
                    options.addAll(online());
                }
            }
            case "gmc", "gms", "gma", "gmsp", "fly", "god", "heal", "feed", "ping", "invsee", "seen", "enderchest" -> {
                if (args.length == 1) {
                    options.addAll(online());
                }
            }
            case "speed" -> {
                if (args.length == 1) {
                    options.addAll(List.of("walk", "fly", "1", "2", "5", "10"));
                } else if (args.length == 2) {
                    options.addAll(List.of("1", "2", "5", "10"));
                }
            }
            case "time" -> {
                if (args.length == 1) {
                    options.addAll(List.of("day", "noon", "night", "midnight"));
                }
            }
            case "weather" -> {
                if (args.length == 1) {
                    options.addAll(List.of("clear", "rain", "thunder"));
                }
            }
            case "repair" -> {
                if (args.length == 1) {
                    options.add("all");
                }
            }
            default -> {
            }
        }
        List<String> out = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(current)) {
                out.add(option);
            }
        }
        return out;
    }

    private List<String> online() {
        List<String> names = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            names.add(p.getName());
        }
        return names;
    }
}

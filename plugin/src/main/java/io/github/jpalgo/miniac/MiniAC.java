package io.github.jpalgo.miniac;

import io.github.jpalgo.miniac.core.ViolationLevels;
import io.github.jpalgo.miniac.core.Violation;
import io.netty.channel.Channel;
import io.netty.channel.ChannelPipeline;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;

/**
 * MiniAC - an experimental, educational server-side anti-cheat for Paper 1.21.
 * <p>
 * This class wires everything together: it registers the Bukkit checks, attaches a {@link PacketGuard}
 * to every player's connection, collects violations and turns them into alerts and (optionally) kicks.
 * It never bans anybody.
 */
public class MiniAC extends JavaPlugin implements Listener {
    public static final String PREFIX = "§8[§cMiniAC§8] ";
    /** First client version (1.21.2) that sends a tick-end packet. */
    private static final int PROTOCOL_1_21_2 = 768;
    private static final BlockFace[] FACES = {BlockFace.DOWN, BlockFace.UP, BlockFace.NORTH,
            BlockFace.SOUTH, BlockFace.WEST, BlockFace.EAST};

    private final Map<UUID, PlayerData> data = new HashMap<>();
    private final Map<UUID, PacketGuard> guards = new ConcurrentHashMap<>();
    /** Enabled checks - also read from the network thread. */
    private volatile Set<String> activeChecks = Set.of();
    private WebChecks webChecks;
    private BukkitTask decayTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getConfig().options().copyDefaults(true); // add newly introduced checks to an old config
        saveConfig();
        refreshActive();

        Bukkit.getPluginManager().registerEvents(this, this);
        MovementChecks movement = new MovementChecks(this);
        Bukkit.getPluginManager().registerEvents(movement, this);
        Bukkit.getPluginManager().registerEvents(new CombatChecks(this), this);
        webChecks = new WebChecks(this);
        Bukkit.getScheduler().runTaskTimer(this, movement::tickHover, 1L, 1L);
        Bukkit.getScheduler().runTaskTimer(this, this::tickGuards, 1L, 1L);
        startDecay();
        for (Player p : Bukkit.getOnlinePlayers()) {
            data(p);
            inject(p);
        }
        getLogger().info("MiniAC enabled.");
    }

    @Override
    public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) uninject(p);
        guards.clear();
    }

    /** (Re)starts the VL decay timer with the period from the config; called on enable and on /mac reload. */
    private void startDecay() {
        if (decayTask != null) decayTask.cancel();
        long period = Math.max(1, getConfig().getInt("vl-decay-seconds", 10)) * 20L;
        decayTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (PlayerData d : data.values()) d.vl.decay();
        }, period, period);
    }

    public PlayerData data(Player p) {
        return data.computeIfAbsent(p.getUniqueId(), u -> {
            PlayerData d = new PlayerData();
            d.lastGood = p.getLocation().clone();
            d.lastTeleport = System.currentTimeMillis() + 2500; // give chunks time to load after joining
            d.alerts = getConfig().getBoolean("alerts-on-join", true);
            return d;
        });
    }

    public boolean enabled(String check) {
        return getConfig().getBoolean("checks." + check + ".enabled", true);
    }

    /** Like {@link #enabled}, but safe to call from the network thread. */
    public boolean isActive(String check) {
        return activeChecks.contains(check);
    }

    private void refreshActive() {
        Set<String> set = new HashSet<>();
        ConfigurationSection cs = getConfig().getConfigurationSection("checks");
        if (cs != null) {
            for (String key : cs.getKeys(false)) {
                if (enabled(key)) set.add(key);
            }
        }
        activeChecks = Set.copyOf(set);
    }

    /** Records a violation, sends the alert and kicks when the check's threshold is reached. */
    public void flag(Player p, String check, String detail) {
        if (p.hasPermission("miniac.bypass")) return;
        PlayerData d = data(p);
        double vl = d.vl.add(check);

        String msg = PREFIX + "§f" + p.getName() + " §7failed §c" + check + " §8(§7" + detail + "§8) §cx" + (int) vl;
        Bukkit.getConsoleSender().sendMessage(msg);
        for (Player admin : Bukkit.getOnlinePlayers()) {
            if (admin.hasPermission("miniac.alerts") && data(admin).alerts) admin.sendMessage(msg);
        }

        int kickVl = getConfig().getInt("checks." + check + ".kick-vl", 0);
        if (getConfig().getBoolean("kick-enabled", true) && ViolationLevels.reachesThreshold(vl, kickVl)) {
            d.vl.clear();
            p.kick(LegacyComponentSerializer.legacyAmpersand()
                    .deserialize(getConfig().getString("kick-message", "&cMiniAC").replace("%check%", check)));
            Bukkit.broadcast(PREFIX + "§c" + p.getName() + " §7was kicked for §c" + check, "miniac.alerts");
        }
    }

    // =====================================================================
    //  Packet analysis
    // =====================================================================

    private void inject(Player p) {
        try {
            ServerPlayer sp = ((CraftPlayer) p).getHandle();
            Channel channel = sp.connection.connection.channel;
            int protocol = clientProtocol(p);
            boolean nativeTicks = protocol < 0 || protocol >= PROTOCOL_1_21_2;
            PacketGuard guard = new PacketGuard(this, p.getUniqueId(), p.getEntityId(), nativeTicks,
                    p.getInventory().getHeldItemSlot());
            guards.put(p.getUniqueId(), guard);
            channel.eventLoop().execute(() -> {
                ChannelPipeline pipeline = channel.pipeline();
                if (pipeline.get(PacketGuard.NAME) != null) pipeline.remove(PacketGuard.NAME);
                if (pipeline.get("packet_handler") != null) pipeline.addBefore("packet_handler", PacketGuard.NAME, guard);
                else pipeline.addLast(PacketGuard.NAME, guard);
            });
            getLogger().info(p.getName() + ": " + (nativeTicks
                    ? "client 1.21.2+ (exact ticks)"
                    : "older client via ViaVersion (protocol " + protocol + ", ticks inferred from packet timing)"));
        } catch (Throwable t) {
            getLogger().warning("Could not attach packet analysis for " + p.getName() + ": " + t);
        }
    }

    private void uninject(Player p) {
        guards.remove(p.getUniqueId());
        try {
            Channel channel = ((CraftPlayer) p).getHandle().connection.connection.channel;
            channel.eventLoop().execute(() -> {
                if (channel.pipeline().get(PacketGuard.NAME) != null) channel.pipeline().remove(PacketGuard.NAME);
            });
        } catch (Throwable ignored) {
            // the connection is already gone
        }
    }

    /** Client protocol version according to ViaVersion (-1 = no ViaVersion, i.e. the server's own version). */
    private static int clientProtocol(Player p) {
        try {
            Class<?> via = Class.forName("com.viaversion.viaversion.api.Via");
            Object api = via.getMethod("getAPI").invoke(null);
            Class<?> apiClass = Class.forName("com.viaversion.viaversion.api.ViaAPI");
            return (Integer) apiClass.getMethod("getPlayerVersion", UUID.class).invoke(api, p.getUniqueId());
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Every tick: hands the network thread the player state it cannot see itself. */
    private void tickGuards() {
        long nowNs = System.nanoTime();
        long nowMs = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            PacketGuard g = guards.get(p.getUniqueId());
            if (g == null) continue;
            PlayerData d = data(p);
            GameMode gm = p.getGameMode();
            g.skipChecks = gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR
                    || p.hasPermission("miniac.bypass") || p.isDead();
            g.inVehicle = p.isInsideVehicle();
            g.eyeHeight = p.getEyeHeight();
            if (movementExempt(p, d, nowMs)) g.exemptMoveUntil = nowNs + 1_000_000_000L;
            webChecks.process(p, d, g);
        }
    }

    /** Situations in which a player can legitimately accelerate without pressing movement keys. */
    private boolean movementExempt(Player p, PlayerData d, long now) {
        if (p.isInsideVehicle() || p.isGliding() || p.isRiptiding() || p.isFlying() || p.getAllowFlight()
                || p.hasPotionEffect(PotionEffectType.LEVITATION)
                || now - d.lastVelocity < 1500 || now - d.lastTeleport < 1000) {
            return true;
        }
        BoundingBox box = p.getBoundingBox();
        if (Collisions.touchesSpecial(p.getWorld(), box.clone().expand(0.3), true)) return true;
        for (Entity e : p.getNearbyEntities(1.0, 1.0, 1.0)) {
            if (e instanceof LivingEntity || e instanceof Vehicle) return true; // being pushed
        }
        return false;
    }

    /** Called from the network thread - everything else happens on the main thread. */
    public void violation(UUID uuid, Violation v) {
        if (!isEnabled()) return;
        Bukkit.getScheduler().runTask(this, () -> {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline()) applyViolation(p, v);
        });
    }

    private void applyViolation(Player p, Violation v) {
        String detail = resolveCheck(p, v);
        World w = p.getWorld();

        // ---- undo the effects on the client (the server never executed the dropped action) ----
        for (int[] b : v.blocks) {
            Block clicked = w.getBlockAt(b[0], b[1], b[2]);
            p.sendBlockChange(clicked.getLocation(), clicked.getBlockData());
            if (b[3] >= 0 && b[3] < FACES.length) {
                Block placed = clicked.getRelative(FACES[b[3]]);
                p.sendBlockChange(placed.getLocation(), placed.getBlockData());
            }
        }
        if (!v.acks.isEmpty()) {
            ServerPlayer sp = ((CraftPlayer) p).getHandle();
            for (int seq : v.acks) sp.connection.send(new ClientboundBlockChangedAckPacket(seq));
        }
        if (v.resyncInventory || !v.blocks.isEmpty()) p.updateInventory();
        if (v.closeInventory) p.closeInventory();
        if (v.setback != null && getConfig().getBoolean("setback", true)) {
            Location now = p.getLocation();
            Location back = new Location(w, v.setback[0], v.setback[1], v.setback[2], now.getYaw(), now.getPitch());
            if (back.distanceSquared(now) < 100) p.teleport(back);
        }

        if (enabled(v.check)) flag(p, v.check, detail);
    }

    /** Names the exact check (shield-break vs. killaura, scaffold vs. autotrap) from the world state. */
    private String resolveCheck(Player p, Violation v) {
        String detail = v.detail;
        switch (v.kind) {
            case SILENT_SWITCH -> {
                if (!v.attackIds.isEmpty()) {
                    ItemStack item = v.switchSlot >= 0 ? p.getInventory().getItem(v.switchSlot) : null;
                    Entity target = entityById(p.getWorld(), v.attackIds.get(0));
                    boolean shield = target instanceof HumanEntity h && h.isBlocking();
                    if (isAxe(item)) {
                        v.check = "shieldbreaker";
                        detail += shield ? " - axe against a blocking player" : " - axe";
                    } else {
                        v.check = "killaura";
                        detail += " - automatic weapon switch";
                    }
                } else if (!v.blocks.isEmpty()) {
                    v.check = placeCheck(p, v.blocks);
                    detail += " - block placement";
                }
            }
            case ACTION_AND_CLICK -> {
                if (v.offhandClick) {
                    v.check = "autototem";
                } else if (v.swapMenuSlot >= 0 && !v.attackIds.isEmpty()
                        && isAxe(p.getInventory().getItem(menuToInventory(v.swapMenuSlot)))) {
                    v.check = "shieldbreaker";
                    detail += " - axe from the inventory";
                }
            }
            case PLACE -> v.check = placeCheck(p, v.blocks);
            default -> {
            }
        }
        return detail;
    }

    /** Autotrap places blocks around another player, scaffold places them under oneself. */
    private String placeCheck(Player p, List<int[]> blocks) {
        for (int[] b : blocks) {
            if (b[3] < 0 || b[3] >= FACES.length) continue;
            Block placed = p.getWorld().getBlockAt(b[0], b[1], b[2]).getRelative(FACES[b[3]]);
            BoundingBox area = new BoundingBox(placed.getX() - 1.5, placed.getY() - 2, placed.getZ() - 1.5,
                    placed.getX() + 2.5, placed.getY() + 1, placed.getZ() + 2.5);
            for (Player other : p.getWorld().getPlayers()) {
                if (other != p && other.getBoundingBox().overlaps(area)) return "autotrap";
            }
        }
        return "scaffold";
    }

    private static Entity entityById(World w, int id) {
        net.minecraft.world.entity.Entity e = ((CraftWorld) w).getHandle().getEntity(id);
        return e == null ? null : e.getBukkitEntity();
    }

    private static boolean isAxe(ItemStack item) {
        return item != null && item.getType().name().endsWith("_AXE");
    }

    /** Slot number in the player's inventory menu -> index in PlayerInventory. */
    private static int menuToInventory(int menuSlot) {
        if (menuSlot >= 36 && menuSlot <= 44) return menuSlot - 36;
        if (menuSlot == 45) return 40;
        return menuSlot;
    }

    // =====================================================================

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        data(e.getPlayer());
        inject(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        data.remove(e.getPlayer().getUniqueId());
        guards.remove(e.getPlayer().getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "help";
        switch (sub) {
            case "alerts" -> {
                if (!(sender instanceof Player p)) return msg(sender, "Players only.");
                PlayerData d = data(p);
                d.alerts = !d.alerts;
                return msg(sender, "Alerts: " + (d.alerts ? "§aon" : "§coff"));
            }
            case "vl" -> {
                Player t = target(sender, args);
                if (t == null) return msg(sender, "Player not found.");
                PacketGuard g = guards.get(t.getUniqueId());
                String client = g == null ? "§cno packet analysis" : g.nativeTicks ? "1.21.2+" : "older (ViaVersion)";
                msg(sender, t.getName() + " §8- §7client: §f" + client);
                ViolationLevels levels = data(t).vl;
                if (levels.isEmpty()) return msg(sender, "§ano violations");
                StringBuilder sb = new StringBuilder("Violations:");
                levels.snapshot().forEach((k, v) -> sb.append(" §c").append(k).append("§7=").append(String.format("%.0f", v)));
                return msg(sender, sb.toString());
            }
            case "reset" -> {
                Player t = target(sender, args);
                if (t == null) return msg(sender, "Player not found.");
                data(t).vl.clear();
                return msg(sender, "Cleared the violation levels of " + t.getName());
            }
            case "toggle" -> {
                if (args.length < 2) return msg(sender, "Usage: /mac toggle <check>");
                String path = "checks." + args[1].toLowerCase(Locale.ROOT) + ".enabled";
                if (!getConfig().contains(path)) return msg(sender, "No such check.");
                boolean now = !getConfig().getBoolean(path);
                getConfig().set(path, now);
                saveConfig();
                refreshActive();
                return msg(sender, args[1] + ": " + (now ? "§aenabled" : "§cdisabled"));
            }
            case "reload" -> {
                reloadConfig();
                refreshActive();
                startDecay(); // pick up a changed vl-decay-seconds
                return msg(sender, "Config reloaded.");
            }
            default -> {
                msg(sender, "§f/mac alerts §7- toggle your alerts");
                msg(sender, "§f/mac vl [player] §7- show violations and client version");
                msg(sender, "§f/mac reset [player] §7- clear violations");
                msg(sender, "§f/mac toggle <check> §7- enable / disable a check");
                return msg(sender, "§f/mac reload §7- reload the config");
            }
        }
    }

    private Player target(CommandSender sender, String[] args) {
        if (args.length > 1) return Bukkit.getPlayerExact(args[1]);
        return sender instanceof Player p ? p : null;
    }

    private boolean msg(CommandSender s, String m) {
        s.sendMessage(PREFIX + "§7" + m);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return filter(List.of("alerts", "vl", "reset", "toggle", "reload"), args[0]);
        if (args.length == 2 && args[0].equalsIgnoreCase("toggle")) {
            return filter(new ArrayList<>(getConfig().getConfigurationSection("checks").getKeys(false)), args[1]);
        }
        return null;
    }

    private List<String> filter(List<String> list, String prefix) {
        return list.stream().filter(s -> s.startsWith(prefix.toLowerCase(Locale.ROOT))).toList();
    }
}

package com.velorise.simplemap.paper;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Minimal Paper / Spigot / Purpur / Folia companion plugin for Velorise Simple Map.
 * Sends the 2-byte {@code simplemap:sync_config} payload so server owners can enforce
 * {@code caveMapMode} (including separate Nether/ceiling-dimension and per-world policies)
 * without installing the client/server mod.
 */
public final class SimpleMapPaperPlugin extends JavaPlugin implements Listener, PluginMessageListener {
    public static final String SYNC_CONFIG_CHANNEL = "simplemap:sync_config";
    public static final String WORLD_IDENTITY_CHANNEL = "simplemap:world_identity";
    public static final String SAFE_TELEPORT_CHANNEL = "simplemap:safe_teleport_request";
    private static final String BYPASS_PERMISSION = "simplemap.cave.bypass";
    private static final String TELEPORT_PERMISSION = "simplemap.teleport";
    private static final int MAX_COORD = 30_000_000;

    private static final int MODE_INHERIT = -1;
    private static final int MODE_OFF = 0;
    private static final int MODE_AUTO = 1;
    private static final int MODE_ON = 2;

    private volatile int caveMapMode = MODE_OFF;
    private volatile int netherCaveMode = MODE_AUTO;
    private volatile Map<String, Integer> worldOverrides = Collections.emptyMap();
    private volatile String worldId = "";

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadPolicyFromConfig();
        this.worldId = loadOrCreateWorldId();

        getServer().getMessenger().registerOutgoingPluginChannel(this, SYNC_CONFIG_CHANNEL);
        getServer().getMessenger().registerOutgoingPluginChannel(this, WORLD_IDENTITY_CHANNEL);
        getServer().getMessenger().registerIncomingPluginChannel(this, SAFE_TELEPORT_CHANNEL, this);
        getServer().getPluginManager().registerEvents(this, this);

        PluginCommand cmd = getCommand("simplemap");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }

        syncAllOnlinePlayers();
        getLogger().info("SimpleMapPaper enabled (cave-map-mode=" + modeToName(caveMapMode)
                + ", nether-cave-mode=" + modeToName(netherCaveMode) + ").");
    }

    @Override
    public void onDisable() {
        getServer().getMessenger().unregisterOutgoingPluginChannel(this, SYNC_CONFIG_CHANNEL);
        getServer().getMessenger().unregisterOutgoingPluginChannel(this, WORLD_IDENTITY_CHANNEL);
        getServer().getMessenger().unregisterIncomingPluginChannel(this, SAFE_TELEPORT_CHANNEL, this);
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!SAFE_TELEPORT_CHANNEL.equals(channel) || player == null || message == null) {
            return;
        }
        if (!player.isOp() && !player.hasPermission(TELEPORT_PERMISSION)) {
            player.sendMessage("§c[SimpleMap] Teleport requires operator or simplemap.teleport permission.");
            return;
        }
        try {
            ByteBuffer buf = ByteBuffer.wrap(message);
            int strLen = readVarInt(buf);
            if (strLen < 0 || strLen > 128 || buf.remaining() < strLen + 8) {
                return;
            }
            byte[] strBytes = new byte[strLen];
            buf.get(strBytes);
            String dimStr = new String(strBytes, StandardCharsets.UTF_8);
            int x = Math.max(-MAX_COORD, Math.min(MAX_COORD, buf.getInt()));
            int z = Math.max(-MAX_COORD, Math.min(MAX_COORD, buf.getInt()));

            World targetWorld = resolveWorld(player, dimStr);
            if (targetWorld == null) {
                player.sendMessage("§c[SimpleMap] Invalid target dimension: " + dimStr);
                return;
            }

            targetWorld.getChunkAt(x >> 4, z >> 4);
            Location safe = findSafeLocation(targetWorld, x, z, player.getLocation().getYaw(), player.getLocation().getPitch());
            if (safe == null) {
                player.sendMessage("§c[SimpleMap] Could not find a safe landing spot near " + x + ", " + z + ".");
                return;
            }
            player.setFallDistance(0.0f);
            player.teleport(safe);
        } catch (Exception ex) {
            getLogger().warning("Failed to handle safe teleport request for " + player.getName() + ": " + ex.getMessage());
        }
    }

    private static int readVarInt(ByteBuffer buf) {
        int numRead = 0;
        int result = 0;
        byte read;
        do {
            if (!buf.hasRemaining()) throw new IllegalArgumentException("Truncated VarInt");
            read = buf.get();
            int value = (read & 0x7F);
            result |= (value << (7 * numRead));
            numRead++;
            if (numRead > 5) throw new IllegalArgumentException("VarInt too big");
        } while ((read & 0x80) != 0);
        return result;
    }

    private static World resolveWorld(Player player, String dimStr) {
        if (dimStr == null || dimStr.isBlank()) return player.getWorld();
        String norm = dimStr.trim().toLowerCase(Locale.ROOT);
        for (World w : Bukkit.getWorlds()) {
            try {
                if (w.getKey().toString().equalsIgnoreCase(norm)) return w;
            } catch (NoSuchMethodError ignored) {
            }
            if (w.getName().equalsIgnoreCase(norm)) return w;
        }
        if ("minecraft:overworld".equals(norm)) {
            for (World w : Bukkit.getWorlds()) {
                if (w.getEnvironment() == World.Environment.NORMAL) return w;
            }
        } else if ("minecraft:the_nether".equals(norm)) {
            for (World w : Bukkit.getWorlds()) {
                if (w.getEnvironment() == World.Environment.NETHER) return w;
            }
        } else if ("minecraft:the_end".equals(norm)) {
            for (World w : Bukkit.getWorlds()) {
                if (w.getEnvironment() == World.Environment.THE_END) return w;
            }
        }
        return null;
    }

    private static Location findSafeLocation(World world, int centerX, int centerZ, float yaw, float pitch) {
        boolean nether = world.getEnvironment() == World.Environment.NETHER || isCeilingDimension(world);
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight() - 2;
        int startY = nether ? Math.min(124, maxY) : maxY;
        int endY = nether ? Math.max(32, minY + 1) : minY + 1;
        Location waterFallback = null;

        for (int r = 0; r <= 8; r++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = centerX + dx;
                    int z = centerZ + dz;
                    world.getChunkAt(x >> 4, z >> 4);
                    for (int y = startY; y >= endY; y--) {
                        Block below = world.getBlockAt(x, y - 1, z);
                        Material belowType = below.getType();
                        if (belowType == Material.WATER) {
                            if (waterFallback == null) {
                                Block a1 = world.getBlockAt(x, y, z);
                                Block a2 = world.getBlockAt(x, y + 1, z);
                                if (isSafePassable(a1.getType()) && isSafePassable(a2.getType())) {
                                    waterFallback = new Location(world, x + 0.5, y, z + 0.5, yaw, pitch);
                                }
                            }
                            continue;
                        }
                        if (!belowType.isSolid() || isHazard(belowType)) continue;
                        Block feet = world.getBlockAt(x, y, z);
                        Block head = world.getBlockAt(x, y + 1, z);
                        if (!isSafePassable(feet.getType()) || !isSafePassable(head.getType())) continue;
                        return new Location(world, x + 0.5, y, z + 0.5, yaw, pitch);
                    }
                }
            }
        }
        if (waterFallback != null) return waterFallback;
        int fallbackY = nether ? 65 : (world.getEnvironment() == World.Environment.THE_END ? 80 : 100);
        return new Location(world, centerX + 0.5, fallbackY, centerZ + 0.5, yaw, pitch);
    }

    private static boolean isSafePassable(Material mat) {
        return !mat.isSolid() && mat != Material.LAVA && mat != Material.WATER && !isHazard(mat);
    }

    private static boolean isHazard(Material mat) {
        return mat == Material.LAVA
                || mat == Material.FIRE
                || mat == Material.SOUL_FIRE
                || mat == Material.MAGMA_BLOCK
                || mat == Material.CAMPFIRE
                || mat == Material.SOUL_CAMPFIRE
                || mat == Material.CACTUS
                || mat == Material.SWEET_BERRY_BUSH
                || mat == Material.WITHER_ROSE
                || mat == Material.POWDER_SNOW;
    }

    @EventHandler
    public void onChannelRegister(PlayerRegisterChannelEvent event) {
        if (SYNC_CONFIG_CHANNEL.equals(event.getChannel())) {
            sendPolicy(event.getPlayer());
        } else if (WORLD_IDENTITY_CHANNEL.equals(event.getChannel())) {
            sendWorldIdentity(event.getPlayer());
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (player.getListeningPluginChannels().contains(SYNC_CONFIG_CHANNEL)) {
            sendPolicy(player);
        }
        if (player.getListeningPluginChannels().contains(WORLD_IDENTITY_CHANNEL)) {
            sendWorldIdentity(player);
        }
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (player.getListeningPluginChannels().contains(SYNC_CONFIG_CHANNEL)) {
            sendPolicy(player);
        }
    }

    @EventHandler
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (player.getListeningPluginChannels().contains(SYNC_CONFIG_CHANNEL)) {
            World targetWorld = event.getRespawnLocation() != null
                    ? event.getRespawnLocation().getWorld() : player.getWorld();
            sendPolicy(player, targetWorld);
        }
    }

    private void loadPolicyFromConfig() {
        reloadConfig();
        String raw = getConfig().getString("cave-map-mode", "off");
        int parsed = parseMode(raw, false);
        if (parsed < 0) {
            getLogger().warning("Invalid cave-map-mode '" + raw + "' in config.yml; falling back to 'off'.");
            parsed = MODE_OFF;
        }
        this.caveMapMode = parsed;

        String rawNether = getConfig().getString("nether-cave-mode", "auto");
        int parsedNether = parseMode(rawNether, true);
        if (parsedNether < MODE_INHERIT) {
            getLogger().warning("Invalid nether-cave-mode '" + rawNether + "' in config.yml; falling back to 'auto'.");
            parsedNether = MODE_AUTO;
        }
        this.netherCaveMode = parsedNether;

        Map<String, Integer> overrides = new HashMap<>();
        ConfigurationSection worldsSection = getConfig().getConfigurationSection("worlds");
        if (worldsSection != null) {
            for (String worldName : worldsSection.getKeys(false)) {
                String worldRaw = worldsSection.getString(worldName, "");
                int worldMode = parseMode(worldRaw, false);
                if (worldMode >= 0) {
                    overrides.put(worldName.toLowerCase(Locale.ROOT), worldMode);
                } else {
                    getLogger().warning("Invalid worlds." + worldName + " value '" + worldRaw + "' in config.yml; ignored.");
                }
            }
        }
        this.worldOverrides = Collections.unmodifiableMap(overrides);
    }

    private int resolveEffectiveMode(Player player, World world) {
        if (player.hasPermission(BYPASS_PERMISSION)) {
            return MODE_ON;
        }
        if (world != null) {
            Integer override = worldOverrides.get(world.getName().toLowerCase(Locale.ROOT));
            if (override != null) {
                return override;
            }
            if (netherCaveMode != MODE_INHERIT && isCeilingDimension(world)) {
                return netherCaveMode;
            }
        }
        return caveMapMode;
    }

    private static boolean isCeilingDimension(World world) {
        if (world.getEnvironment() == World.Environment.NETHER) {
            return true;
        }
        try {
            return world.hasCeiling();
        } catch (NoSuchMethodError ignored) {
            return false;
        }
    }

    private void sendPolicy(Player player) {
        sendPolicy(player, player.getWorld());
    }

    private void sendPolicy(Player player, World world) {
        int effectiveMode = resolveEffectiveMode(player, world);
        // Wire format matches SyncConfigPayload.STREAM_CODEC:
        // byte[0] = requireMapBook (always false on Paper since Map Book is a mod item)
        // byte[1] = caveMapMode (0 = OFF, 1 = AUTO, 2 = ON)
        byte[] payload = new byte[] { 0, (byte) effectiveMode };
        player.sendPluginMessage(this, SYNC_CONFIG_CHANNEL, payload);
    }

    private String loadOrCreateWorldId() {
        String configured = getConfig().getString("world-id", "");
        if (configured != null) {
            String trimmed = configured.trim();
            if (trimmed.matches("[a-zA-Z0-9_-]{8,64}")) {
                return trimmed;
            }
        }
        java.io.File idFile = new java.io.File(getDataFolder(), "world_id.txt");
        try {
            if (idFile.isFile()) {
                String existing = java.nio.file.Files.readString(idFile.toPath(), StandardCharsets.UTF_8).trim();
                if (existing.matches("[a-zA-Z0-9_-]{8,64}")) {
                    return existing;
                }
            }
            java.nio.file.Files.createDirectories(getDataFolder().toPath());
            String generated = java.util.UUID.randomUUID().toString();
            java.nio.file.Files.writeString(idFile.toPath(), generated, StandardCharsets.UTF_8);
            return generated;
        } catch (Exception ex) {
            getLogger().warning("Could not persist world_id.txt: " + ex.getMessage());
            return "";
        }
    }

    private void sendWorldIdentity(Player player) {
        if (worldId == null || worldId.isEmpty()) return;
        byte[] utf = worldId.getBytes(StandardCharsets.UTF_8);
        if (utf.length > 64) return;
        ByteBuffer buf = ByteBuffer.allocate(5 + utf.length);
        int value = utf.length;
        while ((value & ~0x7F) != 0) {
            buf.put((byte) ((value & 0x7F) | 0x80));
            value >>>= 7;
        }
        buf.put((byte) value);
        buf.put(utf);
        byte[] out = new byte[buf.position()];
        buf.flip();
        buf.get(out);
        player.sendPluginMessage(this, WORLD_IDENTITY_CHANNEL, out);
    }

    private int syncAllOnlinePlayers() {
        int synced = 0;
        for (Player player : getServer().getOnlinePlayers()) {
            boolean sent = false;
            if (player.getListeningPluginChannels().contains(SYNC_CONFIG_CHANNEL)) {
                sendPolicy(player);
                sent = true;
            }
            if (player.getListeningPluginChannels().contains(WORLD_IDENTITY_CHANNEL)) {
                sendWorldIdentity(player);
                sent = true;
            }
            if (sent) {
                synced++;
            }
        }
        return synced;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || "status".equalsIgnoreCase(args[0])) {
            int listeners = 0;
            for (Player player : getServer().getOnlinePlayers()) {
                if (player.getListeningPluginChannels().contains(SYNC_CONFIG_CHANNEL)) {
                    listeners++;
                }
            }
            sender.sendMessage("§a[SimpleMap] §fGlobal cave-map-mode: §e" + modeToName(caveMapMode)
                    + " §f| Nether/ceiling: §e" + modeToName(netherCaveMode)
                    + " §7(" + listeners + " online Simple Map client(s) synced)");
            return true;
        }

        if ("reload".equalsIgnoreCase(args[0])) {
            loadPolicyFromConfig();
            int synced = syncAllOnlinePlayers();
            sender.sendMessage("§a[SimpleMap] §fReloaded config (cave-map-mode=§e"
                    + modeToName(caveMapMode) + "§f, nether-cave-mode=§e"
                    + modeToName(netherCaveMode) + "§f), synced §e" + synced + "§f client(s).");
            return true;
        }

        if ("cave".equalsIgnoreCase(args[0])) {
            if (args.length < 2) {
                sender.sendMessage("§cUsage: /" + label + " cave <off|auto|on>");
                return true;
            }
            int parsed = parseMode(args[1], false);
            if (parsed < 0) {
                sender.sendMessage("§cInvalid mode '" + args[1] + "'. Use: off, auto, or on.");
                return true;
            }
            this.caveMapMode = parsed;
            getConfig().set("cave-map-mode", modeToName(parsed));
            saveConfig();
            int synced = syncAllOnlinePlayers();
            sender.sendMessage("§a[SimpleMap] §fSet cave-map-mode to §e" + modeToName(parsed)
                    + "§f and synced §e" + synced + "§f client(s).");
            return true;
        }

        if ("nether".equalsIgnoreCase(args[0])) {
            if (args.length < 2) {
                sender.sendMessage("§cUsage: /" + label + " nether <off|auto|on|inherit>");
                return true;
            }
            int parsed = parseMode(args[1], true);
            if (parsed < MODE_INHERIT) {
                sender.sendMessage("§cInvalid mode '" + args[1] + "'. Use: off, auto, on, or inherit.");
                return true;
            }
            this.netherCaveMode = parsed;
            getConfig().set("nether-cave-mode", modeToName(parsed));
            saveConfig();
            int synced = syncAllOnlinePlayers();
            sender.sendMessage("§a[SimpleMap] §fSet nether-cave-mode to §e" + modeToName(parsed)
                    + "§f and synced §e" + synced + "§f client(s).");
            return true;
        }

        sender.sendMessage("§cUsage: /" + label + " <status|cave <off|auto|on>|nether <off|auto|on|inherit>|reload>");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return filterPrefix(Arrays.asList("status", "cave", "nether", "reload"), args[0]);
        }
        if (args.length == 2 && "cave".equalsIgnoreCase(args[0])) {
            return filterPrefix(Arrays.asList("off", "auto", "on"), args[1]);
        }
        if (args.length == 2 && "nether".equalsIgnoreCase(args[0])) {
            return filterPrefix(Arrays.asList("off", "auto", "on", "inherit"), args[1]);
        }
        return Collections.emptyList();
    }

    private static List<String> filterPrefix(List<String> options, String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(opt -> opt.startsWith(lower)).toList();
    }

    private static int parseMode(String raw, boolean allowInherit) {
        if (raw == null) return -2;
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (allowInherit && ("inherit".equals(normalized) || "default".equals(normalized))) {
            return MODE_INHERIT;
        }
        return switch (normalized) {
            case "0", "off", "false", "disabled" -> MODE_OFF;
            case "1", "auto" -> MODE_AUTO;
            case "2", "on", "true", "full" -> MODE_ON;
            default -> -2;
        };
    }

    private static String modeToName(int mode) {
        return switch (mode) {
            case MODE_INHERIT -> "inherit";
            case MODE_AUTO -> "auto";
            case MODE_ON -> "on";
            default -> "off";
        };
    }
}

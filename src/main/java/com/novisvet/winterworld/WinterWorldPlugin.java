package com.novisvet.winterworld;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.Snowman;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Standalone Paper 26.2 plugin for true vanilla winter snowfall across all Overworld chunks,
 * automatic snow coverage in newly loaded/unloaded chunks, and permanent non-melting snow.
 */
public class WinterWorldPlugin extends JavaPlugin implements Listener, TabCompleter {

    private record ChunkRef(String worldName, int x, int z) {}
    private record SnowmanAnger(UUID targetPlayerId, long expiresAtMillis) {}

    private NamespacedKey winterizedKey;
    private NamespacedKey snowResetKey;
    private NamespacedKey saltedColsKey;
    private NamespacedKey reagentItemKey;
    private NamespacedKey reagentRecipeKey;
    private final Queue<ChunkRef> chunkQueue = new ArrayDeque<>();
    private final Set<ChunkRef> queuedSet = new HashSet<>();
    private final Map<UUID, SnowmanAnger> angrySnowmen = new HashMap<>();
    private final Random random = new Random();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getConfig().addDefault("enabled", true);
        getConfig().addDefault("convert-biomes-to-snowy", true);
        getConfig().addDefault("cover-surface-on-chunk-load", true);
        getConfig().addDefault("prevent-snow-melt", true);
        getConfig().addDefault("snow-accumulate-during-storm", true);
        getConfig().addDefault("max-snow-layers", 3);
        getConfig().addDefault("vary-snow-layers", true);
        getConfig().addDefault("rare-drift-max-layers", 3);
        getConfig().addDefault("snowball-damage.enabled", true);
        getConfig().addDefault("snowball-damage.default", 1.0);
        getConfig().addDefault("snowball-damage.snowman", 0.5);
        getConfig().addDefault("snowman-pack-aggro.enabled", true);
        getConfig().addDefault("snowman-pack-aggro.alert-radius", 32.0);
        getConfig().addDefault("snowman-pack-aggro.anger-duration-seconds", 30);
        getConfig().addDefault("snowman-pack-aggro.max-chase-distance", 48.0);
        getConfig().addDefault("snowman-pack-aggro.speed-multiplier", 1.35);
        getConfig().addDefault("storm-snow-attempts-per-second", 4);
        getConfig().addDefault("reagent-radius", 2);
        getConfig().addDefault("reagent-duration-game-days", 7);
        getConfig().addDefault("chunks-per-tick", 1);
        getConfig().addDefault("frequent-snowfall.enabled", true);
        getConfig().addDefault("frequent-snowfall.eternal", true);
        getConfig().addDefault("frequent-snowfall.max-clear-seconds", 180);
        getConfig().addDefault("frequent-snowfall.min-snow-seconds", 240);
        getConfig().addDefault("frequent-snowfall.max-snow-seconds", 420);
        getConfig().addDefault("indoor-snow-drift.enabled", true);
        getConfig().addDefault("indoor-snow-drift.max-depth", 3);
        getConfig().addDefault("indoor-snow-drift.max-layers", 3);
        getConfig().addDefault("indoor-snow-drift.attempts-per-second", 6);
        getConfig().options().copyDefaults(true);
        saveConfig();

        winterizedKey = new NamespacedKey(this, "winterized_v1");
        snowResetKey = new NamespacedKey(this, "snow_reset_v3");
        saltedColsKey = new NamespacedKey(this, "salted_cols_v2");
        reagentItemKey = new NamespacedKey(this, "road_reagent");
        reagentRecipeKey = new NamespacedKey(this, "road_reagent_recipe");
        registerReagentRecipe();

        Bukkit.getPluginManager().registerEvents(this, this);
        if (getCommand("winterworld") != null) {
            getCommand("winterworld").setExecutor(this);
            getCommand("winterworld").setTabCompleter(this);
        }

        // Queue already loaded Overworld chunks smoothly
        for (World world : Bukkit.getWorlds()) {
            if (world.getEnvironment() != World.Environment.NORMAL) continue;
            for (Chunk chunk : world.getLoadedChunks()) {
                enqueueIfNeeded(chunk);
            }
        }

        // Process chunk queue every tick for fast snow reset without lag
        Bukkit.getScheduler().runTaskTimer(this, this::processChunkQueue, 10L, 1L);

        // Gentle snow settling during active vanilla storms (every 1s)
        Bukkit.getScheduler().runTaskTimer(this, this::tickStormSnowSettling, 40L, 20L);

        // Keep clear-weather gaps short so snowfall happens frequently
        Bukkit.getScheduler().runTaskTimer(this, this::tickFrequentSnowfall, 100L, 200L);

        // Maintain zombified-piglin-style snowman pack aggro
        Bukkit.getScheduler().runTaskTimer(this, this::tickAngrySnowmen, 10L, 10L);

        getLogger().info("WinterWorldPlugin v1.0.0 enabled! Vanilla winter snowfall & non-melting snow active.");
    }

    // --- Pure Static Helpers (Unit-Testable) ---

    public static String mapBiomeKeyToSnowyKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) return "snowy_plains";
        String key = rawKey.trim().toLowerCase(Locale.ROOT);
        if (key.contains(":")) key = key.substring(key.indexOf(':') + 1);
        if (key.equals("snowy_plains") || key.equals("snowy_taiga") || key.equals("snowy_beach")
                || key.equals("snowy_slopes") || key.equals("frozen_peaks") || key.equals("jagged_peaks")
                || key.equals("grove") || key.equals("ice_spikes")
                || key.equals("frozen_river") || key.equals("frozen_ocean")) {
            return key;
        }
        if (key.contains("river")) return "frozen_river";
        if (key.contains("ocean")) return "frozen_ocean";
        if (key.contains("beach") || key.contains("shore")) return "snowy_beach";
        if (key.contains("peak") || key.contains("mountain") || key.contains("hill") || key.contains("slope")) {
            return "snowy_slopes";
        }
        if (key.contains("forest") || key.contains("taiga") || key.contains("jungle") || key.contains("grove") || key.contains("swamp")) {
            return "snowy_taiga";
        }
        return "snowy_plains";
    }

    public static Biome mapToSnowyBiome(Biome biome) {
        if (biome == null) return Biome.SNOWY_PLAINS;
        String currentKey = biome.getKey().getKey();
        String targetKey = mapBiomeKeyToSnowyKey(currentKey);
        if (targetKey.equals(currentKey)) return biome;
        return switch (targetKey) {
            case "frozen_river" -> Biome.FROZEN_RIVER;
            case "frozen_ocean" -> Biome.FROZEN_OCEAN;
            case "snowy_beach" -> Biome.SNOWY_BEACH;
            case "snowy_slopes" -> Biome.SNOWY_SLOPES;
            case "snowy_taiga" -> Biome.SNOWY_TAIGA;
            default -> Biome.SNOWY_PLAINS;
        };
    }

    public static boolean canPlaceSnowOnName(String name, boolean solid, boolean occluding) {
        if (name == null) return false;
        if (!solid || !occluding) {
            return name.endsWith("_LEAVES");
        }
        if (name.equals("ICE") || name.equals("PACKED_ICE") || name.equals("BLUE_ICE")
                || name.equals("FROSTED_ICE") || name.equals("FARMLAND")
                || name.equals("DIRT_PATH") || name.equals("BARRIER")
                || name.equals("MAGMA_BLOCK") || name.equals("CAMPFIRE")
                || name.equals("SOUL_CAMPFIRE")) {
            return false;
        }
        if (name.endsWith("_SLAB") || name.endsWith("_STAIRS") || name.endsWith("_FENCE")
                || name.endsWith("_WALL") || name.endsWith("_GLASS") || name.endsWith("_CARPET")
                || name.endsWith("_BED") || name.endsWith("_DOOR") || name.endsWith("_TRAPDOOR")
                || name.contains("CHEST") || name.contains("SHULKER") || name.contains("FURNACE")
                || name.contains("RAIL") || name.contains("TORCH") || name.contains("LANTERN")) {
            return false;
        }
        return true;
    }

    public static boolean canPlaceSnowOn(Material ground) {
        if (ground == null) return false;
        return canPlaceSnowOnName(ground.name(), ground.isSolid(), ground.isOccluding());
    }

    public static boolean isProtectedFromMelt(Material mat) {
        return mat == Material.SNOW || mat == Material.SNOW_BLOCK || mat == Material.ICE;
    }

    public static boolean isSnowClearedByReagent(Material mat) {
        return mat == Material.SNOW || mat == Material.SNOW_BLOCK;
    }

    public static boolean isSurfaceSnowToReset(Material mat) {
        return mat == Material.SNOW || mat == Material.SNOW_BLOCK;
    }

    public static double computeSnowballDamage(double baseDamage, boolean shooterIsSnowman, double defaultDamage, double snowmanDamage) {
        double target = shooterIsSnowman ? snowmanDamage : defaultDamage;
        return Math.max(baseDamage, Math.max(0.0, target));
    }

    public static boolean canProvokeSnowmanPack(boolean packAggroEnabled, GameMode attackerMode) {
        return packAggroEnabled && (attackerMode == GameMode.SURVIVAL || attackerMode == GameMode.ADVENTURE);
    }

    public static boolean isWithinSnowmanAlertRadius(double distanceSquared, double alertRadius) {
        return alertRadius > 0.0 && distanceSquared >= 0.0 && distanceSquared <= alertRadius * alertRadius;
    }

    public static long computeSnowmanAngerExpiryMillis(long nowMillis, int durationSeconds) {
        long seconds = Math.max(1, durationSeconds);
        return nowMillis + seconds * 1000L;
    }

    public static boolean shouldKeepSnowmanAnger(
            long nowMillis,
            long expiresAtMillis,
            boolean targetOnline,
            boolean targetAlive,
            GameMode targetMode,
            boolean sameWorld,
            double distanceSquared,
            double maxChaseDistance) {
        if (nowMillis >= expiresAtMillis) return false;
        if (!targetOnline || !targetAlive || !sameWorld) return false;
        if (targetMode != GameMode.SURVIVAL && targetMode != GameMode.ADVENTURE) return false;
        return maxChaseDistance > 0.0
                && distanceSquared >= 0.0
                && distanceSquared <= maxChaseDistance * maxChaseDistance;
    }

    public static boolean isFriendlySnowmanSnowball(boolean shooterIsSnowman, boolean victimIsSnowman) {
        return shooterIsSnowman && victimIsSnowman;
    }

    public static double clampSnowmanChaseSpeed(double configuredSpeed) {
        if (Double.isNaN(configuredSpeed) || Double.isInfinite(configuredSpeed)) return 1.35;
        return Math.max(1.0, Math.min(2.0, configuredSpeed));
    }

    public static boolean isTreeCanopyBlockName(String name) {
        return name != null && name.endsWith("_LEAVES");
    }

    public static boolean canStackSnowOnName(String supportName) {
        if (supportName == null) return false;
        return !supportName.endsWith("_LEAVES")
                && !supportName.endsWith("_LOG")
                && !supportName.endsWith("_WOOD");
    }

    public static boolean isNaturalDriftGround(String name) {
        if (name == null) return false;
        return switch (name) {
            case "GRASS_BLOCK", "DIRT", "COARSE_DIRT", "PODZOL", "ROOTED_DIRT",
                    "SAND", "RED_SAND", "GRAVEL", "STONE", "ANDESITE", "DIORITE", "GRANITE", "DEEPSLATE" -> true;
            default -> false;
        };
    }

    public static boolean isRareDriftSpot(int worldX, int worldZ) {
        long cx = Math.floorDiv(worldX, 2);
        long cz = Math.floorDiv(worldZ, 2);
        long h = (cx * 341873128712L) ^ (cz * 132897987541L);
        h ^= (h >>> 33);
        h *= 0xff51afd7ed558ccdL;
        h ^= (h >>> 33);
        return Math.floorMod(h, 100) < 2;
    }

    public static int variedMaxSnowLayers(int baseMaxLayers, int worldX, int worldZ) {
        if (baseMaxLayers <= 0) return 0;
        int base = Math.max(1, Math.min(8, baseMaxLayers));
        if (base == 1) return 1;
        long h = (worldX * 341873128712L) ^ (worldZ * 132897987541L);
        h ^= (h >>> 33);
        h *= 0xff51afd7ed558ccdL;
        h ^= (h >>> 33);
        h *= 0xc4ceb9fe1a85ec53L;
        h ^= (h >>> 33);
        return 1 + (int) Math.floorMod(h, base);
    }

    public static int effectiveMaxSnowLayers(
            int baseMaxLayers,
            int rareDriftMaxLayers,
            int worldX,
            int worldZ,
            String supportBlockName) {
        return effectiveMaxSnowLayers(baseMaxLayers, rareDriftMaxLayers, worldX, worldZ, supportBlockName, false);
    }

    public static int effectiveMaxSnowLayers(
            int baseMaxLayers,
            int rareDriftMaxLayers,
            int worldX,
            int worldZ,
            String supportBlockName,
            boolean varyLayers) {
        if (baseMaxLayers <= 0) return 0;
        int base = Math.max(1, Math.min(8, baseMaxLayers));
        int rare = Math.max(base, Math.min(8, rareDriftMaxLayers));
        if (rare > base && isNaturalDriftGround(supportBlockName) && isRareDriftSpot(worldX, worldZ)) {
            return rare;
        }
        return varyLayers ? variedMaxSnowLayers(base, worldX, worldZ) : base;
    }

    public static boolean shouldRefreshChunkAfterBiomeChange(boolean biomesChanged, boolean hasSeeingPlayers) {
        return biomesChanged && hasSeeingPlayers;
    }

    public static boolean shouldShortenClearWeather(
            boolean enabled,
            boolean frequentSnowEnabled,
            boolean hasStorm,
            int currentWeatherTicks,
            int maxClearTicks) {
        return enabled && frequentSnowEnabled && !hasStorm && maxClearTicks > 0 && currentWeatherTicks > maxClearTicks;
    }

    public static int computeSnowDurationTicks(int minSnowSeconds, int maxSnowSeconds, double randomUnit) {
        int minSec = Math.max(10, minSnowSeconds);
        int maxSec = Math.max(minSec, maxSnowSeconds);
        double clamped = Math.max(0.0, Math.min(1.0, randomUnit));
        int sec = minSec + (int) Math.round((maxSec - minSec) * clamped);
        return sec * 20;
    }

    public static int nextSnowLayer(int currentLayers, int maxLayers, boolean isStormSettling) {
        if (!isStormSettling) return currentLayers;
        int cappedMax = maxLayers <= 0 ? 8 : Math.max(1, Math.min(8, maxLayers));
        if (currentLayers < cappedMax) {
            return currentLayers + 1;
        }
        return currentLayers;
    }

    public static boolean shouldConvertSnowToFullBlock(int currentLayers, int maxLayers) {
        return currentLayers >= 8 && (maxLayers <= 0 || maxLayers > 8);
    }

    public static boolean shouldForceEternalSnowfall(boolean enabled, boolean eternal, boolean hasStorm) {
        return enabled && eternal && !hasStorm;
    }

    public static final long TICKS_PER_GAME_DAY = 24_000L;

    public static long computeReagentExpiryTick(long currentFullTime, int gameDays) {
        long days = Math.max(1, gameDays);
        return currentFullTime + days * TICKS_PER_GAME_DAY;
    }

    public static int packChunkColumn(int worldX, int worldZ) {
        int dx = Math.floorMod(worldX, 16);
        int dz = Math.floorMod(worldZ, 16);
        return (dx & 0xF) | ((dz & 0xF) << 4);
    }

    public static boolean isColumnSalted(long[] saltedCols, int worldX, int worldZ, long currentFullTime) {
        if (saltedCols == null || saltedCols.length == 0) return false;
        long targetCol = packChunkColumn(worldX, worldZ) & 0xFFL;
        for (long entry : saltedCols) {
            if ((entry & 0xFFL) == targetCol) {
                long expiresAt = entry >>> 8;
                return expiresAt > currentFullTime;
            }
        }
        return false;
    }

    public static long[] upsertSaltedColumn(long[] saltedCols, int worldX, int worldZ, long expiresAt, long currentFullTime) {
        long targetCol = packChunkColumn(worldX, worldZ) & 0xFFL;
        long packed = (expiresAt << 8) | targetCol;
        int keep = 0;
        if (saltedCols != null) {
            for (long entry : saltedCols) {
                long col = entry & 0xFFL;
                long exp = entry >>> 8;
                if (col != targetCol && exp > currentFullTime) {
                    keep++;
                }
            }
        }
        long[] next = new long[keep + 1];
        int idx = 0;
        if (saltedCols != null) {
            for (long entry : saltedCols) {
                long col = entry & 0xFFL;
                long exp = entry >>> 8;
                if (col != targetCol && exp > currentFullTime) {
                    next[idx++] = entry;
                }
            }
        }
        next[idx] = packed;
        return next;
    }

    public static long[] removeSaltedColumn(long[] saltedCols, int worldX, int worldZ) {
        if (saltedCols == null || saltedCols.length == 0) return new long[0];
        long targetCol = packChunkColumn(worldX, worldZ) & 0xFFL;
        int count = 0;
        for (long entry : saltedCols) {
            if ((entry & 0xFFL) != targetCol) count++;
        }
        if (count == saltedCols.length) return saltedCols;
        long[] next = new long[count];
        int idx = 0;
        for (long entry : saltedCols) {
            if ((entry & 0xFFL) != targetCol) next[idx++] = entry;
        }
        return next;
    }

    public static int maxIndoorDriftLayers(int distanceFromOpenSky, int maxDepth, int maxLayers) {
        if (distanceFromOpenSky <= 0 || maxDepth <= 0 || maxLayers <= 0 || distanceFromOpenSky > maxDepth) {
            return 0;
        }
        int tapered = maxDepth - distanceFromOpenSky + 1;
        return Math.max(1, Math.min(Math.min(8, maxLayers), tapered));
    }

    public static boolean isWindPassableType(String materialName, boolean isOpenable, boolean isOpen, int snowLayers) {
        if (materialName == null) return false;
        if ("AIR".equals(materialName) || "CAVE_AIR".equals(materialName) || "VOID_AIR".equals(materialName)) {
            return true;
        }
        if ("SNOW".equals(materialName)) {
            return snowLayers <= 4;
        }
        return isOpenable && isOpen;
    }

    public static double indoorDriftChance(int distanceFromOpenSky, int maxDepth) {
        if (distanceFromOpenSky <= 0 || maxDepth <= 0 || distanceFromOpenSky > maxDepth) {
            return 0.0;
        }
        return switch (distanceFromOpenSky) {
            case 1 -> 1.0;
            case 2 -> 0.55;
            case 3 -> 0.25;
            default -> 0.15;
        };
    }

    // --- Anti-Snow Reagent ---

    public ItemStack createReagentItem(int amount) {
        ItemStack item = new ItemStack(Material.SUGAR, Math.max(1, Math.min(64, amount)));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName("§b§lДорожный реагент");
            meta.setLore(List.of(
                    "§7ПКМ по земле или снегу — растапливает снег",
                    "§7в радиусе 2 блоков (5×5) и защищает",
                    "§7от нового снега на 1 игровую неделю.",
                    "§8Shift+ПКМ снежком по земле — снять защиту"
            ));
            meta.getPersistentDataContainer().set(reagentItemKey, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean isReagentItem(ItemStack item) {
        if (item == null || item.getType() != Material.SUGAR || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(reagentItemKey, PersistentDataType.BYTE);
    }

    public static boolean isValidReagentCarbon(Material mat) {
        return mat == Material.COAL || mat == Material.CHARCOAL;
    }

    public static boolean isValidReagentSand(Material mat) {
        return mat == Material.SAND || mat == Material.RED_SAND;
    }

    private void registerReagentRecipe() {
        Bukkit.removeRecipe(reagentRecipeKey);
        ShapelessRecipe recipe = new ShapelessRecipe(reagentRecipeKey, createReagentItem(8));
        recipe.addIngredient(new RecipeChoice.MaterialChoice(Material.SAND, Material.RED_SAND));
        recipe.addIngredient(Material.GRAVEL);
        recipe.addIngredient(new RecipeChoice.MaterialChoice(Material.COAL, Material.CHARCOAL));
        Bukkit.addRecipe(recipe);
    }

    private boolean isSaltedAt(World world, int x, int z) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return false;
        Chunk chunk = world.getChunkAt(x >> 4, z >> 4);
        long[] data = chunk.getPersistentDataContainer().get(saltedColsKey, PersistentDataType.LONG_ARRAY);
        return isColumnSalted(data, x, z, world.getFullTime());
    }

    private void markSaltedAt(World world, int x, int z) {
        Chunk chunk = world.getChunkAt(x >> 4, z >> 4);
        long[] data = chunk.getPersistentDataContainer().get(saltedColsKey, PersistentDataType.LONG_ARRAY);
        long now = world.getFullTime();
        int days = Math.max(1, getConfig().getInt("reagent-duration-game-days", 7));
        long expiresAt = computeReagentExpiryTick(now, days);
        long[] updated = upsertSaltedColumn(data, x, z, expiresAt, now);
        chunk.getPersistentDataContainer().set(saltedColsKey, PersistentDataType.LONG_ARRAY, updated);
    }

    private void unmarkSaltedAt(World world, int x, int z) {
        Chunk chunk = world.getChunkAt(x >> 4, z >> 4);
        long[] data = chunk.getPersistentDataContainer().get(saltedColsKey, PersistentDataType.LONG_ARRAY);
        long[] updated = removeSaltedColumn(data, x, z);
        if (updated != data) {
            chunk.getPersistentDataContainer().set(saltedColsKey, PersistentDataType.LONG_ARRAY, updated);
        }
    }

    private void clearSnowyFlag(Block block) {
        if (block.getBlockData() instanceof org.bukkit.block.data.Snowable snowable && snowable.isSnowy()) {
            snowable.setSnowy(false);
            block.setBlockData(snowable, false);
        }
    }

    // --- Event Listeners ---

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        event.getPlayer().discoverRecipe(reagentRecipeKey);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockForm(BlockFormEvent event) {
        if (!getConfig().getBoolean("enabled", true)) return;
        if (event.getNewState().getType() == Material.SNOW) {
            Block b = event.getBlock();
            if (isSaltedAt(b.getWorld(), b.getX(), b.getZ())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block clicked = event.getClickedBlock();
        if (clicked == null) return;
        Player player = event.getPlayer();
        ItemStack item = event.getItem();

        if (isReagentItem(item)) {
            event.setCancelled(true);
            World world = clicked.getWorld();
            int radius = Math.max(0, Math.min(5, getConfig().getInt("reagent-radius", 2)));
            int cx = clicked.getX();
            int cz = clicked.getZ();
            int cy = clicked.getY();
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int x = cx + dx;
                    int z = cz + dz;
                    markSaltedAt(world, x, z);
                    for (int dy = -2; dy <= 3; dy++) {
                        Block b = world.getBlockAt(x, cy + dy, z);
                        if (isSnowClearedByReagent(b.getType())) {
                            b.setType(Material.AIR, false);
                            clearSnowyFlag(b.getRelative(BlockFace.DOWN));
                        }
                    }
                    clearSnowyFlag(world.getBlockAt(x, cy, z));
                }
            }
            if (player.getGameMode() != GameMode.CREATIVE) {
                item.setAmount(item.getAmount() - 1);
            }
            world.playSound(clicked.getLocation().add(0.5, 1.0, 0.5), Sound.BLOCK_SAND_PLACE, 0.8f, 1.2f);
            world.spawnParticle(Particle.CLOUD, clicked.getLocation().add(0.5, 1.1, 0.5), 14, radius * 0.6, 0.15, radius * 0.6, 0.02);
            return;
        }

        if (player.isSneaking() && item != null && item.getType() == Material.SNOWBALL) {
            World world = clicked.getWorld();
            if (isSaltedAt(world, clicked.getX(), clicked.getZ())) {
                event.setCancelled(true);
                unmarkSaltedAt(world, clicked.getX(), clicked.getZ());
                player.sendActionBar("§b[WinterWorld] §fЗащита от снега снята в этой точке.");
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockFade(BlockFadeEvent event) {
        if (!getConfig().getBoolean("enabled", true)) return;
        if (!getConfig().getBoolean("prevent-snow-melt", true)) return;
        if (isProtectedFromMelt(event.getBlock().getType())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Snowball sb) {
            boolean isSnowmanShooter = sb.getShooter() instanceof Snowman;
            if (isFriendlySnowmanSnowball(isSnowmanShooter, event.getEntity() instanceof Snowman)) {
                event.setCancelled(true);
                return;
            }
            if (getConfig().getBoolean("snowball-damage.enabled", true)
                    && event.getEntity() instanceof LivingEntity) {
                double defaultDmg = getConfig().getDouble("snowball-damage.default", 1.0);
                double snowmanDmg = getConfig().getDouble("snowball-damage.snowman", 0.5);
                event.setDamage(computeSnowballDamage(event.getDamage(), isSnowmanShooter, defaultDmg, snowmanDmg));
            }
        }

        if (event.getEntity() instanceof Snowman victim) {
            Player attacker = resolveAttackingPlayer(event.getDamager());
            if (attacker != null && canProvokeSnowmanPack(
                    getConfig().getBoolean("snowman-pack-aggro.enabled", true),
                    attacker.getGameMode())) {
                alertSnowmanPack(victim, attacker);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityTarget(EntityTargetLivingEntityEvent event) {
        if (!(event.getEntity() instanceof Snowman snowman)) return;
        SnowmanAnger anger = angrySnowmen.get(snowman.getUniqueId());
        if (anger == null) return;
        if (event.getTarget() != null && anger.targetPlayerId().equals(event.getTarget().getUniqueId())) return;

        Player target = Bukkit.getPlayer(anger.targetPlayerId());
        double maxChase = Math.max(8.0, getConfig().getDouble("snowman-pack-aggro.max-chase-distance", 48.0));
        long now = System.currentTimeMillis();
        boolean keep = target != null && shouldKeepSnowmanAnger(
                now,
                anger.expiresAtMillis(),
                target.isOnline(),
                !target.isDead(),
                target.getGameMode(),
                target.getWorld().equals(snowman.getWorld()),
                target.getWorld().equals(snowman.getWorld())
                        ? snowman.getLocation().distanceSquared(target.getLocation())
                        : Double.MAX_VALUE,
                maxChase);
        if (keep) {
            event.setTarget(target);
        } else {
            angrySnowmen.remove(snowman.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        clearSnowmanAngerFor(event.getEntity().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        clearSnowmanAngerFor(event.getPlayer().getUniqueId());
    }

    private Player resolveAttackingPlayer(Entity damager) {
        if (damager instanceof Player player) return player;
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }

    private void alertSnowmanPack(Snowman victim, Player attacker) {
        double alertRadius = Math.max(1.0, getConfig().getDouble("snowman-pack-aggro.alert-radius", 32.0));
        int durationSeconds = Math.max(1, getConfig().getInt("snowman-pack-aggro.anger-duration-seconds", 30));
        double chaseSpeed = clampSnowmanChaseSpeed(getConfig().getDouble("snowman-pack-aggro.speed-multiplier", 1.35));
        long expiresAt = computeSnowmanAngerExpiryMillis(System.currentTimeMillis(), durationSeconds);

        var origin = victim.getLocation();
        int newlyAlerted = 0;

        if (victim.isValid() && !victim.isDead()) {
            if (enrageSnowman(victim, attacker, expiresAt, chaseSpeed)) {
                newlyAlerted++;
            }
        }
        for (Entity nearby : victim.getNearbyEntities(alertRadius, alertRadius, alertRadius)) {
            if (!(nearby instanceof Snowman ally) || !ally.isValid() || ally.isDead()) continue;
            if (!isWithinSnowmanAlertRadius(ally.getLocation().distanceSquared(origin), alertRadius)) continue;
            if (enrageSnowman(ally, attacker, expiresAt, chaseSpeed)) {
                newlyAlerted++;
            }
        }

        if (newlyAlerted > 0) {
            victim.getWorld().playSound(origin, Sound.ENTITY_SNOW_GOLEM_HURT, 1.2f, 0.7f);
        }
    }

    private boolean enrageSnowman(Snowman snowman, Player attacker, long expiresAt, double chaseSpeed) {
        SnowmanAnger prev = angrySnowmen.put(snowman.getUniqueId(), new SnowmanAnger(attacker.getUniqueId(), expiresAt));
        boolean newlyAlerted = prev == null || !prev.targetPlayerId().equals(attacker.getUniqueId());
        snowman.setTarget(attacker);
        snowman.getPathfinder().moveTo(attacker, chaseSpeed);
        if (newlyAlerted) {
            snowman.getWorld().spawnParticle(
                    Particle.ANGRY_VILLAGER,
                    snowman.getLocation().add(0.0, 1.9, 0.0),
                    4, 0.3, 0.25, 0.3, 0.0);
        }
        return newlyAlerted;
    }

    private void clearSnowmanAngerFor(UUID playerId) {
        if (angrySnowmen.isEmpty()) return;
        Iterator<Map.Entry<UUID, SnowmanAnger>> it = angrySnowmen.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, SnowmanAnger> entry = it.next();
            if (!playerId.equals(entry.getValue().targetPlayerId())) continue;
            Entity entity = Bukkit.getEntity(entry.getKey());
            if (entity instanceof Snowman snowman && snowman.getTarget() != null
                    && playerId.equals(snowman.getTarget().getUniqueId())) {
                snowman.setTarget(null);
            }
            it.remove();
        }
    }

    private void tickAngrySnowmen() {
        if (angrySnowmen.isEmpty()) return;
        if (!getConfig().getBoolean("snowman-pack-aggro.enabled", true)) {
            for (Map.Entry<UUID, SnowmanAnger> entry : angrySnowmen.entrySet()) {
                Entity entity = Bukkit.getEntity(entry.getKey());
                if (entity instanceof Snowman snowman) {
                    snowman.setTarget(null);
                }
            }
            angrySnowmen.clear();
            return;
        }

        double maxChase = Math.max(8.0, getConfig().getDouble("snowman-pack-aggro.max-chase-distance", 48.0));
        double chaseSpeed = clampSnowmanChaseSpeed(getConfig().getDouble("snowman-pack-aggro.speed-multiplier", 1.35));
        long now = System.currentTimeMillis();

        Iterator<Map.Entry<UUID, SnowmanAnger>> it = angrySnowmen.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, SnowmanAnger> entry = it.next();
            Entity entity = Bukkit.getEntity(entry.getKey());
            if (!(entity instanceof Snowman snowman) || !snowman.isValid() || snowman.isDead()) {
                it.remove();
                continue;
            }
            SnowmanAnger anger = entry.getValue();
            Player target = Bukkit.getPlayer(anger.targetPlayerId());
            boolean sameWorld = target != null && target.getWorld().equals(snowman.getWorld());
            double distSq = sameWorld ? snowman.getLocation().distanceSquared(target.getLocation()) : Double.MAX_VALUE;
            boolean keep = target != null && shouldKeepSnowmanAnger(
                    now,
                    anger.expiresAtMillis(),
                    target.isOnline(),
                    !target.isDead(),
                    target.getGameMode(),
                    sameWorld,
                    distSq,
                    maxChase);
            if (!keep) {
                if (snowman.getTarget() != null && anger.targetPlayerId().equals(snowman.getTarget().getUniqueId())) {
                    snowman.setTarget(null);
                }
                it.remove();
                continue;
            }
            if (snowman.getTarget() == null || !anger.targetPlayerId().equals(snowman.getTarget().getUniqueId())) {
                snowman.setTarget(target);
            }
            if (distSq > 64.0) {
                snowman.getPathfinder().moveTo(target, chaseSpeed);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        if (!getConfig().getBoolean("enabled", true)) return;
        if (event.getWorld().getEnvironment() != World.Environment.NORMAL) return;
        enqueueIfNeeded(event.getChunk());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onWeatherChange(WeatherChangeEvent event) {
        if (!getConfig().getBoolean("enabled", true)) return;
        if (!getConfig().getBoolean("frequent-snowfall.enabled", true)) return;
        World world = event.getWorld();
        if (world.getEnvironment() != World.Environment.NORMAL) return;

        boolean eternal = getConfig().getBoolean("frequent-snowfall.eternal", true);
        if (!event.toWeatherState()) {
            if (eternal) {
                event.setCancelled(true);
                world.setWeatherDuration(20 * 60 * 10);
                world.setThundering(false);
            }
            return;
        }

        int minSnow = getConfig().getInt("frequent-snowfall.min-snow-seconds", 240);
        int maxSnow = getConfig().getInt("frequent-snowfall.max-snow-seconds", 420);
        int ticks = eternal ? 20 * 60 * 10 : computeSnowDurationTicks(minSnow, maxSnow, random.nextDouble());
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (world.hasStorm()) {
                world.setWeatherDuration(ticks);
                world.setThundering(false);
            }
        }, 1L);
    }

    // --- Chunk Winterization Queue ---

    static final byte WINTERIZED_VERSION = 3;

    private void enqueueIfNeeded(Chunk chunk) {
        Byte ver = chunk.getPersistentDataContainer().get(winterizedKey, PersistentDataType.BYTE);
        if (ver != null && ver >= WINTERIZED_VERSION) {
            return;
        }
        ChunkRef ref = new ChunkRef(chunk.getWorld().getName(), chunk.getX(), chunk.getZ());
        if (queuedSet.add(ref)) {
            chunkQueue.add(ref);
        }
    }

    private void clearSurfaceSnowAt(World world, int x, int z) {
        int y = world.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE);
        if (y < world.getMinHeight() || y >= world.getMaxHeight()) return;
        int minY = Math.max(world.getMinHeight(), y - 64);
        for (int cy = y; cy >= minY; cy--) {
            Block b = world.getBlockAt(x, cy, z);
            Material t = b.getType();
            if (isSurfaceSnowToReset(t)) {
                b.setType(Material.AIR, false);
                continue;
            }
            if (t == Material.AIR || isTreeCanopyBlockName(t.name()) || !t.isSolid()) {
                continue;
            }
            clearSnowyFlag(b);
            break;
        }
    }

    private void processChunkQueue() {
        if (!getConfig().getBoolean("enabled", true)) return;
        int limit = Math.max(1, getConfig().getInt("chunks-per-tick", 1));
        boolean convertBiomes = getConfig().getBoolean("convert-biomes-to-snowy", true);
        boolean coverSurface = getConfig().getBoolean("cover-surface-on-chunk-load", true);

        for (int processed = 0; processed < limit && !chunkQueue.isEmpty(); processed++) {
            ChunkRef ref = chunkQueue.poll();
            if (ref == null) break;
            queuedSet.remove(ref);

            World world = Bukkit.getWorld(ref.worldName());
            if (world == null || !world.isChunkLoaded(ref.x(), ref.z())) continue;

            Chunk chunk = world.getChunkAt(ref.x(), ref.z());
            Byte ver = chunk.getPersistentDataContainer().get(winterizedKey, PersistentDataType.BYTE);
            boolean needsWinterize = ver == null || ver < WINTERIZED_VERSION;
            if (!needsWinterize) continue;

            int baseX = ref.x() << 4;
            int baseZ = ref.z() << 4;

            boolean biomesChanged = false;
            if (needsWinterize && convertBiomes) {
                int minY = Math.max(world.getMinHeight(), 0);
                int maxY = Math.min(world.getMaxHeight() - 1, 319);
                for (int dx = 0; dx < 16; dx += 4) {
                    for (int dz = 0; dz < 16; dz += 4) {
                        int wx = baseX + dx;
                        int wz = baseZ + dz;
                        for (int y = minY; y <= maxY; y += 4) {
                            Biome current = world.getBiome(wx, y, wz);
                            Biome target = mapToSnowyBiome(current);
                            if (target != current) {
                                world.setBiome(wx, y, wz, target);
                                biomesChanged = true;
                            }
                        }
                    }
                }
            }

            if (needsWinterize && coverSurface) {
                for (int dx = 0; dx < 16; dx++) {
                    for (int dz = 0; dz < 16; dz++) {
                        tryPlaceSnowAt(world, baseX + dx, baseZ + dz, false);
                    }
                }
            }

            chunk.getPersistentDataContainer().set(winterizedKey, PersistentDataType.BYTE, WINTERIZED_VERSION);

            if (shouldRefreshChunkAfterBiomeChange(biomesChanged, !world.getPlayersSeeingChunk(chunk).isEmpty())) {
                world.refreshChunk(ref.x(), ref.z());
            }
        }
    }

    private void makeSnowy(Block block) {
        if (block.getBlockData() instanceof org.bukkit.block.data.Snowable snowable && !snowable.isSnowy()) {
            snowable.setSnowy(true);
            block.setBlockData(snowable, false);
        }
    }

    private void tryGrowSnowLayer(Block snowBlock, Block support) {
        if (!canPlaceSnowOn(support.getType())) return;
        if (!canStackSnowOnName(support.getType().name())) return;
        if (!(snowBlock.getBlockData() instanceof org.bukkit.block.data.type.Snow snowData)) return;
        int baseMax = getConfig().getInt("max-snow-layers", 3);
        int rareMax = getConfig().getInt("rare-drift-max-layers", 6);
        boolean varyLayers = getConfig().getBoolean("vary-snow-layers", true);
        int maxLayers = effectiveMaxSnowLayers(
                baseMax, rareMax, snowBlock.getX(), snowBlock.getZ(), support.getType().name(), varyLayers);
        if (shouldConvertSnowToFullBlock(snowData.getLayers(), maxLayers)) {
            snowBlock.setType(Material.SNOW_BLOCK, false);
            return;
        }
        int next = nextSnowLayer(snowData.getLayers(), maxLayers, true);
        if (next > snowData.getLayers()) {
            snowData.setLayers(next);
            snowBlock.setBlockData(snowData, false);
        }
    }

    private void tryPlaceSnowOnBlock(Block ground, boolean allowLayering) {
        if (ground.getType() == Material.SNOW) {
            Block under = ground.getRelative(BlockFace.DOWN);
            makeSnowy(under);
            if (allowLayering) {
                tryGrowSnowLayer(ground, under);
            }
            return;
        }
        Block above = ground.getRelative(BlockFace.UP);
        if (above.getType() == Material.SNOW) {
            makeSnowy(ground);
            if (allowLayering) {
                tryGrowSnowLayer(above, ground);
            }
            return;
        }
        if (!canPlaceSnowOn(ground.getType())) return;
        if (above.getType() != Material.AIR) return;
        above.setType(Material.SNOW, false);
        makeSnowy(ground);
    }

    private void tryPlaceSnowAt(World world, int x, int z, boolean allowLayering) {
        if (isSaltedAt(world, x, z)) return;
        int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING);
        if (y < world.getMinHeight() || y >= world.getMaxHeight() - 1) return;
        Block ground = world.getBlockAt(x, y, z);

        boolean hitCanopy = isTreeCanopyBlockName(ground.getType().name())
                || (ground.getType() == Material.SNOW && isTreeCanopyBlockName(ground.getRelative(BlockFace.DOWN).getType().name()));

        if (hitCanopy) {
            // Keep only thin 1-layer snow on tree leaves
            tryPlaceSnowOnBlock(ground, false);
            // Let snow drift down through leaves to the ground underneath
            int minY = Math.max(world.getMinHeight(), y - 24);
            for (int cy = y - 1; cy >= minY; cy--) {
                Block b = world.getBlockAt(x, cy, z);
                Material t = b.getType();
                if (t == Material.AIR || isTreeCanopyBlockName(t.name())) {
                    continue;
                }
                tryPlaceSnowOnBlock(b, allowLayering);
                break;
            }
            return;
        }

        tryPlaceSnowOnBlock(ground, allowLayering);
    }

    private void tickFrequentSnowfall() {
        boolean enabled = getConfig().getBoolean("enabled", true);
        boolean freqEnabled = getConfig().getBoolean("frequent-snowfall.enabled", true);
        if (!enabled || !freqEnabled) return;
        boolean eternal = getConfig().getBoolean("frequent-snowfall.eternal", true);
        int maxClearSeconds = Math.max(10, getConfig().getInt("frequent-snowfall.max-clear-seconds", 180));
        int maxClearTicks = maxClearSeconds * 20;
        int minClearTicks = Math.max(20 * 10, maxClearTicks / 2);

        for (World world : Bukkit.getWorlds()) {
            if (world.getEnvironment() != World.Environment.NORMAL) continue;
            if (shouldForceEternalSnowfall(enabled, eternal, world.hasStorm())) {
                world.setStorm(true);
                world.setThundering(false);
                world.setWeatherDuration(20 * 60 * 10);
                continue;
            }
            int currentTicks = world.getWeatherDuration();
            if (shouldShortenClearWeather(enabled, freqEnabled, world.hasStorm(), currentTicks, maxClearTicks)) {
                int nextClear = minClearTicks + random.nextInt(Math.max(1, maxClearTicks - minClearTicks + 1));
                world.setWeatherDuration(nextClear);
            }
        }
    }

    private void tickStormSnowSettling() {
        if (!getConfig().getBoolean("enabled", true)) return;
        if (!getConfig().getBoolean("snow-accumulate-during-storm", true)) return;
        int attempts = Math.max(1, getConfig().getInt("storm-snow-attempts-per-second", 4));
        for (Player player : Bukkit.getOnlinePlayers()) {
            World world = player.getWorld();
            if (world.getEnvironment() != World.Environment.NORMAL || !world.hasStorm()) continue;
            int px = player.getLocation().getBlockX();
            int pz = player.getLocation().getBlockZ();
            for (int i = 0; i < attempts; i++) {
                int x = px + random.nextInt(49) - 24;
                int z = pz + random.nextInt(49) - 24;
                if (world.isChunkLoaded(x >> 4, z >> 4)) {
                    tryPlaceSnowAt(world, x, z, true);
                }
            }
            if (getConfig().getBoolean("indoor-snow-drift.enabled", true)) {
                tickIndoorSnowDriftForPlayer(player);
            }
        }
    }

    private boolean isBlockWindPassable(Block block) {
        Material type = block.getType();
        if (type == Material.SNOW && block.getBlockData() instanceof org.bukkit.block.data.type.Snow snowData) {
            return isWindPassableType("SNOW", false, false, snowData.getLayers());
        }
        if (block.getBlockData() instanceof org.bukkit.block.data.Openable openable) {
            return isWindPassableType(type.name(), true, openable.isOpen(), 0);
        }
        return isWindPassableType(type.name(), false, false, 0);
    }

    private void tickIndoorSnowDriftForPlayer(Player player) {
        World world = player.getWorld();
        int maxDepth = Math.max(1, Math.min(5, getConfig().getInt("indoor-snow-drift.max-depth", 3)));
        int maxLayers = Math.max(1, Math.min(4, getConfig().getInt("indoor-snow-drift.max-layers", 3)));
        int attempts = Math.max(1, Math.min(20, getConfig().getInt("indoor-snow-drift.attempts-per-second", 6)));

        int px = player.getLocation().getBlockX();
        int py = player.getLocation().getBlockY();
        int pz = player.getLocation().getBlockZ();

        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (int i = 0; i < attempts; i++) {
            int x = px + random.nextInt(33) - 16;
            int z = pz + random.nextInt(33) - 16;
            int y = py + random.nextInt(9) - 4;
            if (y <= world.getMinHeight() || y >= world.getMaxHeight() - 2) continue;
            if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
            if (isSaltedAt(world, x, z)) continue;

            // Must be indoors (under a roof)
            int roofY = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING);
            if (roofY <= y) continue;

            Block target = world.getBlockAt(x, y, z);
            Material targetType = target.getType();
            if (targetType != Material.AIR && targetType != Material.SNOW) continue;

            Block floor = target.getRelative(BlockFace.DOWN);
            if (!canPlaceSnowOn(floor.getType())) continue;

            int bestDist = Integer.MAX_VALUE;
            int openingDx = 0;
            int openingDz = 0;

            for (int[] d : dirs) {
                for (int step = 1; step <= maxDepth; step++) {
                    int tx = x + d[0] * step;
                    int tz = z + d[1] * step;
                    if (!world.isChunkLoaded(tx >> 4, tz >> 4)) break;

                    Block foot = world.getBlockAt(tx, y, tz);
                    Block head = world.getBlockAt(tx, y + 1, tz);
                    if (!isBlockWindPassable(foot) || !isBlockWindPassable(head)) {
                        break; // Closed door or wall blocks the wind!
                    }
                    int colTop = world.getHighestBlockYAt(tx, tz, HeightMap.MOTION_BLOCKING);
                    if (colTop <= y + 1) {
                        if (step < bestDist) {
                            bestDist = step;
                            openingDx = d[0];
                            openingDz = d[1];
                        }
                        break;
                    }
                }
            }

            if (bestDist > maxDepth) continue;

            // Gentle drifting snowflakes blowing inward from the open doorway
            world.spawnParticle(
                    Particle.SNOWFLAKE,
                    x + 0.5 + openingDx * 0.4,
                    y + 0.6 + random.nextDouble() * 0.9,
                    z + 0.5 + openingDz * 0.4,
                    2, 0.25, 0.2, 0.25, 0.01
            );

            if (random.nextDouble() > indoorDriftChance(bestDist, maxDepth)) continue;

            int cap = maxIndoorDriftLayers(bestDist, maxDepth, maxLayers);
            if (cap <= 0) continue;

            if (targetType == Material.AIR) {
                target.setType(Material.SNOW, false);
            } else if (target.getBlockData() instanceof org.bukkit.block.data.type.Snow snowData) {
                if (snowData.getLayers() < cap) {
                    snowData.setLayers(snowData.getLayers() + 1);
                    target.setBlockData(snowData, false);
                }
            }
        }
    }

    // --- Commands ---

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("winterworld.admin")) {
            sender.sendMessage("§cНет прав (нужен OP / winterworld.admin).");
            return true;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "status";
        switch (sub) {
            case "on", "вкл" -> {
                getConfig().set("enabled", true);
                saveConfig();
                sender.sendMessage("§b[WinterWorld] §aНастоящая зима включена! Снег не тает и покрывает все новые чанки.");
            }
            case "off", "выкл" -> {
                getConfig().set("enabled", false);
                saveConfig();
                sender.sendMessage("§b[WinterWorld] §cЗима выключена.");
            }
            case "snownow", "снегопад" -> {
                for (World w : Bukkit.getWorlds()) {
                    if (w.getEnvironment() == World.Environment.NORMAL) {
                        w.setStorm(true);
                        w.setWeatherDuration(20 * 60 * 10);
                    }
                }
                sender.sendMessage("§b[WinterWorld] §fЗапущен ванильный снегопад на 10 минут!");
            }
            case "reagent", "реагент", "соль" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("§cКоманда только для игрока.");
                    return true;
                }
                int amt = 16;
                if (args.length > 1) {
                    try { amt = Math.max(1, Math.min(64, Integer.parseInt(args[1]))); } catch (NumberFormatException ignored) {}
                }
                player.getInventory().addItem(createReagentItem(amt));
                sender.sendMessage("§b[WinterWorld] §fВыдан Дорожный реагент §e×" + amt + "§f (крафт: Песок + Гравий + Уголь → 8 шт.).");
            }
            default -> {
                boolean on = getConfig().getBoolean("enabled", true);
                boolean noMelt = getConfig().getBoolean("prevent-snow-melt", true);
                sender.sendMessage("§b[WinterWorld] §fСтатус: " + (on ? "§aВКЛ" : "§cВЫКЛ")
                        + " §8| §fНетающий снег: " + (noMelt ? "§aДА" : "§cНЕТ")
                        + " §8| §fОчередь чанков: §e" + chunkQueue.size());
                sender.sendMessage("§7Команды: §f/winterworld on|off|snownow|reagent|status");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            String p = args[0].toLowerCase(Locale.ROOT);
            return List.of("status", "on", "off", "snownow", "reagent").stream().filter(s -> s.startsWith(p)).toList();
        }
        return List.of();
    }
}

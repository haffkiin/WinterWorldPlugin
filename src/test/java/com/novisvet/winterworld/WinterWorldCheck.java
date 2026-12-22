package com.novisvet.winterworld;

import org.bukkit.GameMode;
import org.bukkit.Material;

public final class WinterWorldCheck {

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        // 1. Biome key mapping to vanilla snowy equivalents (for true vanilla snowfall)
        check("snowy_plains".equals(WinterWorldPlugin.mapBiomeKeyToSnowyKey("plains")), "plains -> snowy_plains");
        check("snowy_taiga".equals(WinterWorldPlugin.mapBiomeKeyToSnowyKey("forest")), "forest -> snowy_taiga");
        check("snowy_taiga".equals(WinterWorldPlugin.mapBiomeKeyToSnowyKey("taiga")), "taiga -> snowy_taiga");
        check("snowy_beach".equals(WinterWorldPlugin.mapBiomeKeyToSnowyKey("beach")), "beach -> snowy_beach");
        check("frozen_river".equals(WinterWorldPlugin.mapBiomeKeyToSnowyKey("river")), "river -> frozen_river");
        check("frozen_ocean".equals(WinterWorldPlugin.mapBiomeKeyToSnowyKey("ocean")), "ocean -> frozen_ocean");
        check("frozen_ocean".equals(WinterWorldPlugin.mapBiomeKeyToSnowyKey("deep_ocean")), "deep_ocean -> frozen_ocean");
        check("frozen_ocean".equals(WinterWorldPlugin.mapBiomeKeyToSnowyKey("deep_frozen_ocean")), "deep_frozen_ocean -> frozen_ocean (temp 0.0)");
        check("snowy_plains".equals(WinterWorldPlugin.mapBiomeKeyToSnowyKey("snowy_plains")), "already snowy stays snowy");
        check("snowy_plains".equals(WinterWorldPlugin.mapBiomeKeyToSnowyKey("desert")), "desert -> snowy_plains");

        // 1b. Chunk biome refresh & re-winterization version
        check(WinterWorldPlugin.WINTERIZED_VERSION >= 3, "bump winterized version to re-check 3D biomes");
        check(WinterWorldPlugin.shouldRefreshChunkAfterBiomeChange(true, true), "refresh chunk when biomes changed and players see it");
        check(!WinterWorldPlugin.shouldRefreshChunkAfterBiomeChange(false, true), "skip refresh when biomes unchanged");
        check(!WinterWorldPlugin.shouldRefreshChunkAfterBiomeChange(true, false), "skip refresh when no players see chunk");

        // 2. Surface snow placement safety
        check(WinterWorldPlugin.canPlaceSnowOnName("GRASS_BLOCK", true, true), "can snow on grass");
        check(WinterWorldPlugin.canPlaceSnowOnName("STONE", true, true), "can snow on stone");
        check(WinterWorldPlugin.canPlaceSnowOnName("SNOW_BLOCK", true, true), "can snow on snow block for infinite stacking");
        check(WinterWorldPlugin.canPlaceSnowOnName("OAK_LEAVES", true, false), "can snow on leaves");
        check(!WinterWorldPlugin.canPlaceSnowOnName("WATER", false, false), "never snow on water");
        check(!WinterWorldPlugin.canPlaceSnowOnName("FARMLAND", true, true), "never snow on farmland");
        check(!WinterWorldPlugin.canPlaceSnowOnName("ICE", true, true), "never snow on ice");
        check(!WinterWorldPlugin.canPlaceSnowOnName("TORCH", false, false), "never snow on torch");
        check(!WinterWorldPlugin.canPlaceSnowOnName("OAK_SLAB", true, true), "never snow on slabs");
        check(!WinterWorldPlugin.canPlaceSnowOnName("OAK_STAIRS", true, true), "never snow on stairs");

        // 3. Melt protection
        check(WinterWorldPlugin.isProtectedFromMelt(Material.SNOW), "SNOW protected from melt");
        check(WinterWorldPlugin.isProtectedFromMelt(Material.SNOW_BLOCK), "SNOW_BLOCK protected from melt");
        check(WinterWorldPlugin.isProtectedFromMelt(Material.ICE), "ICE protected from melt");
        check(!WinterWorldPlugin.isProtectedFromMelt(Material.FIRE), "FIRE not protected");

        // 4. Frequent snowfall scheduling helpers
        check(WinterWorldPlugin.shouldShortenClearWeather(true, true, false, 20 * 60 * 30, 20 * 180),
                "shorten 30m clear weather to <= 3m");
        check(!WinterWorldPlugin.shouldShortenClearWeather(true, true, false, 20 * 60, 20 * 180),
                "keep short clear weather untouched");
        check(!WinterWorldPlugin.shouldShortenClearWeather(true, true, true, 20 * 60 * 30, 20 * 180),
                "never shorten active storm");
        check(!WinterWorldPlugin.shouldShortenClearWeather(true, false, false, 20 * 60 * 30, 20 * 180),
                "respect frequent-snowfall.enabled=false");
        check(WinterWorldPlugin.computeSnowDurationTicks(240, 420, 0.0) == 240 * 20, "min snow duration");
        check(WinterWorldPlugin.computeSnowDurationTicks(240, 420, 1.0) == 420 * 20, "max snow duration");
        check(WinterWorldPlugin.computeSnowDurationTicks(300, 100, 0.5) == 300 * 20, "inverted bounds fallback");

        // 5. Snow layer accumulation
        check(WinterWorldPlugin.nextSnowLayer(1, 3, true) == 2, "1 -> 2 during storm");
        check(WinterWorldPlugin.nextSnowLayer(2, 3, true) == 3, "2 -> 3 during storm");
        check(WinterWorldPlugin.nextSnowLayer(3, 3, true) == 3, "cap at maxLayers=3");
        check(WinterWorldPlugin.nextSnowLayer(1, 3, false) == 1, "no layering on initial chunk load");
        check(WinterWorldPlugin.nextSnowLayer(2, 1, true) == 2, "never shrink existing snow");
        check(WinterWorldPlugin.nextSnowLayer(7, 12, true) == 8, "cap maxLayers at vanilla 8");
        check(WinterWorldPlugin.nextSnowLayer(1, 0, true) == 2, "0 means infinite layers (1 -> 2)");
        check(WinterWorldPlugin.nextSnowLayer(7, 0, true) == 8, "0 means infinite layers (7 -> 8)");

        // 6. Infinite snow block promotion & eternal snowfall
        check(WinterWorldPlugin.shouldConvertSnowToFullBlock(8, 0), "8 layers + infinite (0) -> SNOW_BLOCK");
        check(WinterWorldPlugin.shouldConvertSnowToFullBlock(8, 24), "8 layers + max 24 -> SNOW_BLOCK");
        check(!WinterWorldPlugin.shouldConvertSnowToFullBlock(7, 0), "7 layers not yet SNOW_BLOCK");
        check(!WinterWorldPlugin.shouldConvertSnowToFullBlock(8, 8), "8 layers with cap 8 stays SNOW");
        check(WinterWorldPlugin.shouldForceEternalSnowfall(true, true, false), "force storm when eternal=true and clear");
        check(!WinterWorldPlugin.shouldForceEternalSnowfall(true, true, true), "already snowing");
        check(!WinterWorldPlugin.shouldForceEternalSnowfall(true, false, false), "eternal=false does not force");

        // 7. Anti-snow reagent (1 game week = 7 * 24,000 ticks expiry)
        int colIdx = WinterWorldPlugin.packChunkColumn(15, 0);
        check(colIdx == (15 | (0 << 4)), "packChunkColumn(15,0)");
        int colIdx2 = WinterWorldPlugin.packChunkColumn(-1, -1);
        check(colIdx2 == (15 | (15 << 4)), "packChunkColumn handles negative world coords");
        long expiry = WinterWorldPlugin.computeReagentExpiryTick(1_000L, 7);
        check(expiry == 1_000L + 7L * 24_000L, "7 game days = 168,000 ticks");
        long[] empty = new long[0];
        long[] marked = WinterWorldPlugin.upsertSaltedColumn(empty, 3, 5, expiry, 1_000L);
        check(WinterWorldPlugin.isColumnSalted(marked, 3, 5, 50_000L), "column (3,5) is salted during week");
        check(!WinterWorldPlugin.isColumnSalted(marked, 3, 5, expiry), "column (3,5) expires at expiry tick");
        check(!WinterWorldPlugin.isColumnSalted(marked, 3, 6, 50_000L), "other column not salted");
        long[] markedAgain = WinterWorldPlugin.upsertSaltedColumn(marked, 3, 5, expiry + 24_000L, 50_000L);
        check(markedAgain.length == 1, "updating existing column keeps length 1");
        long[] pruned = WinterWorldPlugin.upsertSaltedColumn(marked, 4, 6, expiry + 100_000L, expiry + 10L);
        check(pruned.length == 1 && WinterWorldPlugin.isColumnSalted(pruned, 4, 6, expiry + 10L), "expired entries pruned on upsert");
        long[] cleared = WinterWorldPlugin.removeSaltedColumn(marked, 3, 5);
        check(!WinterWorldPlugin.isColumnSalted(cleared, 3, 5, 50_000L), "column unsalted after remove");

        // 7b. Reagent recipe accepts both COAL and CHARCOAL, SAND and RED_SAND
        check(WinterWorldPlugin.isValidReagentCarbon(Material.COAL), "COAL accepted");
        check(WinterWorldPlugin.isValidReagentCarbon(Material.CHARCOAL), "CHARCOAL accepted");
        check(!WinterWorldPlugin.isValidReagentCarbon(Material.STICK), "STICK rejected");
        check(WinterWorldPlugin.isValidReagentSand(Material.SAND), "SAND accepted");
        check(WinterWorldPlugin.isValidReagentSand(Material.RED_SAND), "RED_SAND accepted");

        // 7c. Reagent clears both SNOW and SNOW_BLOCK; trees keep thin snow and pass snow under canopy
        check(WinterWorldPlugin.isSnowClearedByReagent(Material.SNOW), "reagent clears SNOW");
        check(WinterWorldPlugin.isSnowClearedByReagent(Material.SNOW_BLOCK), "reagent clears SNOW_BLOCK");
        check(!WinterWorldPlugin.isSnowClearedByReagent(Material.GRASS_BLOCK), "reagent does not clear GRASS_BLOCK");
        check(WinterWorldPlugin.canStackSnowOnName("GRASS_BLOCK"), "can stack snow on grass");
        check(WinterWorldPlugin.canStackSnowOnName("SNOW_BLOCK"), "can stack snow on snow block");
        check(!WinterWorldPlugin.canStackSnowOnName("OAK_LEAVES"), "no thick snow / SNOW_BLOCK on leaves");
        check(!WinterWorldPlugin.canStackSnowOnName("SPRUCE_LEAVES"), "no thick snow / SNOW_BLOCK on spruce leaves");
        check(WinterWorldPlugin.isTreeCanopyBlockName("OAK_LEAVES"), "leaves are tree canopy");
        check(!WinterWorldPlugin.isTreeCanopyBlockName("OAK_PLANKS"), "planks roof is not tree canopy");

        // 8. 3-layer cap + rare natural snowdrifts
        int driftSpots = 0;
        int normalSpots = 0;
        for (int gx = 0; gx < 40; gx += 2) {
            for (int gz = 0; gz < 40; gz += 2) {
                int cap = WinterWorldPlugin.effectiveMaxSnowLayers(3, 6, gx, gz, "GRASS_BLOCK");
                check(cap == 3 || cap == 6, "cap must be 3 or 6");
                if (cap == 6) driftSpots++; else normalSpots++;
                check(WinterWorldPlugin.effectiveMaxSnowLayers(3, 6, gx, gz, "OAK_PLANKS") == 3,
                        "built blocks never get rare deep drifts");
            }
        }
        check(normalSpots > driftSpots * 10 && driftSpots > 0, "rare drifts occur rarely on natural ground");

        // 8b. Varied per-column snow layer cap (1, 2, or 3 randomly by position)
        check(WinterWorldPlugin.variedMaxSnowLayers(0, 10, 20) == 0, "0 means infinite layers");
        check(WinterWorldPlugin.variedMaxSnowLayers(1, 10, 20) == 1, "base 1 always returns 1");
        int[] counts = new int[4];
        for (int gx = -20; gx < 20; gx++) {
            for (int gz = -20; gz < 20; gz++) {
                int cap = WinterWorldPlugin.variedMaxSnowLayers(3, gx, gz);
                check(cap >= 1 && cap <= 3, "varied cap must be in 1..3");
                check(cap == WinterWorldPlugin.variedMaxSnowLayers(3, gx, gz), "varied cap must be deterministic per column");
                counts[cap]++;
            }
        }
        check(counts[1] > 350 && counts[2] > 350 && counts[3] > 350,
                "varied cap should distribute across 1, 2 and 3 layers: " + counts[1] + "/" + counts[2] + "/" + counts[3]);
        int variedSaw1 = 0, variedSaw2 = 0, variedSaw3 = 0;
        for (int gx = 0; gx < 30; gx++) {
            for (int gz = 0; gz < 30; gz++) {
                int cap = WinterWorldPlugin.effectiveMaxSnowLayers(3, 3, gx, gz, "GRASS_BLOCK", true);
                check(cap >= 1 && cap <= 3, "effective varied cap in 1..3");
                if (cap == 1) variedSaw1++;
                else if (cap == 2) variedSaw2++;
                else if (cap == 3) variedSaw3++;
                check(WinterWorldPlugin.effectiveMaxSnowLayers(3, 3, gx, gz, "OAK_PLANKS", true) >= 1
                        && WinterWorldPlugin.effectiveMaxSnowLayers(3, 3, gx, gz, "OAK_PLANKS", true) <= 3,
                        "built blocks also vary in 1..3");
            }
        }
        check(variedSaw1 > 0 && variedSaw2 > 0 && variedSaw3 > 0,
                "effectiveMaxSnowLayers with varyLayers=true produces 1, 2, and 3");

        // 9. Surface snow reset helper
        check(WinterWorldPlugin.isSurfaceSnowToReset(Material.SNOW), "reset clears SNOW");
        check(WinterWorldPlugin.isSurfaceSnowToReset(Material.SNOW_BLOCK), "reset clears SNOW_BLOCK");
        check(!WinterWorldPlugin.isSurfaceSnowToReset(Material.GRASS_BLOCK), "reset preserves GRASS_BLOCK");

        // 10. Snowball damage (players/dispensers + 0.5 for snowmen)
        check(WinterWorldPlugin.computeSnowballDamage(0.0, false, 1.0, 0.5) == 1.0, "player snowball deals 1.0");
        check(WinterWorldPlugin.computeSnowballDamage(0.0, true, 1.0, 0.5) == 0.5, "snowman snowball deals 0.5");
        check(WinterWorldPlugin.computeSnowballDamage(3.0, false, 1.0, 0.5) == 3.0, "preserve higher vanilla damage (Blaze)");

        // 8. Indoor snow drift through open doorways (tapers off gently, blocked by closed doors)
        check(WinterWorldPlugin.maxIndoorDriftLayers(1, 3, 3) == 3, "d=1 allows up to 3 layers");
        check(WinterWorldPlugin.maxIndoorDriftLayers(2, 3, 3) == 2, "d=2 tapers to 2 layers");
        check(WinterWorldPlugin.maxIndoorDriftLayers(3, 3, 3) == 1, "d=3 tapers to 1 thin layer");
        check(WinterWorldPlugin.maxIndoorDriftLayers(4, 3, 3) == 0, "d=4 beyond maxDepth gets 0");
        check(WinterWorldPlugin.maxIndoorDriftLayers(0, 3, 3) == 0, "d=0 invalid");
        check(WinterWorldPlugin.maxIndoorDriftLayers(1, 3, 2) == 2, "respects lower maxLayers cap");

        check(WinterWorldPlugin.isWindPassableType("AIR", false, false, 0), "air passes wind");
        check(WinterWorldPlugin.isWindPassableType("SNOW", false, false, 2), "thin snow passes wind");
        check(!WinterWorldPlugin.isWindPassableType("SNOW", false, false, 6), "tall snow blocks wind");
        check(WinterWorldPlugin.isWindPassableType("OAK_DOOR", true, true, 0), "open door lets snow drift in");
        check(!WinterWorldPlugin.isWindPassableType("OAK_DOOR", true, false, 0), "closed door blocks snow drift");
        check(WinterWorldPlugin.isWindPassableType("SPRUCE_FENCE_GATE", true, true, 0), "open fence gate lets snow drift in");
        check(!WinterWorldPlugin.isWindPassableType("SPRUCE_FENCE_GATE", true, false, 0), "closed fence gate blocks snow");
        check(!WinterWorldPlugin.isWindPassableType("COBBLESTONE", false, false, 0), "solid wall blocks snow");

        check(WinterWorldPlugin.indoorDriftChance(1, 3) >= 0.99, "d=1 high drift chance");
        check(WinterWorldPlugin.indoorDriftChance(2, 3) > 0.3 && WinterWorldPlugin.indoorDriftChance(2, 3) < 0.8, "d=2 medium chance");
        check(WinterWorldPlugin.indoorDriftChance(3, 3) > 0.1 && WinterWorldPlugin.indoorDriftChance(3, 3) < 0.4, "d=3 light dusting chance");
        check(WinterWorldPlugin.indoorDriftChance(4, 3) == 0.0, "d>maxDepth zero chance");

        // 11. Snowman pack aggro (like zombified piglins)
        check(WinterWorldPlugin.canProvokeSnowmanPack(true, GameMode.SURVIVAL), "survival player provokes snowman pack");
        check(WinterWorldPlugin.canProvokeSnowmanPack(true, GameMode.ADVENTURE), "adventure player provokes snowman pack");
        check(!WinterWorldPlugin.canProvokeSnowmanPack(true, GameMode.CREATIVE), "creative player does not provoke pack");
        check(!WinterWorldPlugin.canProvokeSnowmanPack(true, GameMode.SPECTATOR), "spectator does not provoke pack");
        check(!WinterWorldPlugin.canProvokeSnowmanPack(true, null), "null gamemode does not provoke pack");
        check(!WinterWorldPlugin.canProvokeSnowmanPack(false, GameMode.SURVIVAL), "respects snowman-pack-aggro.enabled=false");

        check(WinterWorldPlugin.isWithinSnowmanAlertRadius(0.0, 32.0), "same spot within alert radius");
        check(WinterWorldPlugin.isWithinSnowmanAlertRadius(32.0 * 32.0, 32.0), "exact boundary within alert radius");
        check(!WinterWorldPlugin.isWithinSnowmanAlertRadius(32.1 * 32.1, 32.0), "outside alert radius");
        check(!WinterWorldPlugin.isWithinSnowmanAlertRadius(1.0, 0.0), "zero radius alerts nobody");
        check(!WinterWorldPlugin.isWithinSnowmanAlertRadius(-1.0, 32.0), "negative distance rejected");

        check(WinterWorldPlugin.computeSnowmanAngerExpiryMillis(10_000L, 30) == 40_000L, "30s anger expiry");
        check(WinterWorldPlugin.computeSnowmanAngerExpiryMillis(10_000L, 0) == 11_000L, "min 1s anger expiry");

        check(WinterWorldPlugin.shouldKeepSnowmanAnger(15_000L, 40_000L, true, true, GameMode.SURVIVAL, true, 100.0, 48.0),
                "keep anger while active, alive, survival, in range");
        check(!WinterWorldPlugin.shouldKeepSnowmanAnger(40_000L, 40_000L, true, true, GameMode.SURVIVAL, true, 100.0, 48.0),
                "clear anger when timer expired");
        check(!WinterWorldPlugin.shouldKeepSnowmanAnger(15_000L, 40_000L, false, true, GameMode.SURVIVAL, true, 100.0, 48.0),
                "clear anger when player offline");
        check(!WinterWorldPlugin.shouldKeepSnowmanAnger(15_000L, 40_000L, true, false, GameMode.SURVIVAL, true, 100.0, 48.0),
                "clear anger when player dead");
        check(!WinterWorldPlugin.shouldKeepSnowmanAnger(15_000L, 40_000L, true, true, GameMode.CREATIVE, true, 100.0, 48.0),
                "clear anger when player switched to creative");
        check(!WinterWorldPlugin.shouldKeepSnowmanAnger(15_000L, 40_000L, true, true, GameMode.SURVIVAL, false, 100.0, 48.0),
                "clear anger when player changed world");
        check(!WinterWorldPlugin.shouldKeepSnowmanAnger(15_000L, 40_000L, true, true, GameMode.SURVIVAL, true, 49.0 * 49.0, 48.0),
                "clear anger when player escaped beyond maxChaseDistance");

        check(WinterWorldPlugin.isFriendlySnowmanSnowball(true, true), "snowman snowball hitting snowman is friendly fire");
        check(!WinterWorldPlugin.isFriendlySnowmanSnowball(true, false), "snowman snowball hitting player is hostile");
        check(!WinterWorldPlugin.isFriendlySnowmanSnowball(false, true), "player snowball hitting snowman is hostile");

        check(WinterWorldPlugin.clampSnowmanChaseSpeed(1.35) == 1.35, "normal chase speed preserved");
        check(WinterWorldPlugin.clampSnowmanChaseSpeed(0.5) == 1.0, "chase speed floor 1.0");
        check(WinterWorldPlugin.clampSnowmanChaseSpeed(5.0) == 2.0, "chase speed cap 2.0");

        System.out.println("PASS: WinterWorldPlugin biome mapping, safe snow placement, melt protection, doorway drift, and snowman pack aggro");
    }
}

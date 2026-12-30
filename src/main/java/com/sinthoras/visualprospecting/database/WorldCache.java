package com.sinthoras.visualprospecting.database;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ChunkCoordinates;

import com.sinthoras.visualprospecting.Tags;
import com.sinthoras.visualprospecting.Utils;
import com.sinthoras.visualprospecting.VP;

import gregtech.common.GTWorldgenerator;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;

public abstract class WorldCache {

    protected final Int2ObjectMap<DimensionCache> dimensions = new Int2ObjectOpenHashMap<>();
    protected File worldCache;
    private boolean isLoaded = false;
    private final IntSet dimensionsRequiringRescan = new IntOpenHashSet();

    protected abstract File getStorageDirectory();

    protected File cacheDirectory(String worldId) {
        return new File(getStorageDirectory(), worldId);
    }

    /// Where an older version kept this cache, or null if none. Read only while [#cacheDirectory] has no dimension
    /// files.
    protected File previousCacheDirectory(String worldId) {
        return null;
    }

    /// Loads the cache of `worldId` and returns whether one was found. Dimensions that need a rescan are listed by
    /// [#getDimensionsRequiringRescan].
    public boolean loadVeinCache(String worldId) {
        if (isLoaded) return true;
        isLoaded = true;
        dimensionsRequiringRescan.clear();
        worldCache = cacheDirectory(worldId);

        File source = worldCache;
        final File previous = previousCacheDirectory(worldId);
        if (previous != null && previous.isDirectory() && !hasDimensionFiles(worldCache)) {
            source = previous;
        }

        final File[] dimensionFiles = source.listFiles();
        if (dimensionFiles == null) return loadLegacyVeinCache(source);

        boolean loadedAny = false;
        boolean hasNbtCache = false;
        for (File dimensionFile : dimensionFiles) {
            final String fileName = dimensionFile.getName();
            if (!dimensionFile.isFile() || !fileName.endsWith(".dat")) {
                continue;
            }
            hasNbtCache = true;

            final NBTTagCompound dimCompound = Utils.readNBT(dimensionFile);
            if (dimCompound == null) continue;

            final int dimensionId = dimCompound.getInteger("dim");
            final DimensionCache dimension = dimensions.computeIfAbsent(dimensionId, DimensionCache::new);
            dimension.loadFromNbt(dimCompound);
            if (source != worldCache) dimension.markDirty();
            if (dimension.requiresOreRescan()) dimensionsRequiringRescan.add(dimensionId);
            loadedAny = true;
        }

        return hasNbtCache ? loadedAny : loadLegacyVeinCache(source);
    }

    private static boolean hasDimensionFiles(File directory) {
        final File[] files = directory.listFiles((dir, name) -> name.endsWith(".dat"));
        return files != null && files.length > 0;
    }

    private boolean loadLegacyVeinCache(File worldCacheDirectory) {
        File oreVeinCacheDirectory = new File(worldCacheDirectory, Tags.OREVEIN_DIR);
        File undergroundFluidCacheDirectory = new File(worldCacheDirectory, Tags.UNDERGROUNDFLUID_DIR);

        if (!oreVeinCacheDirectory.exists() && !undergroundFluidCacheDirectory.exists()) {
            return false;
        }

        final Map<Integer, ByteBuffer> oreVeinDimensionBuffers = Utils.getLegacyDimFiles(oreVeinCacheDirectory);
        final Map<Integer, ByteBuffer> undergroundFluidDimensionBuffers = Utils
                .getLegacyDimFiles(undergroundFluidCacheDirectory);
        if (!oreVeinDimensionBuffers.isEmpty() && !GTWorldgenerator.isOregenPatternVerified()) {
            VP.LOG.warn(
                    "Ore vein pattern is not confirmed, deferring legacy cache migration. After confirming the pattern "
                            + "with /gt oregenpattern set <pattern> confirm, restart the world/server.");
            return true;
        }

        final Set<Integer> dimensionsIds = new HashSet<>();
        dimensionsIds.addAll(oreVeinDimensionBuffers.keySet());
        dimensionsIds.addAll(undergroundFluidDimensionBuffers.keySet());
        dimensionsIds.addAll(dimensions.keySet());
        if (dimensionsIds.isEmpty()) {
            return false;
        }

        for (int dimensionId : dimensionsIds) {
            DimensionCache dimension = dimensions.get(dimensionId);
            if (dimension == null) {
                dimension = new DimensionCache(dimensionId);
            }
            LegacyDimensionCacheLoader.loadV0Binary(
                    dimension,
                    oreVeinDimensionBuffers.get(dimensionId),
                    undergroundFluidDimensionBuffers.get(dimensionId));
            dimension.markDirty();
            dimensions.put(dimensionId, dimension);
        }

        Utils.deleteDirectoryRecursively(oreVeinCacheDirectory);
        Utils.deleteDirectoryRecursively(undergroundFluidCacheDirectory);
        saveVeinCache();
        return true;
    }

    public void saveVeinCache() {
        for (DimensionCache dimension : dimensions.values()) {
            if (!dimension.isDirty()) continue;
            File dimFile = new File(worldCache, "DIM" + dimension.dimensionId + ".dat");
            Utils.writeNBT(dimFile, dimension.saveToNbt());
        }
    }

    /// The dimensions the last [#loadVeinCache] found to need a rescan, as an unmodifiable view.
    public IntSet getDimensionsRequiringRescan() {
        return IntSets.unmodifiable(dimensionsRequiringRescan);
    }

    public void reset() {
        dimensions.clear();
        dimensionsRequiringRescan.clear();
        isLoaded = false;
    }

    /**
     * Remove ore-vein entries across all dimensions whose source is not in {@code protectedSources}.
     */
    public void resetExcept(EnumSet<VeinSource> protectedSources) {
        for (DimensionCache dim : dimensions.values()) {
            dim.clearOreVeinsExcept(protectedSources);
        }
    }

    /// As [#resetExcept(EnumSet)], for the dimensions in `dimensionIds` only.
    public void resetExcept(IntSet dimensionIds, EnumSet<VeinSource> protectedSources) {
        for (int dimensionId : dimensionIds) {
            final DimensionCache dim = dimensions.get(dimensionId);
            if (dim != null) dim.clearOreVeinsExcept(protectedSources);
        }
    }

    /**
     * Reset some chunks. Not all, and (usually) not none - but some. Input coords are in chunk coordinates, NOT block
     * coords.
     *
     * @param dimID  The dimension ID.
     * @param startX The X coord of the starting chunk. Must be less than endX.
     * @param startZ The Z coord of the starting chunk. Must be less than endZ.
     * @param endX   The X coord of the ending chunk.
     * @param endZ   The Z coord of the ending chunk.
     */
    public void resetSome(int dimID, int startX, int startZ, int endX, int endZ) {
        resetSome(dimID, startX, startZ, endX, endZ, EnumSet.noneOf(VeinSource.class));
    }

    /**
     * Same as {@link #resetSome(int, int, int, int, int)} but preserves entries whose source is in
     * {@code protectedSources}.
     */
    public void resetSome(int dimID, int startX, int startZ, int endX, int endZ, EnumSet<VeinSource> protectedSources) {
        DimensionCache dim = dimensions.get(dimID);
        if (dim != null) {
            dim.clearOreVeins(startX, startZ, endX, endZ, protectedSources);
            isLoaded = false;
        }
    }

    public void resetSpawnChunks(ChunkCoordinates spawn, int dimID) {
        resetSpawnChunks(spawn, dimID, EnumSet.noneOf(VeinSource.class));
    }

    public void resetSpawnChunks(ChunkCoordinates spawn, int dimID, EnumSet<VeinSource> protectedSources) {
        int spawnChunkX = Utils.coordBlockToChunk(spawn.posX);
        int spawnChunkZ = Utils.coordBlockToChunk(spawn.posZ);

        int spawnChunksRadius = 8;
        int startX = spawnChunkX - spawnChunksRadius;
        int startZ = spawnChunkZ - spawnChunksRadius;
        int endX = spawnChunkX + spawnChunksRadius;
        int endZ = spawnChunkZ + spawnChunksRadius;

        resetSome(dimID, startX, startZ, endX, endZ, protectedSources);
    }

    /** Saves the dimension even if it has no veins, so a scan that found nothing is not repeated on every start. */
    public void markDimensionScanned(int dimensionId) {
        dimensions.computeIfAbsent(dimensionId, DimensionCache::new).markDirty();
    }

    protected DimensionCache.UpdateResult putOreVein(final OreVeinPosition oreVeinPosition) {
        DimensionCache dimension = dimensions.computeIfAbsent(oreVeinPosition.dimensionId, DimensionCache::new);
        return dimension.putOreVein(oreVeinPosition);
    }

    protected void toggleOreVein(int dimensionId, int chunkX, int chunkZ) {
        DimensionCache dimension = dimensions.get(dimensionId);
        if (dimension != null) {
            dimension.toggleOreVein(chunkX, chunkZ);
        }
    }

    public OreVeinPosition getOreVein(int dimensionId, int chunkX, int chunkZ) {
        DimensionCache dimension = dimensions.get(dimensionId);
        if (dimension == null) {
            return OreVeinPosition.EMPTY_VEIN;
        }
        return dimension.getOreVein(chunkX, chunkZ);
    }

    protected DimensionCache.UpdateResult putUndergroundFluids(final UndergroundFluidPosition undergroundFluid) {
        DimensionCache dimension = dimensions.computeIfAbsent(undergroundFluid.dimensionId, DimensionCache::new);
        return dimension.putUndergroundFluid(undergroundFluid);
    }

    public UndergroundFluidPosition getUndergroundFluid(int dimensionId, int chunkX, int chunkZ) {
        DimensionCache dimension = dimensions.get(dimensionId);
        if (dimension == null) {
            return UndergroundFluidPosition.NOT_PROSPECTED;
        }
        return dimension.getUndergroundFluid(chunkX, chunkZ);
    }
}

package org.shipwrights.seeice;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;

/** Kept by chunk, so that a look can ask for the server's chunks instead of walking every origin. */
public final class PendingIcebergs extends SavedData {
    private static final String ID = "seeice_pending_icebergs";
    private static final String ORIGINS = "origins";

    private final Long2ObjectOpenHashMap<LongArrayList> byChunk = new Long2ObjectOpenHashMap<>();

    static PendingIcebergs get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(PendingIcebergs::load, PendingIcebergs::new, ID);
    }

    private static PendingIcebergs load(CompoundTag tag) {
        PendingIcebergs pending = new PendingIcebergs();
        for (long origin : tag.getLongArray(ORIGINS)) pending.addQuietly(origin);
        return pending;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        LongArrayList all = new LongArrayList();
        for (LongArrayList origins : byChunk.values()) all.addAll(origins);
        tag.putLongArray(ORIGINS, all.toLongArray());
        return tag;
    }

    boolean isEmpty() {
        return byChunk.isEmpty();
    }

    LongArrayList inChunk(int chunkX, int chunkZ) {
        return byChunk.get(ChunkPos.asLong(chunkX, chunkZ));
    }

    void add(long origin) {
        addQuietly(origin);
        setDirty();
    }

    void remove(long origin) {
        long chunk = chunkOf(origin);
        LongArrayList origins = byChunk.get(chunk);
        if (origins == null || !origins.rem(origin)) return;
        if (origins.isEmpty()) byChunk.remove(chunk);
        setDirty();
    }

    private void addQuietly(long origin) {
        LongArrayList origins = byChunk.computeIfAbsent(chunkOf(origin), chunk -> new LongArrayList(1));
        if (!origins.contains(origin)) origins.add(origin);
    }

    private static long chunkOf(long origin) {
        return ChunkPos.asLong(BlockPos.getX(origin) >> 4, BlockPos.getZ(origin) >> 4);
    }
}

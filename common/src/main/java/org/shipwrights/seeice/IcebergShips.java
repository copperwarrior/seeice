package org.shipwrights.seeice;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.shipwrights.seeice.mixin.ChunkMapAccessor;

public final class IcebergShips {
    private static final Logger LOGGER = LogManager.getLogger("See Ice");

    private static final int CHECK_INTERVAL_TICKS = 10;
    private static final int MAX_LOOKS_PUT_OFF = 40;
    private static final int FEATURE_RADIUS = 11;
    private static final int FEATURE_DEPTH = 18;
    private static final int FEATURE_HEIGHT = 43;
    private static final int LOADED_CHUNK_RADIUS = 2;
    private static final int MAX_REACH = 27;
    private static final int MAX_BLOCKS = 32_768;
    private static final int MIN_BLOCKS = 8;
    private static final int LAND_CLEARANCE = 4;
    private static final int KEEL_CLEARANCE = 1;
    private static final int ICE_CLEARANCE = 1;

    private static final Map<ServerLevel, Queue<BlockPos>> NOTED =
        Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<ServerLevel, IcebergAssembly> IN_FLIGHT = new WeakHashMap<>();

    private static int looksPutOff;

    private static volatile boolean disabled;

    private IcebergShips() {
    }

    public static void noteGenerated(ServerLevel level, BlockPos origin) {
        NOTED.computeIfAbsent(level, l -> new ConcurrentLinkedQueue<>()).add(origin.immutable());
    }

    public static void tick(ServerLevel level, BooleanSupplier hasTimeLeft) {
        if (disabled) return;
        try {
            tickUnguarded(level, hasTimeLeft);
        } catch (LinkageError e) {
            // VS2 internals are called, and another VS2 version may not have them.
            disabled = true;
            LOGGER.error("See Ice does not work with this version of Valkyrien Skies, and has turned itself off", e);
        }
    }

    private static void tickUnguarded(ServerLevel level, BooleanSupplier hasTimeLeft) {
        IcebergAssembly inFlight = IN_FLIGHT.get(level);
        if (inFlight != null) {
            boolean over = true;
            try {
                over = inFlight.tryFinish(level, hasTimeLeft.getAsBoolean());
            } catch (RuntimeException | AssertionError e) {
                LOGGER.error("Could not assemble the iceberg at {}", inFlight.origin, e);
                // Otherwise every later look would retry it.
                PendingIcebergs.get(level).remove(inFlight.origin.asLong());
            }
            if (over) IN_FLIGHT.remove(level);
            return;
        }
        if (level.getGameTime() % CHECK_INTERVAL_TICKS != 0) return;

        Queue<BlockPos> noted = NOTED.get(level);
        PendingIcebergs pending = PendingIcebergs.get(level);
        if (noted != null) {
            for (BlockPos origin; (origin = noted.poll()) != null; ) pending.add(origin.asLong());
        }
        if (pending.isEmpty()) return;

        if (!hasTimeLeft.getAsBoolean() && looksPutOff < MAX_LOOKS_PUT_OFF) {
            looksPutOff++;
            return;
        }
        looksPutOff = 0;

        BlockPos origin = loadedOrigin(level, pending);
        if (origin == null) return;
        boolean began = false;
        try {
            began = beginOneIcebergAt(level, origin);
        } catch (RuntimeException | AssertionError e) {
            LOGGER.error("Could not assemble the iceberg at {}", origin, e);
        }
        // The origin stays pending until a look finds nothing free: an assembly can be cut short, and an
        // origin can have several free pieces.
        if (!began) pending.remove(origin.asLong());
    }

    // Walks the server's chunks, not the pending origins: a pre-generated world can have very many pending.
    private static BlockPos loadedOrigin(ServerLevel level, PendingIcebergs pending) {
        for (ChunkHolder holder : ((ChunkMapAccessor) level.getChunkSource().chunkMap).seeice$getChunks()) {
            LongArrayList origins = pending.inChunk(holder.getPos().x, holder.getPos().z);
            if (origins == null) continue;
            for (int i = 0; i < origins.size(); i++) {
                BlockPos origin = BlockPos.of(origins.getLong(i));
                if (surroundingsLoaded(level, origin)) return origin;
            }
        }
        return null;
    }

    static boolean surroundingsLoaded(ServerLevel level, BlockPos origin) {
        int chunkX = SectionPos.blockToSectionCoord(origin.getX());
        int chunkZ = SectionPos.blockToSectionCoord(origin.getZ());
        for (int dx = -LOADED_CHUNK_RADIUS; dx <= LOADED_CHUNK_RADIUS; dx++) {
            for (int dz = -LOADED_CHUNK_RADIUS; dz <= LOADED_CHUNK_RADIUS; dz++) {
                if (level.getChunkSource().getChunkNow(chunkX + dx, chunkZ + dz) == null) return false;
            }
        }
        return true;
    }

    private static final class Piece {
        final LongOpenHashSet blocks;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

        Piece(LongOpenHashSet blocks) {
            this.blocks = blocks;
            for (LongIterator it = blocks.iterator(); it.hasNext(); ) {
                long pos = it.nextLong();
                int x = BlockPos.getX(pos), y = BlockPos.getY(pos), z = BlockPos.getZ(pos);
                minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                minY = Math.min(minY, y); maxY = Math.max(maxY, y);
                minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
            }
        }
    }

    private static final class Scan {
        private static final int WIDTH = 2 * MAX_REACH + 1;
        private static final BlockState AIR = Blocks.AIR.defaultBlockState();
        private static final BitSet SEEN = new BitSet();

        final ServerLevel level;
        final int originX, originZ;
        final int minY, maxY;
        private final int height;
        private LevelChunk chunk;

        Scan(ServerLevel level, BlockPos origin) {
            this.level = level;
            originX = origin.getX();
            originZ = origin.getZ();
            minY = level.getMinBuildHeight();
            maxY = level.getMaxBuildHeight() - 1;
            height = maxY - minY + 1;
            SEEN.clear();
        }

        BlockState state(int x, int y, int z) {
            if (y < minY || y > maxY) return AIR;
            if (chunk == null || chunk.getPos().x != x >> 4 || chunk.getPos().z != z >> 4) {
                chunk = level.getChunk(x >> 4, z >> 4);
            }
            LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(y));
            return section.hasOnlyAir() ? AIR : section.getBlockState(x & 15, y & 15, z & 15);
        }

        boolean inReach(int x, int z) {
            return Math.abs(x - originX) <= MAX_REACH && Math.abs(z - originZ) <= MAX_REACH;
        }

        private int bit(int x, int y, int z) {
            return ((x - originX + MAX_REACH) * WIDTH + (z - originZ + MAX_REACH)) * height + (y - minY);
        }

        boolean seen(int x, int y, int z) {
            return SEEN.get(bit(x, y, z));
        }

        void markSeen(int x, int y, int z) {
            SEEN.set(bit(x, y, z));
        }
    }

    // The feature can cut an iceberg into pieces, and none has to hold the origin.
    private static boolean beginOneIcebergAt(ServerLevel level, BlockPos origin) {
        List<Piece> free = new ArrayList<>();
        Scan scan = new Scan(level, origin);
        int minY = Math.max(origin.getY() - FEATURE_DEPTH, scan.minY);
        int maxY = Math.min(origin.getY() + FEATURE_HEIGHT, scan.maxY);
        for (int x = origin.getX() - FEATURE_RADIUS; x <= origin.getX() + FEATURE_RADIUS; x++) {
            for (int z = origin.getZ() - FEATURE_RADIUS; z <= origin.getZ() + FEATURE_RADIUS; z++) {
                for (int y = minY; y <= maxY; y++) {
                    if (scan.seen(x, y, z) || !isIcebergBlock(scan.state(x, y, z))) continue;
                    LongOpenHashSet blocks = connectedPiece(scan, x, y, z);
                    if (blocks == null || blocks.size() < MIN_BLOCKS) continue;
                    Piece piece = new Piece(blocks);
                    if (isClearOfLand(scan, piece)) free.add(piece);
                }
            }
        }

        // A ship next to ice that stays would sit locked against it. Dropping a piece can lock another.
        for (boolean changed = true; changed; ) {
            changed = false;
            for (int i = free.size() - 1; i >= 0; i--) {
                if (isClearOfStayingIce(scan, free.get(i), free)) continue;
                free.remove(i);
                changed = true;
            }
        }

        if (free.isEmpty()) return false;
        assemble(level, origin, free.get(0).blocks);
        return true;
    }

    // Null if too large.
    private static LongOpenHashSet connectedPiece(Scan scan, int startX, int startY, int startZ) {
        LongOpenHashSet piece = new LongOpenHashSet();
        LongArrayList stack = new LongArrayList();
        boolean tooLarge = false;
        scan.markSeen(startX, startY, startZ);
        stack.add(BlockPos.asLong(startX, startY, startZ));
        while (!stack.isEmpty()) {
            long current = stack.popLong();
            if (!tooLarge) {
                piece.add(current);
                if (piece.size() > MAX_BLOCKS) tooLarge = true;
            }
            int x = BlockPos.getX(current), y = BlockPos.getY(current), z = BlockPos.getZ(current);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = y + dy;
                    if (ny < scan.minY || ny > scan.maxY) continue;
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        int nx = x + dx, nz = z + dz;
                        if (!scan.inReach(nx, nz)) {
                            // Past here the chunks may not be loaded.
                            if (isIcebergBlock(scan.state(nx, ny, nz))) tooLarge = true;
                            continue;
                        }
                        if (scan.seen(nx, ny, nz) || !isIcebergBlock(scan.state(nx, ny, nz))) continue;
                        scan.markSeen(nx, ny, nz);
                        stack.add(BlockPos.asLong(nx, ny, nz));
                    }
                }
            }
        }
        return tooLarge ? null : piece;
    }

    private static boolean isClearOfLand(Scan scan, Piece piece) {
        for (int x = piece.minX - LAND_CLEARANCE; x <= piece.maxX + LAND_CLEARANCE; x++) {
            for (int z = piece.minZ - LAND_CLEARANCE; z <= piece.maxZ + LAND_CLEARANCE; z++) {
                for (int y = piece.minY - KEEL_CLEARANCE; y <= piece.maxY; y++) {
                    if (isLand(scan.state(x, y, z))) return false;
                }
            }
        }
        return true;
    }

    private static boolean isClearOfStayingIce(Scan scan, Piece piece, List<Piece> free) {
        for (int x = piece.minX - ICE_CLEARANCE; x <= piece.maxX + ICE_CLEARANCE; x++) {
            for (int z = piece.minZ - ICE_CLEARANCE; z <= piece.maxZ + ICE_CLEARANCE; z++) {
                for (int y = piece.minY - ICE_CLEARANCE; y <= piece.maxY + ICE_CLEARANCE; y++) {
                    if (!isIcebergBlock(scan.state(x, y, z))) continue;
                    long pos = BlockPos.asLong(x, y, z);
                    if (piece.blocks.contains(pos)) continue;
                    boolean inFreePiece = false;
                    for (Piece other : free) {
                        if (other.blocks.contains(pos)) {
                            inFreePiece = true;
                            break;
                        }
                    }
                    if (!inFreePiece) return false;
                }
            }
        }
        return true;
    }

    private static void assemble(ServerLevel level, BlockPos origin, LongOpenHashSet piece) {
        LongOpenHashSet blocks = new LongOpenHashSet(piece);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (LongIterator it = piece.iterator(); it.hasNext(); ) {
            cursor.set(it.nextLong()).move(Direction.UP);
            if (level.getBlockState(cursor).is(Blocks.SNOW)) blocks.add(cursor.asLong());
        }
        IN_FLIGHT.put(level, IcebergAssembly.begin(level, origin, blocks));
    }

    public static void abortAll() {
        IN_FLIGHT.forEach((level, assembly) -> {
            try {
                assembly.abort(level);
            } catch (RuntimeException e) {
                LOGGER.error("Could not remove the unfinished iceberg ship at {}", assembly.origin, e);
            }
        });
        IN_FLIGHT.clear();
    }

    static boolean isIcebergBlock(BlockState state) {
        return state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE) || state.is(Blocks.SNOW_BLOCK);
    }

    private static boolean isLand(BlockState state) {
        if (state.isAir() || isIcebergBlock(state)) return false;
        if (state.is(Blocks.ICE) || state.is(Blocks.FROSTED_ICE) || state.is(Blocks.SNOW)) return false;
        return state.blocksMotion();
    }
}

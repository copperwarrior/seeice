package org.shipwrights.seeice;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3i;
import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.core.internal.VsiCore;
import org.valkyrienskies.core.internal.ships.VsiShip;
import org.valkyrienskies.mod.common.VSGameUtilsKt;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.util.EntityShipCollisionUtils;

final class IcebergAssembly {
    private static final TicketType<ChunkPos> SHIP_CHUNKS =
        TicketType.create("seeice_iceberg", Comparator.comparingLong(ChunkPos::toLong), 400);
    private static final int MAX_WAIT_TICKS = 100;

    private static final int PLACE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final int REMOVE_FLAGS =
        Block.UPDATE_NEIGHBORS | Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    final BlockPos origin;
    private final ServerShip ship;
    private final LongOpenHashSet blocks;
    private final BlockPos worldCorner;
    private final BlockPos shipCorner;
    private final Vector3d cornerToCenter;
    private final LongOpenHashSet shipChunks = new LongOpenHashSet();
    private final long beganAtTick;

    private IcebergAssembly(BlockPos origin, ServerShip ship, LongOpenHashSet blocks, BlockPos worldCorner,
                            BlockPos shipCorner, Vector3d cornerToCenter, long beganAtTick) {
        this.origin = origin;
        this.ship = ship;
        this.blocks = blocks;
        this.worldCorner = worldCorner;
        this.shipCorner = shipCorner;
        this.cornerToCenter = cornerToCenter;
        this.beganAtTick = beganAtTick;
    }

    static IcebergAssembly begin(ServerLevel level, BlockPos origin, LongOpenHashSet blocks) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (LongIterator it = blocks.iterator(); it.hasNext(); ) {
            long pos = it.nextLong();
            int x = BlockPos.getX(pos), y = BlockPos.getY(pos), z = BlockPos.getZ(pos);
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
        }
        BlockPos worldCorner = new BlockPos(minX, minY, minZ);
        Vector3d cornerToCenter = new Vector3d(maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1).div(2.0);
        Vector3d worldCenter = new Vector3d(minX, minY, minZ).add(cornerToCenter);

        ServerShip ship = VSGameUtilsKt.getShipObjectWorld(level).createNewShipAtBlock(
            new Vector3i((int) Math.floor(worldCenter.x), (int) Math.floor(worldCenter.y),
                (int) Math.floor(worldCenter.z)),
            false, 1.0, VSGameUtilsKt.getDimensionId(level));
        ship.setStatic(true);
        EntityShipCollisionUtils.markShipAsRecentlySpawned(ship.getId(), level.getServer().getTickCount());

        Vector3i shipCenter = ship.getChunkClaim().getCenterBlockCoordinates(VSGameUtilsKt.getYRange(level), new Vector3i());
        BlockPos shipCorner = new BlockPos(
            (int) Math.ceil(shipCenter.x - cornerToCenter.x),
            (int) Math.ceil(shipCenter.y - cornerToCenter.y),
            (int) Math.ceil(shipCenter.z - cornerToCenter.z));

        IcebergAssembly assembly = new IcebergAssembly(origin, ship, blocks, worldCorner, shipCorner,
            cornerToCenter, level.getServer().getTickCount());
        int dx = shipCorner.getX() - minX, dz = shipCorner.getZ() - minZ;
        for (LongIterator it = blocks.iterator(); it.hasNext(); ) {
            long pos = it.nextLong();
            assembly.shipChunks.add(ChunkPos.asLong((BlockPos.getX(pos) + dx) >> 4, (BlockPos.getZ(pos) + dz) >> 4));
        }
        for (LongIterator it = assembly.shipChunks.iterator(); it.hasNext(); ) {
            ChunkPos chunk = new ChunkPos(it.nextLong());
            level.getChunkSource().addRegionTicket(SHIP_CHUNKS, chunk, 0, chunk);
        }
        return assembly;
    }

    boolean tryFinish(ServerLevel level, boolean hasSpareTime) {
        boolean waitedTooLong = level.getServer().getTickCount() - beganAtTick > MAX_WAIT_TICKS;
        if (!IcebergShips.surroundingsLoaded(level, origin)) {
            abort(level);
            return true;
        }
        ServerChunkCache chunkSource = level.getChunkSource();
        for (LongIterator it = shipChunks.iterator(); it.hasNext(); ) {
            long chunk = it.nextLong();
            if (chunkSource.getChunkNow(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) != null) continue;
            if (!waitedTooLong) return false;
            level.getChunk(ChunkPos.getX(chunk), ChunkPos.getZ(chunk));
        }
        if (!hasSpareTime && !waitedTooLong) return false;

        if (moveBlocks(level) == 0) {
            abort(level);
        } else {
            placeShipOverOldBlocks();
        }
        return true;
    }

    void abort(ServerLevel level) {
        VSGameUtilsKt.getShipObjectWorld(level).deleteShip(ship);
    }

    private int moveBlocks(ServerLevel level) {
        LevelLightEngine lightEngine = level.getChunkSource().getLightEngine();
        for (LongIterator it = shipChunks.iterator(); it.hasNext(); ) {
            ChunkPos chunkPos = new ChunkPos(it.nextLong());
            lightEngine.setLightEnabled(chunkPos, true);
            LevelChunk chunk = level.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z);
            if (chunk != null) chunk.setLightCorrect(true);
        }

        int dx = shipCorner.getX() - worldCorner.getX();
        int dy = shipCorner.getY() - worldCorner.getY();
        int dz = shipCorner.getZ() - worldCorner.getZ();
        BlockPos.MutableBlockPos from = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos to = new BlockPos.MutableBlockPos();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState water = Blocks.WATER.defaultBlockState();
        int moved = 0;
        for (LongIterator it = blocks.iterator(); it.hasNext(); ) {
            from.set(it.nextLong());
            BlockState state = level.getBlockState(from);
            if (!IcebergShips.isIcebergBlock(state) && !state.is(Blocks.SNOW)) {
                it.remove();
                continue;
            }
            to.set(from.getX() + dx, from.getY() + dy, from.getZ() + dz);
            level.setBlock(to, state, PLACE_FLAGS);
            moved++;
        }
        // Left to flow in by itself, the sea leaves gaps.
        for (LongIterator it = blocks.iterator(); it.hasNext(); ) {
            from.set(it.nextLong());
            level.setBlock(from, from.getY() < origin.getY() ? water : air, REMOVE_FLAGS);
        }

        LongOpenHashSet lit = new LongOpenHashSet();
        for (LongIterator it = shipChunks.iterator(); it.hasNext(); ) {
            long chunk = it.nextLong();
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    ChunkPos near = new ChunkPos(ChunkPos.getX(chunk) + x, ChunkPos.getZ(chunk) + z);
                    if (lit.add(near.toLong())) lightEngine.propagateLightSources(near);
                }
            }
        }
        return moved;
    }

    private void placeShipOverOldBlocks() {
        Vector3d shipCenter = new Vector3d(shipCorner.getX(), shipCorner.getY(), shipCorner.getZ()).add(cornerToCenter);
        Vector3d worldCenter = new Vector3d(worldCorner.getX(), worldCorner.getY(), worldCorner.getZ()).add(cornerToCenter);
        Vector3d centerOfMassOffset = new Vector3d(ship.getInertiaData().getCenterOfMass()).sub(shipCenter);
        VsiCore core = ValkyrienSkiesMod.getVsCore();
        ((VsiShip) ship).unsafeSetKinematics(core.newBodyKinematics(
            new Vector3d(), new Vector3d(),
            core.newBodyTransform(worldCenter.add(centerOfMassOffset), new Quaterniond(), new Vector3d(1.0), shipCenter)));
        ship.setStatic(false);
    }
}

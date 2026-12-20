package dev.fieldradio;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

final class StrikeChunks {
    private static final TicketType<UUID> TICKET = TicketType.create("fieldradio_strike", UUID::compareTo, 2_400);
    final ServerLevel level;
    final Set<ChunkPos> chunks;
    private final UUID ticket = UUID.randomUUID();

    StrikeChunks(ServerLevel level, Set<ChunkPos> chunks) {
        this.level = level;
        this.chunks = chunks;
        for (ChunkPos chunk : chunks) level.getChunkSource().addRegionTicket(TICKET, chunk, 2, ticket);
    }

    boolean ready() {
        return chunks.stream().allMatch(chunk -> level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null
                && level.isPositionEntityTicking(chunk.getMiddleBlockPosition(level.getMinBuildHeight())));
    }

    void refresh() {
        for (ChunkPos chunk : chunks) level.getChunkSource().addRegionTicket(TICKET, chunk, 2, ticket);
    }

    void release() {
        for (ChunkPos chunk : chunks) level.getChunkSource().removeRegionTicket(TICKET, chunk, 2, ticket);
    }

    static Set<ChunkPos> footprint(StrikePlan.Plan plan, StrikePlan.Settings settings) {
        var result = new LinkedHashSet<ChunkPos>();
        for (var round : plan.artillery()) line(result, round.target(), plan.bearing(), -settings.artilleryApproach(), 0);
        for (var pass : plan.passes()) {
            line(result, pass.center(), plan.bearing(), -settings.airApproach(), 96);
            for (var bomb : pass.bombs()) {
                var middle = new ChunkPos(bomb.target());
                for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                    result.add(new ChunkPos(middle.x + x, middle.z + z));
                }
            }
        }
        return result;
    }

    private static void line(Set<ChunkPos> chunks, BlockPos center, Vec3 bearing, int from, int to) {
        Vec3 anchor = Vec3.atCenterOf(center);
        for (int step = from; step < to; step += 4) chunks.add(new ChunkPos(BlockPos.containing(anchor.add(bearing.scale(step)))));
        chunks.add(new ChunkPos(BlockPos.containing(anchor.add(bearing.scale(to)))));
    }
}

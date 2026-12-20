package dev.fieldradio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Transient walking state for a map waypoint. Owns neither the order nor the destination. */
final class FootWaypoint {
    private BlockPos order;
    private Path walking;
    private Vec3 progress;
    private int retryAt, failures, advancedAt, lastNode, lastVisit;

    static boolean reached(CombatBot bot, BlockPos at, boolean exact) {
        if (at.equals(bot.blockPosition())) return true;
        if (exact) return false;
        Vec3 end = Vec3.atBottomCenterOf(at);
        if (bot.position().distanceToSqr(end) > 4 || Math.abs(end.y - bot.getY()) > 1.05) return false;
        // A two-block arrival radius must not complete the order through a wall or a floor.
        var start = bot.position().add(0, .6, 0);
        return bot.level().clip(new ClipContext(start, end.add(0, .6, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bot)).getType() == HitResult.Type.MISS;
    }

    void stop(CombatBot bot) {
        if (walking != null && walking == bot.getNavigation().getPath()) bot.getNavigation().stop();
        reset();
    }

    void reset() {
        order = null;
        walking = null;
        progress = null;
        retryAt = failures = 0;
    }

    private void defer(CombatBot bot) {
        walking = null;
        failures = Math.min(3, failures + 1);
        retryAt = bot.tickCount + (8 << failures) + Math.floorMod(bot.getId(), 5);
    }

    // Called at the same eight-tick cadence as the previous block navigation.
    void approach(CombatBot bot, BlockPos at, boolean exact) {
        int now = bot.tickCount;
        if (!at.equals(order) || now-lastVisit>24) {
            reset();
            order = at.immutable();
        }
        lastVisit = now;
        if (now < retryAt) return;

        var nav = bot.getNavigation();
        // Keep vanilla's moving path, including any turns round a block wall.
        if (walking != null && nav.getPath() == walking && !nav.isDone()) {
            if (bot.horizontalCollision && bot.service.navigate(bot, Vec3.atBottomCenterOf(at))) return;
            int node = walking.getNextNodeIndex();
            if (node > lastNode || progress == null || bot.position().distanceToSqr(progress) >= .64) {
                progress = bot.position();
                advancedAt = now;
                lastNode = node;
                failures = 0;
            }
            if (now - advancedAt < 40) return;
            nav.stop();
            defer(bot);
            return;
        }

        Vec3 end = Vec3.atBottomCenterOf(at);
        Vec3 delta = end.subtract(bot.position());
        if (delta.horizontalDistance() > 24) {
            var step = BlockPos.containing(bot.position().add(delta.normalize().scale(24)));
            if (!bot.level().hasChunkAt(step)) { defer(bot); return; }
            // In a tunnel or roofed walkway an intermediate cell on this floor beats a rooftop.
            if (!standing(bot, step)) step = step.atY(bot.level().getHeight(
                    Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, step.getX(), step.getZ()));
            end = Vec3.atBottomCenterOf(step);
        } else {
            if (!bot.level().hasChunkAt(at)) { defer(bot); return; }
            if (!exact && delta.lengthSqr() <= 64 && occupied(bot, at)) end = freeNeighbour(bot, at);
        }
        if (bot.service.navigate(bot,end)) { walking=null; return; }
        var path = nav.createPath(BlockPos.containing(end),0);
        if (path == null || path.getEndNode()==null ||
                (!path.canReach() && bot.position().distanceToSqr(Vec3.atBottomCenterOf(path.getEndNode().asBlockPos())) <= 1)
                || !nav.moveTo(path,1.15)) {
            defer(bot);
            return;
        }
        walking = nav.getPath();
        progress = bot.position();
        lastNode = walking==null ? 0 : walking.getNextNodeIndex();
        advancedAt = now;
    }

    private static boolean standing(CombatBot bot, BlockPos pos) {
        var level = bot.level();
        return level.getWorldBorder().isWithinBounds(pos) && level.hasChunkAt(pos)
                && level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),net.minecraft.core.Direction.UP)
                && level.getBlockState(pos).getCollisionShape(level,pos).isEmpty()
                && level.getBlockState(pos.above()).getCollisionShape(level,pos.above()).isEmpty();
    }

    private static boolean occupied(CombatBot bot, BlockPos pos) {
        return !bot.level().getEntitiesOfClass(CombatBot.class,new AABB(pos).deflate(.05),
                other -> other!=bot && other.isAlive() && !other.isPassenger()).isEmpty();
    }

    private static Vec3 freeNeighbour(CombatBot bot, BlockPos at) {
        Vec3 best=Vec3.atBottomCenterOf(at);
        double bestDist=Double.POSITIVE_INFINITY;
        var dirs=net.minecraft.core.Direction.Plane.HORIZONTAL;
        for(var dir:dirs) {
            BlockPos p=at.relative(dir);
            if(!standing(bot,p) || occupied(bot,p))continue;
            var center=Vec3.atBottomCenterOf(p);
            if(bot.level().clip(new ClipContext(center.add(0,.6,0),Vec3.atBottomCenterOf(at).add(0,.6,0),
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,bot)).getType()!=HitResult.Type.MISS)continue;
            double dist=bot.position().distanceToSqr(center);
            if(dist<bestDist){bestDist=dist;best=center;}
        }
        return best;
    }
}

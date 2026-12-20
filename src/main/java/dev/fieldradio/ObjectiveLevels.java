package dev.fieldradio;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/** Completion of a local Minecraft objective requires physical visits to its block levels. */
final class ObjectiveLevels {
    private static final int SIDE=9, LEVELS=25, SAMPLE_COUNT=SIDE*SIDE*LEVELS;
    private static final int WALK_RANGE=12, SURVEY_SLICE=112, DIMENSION_BUDGET=384, BLOCKED_RETRY=56;
    private static final Map<Level,WorldPlans> worlds=new WeakHashMap<>();

    private record Key(String team,BlockPos center) {}
    record Snapshot(int levels,int visited,int blocked,BlockPos assigned) {}
    private record Goal(Floor floor,BlockPos cell,Path path) {}

    private static final class WorldPlans {
        long chargedAt=Long.MIN_VALUE, pruneAt;
        int remaining;
        final Map<Key,Plan> plans=new HashMap<>();
        Plan get(Key key,long now) {
            if(now>=pruneAt) {
                pruneAt=now+120;
                plans.values().removeIf(decision->now-decision.touchedAt>320
                        || decision.finishedAt>=0 && now-decision.finishedAt>180);
            }
            return plans.computeIfAbsent(key,unused->new Plan());
        }
        int surveyAllowance(long now) {
            if(chargedAt!=now) {chargedAt=now;remaining=DIMENSION_BUDGET;}
            int take=Math.min(remaining,SURVEY_SLICE);
            remaining-=take;
            return take;
        }
    }

    private static final class Floor {
        final List<BlockPos> cells;
        final long marker;
        final boolean explicit;
        boolean visited;
        long blockedUntil;
        int nextCell, misses;

        Floor(List<BlockPos> cells,boolean explicit) {
            this.cells=cells;
            this.explicit=explicit;
            marker=cells.getFirst().asLong();
        }
    }

    private static final class Plan {
        final ObjectiveMarkerReservations<Long> leases=new ObjectiveMarkerReservations<>();
        final Map<Integer,List<BlockPos>> marked=new TreeMap<>(), inferred=new TreeMap<>();
        List<Floor> floors=List.of();
        int cursor;
        boolean missingColumn;
        long touchedAt, surveyAt=Long.MIN_VALUE, resumeAt, finishedAt=-1;

        boolean ready() {return cursor==SAMPLE_COUNT && !missingColumn;}
        Snapshot snapshot(long now,BlockPos assigned) {
            return new Snapshot(floors.size(),(int)floors.stream().filter(f->f.visited).count(),
                    (int)floors.stream().filter(f->!f.visited && f.blockedUntil>now).count(),assigned);
        }
        void sample(CombatBot bot, WorldPlans world, BlockPos center, long now) {
            if(ready() || surveyAt==now || now<resumeAt)return;
            surveyAt=now;
            int stop=Math.min(SAMPLE_COUNT,cursor+world.surveyAllowance(now));
            var level=bot.level();
            for(;cursor<stop;cursor++) {
                int dx=cursor%SIDE-4,dz=(cursor/SIDE)%SIDE-4,dy=cursor/(SIDE*SIDE)-12;
                if(dx*dx+dz*dz>20)continue;
                BlockPos feet=center.offset(dx,dy,dz);
                if(level.isOutsideBuildHeight(feet.below()) || level.isOutsideBuildHeight(feet.above(5))
                        || !level.getWorldBorder().isWithinBounds(feet))continue;
                if(!level.hasChunkAt(feet)){missingColumn=true;continue;}
                if(level.getBlockState(feet.below()).is(Blocks.LODESTONE)) {
                    // A marker with an occupied or inaccessible feet cell still must be checked later.
                    marked.computeIfAbsent(feet.getY(),unused->new ArrayList<>()).add(feet);
                } else if(standable(level,feet) && java.util.stream.IntStream.rangeClosed(2,5).anyMatch(
                        y->flatSupport(level,feet.above(y)))) {
                    inferred.computeIfAbsent(feet.getY(),unused->new ArrayList<>()).add(feet);
                }
            }
            if(cursor!=SAMPLE_COUNT)return;
            if(missingColumn) {
                cursor=0;
                marked.clear();
                inferred.clear();
                missingColumn=false;
                resumeAt=now+BLOCKED_RETRY;
                return;
            }
            var found=new ArrayList<Floor>();
            var source=marked.isEmpty()?inferred:marked;
            int lastY=Integer.MIN_VALUE/2;
            for(var entry:source.entrySet()) {
                var cells=entry.getValue();
                if(marked.isEmpty() && (cells.size()<5 || entry.getKey()-lastY<2))continue;
                cells.sort(Comparator.comparingDouble(center::distSqr));
                // Explicit markers remain visible for retries; auto levels can use up to 12 alternate cells.
                found.add(new Floor(List.copyOf(cells.subList(0,marked.isEmpty()?Math.min(12,cells.size()):cells.size())),!marked.isEmpty()));
                lastY=entry.getKey();
            }
            if(!marked.isEmpty() || found.size()>=2)floors=List.copyOf(found);
            // Cell lists now live only in Floor records. Release temporary scanning state.
            marked.clear();
            inferred.clear();
        }
    }

    private Plan walkingPlan;
    private Goal goal;
    private Key walkingKey;
    private Vec3 progress;
    private int node;
    private long motionAt, nextPathAt;

    static Snapshot inspect(CombatBot bot) {
        var key=key(bot);
        var world=worlds.get(bot.level());
        var plan=key==null || world==null?null:world.plans.get(key);
        return plan==null?null:plan.snapshot(bot.level().getGameTime(),bot.objectiveLevelAssignment());
    }

    BlockPos assignment() { return goal==null?null:goal.cell; }

    private static boolean eligibleOwner(CombatBot bot,java.util.UUID id,BlockPos center) {
        return bot.level() instanceof net.minecraft.server.level.ServerLevel server
                && server.getEntity(id) instanceof CombatBot live && live.isAlive() && !live.isPassenger()
                && live.orders().personal()==BotOrders.Personal.GROUP && live.orders().mission==BotOrders.Action.ASSAULT
                && center.equals(live.orders().center);
    }

    private static Key key(CombatBot bot) {
        var center=bot.orders().center;
        return center==null || bot.getTeam()==null?null:new Key(bot.getTeam().getName(),center);
    }

    boolean step(CombatBot bot,BlockPos originalDestination) {
        var order=bot.orders();
        var key=key(bot);
        if(!RadioConfig.SQUADS.get() || key==null || order.mission!=BotOrders.Action.ASSAULT
                || order.route()!=BotOrders.Route.MOVE || !order.finalMoveLeg()
                || order.personal()!=BotOrders.Personal.GROUP || bot.isPassenger()
                || originalDestination.distSqr(key.center)>32*32
                || Math.hypot(bot.getX()-key.center.getX()-.5,bot.getZ()-key.center.getZ()-.5)>(key.equals(walkingKey) && goal!=null?32:WALK_RANGE)) {
            release(bot);
            return false;
        }
        long now=bot.level().getGameTime();
        var world=worlds.computeIfAbsent(bot.level(),unused->new WorldPlans());
        var plan=world.get(key,now);
        if(walkingPlan!=plan) {
            release(bot);
            walkingPlan=plan;
            walkingKey=key;
            nextPathAt=now;
        }
        plan.touchedAt=now;
        plan.sample(bot,world,key.center,now);
        if(!plan.ready()) {
            if(FootWaypoint.reached(bot,originalDestination,false)) {
                bot.getNavigation().stop();
                bot.activity(now<plan.resumeAt?"objective_blocked":"objective_survey");
                return true; // do not complete an objective while local floors remain unmeasured
            }
            return false; // allow the ordinary movement leg until the survey is ready
        }
        if(plan.floors.isEmpty())return false;
        java.util.function.Predicate<java.util.UUID> eligible=id -> eligibleOwner(bot,id,key.center);
        if(goal!=null && goal.floor.visited)releaseGoal(bot);
        if(goal!=null && bot.onGround() && bot.blockPosition().equals(goal.cell) && reachableCell(bot.level(),goal.floor,goal.cell)) {
            goal.floor.visited=true;
            releaseGoal(bot);
            nextPathAt=now;
        }
        if(plan.floors.stream().allMatch(f->f.visited)) {
            if(plan.finishedAt<0)plan.finishedAt=now;
            release(bot);
            bot.getNavigation().stop();
            bot.activity("objective_complete");
            order.arrive();
            return true;
        }
        if(goal!=null) {
            var nav=bot.getNavigation();
            int idx=goal.path.getNextNodeIndex();
            if(idx>node || bot.position().distanceToSqr(progress)>.64) {
                node=idx;
                progress=bot.position();
                motionAt=now;
            }
            if(!reachableCell(bot.level(),goal.floor,goal.cell) || now-motionAt>=40 || nav.getPath()!=goal.path
                    || nav.isDone() && now-motionAt>=8
                    || !plan.leases.tryReserve(goal.floor.marker,bot.getUUID(),now,eligible)) {
                fail(goal.floor,now);
                releaseGoal(bot);
            } else {
                bot.activity("objective_visit");
                return true;
            }
        }
        if(now>=nextPathAt) {
            nextPathAt=now+10;
            var floor=plan.floors.stream().filter(f->!f.visited && now>=f.blockedUntil
                    && !plan.leases.isReservedByOther(f.marker,bot.getUUID(),now,eligible))
                    .min(Comparator.comparingDouble(f->bot.position().distanceToSqr(Vec3.atBottomCenterOf(f.cells.getFirst()))))
                    .orElse(null);
            if(floor!=null) {
                BlockPos cell=floor.cells.get(Math.floorMod(floor.nextCell++,floor.cells.size()));
                Path path=reachableCell(bot.level(),floor,cell)?bot.getNavigation().createPath(cell,0):null;
                if(path!=null && path.canReach() && plan.leases.tryReserve(floor.marker,bot.getUUID(),now,eligible)
                        && bot.getNavigation().moveTo(path,1.10)) {
                    floor.misses=0;
                    goal=new Goal(floor,cell,bot.getNavigation().getPath());
                    node=goal.path.getNextNodeIndex();
                    progress=bot.position();
                    motionAt=now;
                    bot.activity("objective_visit");
                    return true;
                }
                plan.leases.release(bot.getUUID());
                fail(floor,now);
            }
        }
        bot.activity(plan.floors.stream().anyMatch(f->!f.visited && f.blockedUntil>now)
                ?"objective_blocked":"objective_waiting");
        return true;
    }

    private static void fail(Floor floor,long now) {
        if(++floor.misses>=Math.min(3,floor.cells.size())) {
            floor.misses=0;
            floor.blockedUntil=now+BLOCKED_RETRY;
        }
    }

    private void releaseGoal(CombatBot bot) {
        if(goal==null)return;
        if(bot.getNavigation().getPath()==goal.path)bot.getNavigation().stop();
        walkingPlan.leases.release(goal.floor.marker,bot.getUUID());
        goal=null;
    }

    private void release(CombatBot bot) {
        releaseGoal(bot);
        walkingPlan=null;
        walkingKey=null;
    }

    private static boolean flatSupport(Level level,BlockPos pos) {
        var state=level.getBlockState(pos);
        return !state.is(net.minecraft.tags.BlockTags.LEAVES) && !state.is(net.minecraft.tags.BlockTags.LOGS)
                && state.isSolidRender(level,pos);
    }

    private static boolean reachableCell(Level level,Floor floor,BlockPos feet) {
        return standable(level,feet) && (!floor.explicit || level.getBlockState(feet.below()).is(Blocks.LODESTONE));
    }

    private static boolean standable(Level level,BlockPos feet) {
        return level.hasChunkAt(feet) && flatSupport(level,feet.below()) && level.getFluidState(feet).isEmpty()
                && level.getBlockState(feet).getCollisionShape(level,feet).isEmpty()
                && level.getBlockState(feet.above()).getCollisionShape(level,feet.above()).isEmpty();
    }
}

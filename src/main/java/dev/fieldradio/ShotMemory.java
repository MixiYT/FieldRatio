package dev.fieldradio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

final class ShotMemory {
    private static final java.util.Map<LivingEntity,Long> recent=java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    BlockPos sound;
    private int next, index, lookUntil;
    private BotPerception.Observation clue, heard;
    private BlockPos waypoint;
    private static final int[][] OFFSETS={{0,0},{4,-3},{-4,2},{2,4}};

    static void shot(EntityJoinLevelEvent event) {
        if(event.getLevel().isClientSide || !RadioConfig.BOTS.get() || !RadioConfig.SQUADS.get()
                || !(event.getEntity() instanceof Projectile bullet) || !(bullet.getOwner() instanceof LivingEntity shooter))return;
        var id=net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(bullet.getType());
        if(!id.getNamespace().equals("tacz") && !id.getNamespace().equals("superbwarfare"))return;
        var weapon=shooter.getMainHandItem();
        if(!CombatBot.supportsWeapon(weapon))return;
        long now=event.getLevel().getGameTime();
        if(recent.getOrDefault(shooter,-100L)+8>now)return;
        recent.put(shooter,now);
        boolean quiet=id.getNamespace().equals("tacz") && TaczSupport.suppressed(weapon);
        int range=quiet?18:72;
        var spot=shooter.blockPosition();
        var level=(net.minecraft.server.level.ServerLevel)event.getLevel();
        if(level.getServer().isSameThread())report(shooter,spot,range);
        else level.getServer().execute(()->{if(shooter.level()==level && shooter.isAlive())report(shooter,spot,range);});
    }

    static void report(LivingEntity shooter,BlockPos origin,int range) {
        for(var b:shooter.level().getEntitiesOfClass(CombatBot.class,new net.minecraft.world.phys.AABB(origin).inflate(range),
                m->m.isAlive() && !m.isPassenger() && m.service.down==0 && CombatBot.hostile(m,shooter)
                        && m.getTarget()==null && m.orders().route()==BotOrders.Route.FREE && !m.orders().returnFire())) {
            if(origin.distSqr(b.blockPosition())>range*range || b.hasLineOfSight(shooter))continue;
            var guess=origin.offset(b.getRandom().nextInt(9)-4,0,b.getRandom().nextInt(9)-4);
            b.hearing.remember(b,guess,b.tickCount+160);
        }
    }

    void remember(CombatBot b,BlockPos p,int expiry) {
        heard = BotPerception.Observation.at(b, BotPerception.Sense.SOUND, p, expiry - b.tickCount, .55);
        remember(b, heard);
    }

    void remember(CombatBot bot, BotPerception.Observation observation) {
        if (!observation.current(bot) || observation.equals(clue)) return;
        if (clue != null && clue.current(bot) && (clue.confidence() > observation.confidence()
                || clue.sense() == observation.sense() && clue.position().distSqr(observation.position()) < 100
                && observation.observedAt() - clue.observedAt() < 60)) return;
        clue = observation;
        sound = clue.position();
        waypoint = null;
        next = index = lookUntil = 0;
        bot.service.log(bot, clue.sense() + " ~ " + sound.toShortString());
    }

    void clear() { sound = null; waypoint = null; clue = null; }
    boolean active(CombatBot bot) { return sound != null && clue.current(bot); }
    BotPerception.Observation heard() { return heard; }
    boolean investigate(CombatBot b) {
        if(sound==null)return false;
        if(!clue.current(b)
                || b.orders().personal()!=BotOrders.Personal.GROUP || b.orders().route()!=BotOrders.Route.FREE
                || b.orders().returnFire() || b.isPassenger()) {clear();return false;}
        b.setAggressive(false);
        b.activity("scouting");
        if (lookUntil > b.tickCount) {
            var offset = OFFSETS[(lookUntil - b.tickCount) / 4 % OFFSETS.length];
            b.getLookControl().setLookAt(b.getEyePosition().add(offset[0], 0, offset[1] + .1));
            return true;
        }
        if (waypoint != null) {
            boolean arrived = waypoint.distToCenterSqr(b.position()) < 5;
            if (!arrived && b.tickCount < next && !b.getNavigation().isDone()) return true;
            b.getNavigation().stop();
            waypoint = null;
            lookUntil = b.tickCount + (arrived ? 16 : 4);
            return true;
        }
        if (index >= OFFSETS.length) { clear(); return false; }
        int sector = Math.floorMod(b.getId(), OFFSETS.length - 1);
        int point = index == 0 ? 0 : 1 + (index - 1 + sector) % (OFFSETS.length - 1);
        index++;
        var offset = OFFSETS[point];
        var goal = sound.offset(offset[0], 0, offset[1]);
        if (!b.level().hasChunkAt(goal) || !b.level().getWorldBorder().isWithinBounds(goal)) return true;
        for (int dy : new int[]{0, -1, 1}) {
            var floor = goal.above(dy);
            var path = b.getNavigation().createPath(floor, 1);
            if (path == null || !path.canReach()) continue;
            waypoint = floor;
            next = b.tickCount + 40;
            b.getNavigation().moveTo(path, 1.05);
            break;
        }
        return true;
    }
}

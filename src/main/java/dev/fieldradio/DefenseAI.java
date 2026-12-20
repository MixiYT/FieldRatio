package dev.fieldradio;

import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class DefenseAI {
    private BlockPos destination, center;
    private int expires;
    private boolean retreat;
    private double lastEnemyPower;
    private int regroupUntil, resupplyAt;
    private Vec3 threat;
    private int threatUntil;
    private float pressure;
    private double threatPower;
    private int nextCounter;
    private boolean counter;
    boolean counterattacking(CombatBot bot) { return counter && bot.tickCount < expires; }

    static void damaged(net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof CombatBot victim) || event.getNewDamage() <= 0
                || !(event.getSource().getEntity() instanceof net.minecraft.world.entity.LivingEntity attacker)
                || !CombatBot.hostile(victim,attacker) || victim.orders().mission != BotOrders.Action.DEFEND
                || victim.orders().center == null) return;
        var peers=victim.level().getEntitiesOfClass(CombatBot.class,victim.getBoundingBox().inflate(victim.orders().radius+32),
                b -> b.isAlive() && b.getTeam()==victim.getTeam() && b.orders().mission==BotOrders.Action.DEFEND
                        && victim.orders().center.equals(b.orders().center) && (b==victim || SquadAI.linked(victim,b)));
        for(var peer:peers) {
            if(peer.tickCount>=peer.defense.threatUntil) peer.defense.pressure=0;
            peer.defense.threat=attacker.position();
            peer.defense.threatPower=SquadAI.enemyStrength(attacker);
            peer.defense.threatUntil=peer.tickCount+200;
            peer.defense.pressure+=Math.min(12,event.getNewDamage());
            peer.squad.observe(peer,attacker);
        }
    }

    static boolean readyToReturn(double strength, double enemy, int ready, int count) {
        return count > 0 && ready * 4 >= count * 3 && strength >= enemy * 1.4;
    }

    private void regroup(CombatBot bot) {
        if (bot.tickCount < resupplyAt) return;
        resupplyAt = bot.tickCount + 80;
        if (bot.getHealth() < bot.getMaxHealth() * .9) BotRecovery.heal(bot);
        BotSupply.reloadFrom(bot.pack, bot.getMainHandItem());
        BotSupply.reloadFrom(BotSupply.nearby(bot), bot.getMainHandItem());
    }

    static int mode(double enemy, double local, int count) {
        return enemy >= Math.max(1, local) * RadioConfig.RETREAT_RATIO.get() ? 2 : count >= 3 ? 1 : 0;
    }

    static double defensivePower(CombatBot bot, Vec3 focus) {
        double distance = bot.position().distanceTo(focus);
        if (distance > bot.carryStyle().range) return 0;
        double power = SquadAI.strength(bot);
        if (bot.getY() >= focus.y + 2) power *= 1.35;
        var enemyEye = focus.add(0, 1.4, 0);
        var feet = bot.position();
        if (!BotVehicle.visible(bot, feet.add(0, .6, 0), enemyEye)
                && BotVehicle.visible(bot, feet.add(0, 1.55, 0), enemyEye)) power *= 1.5;
        return power;
    }

    boolean tick(CombatBot bot) {
        var orders = bot.orders();
        if (!RadioConfig.SQUADS.get() || orders.mission != BotOrders.Action.DEFEND
                || orders.personal() != BotOrders.Personal.GROUP || bot.isPassenger() || bot.artillery != null
                || bot.recovery.active()) { destination = null; counter = false; retreat = false; return false; }
        if(counter && destination!=null && bot.tickCount<expires && orders.center.equals(center)) {
            bot.activity("counterattack");
            if(bot.distanceToSqr(Vec3.atBottomCenterOf(destination))<=4) bot.getNavigation().stop();
            else if(bot.tickCount%8==0) bot.getNavigation().moveTo(destination.getX()+.5,destination.getY(),destination.getZ()+.5,1.22);
            return true;
        }
        if(counter) {counter=false;destination=null;}
        if (retreat && destination != null && bot.tickCount < expires && orders.center.equals(center)) {
            if (bot.distanceToSqr(Vec3.atBottomCenterOf(destination)) <= 9) {
                bot.getNavigation().stop();
                bot.activity("regrouping");
                regroup(bot);
                if (bot.tickCount >= regroupUntil && bot.tickCount % 40 == Math.floorMod(bot.getId(),40)) {
                    var peers = bot.level().getEntitiesOfClass(CombatBot.class, bot.getBoundingBox().inflate(20),
                            b -> b.isAlive() && bot.getTeam() == b.getTeam() && b.defense.retreat
                                    && center.equals(b.orders().center));
                    long ready = peers.stream().filter(b -> b.loadedRounds() > 0 && b.getHealth() >= b.getMaxHealth()*.7).count();
                    double enemyNow = visibleEnemies(bot, peers)
                            .stream().mapToDouble(SquadAI::enemyStrength).sum();
                    if (readyToReturn(peers.stream().mapToDouble(SquadAI::strength).sum(), enemyNow, (int)ready, peers.size())) {
                        for (var peer : peers) {
                            peer.defense.retreat = false;
                            peer.defense.destination = null;
                            peer.activity("counterattack");
                        }
                        return false;
                    }
                }
                return true;
            }
        } else if (bot.tickCount % 40 == Math.floorMod(bot.getId(), 40)) plan(bot);
        if (destination == null || bot.tickCount >= expires || !orders.center.equals(center)
                || !retreat && !orders.inside(destination)) {
            retreat = false;
            destination = null;
            return false;
        }
        bot.activity(retreat ? "falling_back" : "reinforcing");
        if (bot.distanceToSqr(Vec3.atBottomCenterOf(destination)) <= 2) bot.getNavigation().stop();
        else if (bot.tickCount % 8 == 0) bot.getNavigation().moveTo(destination.getX()+.5, destination.getY(), destination.getZ()+.5, 1.15);
        return true;
    }

    private static java.util.List<net.minecraft.world.entity.LivingEntity> visibleEnemies(
            CombatBot bot, java.util.List<CombatBot> peers) {
        var order = bot.orders();
        double range = RadioConfig.DETECTION.get();
        return bot.level().getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                new AABB(order.center).inflate(order.radius + 40),
                enemy -> CombatBot.hostile(bot, enemy) && peers.stream().anyMatch(peer ->
                        peer.distanceToSqr(enemy) <= range * range && peer.hasLineOfSight(enemy)));
    }

    static void plan(CombatBot bot) {
        var order = bot.orders();
        var peers = bot.level().getEntitiesOfClass(CombatBot.class, new AABB(order.center).inflate(order.radius + 24),
                b -> b.isAlive() && bot.getTeam() == b.getTeam() && !b.isPassenger() && b.artillery == null
                        && !b.recovery.active() && !b.defense.retreat && b.orders().mission == BotOrders.Action.DEFEND
                        && order.center.equals(b.orders().center) && b.orders().personal() == BotOrders.Personal.GROUP
                        && (b == bot || SquadAI.linked(bot,b)));
        peers.sort(Comparator.comparingInt(CombatBot::getId));
        if (peers.isEmpty() || peers.getFirst() != bot) return;
        var enemies = visibleEnemies(bot, peers);
        if (bot.defense.threat!=null && bot.tickCount<bot.defense.threatUntil && bot.defense.pressure>=6
                && bot.tickCount>=bot.defense.nextCounter) {
            double enemyPower=Math.max(bot.defense.threatPower,enemies.stream().mapToDouble(SquadAI::enemyStrength).sum());
            var ready=peers.stream().sorted(Comparator.comparingInt(b -> b.orders().duty==BotOrders.Duty.RESERVE?0:1)).filter(b -> b.loadedRounds()>0 && b.getHealth()>=b.getMaxHealth()*.6
                    && !b.orders().returnFire() && b.tickCount>=b.defense.nextCounter).toList();
            int count=Math.min(ready.size(),peers.size()*2/3);
            if(count>=3 && ready.stream().limit(count).mapToDouble(SquadAI::strength).sum()>=Math.max(8,enemyPower)*1.3) {
                var target=bot.defense.threat;
                var candidates=new java.util.ArrayList<CombatBot>();
                var goals=new java.util.ArrayList<BlockPos>();
                var axis=target.subtract(Vec3.atBottomCenterOf(order.center)).multiply(1,0,1).normalize();
                for(int i=0;i<ready.size() && candidates.size()<count;i++) {
                    var member=ready.get(i);
                    var point=target.subtract(axis.scale(5)).add(-axis.z*(i-count/2.0)*2,0,axis.x*(i-count/2.0)*2);
                    var p=BlockPos.containing(point);
                    if(!bot.level().hasChunkAt(p) || p.distSqr(order.center)>(order.radius+40)*(order.radius+40))continue;
                    var path=member.getNavigation().createPath(p,1);
                    if(path==null || !path.canReach())continue;
                    candidates.add(member);goals.add(path.getEndNode().asBlockPos());
                }
                if(candidates.size()>=3) {
                    for(int i=0;i<candidates.size();i++) {
                        var member=candidates.get(i);
                        member.defense.destination=goals.get(i);member.defense.center=order.center;
                        member.defense.counter=true;member.defense.retreat=false;
                        member.defense.expires=member.tickCount+200;member.defense.nextCounter=member.tickCount+400;
                    }
                    for(var peer:peers){peer.defense.nextCounter=peer.tickCount+400;peer.defense.pressure=0;}
                    return;
                }
            }
        }
        if (enemies.isEmpty()) return;
        var focus = enemies.stream().map(net.minecraft.world.entity.LivingEntity::position).reduce(Vec3.ZERO,Vec3::add).scale(1.0/enemies.size());
        double enemyPower = enemies.stream().mapToDouble(SquadAI::enemyStrength).sum();
        double local = peers.stream().mapToDouble(b -> defensivePower(b, focus)).sum();
        int decision = mode(enemyPower, local, enemies.size());
        if (decision == 0) return;
        var axis = focus.subtract(Vec3.atBottomCenterOf(order.center)).multiply(1,0,1).normalize();
        if (axis.lengthSqr() < .01) axis = new Vec3(0,0,1);
        var anchor = Vec3.atBottomCenterOf(order.center).add(axis.scale(decision == 2 ? -order.radius-14 : order.radius*.45));
        peers.sort(Comparator.comparingDouble(b -> b.distanceToSqr(focus)));
        int count = decision == 2 ? peers.size() : Math.max(1,(peers.size()*2)/3);
        for (int i=0;i<count;i++) {
            var member = peers.get(i);
            if (decision == 2 && defensivePower(member, focus) >= SquadAI.strength(member) * 1.5
                    && enemyPower < local * RadioConfig.RETREAT_RATIO.get() * 1.5) continue;
            if (member.orders().returnFire() && decision != 2) continue;
            double lateral = (i-(count-1)/2.0)*2.5;
            var point = anchor.add(-axis.z*lateral,0,axis.x*lateral);
            var p = BlockPos.containing(point);
            if (decision != 2 && !member.orders().inside(p) || !bot.level().hasChunkAt(p)) continue;
            if (decision == 2) {
                BlockPos protectedPoint = null;
                for (int attempt=0;attempt<48;attempt++) {
                    var candidate = attempt == 0 ? p : p.offset(bot.getRandom().nextInt(17)-8,0,bot.getRandom().nextInt(17)-8);
                    if (!bot.level().hasChunkAt(candidate)) continue;
                    if (!DefenseSurvey.standable(bot.level(), candidate)) candidate = bot.level().getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,candidate);
                    if (member.orders().inside(candidate) || !bot.level().getFluidState(candidate.below()).isEmpty()) continue;
                    var eye = Vec3.atBottomCenterOf(candidate).add(0,1.4,0);
                    if (BotVehicle.visible(member,eye,focus.add(0,1,0))
                            || !bot.level().noCollision(member,member.getDimensions(net.minecraft.world.entity.Pose.STANDING).makeBoundingBox(Vec3.atBottomCenterOf(candidate)))
                            || !bot.level().getBlockState(candidate.below()).isSolidRender(bot.level(),candidate.below())) continue;
                    var route = member.getNavigation().createPath(candidate,0);
                    if (route != null && route.canReach()) { protectedPoint = candidate; break; }
                }
                if (protectedPoint == null) continue;
                p = protectedPoint;
            } else {
                p = bot.level().getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p);
                if (!bot.level().getFluidState(p.below()).isEmpty()) continue;
                var path = member.getNavigation().createPath(p, 1);
                if (path == null || !path.canReach()) continue;
            }
            member.defense.destination = p;
            member.defense.center = order.center;
            member.defense.counter = false;
            member.defense.expires = member.tickCount + (decision == 2 ? 12000 : 120);
            member.defense.retreat = decision == 2;
            member.defense.lastEnemyPower = enemyPower;
            member.defense.regroupUntil = member.tickCount + 300;
        }
    }
}

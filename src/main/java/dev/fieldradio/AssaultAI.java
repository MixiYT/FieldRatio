package dev.fieldradio;

import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class AssaultAI {
    private record Spot(BlockPos feet, double score) {}
    private BlockPos leg, position;
    private int reconsider, release, quietUntil, digAfter;
    private boolean fighting;

    boolean quiet(CombatBot bot) {
        return bot.orders().mission == BotOrders.Action.ASSAULT && bot.orders().route() == BotOrders.Route.MOVE
                && bot.tickCount < quietUntil;
    }

    boolean advance(CombatBot bot, Vec3 contact) {
        var order = bot.orders();
        var destination = order.destination();
        if (!RadioConfig.SQUADS.get() || order.personal() != BotOrders.Personal.GROUP
                || order.route() != BotOrders.Route.MOVE || !CombatBot.supportsWeapon(bot.getMainHandItem())
                || bot.isPassenger() || bot.isInWater() || !bot.onGround()) return false;
        Vec3 goal = Vec3.atBottomCenterOf(destination);
        double distance = bot.position().distanceTo(goal);
        if (distance < 4 || contact != null && bot.distanceToSqr(contact) < 36) {
            quietUntil = 0;
            return false;
        }
        boolean engaged = contact != null && bot.distanceToSqr(contact) <= Math.pow(bot.weaponRange() + 8, 2);
        if (!destination.equals(leg) || engaged != fighting) {
            leg = destination;
            fighting = engaged;
            position = null;
            reconsider = release = quietUntil = 0;
        }
        if (!engaged && distance > 40) return false;
        if (bot.tickCount < release) {
            if (position == null || bot.distanceToSqr(Vec3.atBottomCenterOf(position)) < 1) {
                bot.getNavigation().stop();
                return true;
            }
            if (!bot.getNavigation().isDone()) return true;
            release = 0;
        }
        if (bot.tickCount < reconsider) return false;
        if (!SquadAI.budget(bot).acquire(bot.level().getGameTime(), engaged, bot.getUUID())) return false;
        reconsider = bot.tickCount + 40;
        Vec3 focus = engaged ? contact : goal.add(0, 1.5, 0);
        boolean cover = engaged && bot.distanceToSqr(contact) < Math.pow(bot.weaponRange() - 2, 2)
                && bot.loadedRounds() > 0 && !order.returnFire() && coversGroup(bot);
        if (!engaged || cover) quietUntil = bot.tickCount + 40;
        if (cover && !BotVehicle.visible(bot, bot.position().add(0, .55, 0), focus)
                && SquadAI.firingSpot(bot, bot.blockPosition(), focus)) return hold(bot);
        var candidates = spots(bot, goal, focus, engaged, cover);
        for (int i = 0; i < Math.min(3, candidates.size()); i++) {
            var spot = candidates.get(i).feet();
            var path = bot.getNavigation().createPath(spot, 0);
            if (path == null || !path.canReach() || !bot.getNavigation().moveTo(path, engaged ? 1.18 : .95)) continue;
            position = spot;
            release = bot.tickCount + (engaged ? 64 : 44);
            reconsider = release;
            return true;
        }
        if (!cover) return false;
        if (bot.tickCount >= digAfter && bot.distanceToSqr(contact) >= 18 * 18 && !order.inside(bot.blockPosition())) {
            digAfter = bot.tickCount + 240;
            SquadAI.assaultTrench(bot, contact);
        }
        return hold(bot);
    }

    private boolean hold(CombatBot bot) {
        position = null;
        release = reconsider = bot.tickCount + 36;
        bot.getNavigation().stop();
        return true;
    }

    private boolean coversGroup(CombatBot bot) {
        var peers = bot.level().getEntitiesOfClass(CombatBot.class, bot.getBoundingBox().inflate(18),
                other -> other.isAlive() && !other.isPassenger() && bot.sameUnit(other)
                        && other.orders().mission == BotOrders.Action.ASSAULT
                        && bot.orders().center.equals(other.orders().center)
                        && other.orders().route() == BotOrders.Route.MOVE && other.loadedRounds() > 0
                        && (other == bot || SquadAI.linked(bot, other)));
        peers.sort(Comparator.comparingInt(CombatBot::getId));
        int rank = peers.indexOf(bot);
        long phase = bot.level().getGameTime() / 60;
        return rank >= 0 && (rank + phase) % 2 == 0;
    }

    private ArrayList<Spot> spots(CombatBot bot, Vec3 goal, Vec3 focus, boolean engaged, boolean cover) {
        var choices = new ArrayList<Spot>();
        var forward = goal.subtract(bot.position()).multiply(1, 0, 1).normalize();
        var side = new Vec3(forward.z, 0, -forward.x);
        int reach = Math.min(12, RadioConfig.COVER_RADIUS.get());
        for (int step = cover ? -2 : 4; step <= reach; step += 2) {
            for (int lateral = -reach; lateral <= reach; lateral += 2) {
                var sample = BlockPos.containing(bot.position().add(forward.scale(step)).add(side.scale(lateral)));
                if (!cover && sample.distToCenterSqr(goal) >= bot.distanceToSqr(goal)) continue;
                for (int dy : new int[]{0, 1, -1, 3}) {
                    var feet = sample.above(dy);
                    if (!DefenseSurvey.standable(bot.level(), feet)) continue;
                    var base = Vec3.atBottomCenterOf(feet);
                    boolean hidden = !BotVehicle.visible(bot, base.add(0, 1.55, 0), focus);
                    boolean sheltered = !BotVehicle.visible(bot, base.add(0, .55, 0), focus);
                    boolean indoor = DefenseSurvey.roof(bot.level(), feet);
                    if (cover && (hidden || base.distanceToSqr(focus) > Math.pow(bot.weaponRange(), 2))) continue;
                    if (!sheltered && !indoor && !hidden) continue;
                    if (engaged && !hidden && !SquadAI.firingSpot(bot, feet, focus)) continue;
                    if (!bot.level().getEntitiesOfClass(CombatBot.class, new AABB(feet).inflate(.6),
                            ally -> ally != bot && bot.isAlliedTo(ally)).isEmpty()) continue;
                    double score = base.distanceToSqr(bot.position()) * .12 - step
                            + bot.service.penalty(feet, bot.level().getGameTime());
                    if (indoor) score -= 24;
                    if (sheltered) score -= 18;
                    if (hidden) score += engaged ? 10 : -16;
                    choices.add(new Spot(feet, score));
                    break;
                }
            }
        }
        choices.sort(Comparator.comparingDouble(Spot::score));
        return choices;
    }
}

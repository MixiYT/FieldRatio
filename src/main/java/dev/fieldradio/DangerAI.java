package dev.fieldradio;

import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

final class DangerAI {
    private Vec3 destination;
    private int until, next;
    private boolean pressed;
    private net.minecraft.nbt.CompoundTag order;

    static boolean overwhelmed(double friends, double enemies) {
        return enemies >= Math.max(1, friends) * 2.5;
    }

    boolean tick(CombatBot bot, LivingEntity target) {
        if (destination != null && (!order.equals(bot.orders().save()) || bot.tickCount >= until
                || bot.distanceToSqr(destination) < 3)) {
            destination = null;
        }
        if (destination != null) {
            if (bot.tickCount % 8 == 0) bot.getNavigation().moveTo(destination.x, destination.y, destination.z, 1.22);
            bot.activity("falling_back");
            return true;
        }
        Vec3 threat = bot.knownPosition(target);
        if (threat == null || bot.tickCount < next || bot.isPassenger() || bot.artillery != null
                || bot.orders().personal() != BotOrders.Personal.GROUP
                || bot.orders().mission == BotOrders.Action.DEFEND || bot.orders().route() == BotOrders.Route.HOLD) return false;
        next = bot.tickCount + 40;
        var friends = bot.level().getEntitiesOfClass(CombatBot.class, bot.getBoundingBox().inflate(20),
                b -> b.isAlive() && bot.isAlliedTo(b) && (b == bot || SquadAI.linked(bot,b)));
        var enemies = bot.level().getEntitiesOfClass(LivingEntity.class, bot.getBoundingBox().inflate(24),
                e -> CombatBot.hostile(bot,e) && bot.hasLineOfSight(e));
        double ours = friends.stream().mapToDouble(SquadAI::strength).sum();
        double theirs = enemies.stream().mapToDouble(SquadAI::enemyStrength).sum();
        double entry = bot.role().equals("medic") ? 2 : bot.role().equals("commander") ? 3 : 2.5;
        pressed = theirs >= Math.max(1, ours) * (pressed ? entry - .75 : entry);
        if (!pressed) return false;
        var away = bot.position().subtract(threat).multiply(1, 0, 1).normalize();
        if (away.lengthSqr() < .01) away = new Vec3(1,0,0);
        // Peers choose the same general direction, with small offsets to avoid crowding.
        double side = friends.size() > 1 ? (Math.floorMod(bot.getId(), 5) - 2) * 1.5 : 0;
        Vec3 base = bot.position().add(away.scale(12)).add(-away.z * side, 0, away.x * side);
        var candidates = new java.util.ArrayList<BlockPos>();
        for (int i = 0; i < 40; i++) {
            var p = BlockPos.containing(base).offset(bot.getRandom().nextInt(11)-5, bot.getRandom().nextInt(7)-3, bot.getRandom().nextInt(11)-5);
            if (!bot.level().hasChunkAt(p) || !bot.level().getWorldBorder().isWithinBounds(p)
                    || !bot.level().getFluidState(p).isEmpty()
                    || !bot.level().getBlockState(p.below()).isSolidRender(bot.level(),p.below())) continue;
            candidates.add(p);
        }
        candidates.sort(Comparator.comparingDouble(p -> {
            Vec3 eye = Vec3.atBottomCenterOf(p).add(0, 1.3, 0);
            return p.distToCenterSqr(base) + (BotVehicle.visible(bot, eye, threat) ? 40 : 0);
        }));
        for (var p : candidates.stream().limit(12).toList()) {
            var path = bot.getNavigation().createPath(p, 0);
            if (path == null || !path.canReach()) continue;
            destination = Vec3.atBottomCenterOf(p);
            order = bot.orders().save();
            until = bot.tickCount + 120;
            if (bot.prone()) bot.setProne(false);
            bot.getNavigation().moveTo(destination.x, destination.y, destination.z, 1.22);
            return true;
        }
        return false;
    }
}

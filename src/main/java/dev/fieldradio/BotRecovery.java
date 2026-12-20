package dev.fieldradio;

import net.minecraft.world.phys.Vec3;
import net.minecraft.core.BlockPos;

final class BotRecovery {
    private Vec3 home, retreat;
    private net.minecraft.nbt.CompoundTag order;
    private int until, useAt, retry;

    static int supplies(CombatBot bot) {
        for (int i = 0; i < CombatBot.PACK_SIZE; i++) {
            var stack = bot.pack.getItem(i);
            var food = stack.getFoodProperties(bot);
            if (BotTeam.bandage(stack) || food != null && food.nutrition() > 0) return i;
        }
        return -1;
    }

    static boolean covered(CombatBot bot, net.minecraft.world.entity.LivingEntity enemy) {
        return !bot.level().getEntitiesOfClass(CombatBot.class, bot.getBoundingBox().inflate(18),
                ally -> ally != bot && ally.isAlive() && bot.isAlliedTo(ally) && !ally.recovery.active()
                        && ally.loadedRounds() > 0 && ally.getHealth() >= ally.getMaxHealth() * .5
                        && ally.orders().canEngage(ally, enemy) && ally.hasLineOfSight(enemy)).isEmpty();
    }

    boolean active() { return home != null; }

    boolean tick(CombatBot bot) {
        if (active() && (!order.equals(bot.orders().save()) || bot.tickCount > until)) {
            home = null;
            bot.getNavigation().stop();
            return false;
        }
        if (!active()) {
            var enemy = bot.getLastHurtByMob();
            if (bot.tickCount < retry || bot.isPassenger() || bot.artillery != null || supplies(bot) < 0
                    || bot.getHealth() > bot.getMaxHealth() * .7 || enemy == null || !CombatBot.hostile(bot, enemy)
                    || bot.tickCount - bot.getLastHurtByMobTimestamp() > 100 || !covered(bot, enemy)) return false;
            retry = bot.tickCount + 80;
            var away = bot.position().subtract(enemy.position()).multiply(1,0,1).normalize();
            for (int angle : new int[]{0, 40, -40, 75, -75}) {
                var point = bot.position().add(away.yRot(angle * (float)Math.PI / 180).scale(7));
                var pos = BlockPos.containing(point);
                if (!bot.level().hasChunkAt(pos) || !bot.level().getWorldBorder().isWithinBounds(pos)) continue;
                var path = bot.getNavigation().createPath(pos, 1);
                if (path == null || !path.canReach() || !bot.level().getFluidState(pos).isEmpty()) continue;
                home = bot.position();
                retreat = Vec3.atBottomCenterOf(pos);
                order = bot.orders().save();
                until = bot.tickCount + 220;
                useAt = 0;
                break;
            }
            if (!active()) return false;
            if (bot.prone()) bot.setProne(false);
        }
        bot.setAggressive(false);
        if (retreat != null) {
            bot.activity("recovering");
            if (bot.distanceToSqr(retreat) > 3 && bot.tickCount < until - 100) {
                if (bot.tickCount % 8 == 0) bot.getNavigation().moveTo(retreat.x, retreat.y, retreat.z, 1.2);
                return true;
            }
            bot.getNavigation().stop();
            if (useAt == 0) useAt = bot.tickCount + 32;
            if (bot.tickCount < useAt) return true;
            heal(bot);
            retreat = null;
        }
        bot.activity("returning");
        if (bot.distanceToSqr(home) <= 3) { home = null; return false; }
        if (bot.tickCount % 8 == 0) bot.getNavigation().moveTo(home.x, home.y, home.z, 1.1);
        return true;
    }

    static boolean heal(CombatBot bot) {
        int slot = supplies(bot);
        if (slot < 0 || bot.getHealth() >= bot.getMaxHealth()) return false;
        var stack = bot.pack.getItem(slot);
        var food = stack.getFoodProperties(bot);
        boolean kit = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().equals("big_medkit");
        boolean bandage = BotTeam.bandage(stack);
        bot.pack.removeItem(slot, 1);
        bot.heal(bandage ? 32 : food.nutrition());
        if (kit) bot.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.REGENERATION, 100, 3));
        if (food != null) food.usingConvertsTo().ifPresent(s -> bot.spawnAtLocation(s.copy()));
        return true;
    }
}

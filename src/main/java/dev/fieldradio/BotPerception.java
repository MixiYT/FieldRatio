package dev.fieldradio;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

final class BotPerception {
    enum Sense { SIGHT, SOUND, SUPPRESSION }

    record Observation(Sense sense, UUID observer, ResourceKey<Level> dimension, BlockPos position,
                       long observedAt, long expires, double confidence) {
        static Observation at(CombatBot observer, Sense sense, BlockPos position, int duration, double confidence) {
            long now = observer.level().getGameTime();
            return new Observation(sense, observer.getUUID(), observer.level().dimension(), position.immutable(),
                    now, now + duration, confidence);
        }

        boolean current(CombatBot bot) {
            return dimension.equals(bot.level().dimension()) && expires > bot.level().getGameTime();
        }
    }

    private Observation suppression;

    boolean isSuppressed(CombatBot bot) { return suppression != null && suppression.current(bot); }
    private Projectile grenade;
    private int nextEscape;
    private boolean escaping;

    static void projectileTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Projectile shot) || !(shot.level() instanceof ServerLevel level)
                || !level.getServer().isSameThread() || !RadioConfig.BOTS.get() || !RadioConfig.SQUADS.get()) return;
        var id = BuiltInRegistries.ENTITY_TYPE.getKey(shot.getType());
        if (id.getNamespace().equals("superbwarfare")
                && (id.getPath().equals("hand_grenade") || id.getPath().equals("rgo_grenade"))) {
            if (!shot.onGround() && shot.getDeltaMovement().lengthSqr() > .04) return;
            if (shot.tickCount % 4 != 0) return;
            for (var bot : level.getEntitiesOfClass(CombatBot.class, shot.getBoundingBox().inflate(9),
                    b -> b.isAlive() && !b.isPassenger() && b.service.down == 0)) {
                if (BotVehicle.visible(bot, bot.getEyePosition(), shot.position())) bot.perception.grenade = shot;
            }
            return;
        }
        if (!(shot.getOwner() instanceof LivingEntity shooter)
                || !(id.getNamespace().equals("tacz") && id.getPath().contains("bullet")
                || id.getNamespace().equals("superbwarfare") && id.getPath().equals("projectile"))) return;
        Vec3 end = shot.position();
        Vec3 start = new Vec3(shot.xo, shot.yo, shot.zo);
        Vec3 segment = end.subtract(start);
        if (segment.lengthSqr() < .01 || segment.lengthSqr() > 1024) return;
        for (var bot : level.getEntitiesOfClass(CombatBot.class, new AABB(start, end).inflate(2),
                b -> CombatBot.hostile(b, shooter) && b.isAlive() && !b.isPassenger())) {
            Vec3 eye = bot.getEyePosition();
            double t = Math.clamp(eye.subtract(start).dot(segment) / segment.lengthSqr(), 0, 1);
            Vec3 closest = start.add(segment.scale(t));
            if (eye.distanceToSqr(closest) <= 4 && BotVehicle.visible(bot, eye, closest))
                bot.perception.suppression = Observation.at(bot, Sense.SUPPRESSION, BlockPos.containing(closest), 18, .3);
        }
    }

    boolean takeCover(CombatBot bot) {
        if (!isSuppressed(bot) || bot.isPassenger()) return false;
        bot.duckUnderFire();
        if (bot.orders().route() == BotOrders.Route.FREE && bot.tickCount % 5 < 3) {
            bot.setAggressive(false);
            if (bot.getNavigation().isDone()) bot.activity("covering");
            return true;
        }
        return false;
    }

    boolean evade(CombatBot bot) {
        if (grenade == null || grenade.isRemoved() || grenade.level() != bot.level() || bot.isPassenger()) {
            if (escaping) bot.getNavigation().stop();
            escaping = false;
            grenade = null;
            return false;
        }
        Vec3 threat = grenade.position();
        if (!escaping && bot.distanceToSqr(threat) > 81) {
            if (bot.distanceToSqr(threat) > 144) grenade = null;
            return false;
        }
        if (escaping && bot.getNavigation().isDone()
                && (bot.distanceToSqr(threat) >= 100 || !BotVehicle.visible(bot, bot.getEyePosition(), threat))) {
            escaping = false;
            return false;
        }
        if (bot.tickCount >= nextEscape && (!escaping || bot.getNavigation().isDone())
                && (bot.distanceToSqr(threat) < 100 && BotVehicle.visible(bot, bot.getEyePosition(), threat))) {
            nextEscape = bot.tickCount + 8;
            Vec3 away = bot.position().subtract(threat).multiply(1, 0, 1).normalize();
            if (away.lengthSqr() < .01) away = new Vec3(1, 0, 0);
            Vec3 side = new Vec3(-away.z, 0, away.x);
            for (int offset : new int[]{0, 4, -4}) {
                BlockPos goal = BlockPos.containing(bot.position().add(away.scale(8)).add(side.scale(offset)));
                if (!bot.level().hasChunkAt(goal) || !bot.level().getWorldBorder().isWithinBounds(goal)) continue;
                var path = bot.getNavigation().createPath(goal, 1);
                if (path == null || !path.canReach()) continue;
                bot.setProne(false);
                bot.getNavigation().moveTo(path, 1.35);
                escaping = true;
                break;
            }
        }
        if (escaping) {
            bot.activity("falling_back");
            bot.setAggressive(false);
        }
        return escaping;
    }
}


package dev.fieldradio;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;

public final class BotSeats {
    public static boolean controlled(Entity e) { return e instanceof CombatBot; }

    private static final java.util.concurrent.ConcurrentHashMap<java.util.UUID, Long> PROTECTED = new java.util.concurrent.ConcurrentHashMap<>();

    static void protect(Entity entity, long until) {
        if (entity != null && !entity.level().isClientSide) {
            PROTECTED.merge(entity.getUUID(), until, Math::max);
        }
    }

    static void unprotect(java.util.UUID id) {
        if (id != null) PROTECTED.remove(id);
    }

    public static boolean needsServerThread(Entity entity) {
        if (entity instanceof CombatBot || entity instanceof PostEntity) return true;
        Long until = PROTECTED.get(entity.getUUID());
        if (until != null) {
            if (until > entity.level().getGameTime()) return true;
            PROTECTED.remove(entity.getUUID(), until);
        }
        if (entity.isVehicle()) for (Entity rider : entity.getPassengers())
            if (rider instanceof CombatBot) return true;
        return false;
    }

    static boolean canFirePersonalWeapon(CombatBot bot, VehicleEntity vehicle) {
        int seat = vehicle.getSeatIndex(bot);
        return seat > 0 && vehicle.getSeat(seat) != null && !vehicle.hasWeapon(seat)
                && !vehicle.banHand(bot) && !vehicle.isEnclosed(bot);
    }

    static boolean canAimAt(CombatBot bot, VehicleEntity vehicle, net.minecraft.world.phys.Vec3 point) {
        var seat = vehicle.getSeat(bot);
        if (seat == null) return false;
        var direction = point.subtract(bot.getEyePosition());
        var forward = vehicle.getTransformDirection(1, bot);
        double yaw = Math.toDegrees(Math.atan2(-direction.x, direction.z));
        double base = Math.toDegrees(Math.atan2(-forward.x, forward.z));
        double turn = net.minecraft.util.Mth.wrapDegrees(yaw - base);
        double pitch = -Math.toDegrees(Math.atan2(direction.y, direction.horizontalDistance()));
        return turn >= seat.getMinYaw() && turn <= seat.getMaxYaw()
                && pitch >= -seat.getMaxPitch() && pitch <= -seat.getMinPitch();
    }

    static int freeSeat(VehicleEntity vehicle, boolean preferWeapon, int first) {
        int fallback = -1;
        if (vehicle.isWreck()) return fallback;
        for (int seat = first; seat < vehicle.getMaxPassengers(); seat++) {
            if (vehicle.getNthEntity(seat) != null) continue;
            if (!preferWeapon || vehicle.hasWeapon(seat)) return seat;
            if (fallback == -1) fallback = seat;
        }
        return fallback;
    }

    static boolean boardFollower(CombatBot bot, VehicleEntity vehicle) {
        int seat = freeSeat(vehicle, true, 1);
        protect(vehicle, bot.level().getGameTime() + 40);
        if (seat < 0 || !bot.startRiding(vehicle)) return false;
        if (vehicle.getSeatIndex(bot) != seat && !vehicle.changeSeat(bot, seat)) {
            bot.stopRiding();
            return false;
        }
        return true;
    }

    public static boolean yieldDriver(VehicleEntity vehicle, Entity previousDriver) {
        if (!(previousDriver instanceof CombatBot bot)) return false;
        if (vehicle.level().isClientSide) return true;
        int seat = freeSeat(vehicle, true, 1);
        if (seat < 0) return false;
        BotVehicle.clearInput(bot, vehicle);
        return vehicle.changeSeat(bot, seat);
    }
}

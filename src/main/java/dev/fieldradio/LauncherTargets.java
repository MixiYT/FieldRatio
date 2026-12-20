package dev.fieldradio;

import com.atsuishio.superbwarfare.data.vehicle.subdata.VehicleType;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.tools.SeekTool;
import net.minecraft.world.entity.Entity;

public final class LauncherTargets {
    public static boolean withinHeight(Entity entity, double min, double max) {
        return isBotAircraft(entity) || SeekTool.IN_HEIGHT_RANGE.test(entity, min, max);
    }

    private static boolean isBotAircraft(Entity entity) {
        if (!(entity instanceof VehicleEntity vehicle) || vehicle.onGround() || vehicle.isWreck()
                || !(vehicle.getFirstPassenger() instanceof CombatBot)) return false;
        var type = vehicle.getVehicleType();
        return type == VehicleType.AIRPLANE || type == VehicleType.HELICOPTER;
    }
}

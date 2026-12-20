package dev.fieldradio;

import com.atsuishio.superbwarfare.entity.vehicle.MortarEntity;
import com.atsuishio.superbwarfare.entity.vehicle.Type63Entity;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.item.projectile.MediumRocketItem;
import com.atsuishio.superbwarfare.item.projectile.MortarShellItem;
import com.atsuishio.superbwarfare.tools.TrajectoryCalculator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;


final class BotArtillery {
    static boolean supported(VehicleEntity weapon) {
        return weapon instanceof MortarEntity || weapon instanceof Type63Entity;
    }

    static void issue(ServerPlayer player, FieldRadio.CrewOrder order) {
        var level = player.serverLevel();
        if (player.isSpectator() || !(level.getEntity(order.bot()) instanceof CombatBot bot)
                || !bot.isAlive() || !BotOrders.canCommand(bot, player)
                || bot.distanceToSqr(player) > 256 * 256) return;
        if (order.rounds() == 0) {
            if (bot.artillery != null) bot.artillery.finish(bot, "stopped");
            return;
        }
        var point = order.target();
        var ammo = BuiltInRegistries.ITEM.get(order.ammo());
        if (!RadioConfig.BOTS.get() || bot.getVehicle() != null
                || order.radius() < 0 || order.radius() > 32 || order.rounds() < 1 || order.rounds() > 12
                || !(level.getEntity(order.weapon()) instanceof VehicleEntity vehicle) || !canUse(vehicle, player)
                || bot.distanceToSqr(vehicle) > 64 * 64 || !level.hasChunkAt(point)
                || !level.getWorldBorder().isWithinBounds(point)
                || !(vehicle instanceof MortarEntity && ammo instanceof MortarShellItem
                    || vehicle instanceof Type63Entity && ammo instanceof MediumRocketItem)) {
            player.displayClientMessage(Component.translatable("fieldradio.crew.invalid"), true);
            return;
        }
        var assignment = vehicle.getPersistentData();
        if (assignment.hasUUID("fieldradio_operator") && !assignment.getUUID("fieldradio_operator").equals(bot.getUUID())
                && assignment.getLong("fieldradio_operator_until") > level.getGameTime()) {
            var operator = level.getEntity(assignment.getUUID("fieldradio_operator"));
            if (operator instanceof CombatBot current && current.isAlive()
                    && current.artillery != null && current.artillery.isUsing(vehicle)) {
                player.displayClientMessage(Component.translatable("fieldradio.crew.busy"), true);
                return;
            }
            assignment.remove("fieldradio_operator");
            assignment.remove("fieldradio_operator_until");
        }
        var target = point.atY(level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                point.getX(), point.getZ()));
        if (bot.artillery != null) bot.artillery.finish(bot, null);
        bot.artillery = new BotArtillery(player, vehicle, target, ammo, order.radius(), order.rounds());
        BotSeats.protect(vehicle, bot.artillery.expires);
        assignment.putUUID("fieldradio_operator", bot.getUUID());
        assignment.putLong("fieldradio_operator_until", bot.artillery.expires);
        player.displayClientMessage(Component.translatable("fieldradio.crew.ready"), true);
    }

    private static boolean canUse(VehicleEntity gun, ServerPlayer player) {
        var driver = gun.getLastDriver();
        return !player.isSpectator() && gun.isAlive() && !gun.isWreck() && !gun.getLocked() && gun.getPassengers().isEmpty()
                && (driver == null || driver == player || player.isAlliedTo(driver)
                    || driver instanceof CombatBot bot && BotOrders.canCommand(bot, player));
    }

    private final UUID caller, gun;
    private final BlockPos target;
    private final Item ammo;
    private final int radius;
    private final long expires;
    private int remaining;
    private Vec3 point;

    private BotArtillery(ServerPlayer caller, VehicleEntity gun, BlockPos target, Item ammo, int radius, int rounds) {
        this.caller = caller.getUUID();
        this.gun = gun.getUUID();
        this.target = target.immutable();
        this.ammo = ammo;
        this.radius = radius;
        remaining = rounds;
        expires = gun.level().getGameTime() + 1200;
    }

    void tick(CombatBot bot) {
        var level = (ServerLevel) bot.level();
        var player = level.getServer().getPlayerList().getPlayer(caller);
        if (player == null || player.level() != level || !BotOrders.canCommand(bot, player) || level.getGameTime() >= expires
                || !(level.getEntity(gun) instanceof VehicleEntity vehicle) || !canUse(vehicle, player)) {
            finish(bot, "stopped");
            return;
        }
        if (bot.distanceToSqr(vehicle) > 25) {
            if (bot.tickCount % 8 == 0) bot.getNavigation().moveTo(vehicle, 1.15);
            return;
        }
        bot.getNavigation().stop();
        if (vehicle instanceof MortarEntity mortar && mortar.getEntityData().get(MortarEntity.FIRE_TIME) > 0) return;
        if (remaining == 0) {
            finish(bot, "done");
            return;
        }
        if (vehicle instanceof Type63Entity rocket && rocket.getCooldown() > 0) return;
        if (!hasAmmo(bot, vehicle, ammo)) {
            finish(bot, "no_ammo");
            return;
        }
        if (point == null) {
            double angle = bot.getRandom().nextDouble() * Math.TAU;
            double distance = Math.sqrt(bot.getRandom().nextDouble()) * radius;
            point = Vec3.atCenterOf(target).add(Math.cos(angle) * distance, -.5, Math.sin(angle) * distance);
        }
        boolean mortar = vehicle instanceof MortarEntity;
        var data = vehicle.getGunData(mortar ? "Main" : ((MediumRocketItem) ammo).type.toString());
        if (data == null) { finish(bot, "no_ammo"); return; }
        Vec3 origin = mortar ? vehicle.getEyePosition() : ((Type63Entity) vehicle).getShootPos(1);
        Vec3 launch = solution(vehicle, origin, point, vehicle.getProjectileVelocity(data), vehicle.getProjectileGravity(data), !mortar);
        if (launch == null) { finish(bot, "out_of_range"); return; }
        if (!aim(vehicle, launch)) return;
        int slot = findAmmo(bot, vehicle, ammo);
        if (slot < 0) {
            finish(bot, "no_ammo");
            return;
        }
        if (fire(bot, player, vehicle, slot, launch, point)) {
            remaining--;
            point = null;
        }
    }

    private static boolean aim(VehicleEntity vehicle, Vec3 launch) {
        float yaw = (float) Math.toDegrees(Mth.atan2(-launch.x, launch.z));
        float pitch = pitch(launch);
        if (vehicle instanceof MortarEntity tube) {
            tube.getEntityData().set(MortarEntity.TARGET_YAW, yaw);
            tube.getEntityData().set(MortarEntity.TARGET_PITCH, pitch);
            return tube.getLookAngle().dot(launch.normalize()) >= .9998;
        }
        if (vehicle instanceof Type63Entity launcher) {
            launcher.setYRot(launcher.getYRot() + Mth.clamp(Mth.wrapDegrees(yaw - launcher.getYRot()), -5, 5));
            launcher.getEntityData().set(Type63Entity.TARGET_YAW, 0f);
            launcher.getEntityData().set(Type63Entity.TARGET_PITCH, pitch);
            return launcher.getBarrelVector(1).dot(launch.normalize()) >= .9998;
        }
        return false;
    }

    private static boolean hasAmmo(CombatBot bot, VehicleEntity vehicle, Item ammo) {
        boolean hasFree = false;
        for (int i = 0; i < vehicle.getContainerSize(); i++) {
            var stack = vehicle.getItem(i);
            if (stack.is(ammo)) return true;
            if (stack.isEmpty() && (vehicle instanceof Type63Entity && ammo instanceof MediumRocketItem
                    || vehicle instanceof MortarEntity && ammo instanceof MortarShellItem && vehicle.canPlaceItem(i, new ItemStack(ammo)))) {
                hasFree = true;
            }
        }
        if (!hasFree) return false;
        for (var source : new net.minecraft.world.Container[]{bot.pack, BotSupply.nearby(bot)}) {
            if (source == null) continue;
            for (int i = 0; i < source.getContainerSize(); i++) {
                if (source.getItem(i).is(ammo)) return true;
            }
        }
        return false;
    }

    static boolean fire(CombatBot bot, ServerPlayer player, VehicleEntity vehicle, int slot, Vec3 launch, Vec3 point) {
        float yaw = (float) Math.toDegrees(Mth.atan2(-launch.x, launch.z));
        float pitch = pitch(launch);
        if (vehicle instanceof MortarEntity tube) {
            tube.getEntityData().set(MortarEntity.TARGET_YAW, yaw);
            tube.getEntityData().set(MortarEntity.TARGET_PITCH, pitch);
            if (tube.getLookAngle().dot(launch.normalize()) < .9998) return false;
            tube.getEntityData().set(MortarEntity.NEED_RESET_TARGET, false);
            if (tube.getEntityData().get(MortarEntity.FIRE_TIME) != 0) return false;
            tube.vehicleShoot(bot, "Main", point);
            return tube.getEntityData().get(MortarEntity.FIRE_TIME) > 0;
        } else if (vehicle instanceof Type63Entity launcher) {
            launcher.setYRot(launcher.getYRot() + Mth.clamp(Mth.wrapDegrees(yaw - launcher.getYRot()), -5, 5));
            launcher.getEntityData().set(Type63Entity.TARGET_YAW, 0f);
            launcher.getEntityData().set(Type63Entity.TARGET_PITCH, pitch);
            if (launcher.getBarrelVector(1).dot(launch.normalize()) < .9998) return false;
            launcher.updateOBB();
            launcher.shoot(player, slot);
            launcher.setItem(slot, ItemStack.EMPTY);
            launcher.setChanged();
        }
        return true;
    }

    private static String rocketName(ItemStack stack) {
        return ((MediumRocketItem) stack.getItem()).type.toString();
    }

    static int findAmmo(CombatBot bot, VehicleEntity vehicle, Item ammo) {
        for (int i = 0; i < vehicle.getContainerSize(); i++) {
            if (vehicle.getItem(i).is(ammo)) return i;
        }
        for (var source : new net.minecraft.world.Container[]{bot.pack, BotSupply.nearby(bot)}) {
            if (source == null) continue;
            for (int i = 0; i < source.getContainerSize(); i++) {
                if (!source.getItem(i).is(ammo)) continue;
                for (int free = 0; free < vehicle.getContainerSize(); free++) {
                    if (!vehicle.getItem(free).isEmpty()) continue;
                    // Type63 rejects automation slots. Mirror its single-item player interaction.
                    if (vehicle instanceof Type63Entity launcher) {
                        if (!(ammo instanceof MediumRocketItem) || launcher.getCooldown() > 0) continue;
                    } else if (!(vehicle instanceof MortarEntity) || !(ammo instanceof MortarShellItem)
                            || !vehicle.canPlaceItem(free, source.getItem(i))) continue;
                    var round = source.removeItem(i, 1);
                    // Match SBW's manual loading path. The automation setter starts an ownerless shot.
                    if (vehicle instanceof MortarEntity tube) tube.getItems().set(free, round);
                    else vehicle.setItem(free, round);
                    return free;
                }
            }
        }
        return -1;
    }

    static Vec3 solution(VehicleEntity vehicle, Vec3 origin, Vec3 point, double speed, double gravity, boolean low) {
        for (boolean flat : new boolean[]{low, !low}) {
            Vec3 launch = TrajectoryCalculator.calculateLaunchVector(origin, point, speed, gravity, flat);
            if (launch != null && pitch(launch) >= -vehicle.getTurretMaxPitch()
                    && pitch(launch) <= -vehicle.getTurretMinPitch()) return launch;
        }
        return null;
    }

    private static float pitch(Vec3 launch) {
        return (float) -Math.toDegrees(Mth.atan2(launch.y, launch.horizontalDistance()));
    }

    boolean isUsing(VehicleEntity vehicle) { return gun.equals(vehicle.getUUID()); }

    void finish(CombatBot bot, String status) {
        bot.artillery = null;
        BotSeats.unprotect(gun);
        bot.getNavigation().stop();
        var level = (ServerLevel) bot.level();
        if (level.getEntity(gun) instanceof VehicleEntity vehicle) {
            var data = vehicle.getPersistentData();
            if (data.hasUUID("fieldradio_operator") && data.getUUID("fieldradio_operator").equals(bot.getUUID())) {
                data.remove("fieldradio_operator");
                data.remove("fieldradio_operator_until");
            }
        }
        var player = level.getServer().getPlayerList().getPlayer(caller);
        if (status != null && player != null) player.displayClientMessage(Component.translatable("fieldradio.crew." + status), true);
    }
}


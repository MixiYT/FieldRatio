package dev.fieldradio;

import com.atsuishio.superbwarfare.data.vehicle.subdata.VehicleType;
import com.atsuishio.superbwarfare.data.gun.GunProp;
import com.atsuishio.superbwarfare.data.gun.GunData;
import com.atsuishio.superbwarfare.data.gun.ShootParameters;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.network.message.receive.VehicleShootClientMessage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

final class BotVehicle {
    private static final int FORWARD = 4, BACK = 8, DOWN = 32;

    static void step(CombatBot bot, VehicleEntity vehicle, LivingEntity target) {
        bot.getNavigation().stop();
        if (vehicle.isWreck() || (vehicle.getHealth()<vehicle.getMaxHealth()*.12 && safeToDismount(vehicle))) {
            bot.stopRiding();
            return;
        }
        Vec3 aim = target == null ? null : aimPoint(target);
        boolean airTarget = target != null && target.getVehicle() instanceof VehicleEntity enemy && aircraft(enemy);
        if (vehicle.getFirstPassenger() == bot) {
            if (bot.tickCount%40==0 && vehicle.onGround() && vehicle.getDeltaMovement().horizontalDistance()<.1)
                maintain(bot,vehicle);
            var depot=bot.service.supply(bot);
            if (vehicle.getVehicleType()==VehicleType.HELICOPTER && depot!=null && vehicle.getMaxEnergy()>0
                    && vehicle.getEnergy()<vehicle.getMaxEnergy()*.15 && bot.orders().air!=BotOrders.Air.PARKED
                    && bot.orders().air!=BotOrders.Air.LAND && bot.level().hasChunkAt(depot)
                    && bot.level().getBlockEntity(depot) instanceof net.minecraft.world.level.block.entity.BarrelBlockEntity) {
                var pad=Vec3.atBottomCenterOf(depot.above());
                if (landingSite(vehicle,pad)) {
                    bot.service.call(bot,"base");
                    bot.orders().apply(bot,BotOrders.Action.LAND,depot.above(),false,null);
                }
            }
            if(bot.service.waiting)clearControls(vehicle);
            else {
                long started = RadioDebug.start();
                navigate(bot, vehicle, aim, airTarget);
                if (started != 0) RadioDebug.navigation(started);
            }
            if(!bot.isPassenger())return;
        }
        engage(bot,vehicle,target,aim);
    }

    private static void navigate(CombatBot bot,VehicleEntity vehicle,Vec3 aim,boolean airTarget) {
            boolean escort = bot.orders().escort && !aircraft(vehicle);
            var destination = bot.orders().destination();
            Vec3 next = bot.orders().escortDestination(bot);
            if (escort && next == null) {
                // A missing moving target is not the fixed point stored by the FREE order.
                bot.driving().reset();
                clearControls(vehicle);
                return;
            }
            if (next == null && destination != null) next = Vec3.atBottomCenterOf(destination);
            boolean through = !aircraft(vehicle) && !bot.orders().finalMoveLeg();
            double radius = through ? 3.5 : bot.orders().finalMoveLeg() ? 6 : 3;
            if (!escort && next != null && horizontalDistance(vehicle, next) < radius
                    && (through || aircraft(vehicle) || vehicle.getDeltaMovement().horizontalDistance() < .06)
                    && (aircraft(vehicle) || bot.orders().route()!=BotOrders.Route.DROP_OFF || Math.abs(vehicle.getY()-next.y)<3)) {
                if (bot.orders().route() == BotOrders.Route.DROP_OFF && safeToDismount(vehicle)) {
                    for (var passenger : java.util.List.copyOf(vehicle.getPassengers())) {
                        if (passenger instanceof CombatBot soldier && (soldier == bot || bot.isAlliedTo(soldier))) {
                            soldier.releaseVehicle();
                            soldier.orders().finishDropOff(soldier.blockPosition());
                        }
                    }
                    return;
                }
                bot.orders().arrive();
                if (bot.orders().route() == BotOrders.Route.PATROL || bot.orders().route() == BotOrders.Route.MOVE)
                    next = Vec3.atBottomCenterOf(bot.orders().destination());
                else if(!aircraft(vehicle)) next=null;
            }
            if(bot.orders().mission==BotOrders.Action.ASSAULT && bot.orders().route()==BotOrders.Route.HOLD) {
                if(aircraft(vehicle) && !vehicle.onGround()) {
                    if(vehicle.getVehicleType()==VehicleType.HELICOPTER && vehicle.getPassengers().stream().anyMatch(
                            e -> e instanceof CombatBot b && b!=bot && !vehicle.hasWeapon(vehicle.getSeatIndex(b))))
                        bot.orders().air=BotOrders.Air.LAND;
                } else {
                    if(aircraft(vehicle))bot.orders().air=BotOrders.Air.PARKED;
                    next=null;
                    clearControls(vehicle);
                    if(vehicle.onGround() && !vehicle.isInWater() && vehicle.getDeltaMovement().horizontalDistance()<.12) {
                        unloadAssault(vehicle,bot);
                        if(!bot.isPassenger())return;
                    }
                }
            }
            if (aircraft(vehicle)) {
                boolean landing = bot.orders().air == BotOrders.Air.LAND;
                if (bot.orders().air == BotOrders.Air.PARKED) {
                    clearControls(vehicle);
                } else if (landing && next != null) {
                    land(bot,vehicle,next);
                } else fly(vehicle, next, aim, airTarget);
            }
            else if(bot.orders().mission==BotOrders.Action.DEFEND && bot.orders().inside(vehicle.blockPosition())) clearControls(vehicle);
            else bot.driving().step(vehicle, next, bot.orders().finalMoveLeg() ? 5.5 : 0, escort);
    }

    private static void engage(CombatBot bot,VehicleEntity vehicle,LivingEntity target,Vec3 aim) {
        bot.setAggressive(aim != null);
        if (aim == null) return;
        var gun = vehicle.getGunData(bot);
        if (gun == null) return;
        Vec3 muzzle = vehicle.getShootPos(bot, 1);
        if (!visible(bot, muzzle, aim)) return;
        Vec3 delta = aim.subtract(muzzle);
        if (delta.lengthSqr() > 90 * 90 || delta.lengthSqr() < 4) return;
        Vec3 sight = aim.subtract(bot.getEyePosition());
        float yaw = (float) Math.toDegrees(Mth.atan2(-sight.x, sight.z));
        float pitch = (float) -Math.toDegrees(Mth.atan2(sight.y, sight.horizontalDistance()));
        bot.turnTo(yaw, pitch);
        int seat = vehicle.getSeatIndex(bot);
        boolean mainTurret = seat == vehicle.getTurretControllerIndex();
        boolean weaponStation = vehicle.hasPassengerWeaponStation()
                && seat == vehicle.getPassengerWeaponStationControllerIndex();
        Vec3 aimStep=delta.normalize();
        if(!aircraft(vehicle)) {
            var current=mainTurret?vehicle.getBarrelVector(1)
                    :weaponStation?vehicle.getPassengerWeaponStationVector(1):vehicle.getShootVec(bot, 1);
            aimStep=slew(current,aimStep,RadioConfig.TURRET_SPEED.get().floatValue());
        }
        if (mainTurret && (!aircraft(vehicle) || vehicle.getVehicleType()==VehicleType.HELICOPTER))
            vehicle.turretAutoAimFromVector(aimStep);
        else if (weaponStation) vehicle.passengerWeaponAutoAimFormVector(aimStep);
        if (bot.tickCount % 12 != 0) return;
        Vec3 barrel = vehicle.getShootVec(bot, 1).normalize();
        if (barrel.dot(delta.normalize()) < (aircraft(vehicle) ? 0.94 : 0.98)
                || !bot.clearLane(muzzle, aim, target)) return;
        UUID lock = target.getVehicle() == null ? target.getUUID() : target.getVehicle().getUUID();
        String station=vehicle.getGunName(seat);
        if (RadioConfig.BOTS_INFINITE_VEHICLE_AMMO.get()) {
            if (!ready(vehicle, station)) return;
            shootWithVirtualAmmo(bot, vehicle, gun, lock, aim);
        } else if (vehicle.canShoot(bot)) {
            if (!ready(vehicle, station)) return;
            vehicle.vehicleShoot(bot, lock, aim);
            recordShot(vehicle,station,gun,gun.get(GunProp.SHOOT_DELAY_TIME));
        } else if (bot.tickCount % 48 == 0 && station != null && !gun.reloading() && gun.get(GunProp.MAGAZINE) > 0
                && gun.ammo.get() < gun.get(GunProp.AMMO_COST_PER_SHOOT)) {
            vehicle.modifyGunData(station, data -> data.reloadAmmo(vehicle.getAmmoSupplier(), false));
        }
    }

    static void maintain(CombatBot bot, VehicleEntity vehicle) {
        var barrel=BotSupply.nearby(bot);
        if(barrel==null)return;
        for(int i=0;i<barrel.getContainerSize();i++) {
            var item=barrel.getItem(i);
            if(item.is(net.minecraft.world.item.Items.COAL) && vehicle.getEnergy()<vehicle.getMaxEnergy()) {
                vehicle.setEnergy(Math.min(vehicle.getMaxEnergy(),vehicle.getEnergy()+Math.max(1,vehicle.getMaxEnergy()/5)));
            } else if(item.is(net.minecraft.world.item.Items.IRON_INGOT) && vehicle.getHealth()<vehicle.getMaxHealth()) {
                vehicle.heal(vehicle.getMaxHealth()*.1f);
            } else continue;
            barrel.removeItem(i,1);
            barrel.setChanged();
            return;
        }
    }

    private static final String RELOAD_KEY="fieldradio_heavy_ready_";
    static boolean heavy(VehicleEntity vehicle,String station,GunData gun) {
        if(station==null || gun==null)return false;
        String id=net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(vehicle.getType()).getPath();
        if(station.equals("Main") && (id.equals("fh_77bw") || id.equals("plz_05") || id.contains("archer")))return true;
        if(station.equals("Cannon") && vehicle.getVehicleType()==VehicleType.TANK && gun.get(GunProp.MAGAZINE)==1)return true;
        return "superbwarfare:cannon_shell".equals(gun.get(GunProp.PROJECTILE).getId());
    }
    static boolean ready(VehicleEntity vehicle, String station) {
        return station != null && vehicle.level().getGameTime()>=vehicle.getPersistentData().getLong(RELOAD_KEY+station);
    }
    static void recordShot(VehicleEntity vehicle,String station,GunData gun,int delay) {
        if(!heavy(vehicle,station,gun))return;
        int ticks=Math.max(RadioConfig.HEAVY_RELOAD.get()*20,gun.get(GunProp.EMPTY_RELOAD_TIME));
        vehicle.getPersistentData().putLong(RELOAD_KEY+station,vehicle.level().getGameTime()+ticks+Math.max(0,delay));
    }

    static Vec3 slew(Vec3 from,Vec3 to,float speed) {
        float yaw=(float)Math.toDegrees(Math.atan2(-from.x,from.z));
        float pitch=(float)-Math.toDegrees(Math.atan2(from.y,from.horizontalDistance()));
        float dy=Mth.wrapDegrees((float)Math.toDegrees(Math.atan2(-to.x,to.z))-yaw);
        float dx=(float)-Math.toDegrees(Math.atan2(to.y,to.horizontalDistance()))-pitch;
        float scale=(float)Math.min(1,speed/Math.max(.001,Math.hypot(dx,dy)));
        return Vec3.directionFromRotation(pitch+dx*scale,yaw+dy*scale);
    }

    private static void shootWithVirtualAmmo(CombatBot bot, VehicleEntity vehicle, GunData gun, UUID lock, Vec3 aim) {
        int seat = vehicle.getSeatIndex(bot);
        String weapon = vehicle.getGunName(seat);
        if (weapon == null || gun.reloading() || gun.charging() || gun.overHeat.get() || gun.bolt.needed.get()) return;
        var level = (ServerLevel) vehicle.level();
        com.atsuishio.superbwarfare.Mod.queueServerWork(gun.get(GunProp.SHOOT_DELAY_TIME), () -> {
            if (!bot.isAlive() || vehicle.isWreck() || vehicle.getSeatIndex(bot) != seat || !weapon.equals(vehicle.getGunName(seat))
                    || !RadioConfig.BOTS.get() || !RadioConfig.BOTS_INFINITE_VEHICLE_AMMO.get()) return;
            vehicle.modifyGunData(weapon, data -> {
                var supplier = vehicle.getAmmoSupplier();
                int cost = data.get(GunProp.AMMO_COST_PER_SHOOT);
                int magazine = data.ammo.get(), reserve = data.virtualAmmo.get(), displayed = data.backupAmmoCount.get();
                if (data.useBackpackAmmo()) {
                    data.virtualAmmo.set(Math.max(reserve, cost));
                    data.backupAmmoCount.set(Math.max(displayed, cost));
                } else {
                    data.ammo.set(Math.max(magazine, cost));
                }
                try {
                    if (!ready(vehicle,weapon) || !data.canShoot(supplier)) return;
                    Vec3 direction = vehicle.getShootVec(bot, 1);
                    var positions = data.get(GunProp.SHOOT_POS);
                    int count = positions.getPositions().size();
                    int index = count == 0 ? 0 : positions.getBoundUpWithAmmoAmount()
                            ? Mth.clamp(data.ammo.get() - 1, 0, count - 1) : data.fireIndex.get() % count;
                    data.shoot(new ShootParameters(supplier, bot, level, vehicle.getShootPos(bot, 1), direction,
                            data, data.get(GunProp.SPREAD), true, lock, aim));
                    recordShot(vehicle,weapon,data,0);
                    vehicle.afterShoot(data, direction);
                    vehicle.playShootSound3p(bot, seat);
                    PacketDistributor.sendToPlayersTrackingEntity(vehicle,
                            new VehicleShootClientMessage(bot.getUUID(), vehicle.getUUID(), index, weapon));
                } finally {
                    data.ammo.set(magazine);
                    data.virtualAmmo.set(reserve);
                    data.backupAmmoCount.set(displayed);
                }
            });
        });
    }

    private static void fly(VehicleEntity vehicle, Vec3 order, Vec3 aim, boolean airTarget) {
        boolean helicopter = vehicle.getVehicleType() == VehicleType.HELICOPTER;
        boolean grounded = vehicle.onGround();
        Vec3 next = order;
        boolean attackRun = false;
        if (aim != null && order == null
                && horizontalDistance(vehicle, aim) > 18) {
            next = aim;
            attackRun = true;
        }
        if (grounded && (next == null || horizontalDistance(vehicle, next) < 7 || !loaded(vehicle, next))) {
            clearControls(vehicle);
            return;
        }
        if (next == null) next = vehicle.position();
        Vec3 heading = vehicle.getViewVector(1).multiply(1, 0, 1).normalize();
        Vec3 ahead = vehicle.position().add(heading.scale(24));
        if (!loaded(vehicle, ahead)) {
            next = order != null && loaded(vehicle, order) ? order : vehicle.position().subtract(heading.scale(30));
            attackRun = false;
        }
        double distance = horizontalDistance(vehicle, next);
        int ground = vehicle.getBlockY() - 24;
        if (loaded(vehicle, ahead)) ground = vehicle.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                Mth.floor(ahead.x), Mth.floor(ahead.z));
        double floor = ground + (helicopter ? 23 : 35);
        double heightError = (attackRun && airTarget ? Math.max(floor, next.y) : floor) - vehicle.getY();
        double turn = distance > 7 ? facing(vehicle, next) : helicopter ? 0 : 25;
        double attackPitch = -Math.toDegrees(Mth.atan2(next.y - vehicle.getY(), distance));
        boolean lineUp = attackRun && distance >= 22 && distance <= 65 && Math.abs(turn) < 20 && vehicle.getY() - ground >= 17;
        if (helicopter) {
            flyHelicopter(vehicle,next,floor);
        } else {
            int keys = vehicle.getPower() < 0.78f || grounded ? FORWARD : vehicle.getPower() > 1.05f ? BACK : 0;
            double pitch = grounded ? -12 : lineUp ? Mth.clamp(attackPitch, -16, 29)
                    : Mth.clamp(-heightError * 0.55, -22, 16);
            if (grounded && Math.abs(turn) < 14 && vehicle.getDeltaMovement().horizontalDistance() > 0.65) {
                vehicle.setXRot(Mth.approach(vehicle.getXRot(), -12, 1));
            }
            vehicle.mouseInput(Mth.clamp(turn * 0.53, -20, 20), Mth.clamp((pitch - vehicle.getXRot()) * 1.4, -26, 26));
            vehicle.processInput((short) keys);
        }
    }

    static void flyHelicopter(VehicleEntity vehicle,Vec3 next,double altitude) {
        double distance=horizontalDistance(vehicle,next);
        double turn=distance>3?facing(vehicle,next):0;
        var velocity=vehicle.getDeltaMovement();
        double heightError=altitude-vehicle.getY()-velocity.y*12;
        int keys=heightError>2 || vehicle.onGround()?FORWARD:heightError<-3?DOWN:0;
        vehicle.setHoverMode(distance<14 || Math.abs(turn)>45);
        double along=velocity.dot(vehicle.getViewVector(1).multiply(1,0,1).normalize());
        double desiredSpeed=Math.min(.65,Math.max(0,(distance-3)*.035));
        if(Math.abs(turn)>45)desiredSpeed=0;
        double pitch=Mth.clamp((desiredSpeed-along)*17,-10,11);
        if(vehicle.onGround())pitch=0;
        double roll=Mth.wrapDegrees(vehicle.getRoll());
        // Mouse yaw also banks SBW helicopters. Rudder input counters that bank.
        if(roll>6)keys|=1;
        else if(roll<-6)keys|=2;
        double yawInput=Mth.clamp(turn*.065,-3,3);
        vehicle.mouseInput(yawInput,Mth.clamp((pitch-vehicle.getXRot())*.12,-1.2,1.2));
        vehicle.processInput((short)keys);
    }

    static boolean landingSite(VehicleEntity vehicle, Vec3 point) {
        var level = vehicle.level();
        var p = BlockPos.containing(point);
        int width = (int)Math.ceil(Math.max(2,vehicle.getBbWidth()*.5));
        if (!loaded(vehicle,point) || !level.getWorldBorder().isWithinBounds(p)) return false;
        for (int x=-width;x<=width;x++) for (int z=-width;z<=width;z++) {
            var floor = p.offset(x,-1,z);
            if (!level.hasChunkAt(floor) || !level.getFluidState(floor).isEmpty()
                    || !level.getBlockState(floor).isSolidRender(level,floor)) return false;
        }
        return level.noCollision(vehicle, vehicle.getBoundingBox().move(point.subtract(vehicle.position())).deflate(.05));
    }

    private static void land(CombatBot bot, VehicleEntity vehicle, Vec3 point) {
        if (!landingSite(vehicle,point)) {
            bot.activity("landing_blocked");
            fly(vehicle,point,null,false);
            return;
        }
        double distance = horizontalDistance(vehicle,point);
        if (vehicle.onGround() && distance < 8) {
            vehicle.setPower(0);
            vehicle.processInput((short)BACK);
            if (vehicle.getDeltaMovement().horizontalDistance() < .08) {
                clearControls(vehicle);
                bot.orders().air = BotOrders.Air.PARKED;
                bot.activity("landed");
            }
            return;
        }
        if (vehicle.getVehicleType() == VehicleType.HELICOPTER) {
            if (distance > 4) { fly(vehicle,point,null,false); return; }
            vehicle.mouseInput(0,Mth.clamp(-vehicle.getXRot()*.4,-5,5));
            vehicle.processInput((short)DOWN);
        } else {
            double turn = facing(vehicle,point);
            double height = vehicle.getY()-point.y;
            double desired = Math.clamp(Math.toDegrees(Math.atan2(height,Math.max(8,distance))),-4,12);
            vehicle.mouseInput(Mth.clamp(turn*.5,-16,16),Mth.clamp((desired-vehicle.getXRot())*1.1,-12,12));
            vehicle.processInput((short)(vehicle.getDeltaMovement().horizontalDistance() > .65 ? BACK : FORWARD));
        }
        bot.activity("landing");
    }

    private static boolean loaded(VehicleEntity vehicle, Vec3 at) {
        var block = BlockPos.containing(at);
        return vehicle.level().hasChunkAt(block) && vehicle.level().getWorldBorder().isWithinBounds(block);
    }

    private static double facing(VehicleEntity vehicle, Vec3 next) {
        Vec3 delta = next.subtract(vehicle.position());
        return Mth.wrapDegrees(Math.toDegrees(Mth.atan2(-delta.x, delta.z)) - vehicle.getYRot());
    }

    private static double horizontalDistance(VehicleEntity vehicle, Vec3 next) {
        return vehicle.position().subtract(next).horizontalDistance();
    }

    static Vec3 aimPoint(LivingEntity target) {
        return target.getVehicle() instanceof VehicleEntity enemy ? enemy.getBoundingBox().getCenter() : target.getBoundingBox().getCenter();
    }

    static boolean visible(CombatBot bot, Vec3 start, Vec3 aim) {
        return bot.level().clip(new net.minecraft.world.level.ClipContext(start, aim,
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, bot))
                .getType() == net.minecraft.world.phys.HitResult.Type.MISS;
    }

    static boolean aircraft(VehicleEntity vehicle) {
        return vehicle.getVehicleType() == VehicleType.AIRPLANE || vehicle.getVehicleType() == VehicleType.HELICOPTER;
    }

    static void unloadAssault(VehicleEntity vehicle,CombatBot driver) {
        var riders=java.util.List.copyOf(vehicle.getPassengers());
        boolean armed=java.util.stream.IntStream.range(0,vehicle.getMaxPassengers()).anyMatch(vehicle::hasWeapon);
        for(var e:riders.reversed()) {
            if(!(e instanceof CombatBot b) || b.orders().mission!=BotOrders.Action.ASSAULT
                    || !java.util.Objects.equals(b.orders().center,driver.orders().center))continue;
            int seat=vehicle.getSeatIndex(b);
            if(seat<0 || vehicle.hasWeapon(seat) || b==driver && armed)continue;
            var order=b.orders();
            var center=order.center;var duty=order.duty;int radius=order.radius;
            b.releaseVehicle();
            if(!b.isPassenger()) {
                order.assign(BotOrders.Action.ASSAULT,center,center,radius);
                order.duty=duty;
            }
        }
    }
    static boolean safeToDismount(VehicleEntity vehicle) {
        return !aircraft(vehicle) || vehicle.onGround();
    }

    static void clearInput(CombatBot bot, VehicleEntity vehicle) {
        bot.driving().reset();
        if (vehicle.getFirstPassenger() == bot) clearControls(vehicle);
    }

    private static void clearControls(VehicleEntity vehicle) {
        if (aircraft(vehicle)) vehicle.processInput((short) 0);
        else BotDrive.stop(vehicle);
        vehicle.mouseInput(0, 0);
    }

    private BotVehicle() {}
}

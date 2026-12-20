package dev.fieldradio.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.entity.OBBEntity;
import dev.fieldradio.BotSeats;
import dev.fieldradio.StrikeAircraft;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VehicleEntity.class)
abstract class SbwVehicleMixin implements StrikeAircraft {
    // SBW also drives vanilla Mob passengers in baseTick. A second controller
    // would bypass the station timer and turn the barrel twice in a tick.
    @Redirect(method="baseTick", at=@At(value="INVOKE", remap=false,
            target="Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;canShoot(Lnet/minecraft/world/entity/LivingEntity;)Z"))
    private boolean fieldradio$nativeFire(VehicleEntity vehicle, LivingEntity rider) {
        return !BotSeats.controlled(rider) && vehicle.canShoot(rider);
    }

    @Redirect(method="baseTick", at=@At(value="INVOKE", remap=false,
            target="Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;turretAutoAimFromUuid(Ljava/lang/String;Lnet/minecraft/world/entity/LivingEntity;)V"))
    private void fieldradio$nativeAim(VehicleEntity vehicle, String id, LivingEntity rider) {
        if (!BotSeats.controlled(rider)) vehicle.turretAutoAimFromUuid(id,rider);
    }

    @Redirect(method="baseTick", at=@At(value="INVOKE", remap=false,
            target="Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;passengerWeaponAutoAimFormUuid(Ljava/lang/String;Lnet/minecraft/world/entity/LivingEntity;)V"))
    private void fieldradio$nativePassengerAim(VehicleEntity vehicle, String id, LivingEntity rider) {
        if (!BotSeats.controlled(rider)) vehicle.passengerWeaponAutoAimFormUuid(id,rider);
    }

    @Unique
    private static final EntityDataAccessor<Boolean> FIELDRADIO_STRIKE =
            SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);

    @Inject(method = "defineSynchedData", at = @At("TAIL"))
    private void fieldradio$defineFlightFlag(SynchedEntityData.Builder data, CallbackInfo callback) {
        data.define(FIELDRADIO_STRIKE, false);
    }

    @Override public void fieldradio$markStrikeAircraft() {
        ((VehicleEntity) (Object) this).getEntityData().set(FIELDRADIO_STRIKE, true);
    }

    @Override public boolean fieldradio$isStrikeAircraft() {
        return ((VehicleEntity) (Object) this).getEntityData().get(FIELDRADIO_STRIKE);
    }

    @Inject(method = "lowHealthWarning", at = @At("HEAD"), cancellable = true, remap = false)
    private void fieldradio$hideLowHealthEffects(CallbackInfo callback) {
        if (fieldradio$isStrikeAircraft()) callback.cancel();
    }

    @Inject(method = "handlePartDamaged", at = @At("HEAD"), cancellable = true, remap = false)
    private void fieldradio$hideDamagedParts(OBBEntity part, CallbackInfo callback) {
        if (fieldradio$isStrikeAircraft()) callback.cancel();
    }

    @Redirect(method = "interact", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;stopRiding()V"))
    private void fieldradio$makeRoomForDriver(Entity previousDriver) {
        if (!BotSeats.yieldDriver((VehicleEntity) (Object) this, previousDriver)) previousDriver.stopRiding();
    }
}

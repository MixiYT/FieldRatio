package dev.fieldradio;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

final class PostEntity extends Entity {
    private static final EntityDataAccessor<Integer> STYLE = SynchedEntityData.defineId(PostEntity.class, EntityDataSerializers.INT);
    long ready;
    int shots;
    private int integrity=60;
    void restoreItem(ItemStack stack) {
        var tag=stack.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        if(tag.contains("fieldradio_integrity"))integrity=Math.clamp(tag.getInt("fieldradio_integrity"),1,60);
    }
    boolean heavy() {return entityData.get(STYLE)>=6;}
    @Override public boolean hurt(net.minecraft.world.damagesource.DamageSource source,float amount) {
        if(!(source.getDirectEntity() instanceof com.atsuishio.superbwarfare.entity.projectile.ProjectileEntity shot)
                || amount<=0 || !isAlive() || isInvulnerableTo(source))return false;
        if(level() instanceof net.minecraft.server.level.ServerLevel server) {
            var data=shot.getPersistentData();
            if(data.getInt("fieldradio_post_hit")==getId() && data.contains("fieldradio_post_hit"))return true;
            data.putInt("fieldradio_post_hit",getId());
            integrity-=Math.clamp(Math.round(shot.getDamage()),3,15);
            server.sendParticles(net.minecraft.core.particles.ParticleTypes.CRIT,getX(),getY()+.8,getZ(),5,.25,.25,.25,.02);
            if(integrity<=0) { ejectPassengers();discard(); }
        }
        return true;
    }

    PostEntity(EntityType<? extends PostEntity> type, Level level) { super(type, level); }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) { builder.define(STYLE, 0); }

    void style(Block block) {
        int i = 0;
        for (var item : FieldRadio.POST_STYLES) {
            i++;
            if (item.get().getBlock() == block) { entityData.set(STYLE, i); return; }
        }
        entityData.set(STYLE, 0);
    }

    Block model() {
        int i = entityData.get(STYLE);
        return i > 0 && i <= FieldRadio.POST_STYLES.size()
                ? FieldRadio.POST_STYLES.get(i - 1).get().getBlock() : FieldRadio.POST.get();
    }

    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putString("post", net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(model()).toString());
        tag.putInt("integrity",integrity);
        tag.putInt("shots", shots);
        tag.putLong("ready", ready);
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        var id = net.minecraft.resources.ResourceLocation.tryParse(tag.getString("post"));
        if (id != null) style(net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(id));
        integrity=tag.contains("integrity")?Math.clamp(tag.getInt("integrity"),1,60):60;
        shots = Math.clamp(tag.getInt("shots"), 0, 11);
        ready = tag.getLong("ready");
    }

    @Override public ItemStack getPickResult() { return new ItemStack(model()); }
    @Override public boolean isPickable() { return isAlive(); }
    @Override public boolean canBeCollidedWith() { return isAlive(); }
    @Override protected boolean canAddPassenger(Entity rider) {
        return !isVehicle() && (rider instanceof Player || rider instanceof CombatBot);
    }

    Vec3 origin() { return position().add(0, 1.15, 0); }

    @Override public InteractionResult interact(Player player, InteractionHand hand) {
        if (player.isSpectator() || player.isPassenger() || distanceToSqr(player) > 16) return InteractionResult.PASS;
        if (!level().isClientSide) {
            if (player.isShiftKeyDown() && !isVehicle() && player.mayBuild()) {
                if (!player.isCreative()) {
                    var item=getPickResult();
                    net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA,item,
                            tag -> tag.putInt("fieldradio_integrity",integrity));
                    spawnAtLocation(item);
                }
                discard();
            } else {
                boolean ok = !isVehicle() && player.startRiding(this);
                player.displayClientMessage(Component.translatable(ok ? "fieldradio.post.use" : "fieldradio.post.busy"), true);
            }
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override public void tick() {
        super.tick();
        setDeltaMovement(Vec3.ZERO);
        if (getFirstPassenger() instanceof LivingEntity user) {
            if (!level().isClientSide && (user.isShiftKeyDown() || !user.isAlive() || user.isSpectator())) {
                user.stopRiding();
                return;
            }
            if (!level().isClientSide || user instanceof Player player && player.isLocalPlayer()) {
                setYRot(Mth.approachDegrees(getYRot(), user.getYHeadRot(), 32));
                setXRot(Mth.clamp(user.getXRot(), -55, 45));
            }
        }
    }

    @Override protected void positionRider(Entity passenger, MoveFunction move) {
        if (!hasPassenger(passenger)) return;
        var offset = Vec3.directionFromRotation(0, getYRot()).scale(-.65);
        move.accept(passenger, getX() + offset.x, getY() - .08, getZ() + offset.z);
    }

    @Override protected void removePassenger(Entity passenger) {
        super.removePassenger(passenger);
        if (passenger instanceof CombatBot bot && !level().isClientSide) bot.activity("");
    }

    @Override public Vec3 getDismountLocationForPassenger(LivingEntity rider) {
        for (int i : new int[]{180, 90, -90, 0}) {
            var p = position().add(Vec3.directionFromRotation(0, getYRot() + i).scale(1.25));
            if (level().noCollision(rider, rider.getDimensions(net.minecraft.world.entity.Pose.STANDING).makeBoundingBox(p))
                    && !level().getBlockState(net.minecraft.core.BlockPos.containing(p).below()).isAir()) return p;
        }
        return super.getDismountLocationForPassenger(rider);
    }
}

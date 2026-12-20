package dev.fieldradio;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import com.atsuishio.superbwarfare.entity.projectile.ProjectileEntity;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

final class GuardPost extends Block {
    static final net.minecraft.world.level.block.state.properties.IntegerProperty PART =
            net.minecraft.world.level.block.state.properties.IntegerProperty.create("part", 0, 3);

    GuardPost() { super(Properties.of().strength(3).sound(SoundType.METAL).noOcclusion()); }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING, PART);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, ctx.getHorizontalDirection());
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return box(2, 0, 2, 14, 16, 14);
    }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer,
                                      net.minecraft.world.item.ItemStack stack) {
        if (level instanceof ServerLevel server) {var post=convert(server,pos);if(post!=null)post.restoreItem(stack);}
    }

    static PostEntity convert(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof GuardPost)) return null;
        var post = FieldRadio.MOUNT.get().create(level);
        if (post == null) return null;
        post.style(state.getBlock());
        post.moveTo(Vec3.atBottomCenterOf(pos), state.getValue(BlockStateProperties.HORIZONTAL_FACING).toYRot(), 0);
        if (!level.addFreshEntity(post)) return null;
        if (!level.removeBlock(pos, false)) { post.discard(); return null; }
        return post;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level instanceof ServerLevel server) {
            var post = convert(server, pos);
            if (post != null) return post.interact(player, net.minecraft.world.InteractionHand.MAIN_HAND);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static boolean eligible(CombatBot bot) {
        var order = bot.orders();
        return RadioConfig.BOTS.get() && !order.avoidPost && bot.getTeam() != null && bot.artillery == null
                && order.route() == BotOrders.Route.HOLD && order.personal() == BotOrders.Personal.GROUP
                && (order.mission == null || order.mission == BotOrders.Action.DEFEND || order.mission == BotOrders.Action.ASSAULT);
    }

    static boolean operate(CombatBot bot) {
        var post = bot.getVehicle() instanceof PostEntity mounted ? mounted : null;
        if (!eligible(bot) || bot.orders().destination() == null
                || post != null && !(bot.orders().mission!=null && bot.orders().mission.area() && bot.orders().inside(post.blockPosition()))
                    && !post.blockPosition().closerThan(bot.orders().destination(), 3)) {
            if (post != null) bot.stopRiding();
            return false;
        }
        if (post == null && bot.tickCount % 10 == 0 && !bot.isPassenger()) {
            if(bot.orders().duty==BotOrders.Duty.RESERVE)return false;
            if(bot.orders().mission!=null && bot.orders().mission.area() && !BattleEngineering.gunner(bot)
                    && bot.level().getEntitiesOfClass(CombatBot.class,new net.minecraft.world.phys.AABB(bot.orders().center).inflate(bot.orders().radius+48),
                    b -> b!=bot && b.getTeam()==bot.getTeam() && bot.orders().center.equals(b.orders().center)).size()>0)return false;
            var dest = bot.orders().destination();
            var level = (ServerLevel) bot.level();
            post = level.getEntitiesOfClass(PostEntity.class, bot.getBoundingBox().inflate(3),
                    p -> !p.isVehicle() && p.blockPosition().closerThan(dest, 3) && bot.distanceToSqr(p) <= 9
                            && bot.hasLineOfSight(p)).stream()
                    .min(java.util.Comparator.comparingDouble(p -> p.distanceToSqr(bot))).orElse(null);
            if (post == null) {
                for (var p : BlockPos.betweenClosed(bot.blockPosition().offset(-2,-1,-2), bot.blockPosition().offset(2,2,2))) {
                    if (p.closerThan(dest, 3) && level.getBlockState(p).getBlock() instanceof GuardPost
                            && p.distToCenterSqr(bot.position()) <= 9) {
                        post = convert(level, p);
                        break;
                    }
                }
            }
            if (post != null && !bot.startRiding(post)) return false;
        }
        if (post == null) return false;
        bot.getNavigation().stop();
        if (bot.prone()) bot.setProne(false);
        bot.activity("post");
        var target = bot.findTarget();
        boolean inRange = false;
        if (target != null) {
            var start = post.origin();
            var aim = target.getBoundingBox().getCenter();
            var delta = aim.subtract(start);
            inRange = delta.lengthSqr() <= 58 * 58;
            if (inRange && bot.turnTo((float)Math.toDegrees(Math.atan2(-delta.x, delta.z)),
                    (float)-Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())))
                    && bot.clearLane(start, aim, target) && BotVehicle.visible(bot, start, aim))
                fire(post, bot, delta.normalize());
        }
        bot.setAggressive(inRange);
        return true;
    }

    static void trigger(Player player) {
        if (!(player.getVehicle() instanceof PostEntity seat) || seat.getFirstPassenger() != player
                || !player.isAlive() || player.isShiftKeyDown() || player.isSpectator()) return;
        var eye = player.getEyePosition();
        var end = clip((ServerLevel) player.level(), player, eye, eye.add(player.getLookAngle().scale(56)));
        fire(seat, player, end.subtract(seat.origin()).normalize());
    }

    private static Vec3 clip(ServerLevel level, LivingEntity user, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, user)).getLocation();
    }

    private static final class HeavyShot extends ProjectileEntity {
        HeavyShot(ServerLevel level) {super(level);}
        @Override public void performDamage(net.minecraft.world.entity.Entity hit,float damage,boolean headshot) {
            if(hit instanceof com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity vehicle) {
                var source=com.atsuishio.superbwarfare.init.ModDamageTypes.causeProjectileHitDamage(
                        level().registryAccess(),this,getOwner());
                float before=vehicle.getHealth();
                vehicle.hurt(source,damage);
                if(vehicle.getLastDamageSource()==source && !vehicle.isWreck() && vehicle.getHealth()==before)
                    vehicle.onHurt(damage*.25f,getOwner(),true);
            } else super.performDamage(hit,damage,headshot);
        }
    }

    static void fire(PostEntity seat, LivingEntity user, Vec3 dir) {
        var level = (ServerLevel) seat.level();
        long now = level.getGameTime();
        if (now < seat.ready || dir.lengthSqr() < .9) return;
        var origin = seat.origin();
        var bullet = seat.heavy()?new HeavyShot(level):new ProjectileEntity(level);
        bullet.setOwner(user);
        bullet.setPos(origin);
        bullet.setDamage(seat.heavy()?11:6);

        bullet.setVelocity(12);
        bullet.setLife(5);
        bullet.shoot(user, dir.x, dir.y, dir.z, 12, 0);
        if (!level.addFreshEntity(bullet)) return;
        seat.ready = now + (seat.heavy()?4:2);
        if (++seat.shots >= (seat.heavy()?8:12)) { seat.shots = 0; seat.ready = now + 20; }
        level.sendParticles(ParticleTypes.FLAME, origin.x, origin.y, origin.z, 2, .06, .04, .06, .01);
        SbwEffects.sound(level, origin, "m_2_hb_fire_3p", .85, 64);
    }
}

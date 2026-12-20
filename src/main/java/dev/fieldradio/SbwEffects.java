package dev.fieldradio;

import com.atsuishio.superbwarfare.api.event.ProjectileHitEvent;
import com.atsuishio.superbwarfare.config.server.ExplosionConfig;
import com.atsuishio.superbwarfare.entity.projectile.FastThrowableProjectile;
import com.atsuishio.superbwarfare.entity.projectile.CannonShellEntity;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.tools.CustomExplosion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

final class SbwEffects {
    private static final String SHELL = "fieldradio_shell", FLIGHT = "fieldradio_flight";
    enum Payload {
        MORTAR("mortar_shell"), ROCKET("small_rocket"), CANNON("cannon_shell"), GRENADE("gun_grenade"),
        BOMB("mk_82"), NUCLEAR("mk_82");
        final String entityId;
        Payload(String entityId) { this.entityId = entityId; }
    }

    static Payload backgroundPayload(String id) {
        return switch (id) {
            case "rocket" -> Payload.ROCKET;
            case "cannon" -> Payload.CANNON;
            case "grenade" -> Payload.GRENADE;
            default -> Payload.MORTAR;
        };
    }

    static boolean drop(ServerLevel level, BlockPos target, Vec3 bearing, Payload payload, Vec3 release,
                        ServerPlayer owner, boolean cosmetic, boolean breakBlocks) {
        return drop(level, target, bearing, payload, release, owner, cosmetic, breakBlocks, 100);
    }

    static boolean drop(ServerLevel level, BlockPos target, Vec3 bearing, Payload payload, Vec3 release,
                        ServerPlayer owner, boolean cosmetic, boolean breakBlocks, int spread) {
        if (!loaded(level, target)) return false;
        int surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, target.getX(), target.getZ());
        if (surface <= level.getMinBuildHeight()) return false;
        Vec3 aim = new Vec3(target.getX() + 0.5, surface + 0.1, target.getZ() + 0.5);
        Vec3 start = release;
        if (start == null) {
            double height = payload == Payload.ROCKET ? 25 : payload == Payload.GRENADE ? 16 : 31;
            start = aim.add(0, height, 0);
            if ((payload == Payload.ROCKET || payload == Payload.MORTAR) && bearing.horizontalDistanceSqr() > 0) {
                int distance = approachDistance(level, target, bearing, RadioConfig.ARTILLERY_APPROACH.get());
                start = start.subtract(bearing.scale(distance));
            }
        }
        if (!loaded(level, BlockPos.containing(start)) || start.y < aim.y + 2) return false;
        if (!(create(level, payload.entityId) instanceof FastThrowableProjectile shell)) return false;
        shell.setPos(start);
        shell.setNoGravity(true);
        Vec3 travel = aim.subtract(start);
        if (payload == Payload.MORTAR && travel.horizontalDistanceSqr() > 4) {
            double time = Math.max(25, travel.horizontalDistance() / 2.25);
            float gravity = 0.075f;
            shell.setCustomGravity(gravity);
            shell.setDeltaMovement(travel.x / time, travel.y / time + gravity * (time - 1) / 2, travel.z / time);
        } else {
            shell.setCustomGravity(0);
            shell.setDeltaMovement(travel.normalize().scale(payload == Payload.ROCKET ? 2.8 : 2.05));
        }
        shell.setLife(100);
        shell.setExplosionDestroy(false);
        shell.setOwner(owner);
        if (shell instanceof CannonShellEntity cannon) {
            cannon.setType(CannonShellEntity.Type.HE);
            cannon.setDamage(125);
            cannon.setExplosionRadius(9);
            cannon.setExplosionDamage(130);
        }
        if (payload == Payload.GRENADE) {
            shell.setDamage(26);
            shell.setExplosionRadius(4);
            shell.setExplosionDamage(34);
        }
        if (payload == Payload.BOMB) {
            shell.setDamage(RadioConfig.BOMB_DAMAGE.get());
            shell.setExplosionRadius(RadioConfig.BOMB_RADIUS.get());
            shell.setExplosionDamage(RadioConfig.BOMB_DAMAGE.get());
        }
        if (payload == Payload.NUCLEAR) {
            shell.setExplosionRadius(RadioConfig.NUCLEAR_RADIUS.get());
            shell.setExplosionDamage(850);
        }
        if (spread != 100 && !cosmetic && shell.getExplosionRadius() > 0) {
            shell.setExplosionRadius(StrikePlan.blastRadius(shell.getExplosionRadius(), spread));
        }
        if (cosmetic) {
            shell.setDamage(0);
            shell.setExplosionDamage(0);
            shell.setExplosionRadius(0);
        }
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("cosmetic", cosmetic);
        tag.putBoolean("bomb", payload == Payload.BOMB || payload == Payload.NUCLEAR);
        tag.putBoolean("nuclear", payload == Payload.NUCLEAR);
        tag.putBoolean("rocket", payload == Payload.ROCKET);
        tag.putString("impactSound", switch (payload) {
            case CANNON -> "huge_explosion_far";
            case GRENADE -> "mini_explosion";
            default -> "explosion_far";
        });
        if (breakBlocks) {
            tag.putDouble("blockPower", payload == Payload.BOMB || payload == Payload.NUCLEAR
                    ? RadioConfig.BOMB_POWER.get() : RadioConfig.ARTILLERY_POWER.get());
        }
        shell.getPersistentData().put(SHELL, tag);
        if (!level.addFreshEntity(shell)) return false;
        if (payload == Payload.ROCKET) sound(level, start, "small_rocket_fire_3p", 0.85, 100);
        if (payload == Payload.BOMB || payload == Payload.NUCLEAR) sound(level, start, "bomb_release", 0.85, 100);
        return true;
    }

    static Entity flyover(ServerLevel level, BlockPos target, Vec3 bearing, boolean heavy, ServerPlayer commander) {
        Vec3 center = Vec3.atCenterOf(target);
        int distance = approachDistance(level, target, bearing, RadioConfig.AIR_APPROACH.get());
        Vec3 approach = center.subtract(bearing.scale(distance));
        int terrain = target.getY();
        for (int step = -distance; step <= 48; step += 4) {
            Vec3 sample = center.add(bearing.scale(step));
            BlockPos pos = BlockPos.containing(sample);
            if (!loaded(level, pos)) continue;
            terrain = Math.max(terrain, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ()));
        }
        if (!(create(level, heavy ? "ac_130h" : "a_10a") instanceof VehicleEntity aircraft)) return null;
        Vec3 start = new Vec3(approach.x, terrain + (heavy ? 47.0 : 35.0) + RadioConfig.DROP_HEIGHT_BONUS.get(), approach.z);
        float yaw = (float) (Mth.atan2(-bearing.x, bearing.z) * Mth.RAD_TO_DEG);
        aircraft.moveTo(start.x, start.y, start.z, yaw, 0);
        aircraft.setNoGravity(true);
        aircraft.noPhysics = true;
        aircraft.setHealth(Math.min(aircraft.getMaxHealth(), heavy ? RadioConfig.BOMBER_HEALTH.get() : RadioConfig.PLANE_HEALTH.get()));
        ((StrikeAircraft) aircraft).fieldradio$markStrikeAircraft();
        positionHitboxes(aircraft);
        CompoundTag tag = new CompoundTag();
        double speed = Math.max(0.22, distance / (StrikePlan.AIR_LEAD - 2.0));
        tag.putDouble("vx", bearing.x * speed);
        tag.putDouble("vz", bearing.z * speed);
        tag.putFloat("yaw", yaw);
        tag.putLong("end", level.getGameTime() + StrikePlan.AIR_LEAD + 58);
        tag.putBoolean("heavy", heavy);
        aircraft.getPersistentData().put(FLIGHT, tag);
        if (!level.addFreshEntity(aircraft)) return null;
        if (commander != null && commander.getTeam() != null) {
            level.getScoreboard().addPlayerToTeam(aircraft.getScoreboardName(), commander.getTeam());
        }
        Operations.trackAircraft(level, aircraft);
        sound(level, start, "a_10a_engine_start", 1.05, 120);
        return aircraft;
    }

    static boolean advanceFlight(Entity plane) {
        if (plane.isRemoved() || !(plane.level() instanceof ServerLevel level)) return true;
        CompoundTag flight = plane.getPersistentData().getCompound(FLIGHT);
        Vec3 velocity = new Vec3(flight.getDouble("vx"), 0, flight.getDouble("vz"));
        Vec3 next = plane.position().add(velocity);
        if (!canRelease(plane)) {
            Vec3 hit = plane.position();
            particles(level, ParticleTypes.EXPLOSION_EMITTER, hit, 2, 1, 0.6, 1, 0);
            sound(level, hit, "explosion_far", 1.1, 144);
            removeAircraft(level, plane);
            return true;
        }
        if (level.getGameTime() >= flight.getLong("end") || !loaded(level, BlockPos.containing(next))) {
            removeAircraft(level, plane);
            return true;
        }
        plane.setDeltaMovement(velocity);
        plane.tickCount++;
        plane.moveTo(next.x, next.y, next.z, flight.getFloat("yaw"), 0);
        VehicleEntity aircraft = (VehicleEntity) plane;
        positionHitboxes(aircraft);
        if (level.getGameTime() % 24 == 0) sound(level, next, "a_10a_engine", 0.85, 120);
        return false;
    }

    static boolean canRelease(Entity plane) {
        return plane instanceof VehicleEntity vehicle && !vehicle.isRemoved() && vehicle.getHealth() > 0;
    }

    private static void positionHitboxes(VehicleEntity aircraft) {
        aircraft.updateOBB();
        aircraft.refreshBoundingBoxFromOBBs();
    }

    private static void removeAircraft(ServerLevel level, Entity plane) {
        var scoreboard = level.getScoreboard();
        var team = scoreboard.getPlayersTeam(plane.getScoreboardName());
        if (team != null) scoreboard.removePlayerFromTeam(plane.getScoreboardName(), team);
        plane.discard();
    }

    static void guardFlightPhysics(EntityTickEvent.Pre event) {
        Entity plane = event.getEntity();
        if (!plane.level().isClientSide && plane.getPersistentData().contains(FLIGHT)) event.setCanceled(true);
    }

    static void discardSavedFlight(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() && event.getEntity().getPersistentData().contains(FLIGHT)) {
            if (event.getLevel() instanceof ServerLevel level) {
                var scoreboard = level.getScoreboard();
                var team = scoreboard.getPlayersTeam(event.getEntity().getScoreboardName());
                if (team != null) scoreboard.removePlayerFromTeam(event.getEntity().getScoreboardName(), team);
            }
            event.setCanceled(true);
        }
    }

    static void excludeAircraftFromBlast(ExplosionEvent.Detonate event) {
        Entity direct = event.getExplosion().getDirectSourceEntity();
        if (direct != null && direct.getPersistentData().contains(SHELL)) {
            event.getAffectedEntities().removeIf(entity -> entity.getPersistentData().contains(FLIGHT));
        }
    }

    static void guardPreciseInteraction(PlayerInteractEvent.EntityInteractSpecific event) {
        if (event.getTarget().getPersistentData().contains(FLIGHT)) event.setCanceled(true);
    }

    static void guardInteraction(PlayerInteractEvent.EntityInteract event) {
        if (event.getTarget().getPersistentData().contains(FLIGHT)) event.setCanceled(true);
    }

    private static Entity create(ServerLevel level, String id) {
        return BuiltInRegistries.ENTITY_TYPE.getOptional(sbw(id)).map(type -> type.create(level)).orElse(null);
    }

    private static boolean loaded(ServerLevel level, BlockPos at) {
        return level.hasChunkAt(at) && level.getWorldBorder().isWithinBounds(at);
    }

    static boolean canTarget(ServerLevel level, BlockPos at) {
        return loaded(level, at) && level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at.getX(), at.getZ())
                > level.getMinBuildHeight();
    }

    static int approachDistance(ServerLevel level, BlockPos target, Vec3 bearing, int preferred) {
        Vec3 center = Vec3.atCenterOf(target);
        int distance = 0;
        while (distance + 4 <= preferred && loaded(level, BlockPos.containing(center.subtract(bearing.scale(distance + 4))))) {
            distance += 4;
        }
        return distance;
    }

    static void trail(EntityTickEvent.Post event) {
        Entity shell = event.getEntity();
        if (!(shell.level() instanceof ServerLevel level) || shell.isRemoved()
                || !shell.getPersistentData().contains(SHELL) || shell.tickCount % 2 != 0
                || RadioConfig.SMOKE_DENSITY.get() <= 0) return;
        CompoundTag tag = shell.getPersistentData().getCompound(SHELL);
        boolean rocket = tag.getBoolean("rocket");
        Vec3 smoke = shell.position().subtract(shell.getDeltaMovement().scale(0.55));
        particles(level, rocket ? ParticleTypes.CAMPFIRE_COSY_SMOKE : ParticleTypes.LARGE_SMOKE, smoke,
                rocket ? 3 : 1, 0.18, 0.16, 0.18, 0.012);
        if (rocket) particles(level, ParticleTypes.FLAME, smoke, 2, 0.12, 0.12, 0.12, 0.007);
    }

    static void hitBlock(ProjectileHitEvent.HitBlock event) { impact(event); }
    static void hitEntity(ProjectileHitEvent.HitEntity event) {
        if (event.getTarget().getPersistentData().contains(FLIGHT) && event.getProjectile().getPersistentData().contains(SHELL)) {
            event.setCanceled(true);
            return;
        }
        impact(event);
    }

    private static void impact(ProjectileHitEvent event) {
        Entity shell = event.getProjectile();
        if (!(shell.level() instanceof ServerLevel level) || !shell.getPersistentData().contains(SHELL)) return;
        CompoundTag data = shell.getPersistentData().getCompound(SHELL);
        if (data.getBoolean("impact")) return;
        data.putBoolean("impact", true);
        Vec3 position = event.getHitVec().add(0, 0.35, 0);
        boolean air = data.getBoolean("bomb");
        if (data.getBoolean("cosmetic")) {
            event.setCanceled(true);
            shell.discard();
            particles(level, ParticleTypes.EXPLOSION_EMITTER, position, 1, 0, 0, 0, 0);
            String impactSound = data.getString("impactSound");
            sound(level, position, impactSound.isEmpty() ? "explosion_far" : impactSound,
                    RadioConfig.IMPACT_VOLUME.get(), RadioConfig.HEARING_RANGE.get());
        }
        if (data.getBoolean("nuclear")) {
            particles(level, ParticleTypes.EXPLOSION_EMITTER, position.add(0, 3, 0), 8, 3, 2, 3, 0);
            particles(level, ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, position.add(0, 11, 0), 85, 5, 6, 5, 0.05);
            sound(level, position, "epic_explosion_far", 1.7, 192);
        }
        double blockPower = data.getDouble("blockPower");
        if (blockPower > 0 && shell instanceof FastThrowableProjectile projectile && ExplosionConfig.EXPLOSION_DESTROY.get()) {
            Vec3 center = air && !data.getBoolean("nuclear") && event instanceof ProjectileHitEvent.HitBlock hit
                    ? Vec3.atCenterOf(hit.getPos()) : event.getHitVec();
            Operations.afterImpact(level, () -> destroyTerrain(level, projectile, center, blockPower));
        }
        Operations.plume(level, position, air);
    }

    private static void destroyTerrain(ServerLevel level, FastThrowableProjectile shell, Vec3 at, double power) {
        float radius = Math.min(54, shell.getExplosionRadius() * (float) Math.sqrt(power));
        float force = shell.getExplosionDamage() * (float) power;
        if (radius < 1 || force <= 0) return;
        int extent = (int) Math.ceil(radius * 0.6);
        BlockPos center = BlockPos.containing(at);
        int firstX = (center.getX() - extent) >> 4, lastX = (center.getX() + extent) >> 4;
        int firstZ = (center.getZ() - extent) >> 4, lastZ = (center.getZ() + extent) >> 4;
        for (int x = firstX; x <= lastX; x++) {
            for (int z = firstZ; z <= lastZ; z++) {
                if (!level.hasChunk(x, z)) return;
            }
        }
        var crater = new CustomExplosion(level, shell, force, at.x, at.y, at.z, radius, Explosion.BlockInteraction.DESTROY);
        if (!EventHooks.onExplosionStart(level, crater)) crater.explodeBlocks();
    }

    static void smoke(ServerLevel level, Vec3 origin, boolean air, int age) {
        double density = RadioConfig.SMOKE_DENSITY.get();
        if (density <= 0 || !loaded(level, BlockPos.containing(origin))) return;
        boolean first = age == 0;
        double width = (air ? 1.35 : 0.8) * (first ? 1.0 : 1.25);
        int count = Math.max(1, (int) Math.round((first ? 17 : 5) * density * (air ? 1.35 : 1)));
        particles(level, ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, origin.add(0.2 * age / 20, 0.65, 0),
                count, width, 0.30, width, first ? 0.065 : 0.022);
        if (first) {
            particles(level, ParticleTypes.LARGE_SMOKE, origin, count * 2, width, 0.55, width, 0.10);
            particles(level, ParticleTypes.ASH, origin.add(0, 1, 0), count, width, 0.5, width, 0.09);
        }
    }

    private static void particles(ServerLevel level, ParticleOptions type, Vec3 at,
                                  int count, double dx, double dy, double dz, double speed) {
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(at) <= 144 * 144) {
                level.sendParticles(player, type, true, at.x, at.y, at.z, count, dx, dy, dz, speed);
            }
        }
    }

    static void gunshot(ServerLevel level, Vec3 origin, String gun) {
        double volume = RadioConfig.GUN_VOLUME.get();
        int range = RadioConfig.HEARING_RANGE.get();
        for (ServerPlayer player : level.players()) {
            double distance = player.position().distanceTo(origin);
            if (distance <= range && volume > 0) {
                sendSound(player, origin, gun + (distance > 60 ? "_veryfar" : "_far"), volume, distance, range);
            }
        }
    }

    static void sound(ServerLevel level, Vec3 origin, String id, double volume, int range) {
        if (volume <= 0) return;
        for (ServerPlayer player : level.players()) {
            double distance = player.position().distanceTo(origin);
            if (distance <= range) sendSound(player, origin, id, volume, distance, range);
        }
    }

    private static void sendSound(ServerPlayer player, Vec3 origin, String id, double volume, double distance, int range) {
        Vec3 listener = player.getEyePosition();
        // Keep vanilla's positional stereo while attenuating long-distance SBW recordings separately.
        Vec3 audible = listener.add(origin.subtract(listener).normalize().scale(Math.min(distance, 8)));
        float gain = (float) (volume * (1 - 0.72 * distance / range));
        float pitch = 0.95f + player.level().random.nextFloat() * 0.1f;
        player.connection.send(new ClientboundSoundPacket(Holder.direct(SoundEvent.createVariableRangeEvent(sbw(id))),
                SoundSource.HOSTILE, audible.x, audible.y, audible.z, gain, pitch, player.level().random.nextLong()));
    }

    private static ResourceLocation sbw(String id) { return ResourceLocation.fromNamespaceAndPath("superbwarfare", id); }

    private SbwEffects() {}
}

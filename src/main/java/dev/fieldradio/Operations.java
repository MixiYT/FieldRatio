package dev.fieldradio;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

final class Operations {
    static final int ACCEPTED = 0, EXPIRED = 1, COOLDOWN = 2, UNAVAILABLE = 3, BUSY = 4, NO_DOCUMENTS = 5, UNLOADED = 6, LOADING = 7;
    static final int LINK_SECONDS = 75;
    private static final Map<UUID, Link> LINKS = new HashMap<>();
    private static final Map<UUID, Long> LAST_REQUESTS = new HashMap<>();
    private static final Map<ServerLevel, Timeline> LEVELS = new java.util.WeakHashMap<>();
    private static final Map<UUID, Pending> PENDING = new HashMap<>();
    private static final List<Lease> LEASES = new ArrayList<>();
    private static int nextToken;

    record Link(int token, ServerLevel level, long until, BlockPos mapTarget) {}
    private record Pending(Link link, FieldRadio.Request request, StrikePlan.Preset preset, StrikePlan.Settings settings,
                           StrikeChunks chunks, long expires) {}
    private record Lease(StrikeChunks chunks, long expires) {}
    record Timing(long shell, long gun) {}
    record Cue(long at, Runnable play) {}
    record Plume(Vec3 position, boolean air, long start, int duration) {}
    private static final class Sortie { Entity plane; }

    private static final class Timeline {
        final Map<UUID, Timing> timing = new HashMap<>();
        final List<Cue> cues = new ArrayList<>();
        final List<Plume> plumes = new ArrayList<>();
        final List<Entity> aircraft = new ArrayList<>();

        void add(long at, Runnable action) {
            if (cues.size() < 384) cues.add(new Cue(at, action));
        }

        void advance(ServerLevel level, long now) {
            aircraft.removeIf(SbwEffects::advanceFlight);
            List<Cue> ready = new ArrayList<>();
            for (Iterator<Cue> iterator = cues.iterator(); iterator.hasNext();) {
                Cue cue = iterator.next();
                if (cue.at() <= now) {
                    iterator.remove();
                    ready.add(cue);
                }
            }
            ready.forEach(cue -> cue.play().run());
            plumes.removeIf(plume -> now - plume.start() > plume.duration());
            for (Plume plume : plumes) {
                int age = (int) (now - plume.start());
                if (age > 0 && age % 12 == 0) SbwEffects.smoke(level, plume.position(), plume.air(), age);
            }
        }
    }

    private static long now(ServerPlayer player) {
        return player.server.overworld().getGameTime();
    }

    private static int cooldown(ServerPlayer player) {
        Long lastRequest = LAST_REQUESTS.get(player.getUUID());
        return lastRequest == null ? 0 : secondsRemaining(lastRequest, now(player), RadioConfig.COOLDOWN.get());
    }

    static int secondsRemaining(long lastRequest, long now, int cooldownSeconds) {
        return (int) Math.max(0, (lastRequest + cooldownSeconds * 20L - now + 19) / 20);
    }

    private static int allowed(ServerPlayer player) {
        if (!RadioConfig.RADIO.get() || (RadioConfig.OPERATORS_ONLY.get() && !player.hasPermissions(2))) return 0;
        int mask = 0;
        for (var preset : StrikePlan.Preset.values()) {
            boolean available = preset.air() ? RadioConfig.AIRSTRIKE.get() : RadioConfig.ARTILLERY.get();
            if (preset == StrikePlan.Preset.NUCLEAR) {
                available &= RadioConfig.NUCLEAR.get() && (!RadioConfig.NUCLEAR_OPS.get() || player.hasPermissions(2));
            }
            if (available) mask |= preset.mask();
        }
        return mask;
    }

    private static StrikePlan.Settings settings() {
        return new StrikePlan.Settings(RadioConfig.ARTILLERY_ROUNDS.get(), RadioConfig.FORMATION.get(),
                RadioConfig.WAVES.get(), RadioConfig.AIR_ROUNDS.get(), RadioConfig.AIR_APPROACH.get(),
                RadioConfig.ARTILLERY_APPROACH.get());
    }

    static boolean requestSupport(CombatBot bot, LivingEntity enemy) {
        var level = (ServerLevel) bot.level();
        var preset = StrikePlan.Preset.MORTARS;
        net.minecraft.world.Container barrel = bot.pack.countItem(preset.document()) > 0 ? bot.pack : BotSupply.nearby(bot);
        if (!RadioConfig.AUTO_SUPPORT.get() || barrel == null || bot.commander() == null
                || !CombatBot.hostile(bot, enemy) || !bot.hasLineOfSight(enemy)) return false;
        var owner = shooter(level, bot.commander());
        if (owner == null || owner.isSpectator() || !BotOrders.canCommand(bot, owner)
                || (allowed(owner) & preset.mask()) == 0 || cooldown(owner) > 0) return false;
        long time = now(owner);
        if (time < owner.getPersistentData().getLong("fieldradio_auto_until")) return false;
        var point = enemy.blockPosition();
        if (!level.canSeeSky(point.above()) || !level.getEntitiesOfClass(LivingEntity.class,
                enemy.getBoundingBox().inflate(18), e -> (e instanceof CombatBot || e instanceof ServerPlayer)
                        && !CombatBot.hostile(bot, e)).isEmpty()) return false;
        var plan = StrikePlan.create(preset, point, 0, settings(), 100);
        if (timeline(level).cues.size() + plan.scheduledCues() >= 240
                || plan.artillery().stream().anyMatch(r -> !SbwEffects.canTarget(level, r.target()))) return false;
        for (int i = 0; i < barrel.getContainerSize(); i++) {
            if (!barrel.getItem(i).is(preset.document())) continue;
            barrel.removeItem(i, 1);
            barrel.setChanged();
            queueStrike(new Link(0, level, time, point), owner, preset, plan, point, 100);
            owner.getPersistentData().putLong("fieldradio_auto_until", time + 1200);
            LAST_REQUESTS.put(owner.getUUID(), time);
            owner.displayClientMessage(net.minecraft.network.chat.Component.literal("Запрос отряда • " + point.toShortString()), false);
            return true;
        }
        return false;
    }

    static void open(ServerPlayer player) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        ServerLevel level = player.serverLevel();
        int range = RadioConfig.RANGE.get();
        Vec3 end = eye;
        for (int step = 1; step <= range; step++) {
            Vec3 sample = eye.add(look.scale(step));
            if (!level.hasChunkAt(BlockPos.containing(sample))) break;
            end = sample;
        }
        BlockHitResult hit = level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        BlockPos focus = hit.getType() != HitResult.Type.MISS && level.getWorldBorder().isWithinBounds(hit.getBlockPos())
                ? hit.getBlockPos() : player.blockPosition();
        openAt(player, focus, false);
    }

    static void openMap(ServerPlayer player, BlockPos point) {
        if (player.isSpectator()) return;
        var binocular = player.getMainHandItem();
        if (binocular.getItem() instanceof com.atsuishio.superbwarfare.item.misc.ArtilleryIndicatorItem indicator) {
            var level = player.serverLevel();
            if (!validMapPoint(level, point) || !level.hasChunkAt(point)) {
                player.displayClientMessage(Component.translatable("fieldradio.map.unloaded"), true);
                return;
            }
            var target = point.atY(level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, point.getX(), point.getZ()));
            var original = com.atsuishio.superbwarfare.item.misc.FiringParametersItemKt.getFiringParameters(binocular);
            var parameters = new com.atsuishio.superbwarfare.item.misc.FiringParametersItem.Parameters(
                    target, original.radius(), original.isDepressed());
            com.atsuishio.superbwarfare.item.misc.FiringParametersItemKt.setFiringParameters(binocular, parameters);
            indicator.setTarget(binocular, player);
            return;
        }
        if (!holdingRadio(player)) {
            player.displayClientMessage(Component.translatable("fieldradio.map.need_radio"), true);
        } else if (!validMapPoint(player.serverLevel(), point)) {
            player.displayClientMessage(Component.translatable("fieldradio.map.unloaded"), true);
        } else {
            openAt(player, point.atY(0), true);
        }
    }

    private static boolean holdingRadio(ServerPlayer player) {
        return player.getMainHandItem().is(FieldRadio.RADIO.get()) || player.getOffhandItem().is(FieldRadio.RADIO.get());
    }

    static boolean validMapPoint(ServerLevel level, BlockPos point) {
        return Math.abs((long) point.getX()) < 29_999_984 && Math.abs((long) point.getZ()) < 29_999_984
                && level.getWorldBorder().isWithinBounds(point);
    }

    private static void openAt(ServerPlayer player, BlockPos focus, boolean fromMap) {
        LINKS.remove(player.getUUID());
        int allowed = allowed(player);
        if (allowed == 0) {
            player.displayClientMessage(Component.translatable("fieldradio.reply.unavailable"), true);
            return;
        }
        ServerLevel level = player.serverLevel();
        Vec3 look = player.getLookAngle();
        if (!fromMap) {
            int focusY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, focus.getX(), focus.getZ());
            focus = focus.atY(focusY - 1);
        }
        Vec3 horizontal = new Vec3(look.x, 0, look.z);
        if (horizontal.lengthSqr() < 0.0001) horizontal = new Vec3(0, 0, 1);
        Link link = new Link(++nextToken, level, now(player) + 20 * LINK_SECONDS, fromMap ? focus : null);
        LINKS.put(player.getUUID(), link);
        var inv = player.getInventory();
        PacketDistributor.sendToPlayer(player, new FieldRadio.OpenRadio(link.token(), focus, allowed,
                StrikePlan.heading(horizontal), settings(), Supply.count(inv, FieldRadio.ARTILLERY_ORDER.get()),
                Supply.count(inv, FieldRadio.AIR_ORDER.get()), Supply.count(inv, FieldRadio.NUCLEAR_ORDER.get()), cooldown(player),
                RadioConfig.NUCLEAR_RADIUS.get()));
    }

    static void request(ServerPlayer player, FieldRadio.Request request) {
        Link link = LINKS.get(player.getUUID());
        if (link == null || request.token() != link.token()) {
            reply(player, request, EXPIRED, 0);
            return;
        }
        LINKS.remove(player.getUUID());
        double range = RadioConfig.RANGE.get() + 1.0;
        BlockPos requested = request.target();
        double x = player.getX() - requested.getX() - 0.5;
        double z = player.getZ() - requested.getZ() - 0.5;
        if (now(player) > link.until() || link.level() != player.serverLevel()
                || !player.isAlive() || player.isSpectator()
                || !holdingRadio(player)) {
            reply(player, request, EXPIRED, 0);
            return;
        }
        var choices = StrikePlan.Preset.values();
        if (request.mode() < 0 || request.mode() >= choices.length || request.heading() < 0 || request.heading() >= 360
                || request.spread() < 50 || request.spread() > 250) {
            reply(player, request, UNAVAILABLE, 0);
            return;
        }
        var preset = choices[request.mode()];
        if ((allowed(player) & preset.mask()) == 0) {
            reply(player, request, UNAVAILABLE, 0);
            return;
        }
        int cooldown = cooldown(player);
        if (cooldown > 0) {
            reply(player, request, COOLDOWN, cooldown);
            return;
        }
        if (link.mapTarget() != null) {
            prepareMapStrike(player, link, request, preset);
            return;
        }
        if (x * x + z * z > range * range || !SbwEffects.canTarget(link.level(), requested)) {
            reply(player, request, UNLOADED, 0);
            return;
        }
        launch(player, link, request, preset, settings(), null);
    }

    private static void prepareMapStrike(ServerPlayer player, Link link, FieldRadio.Request request, StrikePlan.Preset preset) {
        if (Math.abs(request.target().getX() - link.mapTarget().getX()) > 72
                || Math.abs(request.target().getZ() - link.mapTarget().getZ()) > 72
                || !validMapPoint(link.level(), request.target())) {
            reply(player, request, UNLOADED, 0);
            return;
        }
        if (PENDING.containsKey(player.getUUID()) || PENDING.size() + LEASES.size() >= 4) {
            reply(player, request, BUSY, 0);
            return;
        }
        if (Supply.count(player.getInventory(), preset.document()) < preset.cost) {
            reply(player, request, NO_DOCUMENTS, 0);
            return;
        }
        var current = settings();
        var plan = StrikePlan.create(preset, request.target(), request.heading(), current, request.spread());
        var footprint = StrikeChunks.footprint(plan, current);
        if (footprint.stream().anyMatch(chunk -> !validMapPoint(link.level(), chunk.getMiddleBlockPosition(0)))) {
            reply(player, request, UNLOADED, 0);
            return;
        }
        var chunks = new StrikeChunks(link.level(), footprint);
        PENDING.put(player.getUUID(), new Pending(link, request, preset, current, chunks, now(player) + 600));
        reply(player, request, LOADING, 0);
    }

    private static void launch(ServerPlayer player, Link link, FieldRadio.Request request, StrikePlan.Preset preset,
                               StrikePlan.Settings settings, StrikeChunks chunks) {
        BlockPos requested = request.target();
        int y = link.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, requested.getX(), requested.getZ());
        BlockPos target = requested.atY(y - 1);
        var plan = StrikePlan.create(preset, target, request.heading(), settings, request.spread());
        if (timeline(link.level()).cues.size() + plan.scheduledCues() >= 240) {
            if (chunks != null) chunks.release();
            reply(player, request, BUSY, 0);
            return;
        }
        boolean unloaded = plan.artillery().stream().anyMatch(round -> !SbwEffects.canTarget(link.level(), round.target()))
                || plan.passes().stream().flatMap(pass -> pass.bombs().stream())
                        .anyMatch(round -> !SbwEffects.canTarget(link.level(), round.target()))
                || plan.passes().stream().anyMatch(pass ->
                        SbwEffects.approachDistance(link.level(), pass.center(), plan.bearing(), RadioConfig.AIR_APPROACH.get()) < 36);
        if (unloaded) {
            if (chunks != null) chunks.release();
            reply(player, request, UNLOADED, 0);
            return;
        }
        if (!Supply.consume(player.getInventory(), preset.document(), preset.cost)) {
            if (chunks != null) chunks.release();
            reply(player, request, NO_DOCUMENTS, 0);
            return;
        }
        int lead = queueStrike(link, player, preset, plan, target, request.spread());
        if (chunks != null) {
            long finish = plan.passes().stream().flatMap(pass -> pass.bombs().stream()).mapToInt(StrikePlan.Round::time).max()
                    .orElseGet(() -> Math.max(0, plan.artillery().size() - 1) * RadioConfig.ARTILLERY_INTERVAL.get() * 20);
            LEASES.add(new Lease(chunks, now(player) + lead + finish + 320));
        }
        LAST_REQUESTS.put(player.getUUID(), now(player));
        reply(player, request, ACCEPTED, (lead + 19) / 20);
    }

    private static void reply(ServerPlayer player, FieldRadio.Request request, int status, int seconds) {
        PacketDistributor.sendToPlayer(player, new FieldRadio.Reply(request.token(), status, seconds));
    }

    private static int queueStrike(Link link, ServerPlayer player, StrikePlan.Preset preset, StrikePlan.Plan plan, BlockPos target, int spread) {
        ServerLevel level = link.level();
        Timeline timeline = timeline(level);
        int lead = preset.air() ? StrikePlan.AIR_LEAD + 15 : 50;
        long start = level.getGameTime() + lead;
        boolean breakBlocks = preset.air() ? RadioConfig.BOMB_BLOCK_DAMAGE.get() : RadioConfig.RADIO_BLOCK_DAMAGE.get();
        UUID owner = player.getUUID();
        if (preset.air()) {
            for (var pass : plan.passes()) {
                Sortie sortie = new Sortie();
                boolean heavy = preset == StrikePlan.Preset.NUCLEAR;
                timeline.add(start + pass.release() - StrikePlan.AIR_LEAD,
                        () -> sortie.plane = SbwEffects.flyover(level, pass.center(), plan.bearing(), heavy, shooter(level, owner)));
                for (var bomb : pass.bombs()) {
                    timeline.add(start + bomb.time(), () -> {
                        if (SbwEffects.canRelease(sortie.plane)) {
                            SbwEffects.drop(level, bomb.target(), plan.bearing(), bomb.payload(),
                                    sortie.plane.position().add(0, heavy ? -5 : -2, 0.02), shooter(level, owner), false, breakBlocks, spread);
                        }
                    });
                }
            }
            return lead;
        }
        if (preset != StrikePlan.Preset.ROCKETS) SbwEffects.sound(level, Vec3.atCenterOf(target), "mortar_distant", 0.8, 92);
        int interval = RadioConfig.ARTILLERY_INTERVAL.get() * 20;
        for (int i = 0; i < plan.artillery().size(); i++) {
            var round = plan.artillery().get(i);
            timeline.add(start + (long) i * interval, () -> {
                SbwEffects.drop(level, round.target(), plan.bearing(), round.payload(), null, shooter(level, owner), false, breakBlocks, spread);
            });
        }
        return lead;
    }

    private static ServerPlayer shooter(ServerLevel level, UUID owner) {
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(owner);
        return player != null && player.serverLevel() == level ? player : null;
    }

    static void tick(ServerTickEvent.Post event) {
        long time = event.getServer().overworld().getGameTime();
        for (var iterator = PENDING.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            var pending = entry.getValue();
            var player = event.getServer().getPlayerList().getPlayer(entry.getKey());
            if (player == null || !player.isAlive() || player.isSpectator() || player.serverLevel() != pending.link().level()
                    || !holdingRadio(player) || (allowed(player) & pending.preset().mask()) == 0 || time >= pending.expires()) {
                pending.chunks().release();
                if (player != null) reply(player, pending.request(), time >= pending.expires() ? UNLOADED : EXPIRED, 0);
                iterator.remove();
            } else if (pending.chunks().ready()) {
                int cooldown = cooldown(player);
                if (cooldown > 0) {
                    pending.chunks().release();
                    reply(player, pending.request(), COOLDOWN, cooldown);
                    iterator.remove();
                    continue;
                }
                launch(player, pending.link(), pending.request(), pending.preset(), pending.settings(), pending.chunks());
                iterator.remove();
            }
        }
        LEASES.removeIf(lease -> {
            if (lease.expires() > time) {
                if (time % 1200 == 0) lease.chunks().refresh();
                return false;
            }
            lease.chunks().release();
            return true;
        });
        if (time % 20 == 0) {
            LINKS.values().removeIf(link -> link.until() < time);
            LAST_REQUESTS.values().removeIf(last -> time - last >= RadioConfig.MAX_COOLDOWN_SECONDS * 20L);
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            long now = level.getGameTime();
            Timeline timeline = timeline(level);
            timeline.advance(level, now);
            if (now % 20 == 0) ambience(level, timeline, now);
        }
    }

    private static Timeline timeline(ServerLevel level) {
        return LEVELS.computeIfAbsent(level, key -> new Timeline());
    }

    static void trackAircraft(ServerLevel level, Entity aircraft) {
        timeline(level).aircraft.add(aircraft);
    }

    static void afterImpact(ServerLevel level, Runnable action) {
        timeline(level).add(level.getGameTime() + 1, action);
    }

    private static void ambience(ServerLevel level, Timeline timeline, long now) {
        var front = Zones.of(level);
        if (!front.enabled() || level.players().isEmpty()) {
            timeline.timing.clear();
            return;
        }
        Set<UUID> clockKeys = new HashSet<>();
        List<ServerPlayer> anchors = new ArrayList<>();
        int range = RadioConfig.HEARING_RANGE.get();
        for (var player : level.players()) {
            if (player.isSpectator() || anchors.stream().anyMatch(anchor -> anchor.distanceToSqr(player) < 48 * 48)) continue;
            anchors.add(player);
            clockKeys.add(player.getUUID());
            updateFront(level, timeline, now, front.intensity(), player, range);
        }
        timeline.timing.keySet().retainAll(clockKeys);
    }

    private static void updateFront(ServerLevel level, Timeline timeline, long now, int intensity,
                                    ServerPlayer listener, int range) {
        UUID key = listener.getUUID();
        Timing timing = timeline.timing.get(key);
        long shellAt = timing == null ? now : timing.shell();
        long gunAt = timing == null ? now : timing.gun();
        if (now >= shellAt) {
            shellAt = now + interval(level.random, RadioConfig.MIN_SHELL_SECONDS.get(), RadioConfig.MAX_SHELL_SECONDS.get());
            var pool = RadioConfig.FRONT_SHELLS.get();
            int shells = pool.isEmpty() ? 0 : Math.min(40, RadioConfig.SHELLS_PER_EVENT.get() * intensity);
            for (int i = 0; i < shells; i++) {
                BlockPos impact = point(level, listener, range);
                if (impact == null) continue;
                var payload = SbwEffects.backgroundPayload(pool.get(level.random.nextInt(pool.size())));
                timeline.add(now + i * 6L, () -> {
                    if (isActive(level, listener)) SbwEffects.drop(level, impact, Vec3.ZERO, payload,
                            null, null, !RadioConfig.AMBIENT_DAMAGE.get(), false);
                });
            }
        }
        if (RadioConfig.GUNFIRE.get() && now >= gunAt) {
            gunAt = now + interval(level.random, RadioConfig.MIN_SHOT_SECONDS.get(), RadioConfig.MAX_SHOT_SECONDS.get());
            var pool = RadioConfig.FRONT_WEAPONS.get();
            int bursts = pool.isEmpty() ? 0 : Math.min(24, RadioConfig.BURSTS_PER_EVENT.get() * intensity);
            for (int i = 0; i < bursts; i++) {
                BlockPos source = point(level, listener, range);
                var gun = FrontSound.byId(pool.get(level.random.nextInt(pool.size())));
                if (source != null) gunfire(level, timeline, now + i * 9L, listener, source, gun);
            }
        }
        timeline.timing.put(key, new Timing(shellAt, gunAt));
    }

    private static long interval(RandomSource random, int a, int b) {
        return 20L * (Math.min(a, b) + random.nextInt(Math.abs(a - b) + 1));
    }

    private static BlockPos point(ServerLevel level, ServerPlayer listener, int range) {
        int xmin = listener.getBlockX() - range, xmax = listener.getBlockX() + range;
        int zmin = listener.getBlockZ() - range, zmax = listener.getBlockZ() + range;
        for (int i = 0; i < 16; i++) {
            int x = xmin + level.random.nextInt(xmax - xmin + 1);
            int z = zmin + level.random.nextInt(zmax - zmin + 1);
            double distance = Math.hypot(listener.getX() - x, listener.getZ() - z);
            BlockPos horizontal = new BlockPos(x, 0, z);
            if (distance < 12 || distance > range || !level.hasChunkAt(horizontal)
                    || !level.getWorldBorder().isWithinBounds(horizontal)) continue;
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (y > level.getMinBuildHeight()) return new BlockPos(x, y, z);
        }
        return null;
    }

    private static void gunfire(ServerLevel level, Timeline timeline, long now, ServerPlayer listener,
                                BlockPos source, FrontSound gun) {
        int a = RadioConfig.MIN_BURST_SHOTS.get(), b = RadioConfig.MAX_BURST_SHOTS.get();
        int shots = Math.min(gun.burstLimit, Math.min(a, b) + level.random.nextInt(Math.abs(a - b) + 1));
        for (int i = 0; i < shots; i++) {
            timeline.add(now + i * gun.cadence, () -> {
                if (RadioConfig.GUNFIRE.get() && isActive(level, listener)) {
                    SbwEffects.gunshot(level, Vec3.atCenterOf(source), gun.id);
                }
            });
        }
    }

    private static boolean isActive(ServerLevel level, ServerPlayer listener) {
        return Zones.of(level).enabled() && listener.serverLevel() == level && !listener.isRemoved() && !listener.isSpectator();
    }

    static void plume(ServerLevel level, Vec3 position, boolean air) {
        SbwEffects.smoke(level, position, air, 0);
        int duration = RadioConfig.SMOKE_SECONDS.get() * 20;
        var plumes = timeline(level).plumes;
        if (duration > 0 && RadioConfig.SMOKE_DENSITY.get() > 0 && plumes.size() < 128) {
            plumes.add(new Plume(position, air, level.getGameTime(), duration));
        }
    }

    static void logout(PlayerEvent.PlayerLoggedOutEvent event) { LINKS.remove(event.getEntity().getUUID()); }

    static void stop(ServerStoppedEvent event) {
        LINKS.clear();
        LAST_REQUESTS.clear();
        LEVELS.clear();
        PENDING.clear();
        LEASES.clear();
    }

    private Operations() {}
}



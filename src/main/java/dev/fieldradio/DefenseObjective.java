package dev.fieldradio;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Temporary game-marker visit. Never rewrites the bot's order, chooses a target, or fires. */
final class DefenseObjective {
    private static final int SCAN_INTERVAL = 12, RECENT_OCCUPATION = 60, VISIT_LIMIT = 90,
            RETURN_LIMIT = 100, COOLDOWN = 160, RANGE = 16;
    private static final Map<Level, Markers> worlds = new WeakHashMap<>();

    private record Key(String team, BlockPos marker) {}
    private static final class Cycle {
        long nextScan, observedUntil, cooldownUntil, leaseUntil, lastUsed;
        boolean occupied;
        UUID owner;
    }
    private static final class Markers {
        long nextPrune;
        final Map<Key,Cycle> cycles = new HashMap<>();
    }

    private final FootWaypoint walk = new FootWaypoint();
    private BlockPos home;
    private Key key;
    private Cycle active;
    private long deadline;
    private boolean returning;

    boolean tick(CombatBot bot, boolean available) {
        var order = bot.orders();
        var marker = order.center;
        var post = order.destination();
        boolean valid = available && RadioConfig.SQUADS.get() && bot.getTeam() != null
                && order.mission == BotOrders.Action.DEFEND && order.route() == BotOrders.Route.HOLD
                && order.personal() == BotOrders.Personal.GROUP && marker != null && post != null
                && !marker.equals(post) && order.inside(post) && marker.distSqr(post) <= RANGE * RANGE
                && !bot.isPassenger() && !bot.recovery.active();
        long now = bot.level().getGameTime();
        if (active != null && (!valid || !home.equals(post) || !key.marker.equals(marker)
                || !key.team.equals(bot.getTeam().getName()) || !bot.getUUID().equals(active.owner)
                || now >= active.leaseUntil)) end(bot);
        if (!valid) return false;

        if (active == null) {
            if (bot.tickCount % SCAN_INTERVAL != Math.floorMod(bot.getId(), SCAN_INTERVAL)
                    || bot.distanceToSqr(Vec3.atBottomCenterOf(post)) > 36
                    || !DefenseSurvey.standable(bot.level(), marker)) return false;
            var k = new Key(bot.getTeam().getName(), marker.immutable());
            var markers = worlds.computeIfAbsent(bot.level(), level -> new Markers());
            if (now >= markers.nextPrune) {
                markers.nextPrune = now + 200;
                markers.cycles.values().removeIf(c -> now - c.lastUsed > 400);
            }
            var c = markers.cycles.computeIfAbsent(k, ignore -> new Cycle());
            // Clear old observation during cooldown; a later visit needs a fresh occupation.
            if (now < c.cooldownUntil || c.owner != null && now < c.leaseUntil) return false;
            observe(bot, k, c, now);
            if (c.occupied || now >= c.observedUntil) return false;
            c.observedUntil = 0;
            c.owner = bot.getUUID();
            c.leaseUntil = now + VISIT_LIMIT + RETURN_LIMIT + 10;
            c.cooldownUntil = now + COOLDOWN;
            key = k;
            active = c;
            home = post.immutable();
            returning = false;
            deadline = now + VISIT_LIMIT;
        }

        if (!returning) {
            boolean validMarker = DefenseSurvey.standable(bot.level(), marker);
            if (validMarker) observe(bot, key, active, now);
            if ((validMarker && !active.occupied && FootWaypoint.reached(bot, marker, true))
                    || now >= deadline || !validMarker || active.occupied) {
                walk.stop(bot);
                returning = true;
                deadline = now + RETURN_LIMIT;
                active.observedUntil = 0;
            }
        }
        if (returning && (FootWaypoint.reached(bot, home, false) || now >= deadline)) {
            end(bot);
            // Give control back next tick, avoiding two navigation owners this tick.
            return true;
        }

        bot.activity(returning ? "return_post" : "objective_check");
        if (bot.tickCount % 8 == 0) walk.approach(bot, returning ? home : marker, !returning);
        return true;
    }

    private void end(CombatBot bot) {
        walk.stop(bot);
        if (bot.getUUID().equals(active.owner)) {
            active.owner = null;
            active.observedUntil = 0;
            active.cooldownUntil = Math.max(active.cooldownUntil,bot.level().getGameTime()+COOLDOWN);
        }
        home = null;
        key = null;
        active = null;
    }

    private static void observe(CombatBot bot, Key key, Cycle c, long now) {
        c.lastUsed = now;
        if (now < c.nextScan) return;
        c.nextScan = now + SCAN_INTERVAL;
        var occupied = bot.level().getEntitiesOfClass(LivingEntity.class, new AABB(key.marker).inflate(.30,.5,.30),
                entity -> entity != bot && entity.isAlive() && !entity.isSpectator()
                        && entity.getTeam() != null && !bot.isAlliedTo(entity));
        c.occupied = !occupied.isEmpty();
        if (c.occupied) c.observedUntil = now + RECENT_OCCUPATION;
    }
}

package dev.fieldradio;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

import java.util.Locale;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

final class RadioDebug {
    private static final Logger LOG = LogUtils.getLogger();
    private static long tickStart, windowStart, total, peak;
    private static int ticks, slow, driveLines, omitted;
    private static long aiTime, navTime, pathTime, worst;
    private static int bots, drivers, searches, worstBot;

    private static BufferedWriter writer;
    private static Path file;

    static boolean vehicles() {
        return writer != null || RadioConfig.DEBUG_VEHICLES.get();
    }

    static Path recording() {
        return writer == null ? null : file;
    }

    static int record(CommandSourceStack source) {
        if (writer != null) return status(source);
        try {
            var directory = Files.createDirectories(source.getServer().getServerDirectory().resolve("logs"));
            var stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            file = Files.createTempFile(directory, "fieldradio-" + stamp + "-", ".log");
            writer = Files.newBufferedWriter(file);
            reset();
            writer.write("[FR-START] " + LocalDateTime.now() + " tick=" + source.getServer().getTickCount());
            writer.newLine();
            writer.flush();
            return status(source);
        } catch (IOException error) {
            close();
            return failed(source, error);
        }
    }

    static int status(CommandSourceStack source) {
        var message = writer == null ? Component.translatable("fieldradio.debug.idle")
                : Component.translatable("fieldradio.debug.active", "logs/" + file.getFileName());
        source.sendSuccess(() -> message, false);
        return writer == null ? 0 : 1;
    }

    static int finish(CommandSourceStack source) {
        if (writer == null) return status(source);
        String name = "logs/" + file.getFileName();
        try (var output = writer) {
            writer = null;
            output.write("[FR-STOP] " + LocalDateTime.now() + " tick=" + source.getServer().getTickCount());
            output.newLine();
        } catch (IOException error) {
            return failed(source, error);
        }
        source.sendSuccess(() -> Component.translatable("fieldradio.debug.saved", name), false);
        return 1;
    }

    private static int failed(CommandSourceStack source, IOException error) {
        LOG.error("FieldRadio recording failed", error);
        source.sendFailure(Component.translatable("fieldradio.debug.error"));
        return 0;
    }

    private static void close() {
        if (writer == null) return;
        try {
            writer.close();
        } catch (IOException error) {
            LOG.error("Could not close FieldRadio recording", error);
        } finally {
            writer = null;
        }
    }

    private static void emit(String format, Object... args) {
        String line = args.length == 0 ? format : org.slf4j.helpers.MessageFormatter.arrayFormat(format, args).getMessage();
        boolean drive = line.startsWith("[FR-DRIVE]");
        if (drive ? RadioConfig.DEBUG_VEHICLES.get() : RadioConfig.DEBUG_TPS.get()) LOG.info(line);
        if (writer == null) return;
        try {
            writer.write(line);
            writer.newLine();
            if (line.startsWith("[FR-TPS]")) writer.flush();
        } catch (IOException error) {
            LOG.error("FieldRadio recording interrupted", error);
            close();
        }
    }

    static void begin(ServerTickEvent.Pre event) {
        driveLines = omitted = 0;
        if (writer == null && !RadioConfig.DEBUG_TPS.get()) {
            reset();
            return;
        }
        tickStart = System.nanoTime();
        if (windowStart == 0) windowStart = tickStart;
        aiTime = navTime = pathTime = worst = 0;
        bots = drivers = searches = 0;
        worstBot = -1;
        worstPhase = "-";
        worstPhaseTime = 0;
    }

    static long start() {
        return tickStart == 0 ? 0 : System.nanoTime();
    }

    private static long phaseStart, longest;
    private static String phaseName, longestName, worstPhase;
    private static long worstPhaseTime;

    static void beginAi(long started) {
        phaseStart = started;
        phaseName = longestName = "service";
        longest = 0;
    }

    static void phase(String name) {
        if (tickStart == 0) return;
        long now = System.nanoTime();
        if (now - phaseStart > longest) {
            longest = now - phaseStart;
            longestName = phaseName;
        }
        phaseName = name;
        phaseStart = now;
    }

    static void ai(long started, int id) {
        phase("end");
        long elapsed = System.nanoTime() - started;
        bots++;
        aiTime += elapsed;
        if (elapsed > worst) {
            worst = elapsed;
            worstBot = id;
            worstPhase = longestName;
            worstPhaseTime = longest;
        }
    }

    static void navigation(long started) {
        drivers++;
        navTime += System.nanoTime() - started;
    }

    static void path(long elapsed) {
        if (tickStart == 0) return;
        searches++;
        pathTime += elapsed;
    }

    static void end(ServerTickEvent.Post event) {
        int tick = event.getServer().getTickCount();
        if (omitted > 0) emit("[FR-DRIVE] tick={} omitted={}", tick, omitted);
        if (tickStart == 0) return;
        long elapsed = System.nanoTime() - tickStart;
        total += elapsed;
        peak = Math.max(peak, elapsed);
        ticks++;
        if (elapsed >= 50_000_000L) slow++;
        // Navigation is part of AI, and route searches are part of navigation.
        if (ticks == 20 || elapsed >= 50_000_000L && (slow <= 3 || elapsed == peak)) {
            emit("[FR-TICK] tick={} ms={} bots={} aiMs={} drivers={} navMs={} searches={} pathMs={} worstBot={} worstAiMs={} phase={} phaseMs={}",
                    tick, ms(elapsed), bots, ms(aiTime), drivers, ms(navTime), searches, ms(pathTime), worstBot, ms(worst), worstPhase, ms(worstPhaseTime));
        }
        if (ticks == 20) {
            emit("[FR-TPS] tick={} tps={} avgMs={} peakMs={} over50ms={} players={}",
                    tick, rate(ticks, System.nanoTime() - windowStart), ms(total / ticks), ms(peak), slow,
                    event.getServer().getPlayerCount());
            windowStart = System.nanoTime();
            ticks = slow = 0;
            total = peak = 0;
        }
        tickStart = 0;
    }

    static double rate(int count, long nanos) {
        return Math.round(count * 1.0e11 / Math.max(1L, nanos)) / 100.0;
    }

    private static double ms(long nanos) {
        return Math.round(nanos / 10000.0) / 100.0;
    }

    static void drive(VehicleEntity car, CombatBot driver, String decision, Vec3 goal, Vec3 aim,
                      int index, int size, double wanted, double chosen, double yawRate, double limit,
                      boolean ahead, boolean behind, int keys, int stuck, int reverse, int age, long planTime) {
        if (driveLines++ >= 24) {
            omitted++;
            return;
        }
        var orders = driver.orders();
        emit(String.format(Locale.ROOT,
                "[FR-DRIVE] tick=%d dim=%s vehicle=%s#%d bot=%d mission=%s order=%s state=%s pos=%s goal=%s aim=%s "
                + "node=%d/%d noProgress=%d planMs=%s yaw=%.1f wanted=%.1f chosen=%.1f yawRate=%.2f "
                + "speed=%.3f limit=%.3f clear=%s/%s keys=%s stuck=%d reverse=%d collision=%s",
                car.getServer().getTickCount(), car.level().dimension().location(), BuiltInRegistries.ENTITY_TYPE.getKey(car.getType()),
                car.getId(), driver.getId(), orders.mission, orders.route(), decision, point(car.position()), point(goal),
                point(aim), index, size, age, planTime < 0 ? "-" : ms(planTime), car.getYRot(), wanted, chosen, yawRate,
                car.getDeltaMovement().horizontalDistance(), limit, ahead, behind, controls(keys), stuck, reverse, car.horizontalCollision));
    }

    static String controls(int keys) {
        if (keys == 0) return "coast";
        if ((keys & 16) != 0) return "brake";
        return ((keys & 4) != 0 ? "W" : (keys & 8) != 0 ? "S" : "")
                + ((keys & 1) != 0 ? "A" : (keys & 2) != 0 ? "D" : "");
    }

    private static String point(Vec3 value) {
        return value == null ? "-" : String.format(Locale.ROOT, "%.2f,%.2f,%.2f", value.x, value.y, value.z);
    }

    static void stop(ServerStoppedEvent event) {
        close();
        reset();
    }

    private static void reset() {
        tickStart = windowStart = total = peak = 0;
        ticks = slow = 0;
    }
}

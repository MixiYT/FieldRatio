package dev.fieldradio;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;

final class StrikePlan {
    static final int AIR_LEAD = 105;
    static final int WAVE_GAP = 185;
    static final int CASCADE_GAP = 23;
    static final int BOMB_GAP = 5;

    enum Preset {
        MORTARS("mortars", 1), ROCKETS("rockets", 1), MIXED("mixed", 2),
        SINGLE("single", 1), TRIPLE("triple", 2), CASCADE("cascade", 3), WAVE("wave", 4), WAVES("waves", 6),
        NUCLEAR("nuclear", 1);
        final String key;
        final int cost;
        Preset(String key, int cost) { this.key = key; this.cost = cost; }
        boolean air() { return ordinal() >= SINGLE.ordinal(); }
        int mask() { return 1 << ordinal(); }
        Item document() {
            if (this == NUCLEAR) return FieldRadio.NUCLEAR_ORDER.get();
            return air() ? FieldRadio.AIR_ORDER.get() : FieldRadio.ARTILLERY_ORDER.get();
        }
    }

    record Settings(int artilleryRounds, int formation, int waves, int bombsPerPlane,
                    int airApproach, int artilleryApproach) {}
    record Round(BlockPos target, SbwEffects.Payload payload, int time) {}
    record Pass(BlockPos center, int release, List<Round> bombs) {}
    record Plan(Vec3 bearing, List<Round> artillery, List<Pass> passes) {
        int scheduledCues() {
            return artillery.size() + passes.stream().mapToInt(pass -> pass.bombs().size() + 1).sum();
        }
    }

    static Vec3 direction(int heading) {
        double radians = Math.toRadians(heading);
        return new Vec3(Math.sin(radians), 0, -Math.cos(radians));
    }

    static int heading(Vec3 direction) {
        return Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(direction.x, -direction.z))), 360);
    }

    static float blastRadius(float baseRadius, int spread) {
        return Math.min(60f, baseRadius * (float) Math.sqrt(spread / 100.0));
    }

    static Plan create(Preset preset, BlockPos center, int heading, Settings settings) {
        return create(preset, center, heading, settings, 100);
    }

    static Plan create(Preset preset, BlockPos center, int heading, Settings settings, int spread) {
        double scale = spread / 100.0;
        Vec3 forward = direction(heading);
        Vec3 right = new Vec3(-forward.z, 0, forward.x);
        if (!preset.air()) {
            List<Round> rounds = new ArrayList<>();
            for (int i = 0; i < settings.artilleryRounds(); i++) {
                int rank = (i + 1) / 2;
                int side = i == 0 ? 0 : (i % 2 == 0 ? 1 : -1);
                boolean rocket = preset == Preset.ROCKETS || (preset == Preset.MIXED && i % 3 != 0);
                BlockPos target = offset(center, forward, (i % 3 - 1) * (i == 0 ? 0 : 4) * scale, right, side * rank * 2 * scale);
                rounds.add(new Round(target, rocket ? SbwEffects.Payload.ROCKET : SbwEffects.Payload.MORTAR,
                        i * (preset == Preset.ROCKETS ? 6 : 12)));
            }
            return new Plan(forward, List.copyOf(rounds), List.of());
        }
        int planes = preset == Preset.WAVE || preset == Preset.WAVES || preset == Preset.CASCADE ? settings.formation() : 1;
        int waves = preset == Preset.WAVES ? settings.waves() : 1;
        int count = switch (preset) {
            case SINGLE, NUCLEAR -> 1;
            case TRIPLE -> 3;
            default -> settings.bombsPerPlane();
        };
        List<Pass> passes = new ArrayList<>();
        for (int wave = 0; wave < waves; wave++) {
            for (int plane = 0; plane < planes; plane++) {
                boolean cascade = preset == Preset.CASCADE;
                int lateral = planes == 1 ? 0 : (plane * 2 - planes + 1) * (cascade ? 3 : 6);
                int release = wave * WAVE_GAP + (cascade ? plane * CASCADE_GAP : plane * 3);
                BlockPos lane = offset(center, forward, 0, right, lateral * scale);
                List<Round> bombs = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    BlockPos target = offset(lane, forward, (i * 2 - count + 1) * 3 * scale, right, 0);
                    bombs.add(new Round(target, preset == Preset.NUCLEAR ? SbwEffects.Payload.NUCLEAR : SbwEffects.Payload.BOMB,
                            release + i * BOMB_GAP));
                }
                passes.add(new Pass(lane, release, List.copyOf(bombs)));
            }
        }
        return new Plan(forward, List.of(), List.copyOf(passes));
    }

    private static BlockPos offset(BlockPos center, Vec3 forward, double a, Vec3 right, double b) {
        return center.offset((int) Math.round(forward.x * a + right.x * b), 0,
                (int) Math.round(forward.z * a + right.z * b));
    }

    private StrikePlan() {}
}

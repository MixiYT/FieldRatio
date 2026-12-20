package dev.fieldradio;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;

// Two bounded firing tempos, learned separately for near and distant targets.
final class BotLearning {
    private final int[] attempts = new int[4], hits = new int[4];
    private int choice, nextChoice;

    int choose(double distance, int tick, RandomSource random) {
        int base = distance < 20 ? 0 : 2;
        if (tick >= nextChoice || choice / 2 != base / 2) {
            nextChoice = tick + 80;
            if (random.nextFloat() < .15f) choice = base + random.nextInt(2);
            else choice = rate(base) >= rate(base + 1) ? base : base + 1;
        }
        return choice;
    }

    private double rate(int i) { return (hits[i] + 1.0) / (attempts[i] + 2.0); }

    void shot(int arm) {
        if (arm < 0 || arm >= 4) return;
        if (attempts[arm] >= 10000) { attempts[arm] /= 2; hits[arm] /= 2; }
        attempts[arm]++;
    }

    void hit(int arm) {
        if (arm >= 0 && arm < 4 && hits[arm] < attempts[arm]) hits[arm]++;
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putIntArray("attempts", attempts);
        tag.putIntArray("hits", hits);
        return tag;
    }

    void load(CompoundTag tag) {
        var a = tag.getIntArray("attempts");
        var h = tag.getIntArray("hits");
        for (int i = 0; i < 4; i++) {
            attempts[i] = i < a.length ? Math.clamp(a[i], 0, 10000) : 0;
            hits[i] = i < h.length ? Math.clamp(h[i], 0, attempts[i]) : 0;
        }
    }

    static int pause(int normal, int arm) {
        return (arm & 1) == 0 ? normal : Math.max(2, normal * 3 / 5);
    }
}

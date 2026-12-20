package dev.fieldradio;

import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

final class MapBackdrop {
    interface Provider {
        void request(ResourceKey<Level> dimension, BlockPos center, int radius, int samples, Consumer<int[][]> callback);
    }

    static Provider journeyMap;

    static void request(ResourceKey<Level> dimension, BlockPos center, int radius, int samples, Consumer<int[][]> callback) {
        if (journeyMap != null) journeyMap.request(dimension, center, radius, samples, callback);
    }

    private MapBackdrop() {}
}

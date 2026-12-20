package dev.fieldradio;

import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.IClientPlugin;
import journeymap.api.v2.client.JourneyMapPlugin;
import journeymap.api.v2.client.display.Context;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ChunkPos;

@JourneyMapPlugin(apiVersion = "2.0.0")
public final class JourneyMapBackdrop implements IClientPlugin {
    @Override public String getModId() { return FieldRadio.ID; }

    @Override public void initialize(IClientAPI api) {
        MapBackdrop.journeyMap = (dimension, center, radius, samples, callback) -> {
            var start = new ChunkPos(center.offset(-radius, 0, -radius));
            var end = new ChunkPos(center.offset(radius, 0, radius));
            api.requestMapTile(FieldRadio.ID, dimension, Context.MapType.Day, start, end, null, 0, false, image -> {
                if (image == null) return;
                int[][] colors = new int[samples][samples];
                int worldWidth = (end.x - start.x + 1) * 16;
                int worldHeight = (end.z - start.z + 1) * 16;
                boolean painted = false;
                try (image) {
                    for (int x = 0; x < samples; x++) {
                        for (int z = 0; z < samples; z++) {
                            double px = center.getX() - radius + (x + .5) * (2 * radius) / samples;
                            double pz = center.getZ() - radius + (z + .5) * (2 * radius) / samples;
                            int ix = (int) ((px - start.getMinBlockX()) * image.getWidth() / worldWidth);
                            int iz = (int) ((pz - start.getMinBlockZ()) * image.getHeight() / worldHeight);
                            int abgr = image.getPixelRGBA(ix, iz);
                            if ((abgr >>> 24) == 0) continue;
                            int red = (abgr & 255) * 63 / 100;
                            int green = ((abgr >> 8) & 255) * 63 / 100;
                            int blue = ((abgr >> 16) & 255) * 63 / 100;
                            colors[x][z] = 0xff000000 | red << 16 | green << 8 | blue;
                            painted = true;
                        }
                    }
                }
                if (painted) Minecraft.getInstance().execute(() -> callback.accept(colors));
            });
        };
    }
}

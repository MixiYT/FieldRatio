package dev.fieldradio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

enum Formation {
    LINE, COLUMN, WEDGE, ECHELON, BOX, RING;

    BlockPos slot(BlockPos anchor, Vec3 bearing, int index, int count, double spacing) {
        if (count < 2) return anchor;
        double lateral = 0, depth = 0;
        switch (this) {
            case LINE -> lateral = index - (count - 1) / 2.0;
            case COLUMN -> depth = -index;
            case WEDGE -> {
                int rank = (index + 1) / 2;
                lateral = index % 2 == 0 ? rank : -rank;
                depth = -rank;
            }
            case ECHELON -> {
                lateral = index - (count - 1) / 2.0;
                depth = -index * .65;
            }
            case BOX -> {
                int width = (int) Math.ceil(Math.sqrt(count));
                lateral = index % width - (width - 1) / 2.0;
                depth = -(index / width);
            }
            case RING -> {
                double angle = index * Math.PI * 2 / count;
                double radius = Math.max(1, count / (Math.PI * 2));
                lateral = Math.sin(angle) * radius;
                depth = Math.cos(angle) * radius;
            }
        }
        return anchor.offset((int) Math.round((bearing.x * depth - bearing.z * lateral) * spacing), 0,
                (int) Math.round((bearing.z * depth + bearing.x * lateral) * spacing));
    }
}

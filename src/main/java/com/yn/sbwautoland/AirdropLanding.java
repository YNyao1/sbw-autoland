package com.yn.sbwautoland;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Contact geometry shared by chute touchdown and infantry placement. */
final class AirdropLanding {
    private AirdropLanding() {}

    static double highestSupport(AABB probe, Iterable<VoxelShape> shapes) {
        double highest = Double.NEGATIVE_INFINITY;
        for (VoxelShape shape : shapes) {
            for (AABB box : shape.toAabbs()) {
                double top = box.maxY;
                if (top >= probe.minY && top <= probe.maxY
                        && overlapsFootprint(probe, box)) {
                    highest = Math.max(highest, top);
                }
            }
        }
        return highest;
    }

    static boolean touchesWater(AABB probe, int x, int y, int z, double height) {
        if (height <= 0) return false;
        AABB water = new AABB(x, y, z, x + 1, y + height, z + 1);
        return water.maxY >= probe.minY && water.minY < probe.maxY
                && overlapsFootprint(probe, water);
    }

    private static boolean overlapsFootprint(AABB first, AABB second) {
        return first.minX < second.maxX && first.maxX > second.minX
                && first.minZ < second.maxZ && first.maxZ > second.minZ;
    }
}

package com.yn.sbwautoland;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Contact geometry shared by chute touchdown and infantry placement. */
final class AirdropLanding {
    private AirdropLanding() {}

    static double highestSupport(AABB probe, Iterable<VoxelShape> shapes) {
        double highest = Double.NEGATIVE_INFINITY;
        for (VoxelShape shape : shapes) {
            for (AABB box : shape.m_83299_()) {
                double top = box.f_82292_;
                if (top >= probe.f_82289_ && top <= probe.f_82292_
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
        return water.f_82292_ >= probe.f_82289_ && water.f_82289_ < probe.f_82292_
                && overlapsFootprint(probe, water);
    }

    private static boolean overlapsFootprint(AABB first, AABB second) {
        return first.f_82288_ < second.f_82291_ && first.f_82291_ > second.f_82288_
                && first.f_82290_ < second.f_82293_ && first.f_82293_ > second.f_82290_;
    }
}

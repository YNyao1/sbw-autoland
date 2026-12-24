package com.yn.sbwautoland;

/** C-130 cargo anchor. Synchronized by the vehicle's entity data on both logical sides. */
public interface CargoTetherState {
    int NO_CARRIER = -1;
    int WAITING_FOR_CARRIER = -2;

    int sbwautoland$getCarrierId();
    float sbwautoland$getSlideProgress();
    void sbwautoland$setTether(int carrierId, float slideProgress);
}

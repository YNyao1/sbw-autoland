package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

/** Runtime flight tuning for the Ash Vehicle C-130 on SBW 0.8.9.2. */
public final class C130FlightTuning {
    private static final float SPEED_RATE = 0.65f;
    private static final float INCREMENT = 0.9f;
    private static final float PITCH_SPEED = 0.3f;
    private static final float LIFT_SPEED = 1.35f;
    private static final float MAX_PITCH = 32.0f;
    public static final double MOUSE_SENSITIVITY = 0.2;

    private C130FlightTuning() {}

    public static boolean isC130(VehicleEntity vehicle) {
        ResourceLocation id = ForgeRegistries.ENTITY_TYPES.getKey(vehicle.getType());
        return id != null && "ashvehicle".equals(id.getNamespace()) && "c130".equals(id.getPath());
    }

    public static void apply(VehicleEntity vehicle, EngineInfo.Aircraft engine) {
        if (!SbwAutoLandConfig.enableC130FlightTuning() || !isC130(vehicle)) return;

        // SBW deserializes and caches an EngineInfo instance on each VehicleEntity.
        // Apply after data loading, immediately before the native engine reads it.
        Vec3 velocity = vehicle.getDeltaMovement();
        engine.setSpeedRate(SPEED_RATE);
        engine.setIncrement(INCREMENT);
        engine.setDecrement(0.7f);
        engine.setPitchSpeed(PITCH_SPEED);
        engine.setYawSpeed(0.9f);
        engine.setRollSpeed(0.2f);
        engine.setLiftSpeed(LIFT_SPEED);
        engine.setClampPitch(pitchLimit(velocity.horizontalDistance()));
        engine.setClampRoll(45.0f);

        if (vehicle.isWreck() || vehicle.getHealth() <= 0.1f * vehicle.getMaxHealth()
                || vehicle.getFirstPassenger() == null || vehicle.isInFluidType()
                || AutoLandController.hasActiveTask(vehicle.getId())) return;

        boolean grounded = vehicle.onGround();
        float pitch = vehicle.getXRot();
        float mouseY = vehicle.getMouseMoveSpeedY();
        // Small residual mouse speeds are neutral for this transport aircraft.
        if (mouseY != 0 && Math.abs(mouseY) <= 0.15f) {
            mouseY = 0.0f;
            vehicle.setMouseMoveSpeedY(mouseY);
        }
        // Native liftOffset decreases by .0005 every tick with any positive pitch
        // and upward velocity. At level trim it otherwise cancels takeoff lift.
        if (vehicle.getLiftOffset() < 0 && (grounded || (pitch <= 2.0f && mouseY <= 0))) {
            vehicle.setLiftOffset(0.0f);
        }

        if (!grounded || vehicle.downInputDown() || vehicle.backInputDown()
                || vehicle.getPower() < 0.55f
                || vehicle.getEnergy() <= Math.abs(vehicle.getPower()) * engine.getEnergyCostRate()) return;

        double yaw = Math.toRadians(vehicle.getYRot());
        double forwardSpeed = -Math.sin(yaw) * velocity.x + Math.cos(yaw) * velocity.z;
        boolean pull = mouseY < -0.15f;
        boolean fullThrottleRoll = mouseY <= 0 && vehicle.forwardInputDown()
                && vehicle.getPower() >= 0.8f && forwardSpeed >= 1.15;
        if (pull || fullThrottleRoll) {
            vehicle.setXRot(groundPitch(pitch, forwardSpeed, mouseY));
        }
    }

    static float pitchLimit(double speed) {
        // The native aerodynamic stall feedback is strongest just after rotation.
        // Expand the flight envelope as horizontal speed builds.
        double speedFactor = clamp((speed - 1.0) / 1.5, 0, 1);
        return (float) (12.0 + (MAX_PITCH - 12.0) * speedFactor);
    }

    static float groundPitch(float current, double forwardSpeed, float mouseY) {
        double speedFactor = clamp((forwardSpeed - 0.75) / 0.5, 0, 1);
        double pullFactor = mouseY < -0.15f ? clamp(-mouseY / 5.0, 0, 1) : 0.5;
        // With the stock C-130 pivot and OBBs, at six degrees nose-up the lowest
        // body corner still has about .22 blocks of flat-runway clearance.
        double target = -6.0 * speedFactor * pullFactor;
        return current + (float) clamp(target - current, -0.45, 0.65);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}

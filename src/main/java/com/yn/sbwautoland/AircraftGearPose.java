package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.client.model.entity.VehicleModelInstance;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BoneState;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Vector3f;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/** Applies the original complete gear track to SBW's actual, synchronized gear progress. */
public final class AircraftGearPose {
    private static final JsonObject TRACKS = load();
    private AircraftGearPose() {}

    private static JsonObject load() {
        try (var stream = AircraftGearPose.class.getResourceAsStream("/assets/sbw_autoland/aircraft_gear.json")) {
            if (stream == null) throw new IllegalStateException("Missing aircraft gear tracks");
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot load aircraft gear tracks", e);
        }
    }

    public static void apply(VehicleModelInstance model, String aircraft, float progress) {
        JsonObject track = TRACKS.getAsJsonObject(aircraft);
        float time = Math.max(0, Math.min(1, progress)) * track.get("length").getAsFloat();
        for (var entry : track.getAsJsonObject("bones").entrySet()) {
            BoneState bone = model.getBone(entry.getKey());
            if (bone == null) continue;
            JsonObject channels = entry.getValue().getAsJsonObject();
            Vector3f rotation = sample(channels.getAsJsonObject("rotation"), time);
            Vector3f position = sample(channels.getAsJsonObject("position"), time);
            setRotation(bone, rotation.x, rotation.y, rotation.z);
            // SimpleBedrockModel v2 converts Bedrock pivot/translation from pixels and mirrors X.
            bone.x = bone.definition().bindX() - position.x / 16;
            bone.y = bone.definition().bindY() + position.y / 16;
            bone.z = bone.definition().bindZ() + position.z / 16;
        }
    }

    private static Vector3f sample(JsonObject frames, float time) {
        if (frames == null) return new Vector3f();
        TreeMap<Float, JsonArray> keys = new TreeMap<>();
        for (var key : frames.entrySet()) keys.put(Float.parseFloat(key.getKey()), key.getValue().getAsJsonArray());
        Map.Entry<Float, JsonArray> lo = keys.floorEntry(time);
        Map.Entry<Float, JsonArray> hi = keys.ceilingEntry(time);
        if (lo == null) return vector(hi.getValue());
        if (hi == null || hi.getKey().equals(lo.getKey())) return vector(lo.getValue());
        return vector(lo.getValue()).lerp(vector(hi.getValue()), (time - lo.getKey()) / (hi.getKey() - lo.getKey()));
    }

    private static Vector3f vector(JsonArray array) {
        return new Vector3f(array.get(0).getAsFloat(), array.get(1).getAsFloat(), array.get(2).getAsFloat());
    }

    /** BedrockModelBaker mirrors X and Y angles, keeps Z, and composes ZYX in radians. */
    public static void setRotation(BoneState bone, float x, float y, float z) {
        if (bone == null) return;
        var euler = bone.rotationInEuler.set(bone.definition().bindEulerRotation());
        euler.add((float) -Math.toRadians(x), (float) -Math.toRadians(y), (float) Math.toRadians(z));
        bone.rotation.rotationZYX(euler.z, euler.y, euler.x);
    }
}

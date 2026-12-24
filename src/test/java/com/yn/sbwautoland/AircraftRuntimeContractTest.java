package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.client.model.entity.VehicleModelInstance;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.GsonUtil;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.pojo.BedrockModelPOJO;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.pojo.BedrockAnimationFile;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakerOptions;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BedrockModelBaker;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BoneState;
import com.google.gson.JsonParser;
import org.joml.Vector3f;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipFile;

public final class AircraftRuntimeContractTest {
    public static void main(String[] args) throws Exception {
        try (ZipFile original = new ZipFile(args[0]); var tracks = AircraftGearPose.class.getResourceAsStream("/assets/sbw_autoland/aircraft_gear.json")) {
            var gear = JsonParser.parseReader(new InputStreamReader(tracks, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String aircraft : new String[]{"f14", "q5"}) {
                var modelJson = new InputStreamReader(original.getInputStream(original.getEntry("assets/dragonrise_reforge/models/bedrock/vehicle/" + aircraft + ".geo.json")), StandardCharsets.UTF_8);
                var animJson = new InputStreamReader(original.getInputStream(original.getEntry("assets/dragonrise_reforge/animations/bedrock/vehicle/" + aircraft + ".animation.json")), StandardCharsets.UTF_8);
                BedrockModelPOJO geometry = GsonUtil.CLIENT_GSON.fromJson(modelJson, BedrockModelPOJO.class);
                BedrockAnimationFile animations = GsonUtil.CLIENT_GSON.fromJson(animJson, BedrockAnimationFile.class);
                VehicleModelInstance model = new VehicleModelInstance(BedrockModelBaker.bake(geometry, BakerOptions.ofAnimationFile(animations)));
                var definitions = gear.getAsJsonObject(aircraft).getAsJsonObject("bones");
                for (String name : definitions.keySet()) check(model.getBone(name) != null, aircraft + " baked bone " + name);
                AircraftGearPose.apply(model, aircraft, 0);
                for (String name : definitions.keySet()) {
                    BoneState bone = model.getBone(name);
                    check(bone.rotationInEuler.distance(bone.definition().bindEulerRotation()) < 0.0001f, name + " down rotation");
                }
                AircraftGearPose.apply(model, aircraft, 1);
                String main = aircraft.equals("f14") ? "bone14" : "octagon";
                BoneState strut = model.getBone(main);
                check(strut.rotationInEuler.distance(strut.definition().bindEulerRotation()) > 1, main + " retracts");
                Vector3f retracted = new Vector3f(strut.rotationInEuler);
                AircraftGearPose.apply(model, aircraft, 1);
                check(strut.rotationInEuler.distance(retracted) < 0.0001f, main + " no additive accumulation");
                AircraftGearPose.apply(model, aircraft, 0);
                check(strut.rotationInEuler.distance(strut.definition().bindEulerRotation()) < 0.0001f, main + " extends again");
                if (aircraft.equals("f14")) {
                    BoneState left = model.getBone("bone4");
                    BoneState right = model.getBone("bone3");
                    AircraftGearPose.setRotation(left, -1.90883f, 47.54283f, 1.47946f);
                    AircraftGearPose.setRotation(right, -1.90883f, -47.54283f, -1.47946f);
                    check(left.rotation.transform(new Vector3f(1, 0, 0)).z > 0.6f, "left wing rotates toward tail");
                    check(right.rotation.transform(new Vector3f(-1, 0, 0)).z > 0.6f, "right wing rotates toward tail");
                    AircraftGearPose.setRotation(left, 0, 0, 0);
                    check(left.rotationInEuler.length() < 0.0001f, "extended wing returns to bind pose");
                }
                System.out.println(aircraft + " native baked model: " + definitions.size() + " gear bones, down/up/down verified");
            }
        }
        var q5 = AircraftCatalog.lookup("dragonrise_reforge:q5");
        check(q5.loadouts().stream().anyMatch(o->o.mode()==AircraftCatalog.Q5_NUKE),"explicit nuclear inventory");
        for(int i=-100;i<=100;i++)check(q5.loadout(i).mode()!=AircraftCatalog.Q5_NUKE,"ordinary loadout "+i);
        check(q5.loadout(AircraftCatalog.MIXED_CAS).mode() == AircraftCatalog.MIXED_CAS, "explicit conventional mode");
        System.out.println("Aircraft catalog and native model pose checks passed");
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}

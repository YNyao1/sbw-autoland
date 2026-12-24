package com.yn.sbwautoland;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists placed "Kuangbiao-1" nuclear bomb maintenance cradles in the world.
 */
public class KuangbiaoNukeData extends SavedData {
    private static final String DATA_NAME = "sbw_kuangbiao_nuke";

    public static class Cradle {
        public int id;
        public double x, y, z;
        public float yaw;
        public boolean loaded;

        public Cradle(int id, double x, double y, double z, float yaw, boolean loaded) {
            this.id = id;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.loaded = loaded;
        }
    }

    public int nextId = 1;
    public final List<Cradle> cradles = new ArrayList<>();

    public static KuangbiaoNukeData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                KuangbiaoNukeData::load,
                KuangbiaoNukeData::new,
                DATA_NAME
        );
    }

    public static KuangbiaoNukeData load(CompoundTag tag) {
        KuangbiaoNukeData data = new KuangbiaoNukeData();
        data.nextId = Math.max(1, tag.getInt("nextId"));
        ListTag list = tag.getList("cradles", 10);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            data.cradles.add(new Cradle(
                    c.getInt("id"),
                    c.getDouble("x"),
                    c.getDouble("y"),
                    c.getDouble("z"),
                    c.getFloat("yaw"),
                    c.getBoolean("loaded")
            ));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        tag.putInt("nextId", nextId);
        ListTag list = new ListTag();
        for (Cradle c : cradles) {
            CompoundTag ct = new CompoundTag();
            ct.putInt("id", c.id);
            ct.putDouble("x", c.x);
            ct.putDouble("y", c.y);
            ct.putDouble("z", c.z);
            ct.putFloat("yaw", c.yaw);
            ct.putBoolean("loaded", c.loaded);
            list.add(ct);
        }
        tag.put("cradles", list);
        return tag;
    }
}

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
        return level.m_8895_().m_164861_(
                KuangbiaoNukeData::load,
                KuangbiaoNukeData::new,
                DATA_NAME
        );
    }

    public static KuangbiaoNukeData load(CompoundTag tag) {
        KuangbiaoNukeData data = new KuangbiaoNukeData();
        data.nextId = Math.max(1, tag.m_128451_("nextId"));
        ListTag list = tag.m_128437_("cradles", 10);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.m_128728_(i);
            data.cradles.add(new Cradle(
                    c.m_128451_("id"),
                    c.m_128459_("x"),
                    c.m_128459_("y"),
                    c.m_128459_("z"),
                    c.m_128457_("yaw"),
                    c.m_128471_("loaded")
            ));
        }
        return data;
    }

    @Override
    public CompoundTag m_7176_(CompoundTag tag) {
        tag.m_128405_("nextId", nextId);
        ListTag list = new ListTag();
        for (Cradle c : cradles) {
            CompoundTag ct = new CompoundTag();
            ct.m_128405_("id", c.id);
            ct.m_128347_("x", c.x);
            ct.m_128347_("y", c.y);
            ct.m_128347_("z", c.z);
            ct.m_128350_("yaw", c.yaw);
            ct.m_128379_("loaded", c.loaded);
            list.add(ct);
        }
        tag.m_128365_("cradles", list);
        return tag;
    }
}

package com.yn.sbwautoland;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

public final class C2DisplayEntity extends BlockEntity {
    double x,z,span=1600;
    boolean global,assembled;
    C2DisplayEntity(BlockPos p,BlockState s){
        super(C2Display.TYPE.get(),p,s);
        x=p.m_123341_();z=p.m_123343_();
    }
    void update(double x,double z,double span,boolean global){
        if(!global){this.x=x;this.z=z;this.span=span;}
        this.global=global;
        m_6596_();
        m_58904_().m_7260_(m_58899_(),m_58900_(),m_58900_(),3);
    }
    @Override public void m_142466_(CompoundTag t){
        super.m_142466_(t);
        assembled=t.m_128471_("Assembled");
        if(t.m_128459_("Span")>=32 && t.m_128459_("Span")<=80000
            && Math.abs(t.m_128459_("FocusX"))<=29999984 && Math.abs(t.m_128459_("FocusZ"))<=29999984){
            x=t.m_128459_("FocusX");z=t.m_128459_("FocusZ");
            span=t.m_128459_("Span");
            global=t.m_128471_("Global");
        }
    }
    @Override protected void m_183515_(CompoundTag t){
        super.m_183515_(t);t.m_128379_("Assembled",assembled);
        t.m_128347_("FocusX",x);t.m_128347_("FocusZ",z);
        t.m_128347_("Span",span);t.m_128379_("Global",global);
    }
    @Override public CompoundTag m_5995_(){var t=new CompoundTag();m_183515_(t);return t;}
    @Override public ClientboundBlockEntityDataPacket m_58483_(){return ClientboundBlockEntityDataPacket.m_195640_(this);}
    @Override public AABB getRenderBoundingBox(){return new AABB(m_58899_()).m_82400_(3);}
}

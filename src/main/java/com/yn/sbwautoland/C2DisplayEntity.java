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
        x=p.getX();z=p.getZ();
    }
    void update(double x,double z,double span,boolean global){
        if(!global){this.x=x;this.z=z;this.span=span;}
        this.global=global;
        setChanged();
        getLevel().sendBlockUpdated(getBlockPos(),getBlockState(),getBlockState(),3);
    }
    @Override public void load(CompoundTag t){
        super.load(t);
        assembled=t.getBoolean("Assembled");
        if(t.getDouble("Span")>=32 && t.getDouble("Span")<=80000
            && Math.abs(t.getDouble("FocusX"))<=29999984 && Math.abs(t.getDouble("FocusZ"))<=29999984){
            x=t.getDouble("FocusX");z=t.getDouble("FocusZ");
            span=t.getDouble("Span");
            global=t.getBoolean("Global");
        }
    }
    @Override protected void saveAdditional(CompoundTag t){
        super.saveAdditional(t);t.putBoolean("Assembled",assembled);
        t.putDouble("FocusX",x);t.putDouble("FocusZ",z);
        t.putDouble("Span",span);t.putBoolean("Global",global);
    }
    @Override public CompoundTag getUpdateTag(){var t=new CompoundTag();saveAdditional(t);return t;}
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket(){return ClientboundBlockEntityDataPacket.create(this);}
    @Override public AABB getRenderBoundingBox(){return new AABB(getBlockPos()).inflate(3);}
}

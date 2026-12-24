package com.yn.sbwautoland;

import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.*;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.PushReaction;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.*;

public class C2Display extends Block {
    static final DirectionProperty FACE=BlockStateProperties.f_61374_;
    static final IntegerProperty CELL=IntegerProperty.m_61631_("cell",0,14);
    private static final DeferredRegister<Block> BLOCKS=DeferredRegister.create(ForgeRegistries.BLOCKS,SbwAutoLandMod.MODID);
    private static final DeferredRegister<BlockEntityType<?>> TYPES=DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES,SbwAutoLandMod.MODID);
    static final RegistryObject<Block> MAP=BLOCKS.register("c2_strategic",Master::new);
    static final RegistryObject<Block> BOARD=BLOCKS.register("c2_readiness",Master::new);
    static final RegistryObject<Block> PANEL=BLOCKS.register("c2_panel",C2Display::new);
    static final RegistryObject<BlockEntityType<C2DisplayEntity>> TYPE=TYPES.register("c2_console",C2Display::createType);
    // The bare SRG compile jar lacks Forge's access transformer for BlockEntitySupplier.
    @SuppressWarnings("unchecked")
    private static BlockEntityType<C2DisplayEntity> createType(){
        try{
            Class<?> factory=Class.forName(BlockEntityType.class.getName()+"$BlockEntitySupplier");
            Object supplier=java.lang.reflect.Proxy.newProxyInstance(factory.getClassLoader(),new Class<?>[]{factory},
                    (self,method,args)->switch(method.getName()){
                        case "toString" -> "C2DisplayFactory";
                        case "hashCode" -> System.identityHashCode(self);
                        case "equals" -> self==args[0];
                        default -> new C2DisplayEntity((BlockPos)args[0],(BlockState)args[1]);
                    });
            var builder=(BlockEntityType.Builder<C2DisplayEntity>)BlockEntityType.Builder.class
                    .getMethod("m_155273_",factory,Block[].class).invoke(null,supplier,new Block[]{MAP.get(),BOARD.get()});
            return builder.m_58966_(null);
        }catch(ReflectiveOperationException ex){throw new IllegalStateException("Missing SRG block entity factory",ex);}
    }
    static void register(IEventBus bus){
        BLOCKS.register(bus);
        TYPES.register(bus);
        for(var b:java.util.List.of(MAP,BOARD))
            ModItems.ITEMS.register(b.getId().m_135815_(),()->new BlockItem(b.get(),new Item.Properties()));
    }
    C2Display(){
        super(BlockBehaviour.Properties.m_284310_().m_60913_(2.0f,3600000f).m_278166_(PushReaction.BLOCK).m_60955_().m_60953_(s->8));
        m_49959_(m_49966_().m_61124_(FACE,Direction.NORTH));
    }
    @Override protected void m_7926_(StateDefinition.Builder<Block,BlockState> b){
        b.m_61104_(FACE);
        if(!(this instanceof Master))b.m_61104_(CELL);
    }
    private static VoxelShape shape(Direction d,boolean base){
        VoxelShape result=Shapes.m_83040_();
        for(var box:C2Policy.boxes(d.m_122429_(),d.m_122431_(),base))
            result=Shapes.m_83110_(result,Block.m_49796_(box[0],box[1],box[2],box[3],box[4],box[5]));
        return result;
    }
    @Override public VoxelShape m_5940_(BlockState s,BlockGetter l,BlockPos p,CollisionContext c){
        return shape(s.m_61143_(FACE),this instanceof Master);
    }
    @Override public VoxelShape m_5939_(BlockState s,BlockGetter l,BlockPos p,CollisionContext c){
        return m_5940_(s,l,p,c);
    }
    private static BlockPos offset(BlockPos pos,Direction d,int cell,int sign){
        var delta=C2Policy.cell(d.m_122429_(),d.m_122431_(),cell);
        return pos.m_7918_(delta.x()*sign,delta.y()*sign,delta.z()*sign);
    }
    private static BlockPos root(BlockState s,BlockPos p){
        return s.m_60734_() instanceof Master?p:offset(p,s.m_61143_(FACE),s.m_61143_(CELL),-1);
    }
    static boolean complete(Level l,BlockPos p){
        if(!l.m_46805_(p) || !(l.m_8055_(p).m_60734_() instanceof Master))return false;
        return inspect(l,p,l.m_8055_(p).m_61143_(FACE),true)==1;
    }
    private static BlockState panel(Direction facing,int cell){
        return PANEL.get().m_49966_().m_61124_(FACE,facing).m_61124_(CELL,cell);
    }
    // 0 = wait for neighboring chunks, -1 = obstacle, 1 = valid.
    private static int inspect(Level l,BlockPos p,Direction d,boolean assembled){
        for(int i=0;i<15;i++)if(i!=2){
            var q=offset(p,d,i,1);
            if(!l.m_46739_(q))return -1;
            if(!l.m_46805_(q))return 0;
            var s=l.m_8055_(q);
            if(s!=panel(d,i) && (assembled || !s.m_60795_() || !l.m_5450_(null,
                shape(d,false).m_83216_(q.m_123341_(),q.m_123342_(),q.m_123343_()))))return -1;
        }
        return 1;
    }
    @Override public BlockState m_5573_(BlockPlaceContext c){
        Direction d=c.m_8125_().m_122424_();
        return inspect(c.m_43725_(),c.m_8083_(),d,false)==1?m_49966_().m_61124_(FACE,d):null;
    }
    @Override public void m_6807_(BlockState s,Level l,BlockPos p,BlockState old,boolean moved){
        if(!l.f_46443_)l.m_186460_(p,this,this instanceof Master?1:40);
    }
    @Override public void m_213897_(BlockState s,ServerLevel l,BlockPos p,RandomSource random){
        Direction d=s.m_61143_(FACE);
        if(!(this instanceof Master)){
            var r=root(s,p);
            if(s.m_61143_(CELL)==2 || l.m_46805_(r) && (!(l.m_8055_(r).m_60734_() instanceof Master)
                || l.m_8055_(r).m_61143_(FACE)!=d))l.m_7471_(p,false);
            else l.m_186460_(p,this,100);
            return;
        }
        boolean assembled=l.m_7702_(p) instanceof C2DisplayEntity be && be.assembled;
        int check=inspect(l,p,d,assembled);
        if(check==0){l.m_186460_(p,this,20);return;}
        if(check<0){l.m_7471_(p,assembled);return;}
        if(!assembled && !l.m_5450_(null,shape(d,true).m_83216_(p.m_123341_(),p.m_123342_(),p.m_123343_()))){
            l.m_7471_(p,false);return;
        }
        for(int i=0;i<15;i++)if(i!=2){
            BlockPos q=offset(p,d,i,1);
            if(l.m_8055_(q).m_60795_())l.m_7731_(q,panel(d,i),3);
        }
        if(!complete(l,p)){l.m_7471_(p,false);return;}
        if(l.m_7702_(p) instanceof C2DisplayEntity be && !be.assembled){be.assembled=true;be.m_6596_();}
        l.m_186460_(p,this,100);
    }
    @Override public void m_6810_(BlockState s,Level l,BlockPos p,BlockState next,boolean moved){
        super.m_6810_(s,l,p,next,moved);
        if(l.f_46443_ || s==next)return;
        Direction d=s.m_61143_(FACE);
        BlockPos r=root(s,p);
        if(this instanceof Master){
            for(int i=0;i<15;i++)if(i!=2){
                var q=offset(r,d,i,1);
                if(l.m_46805_(q) && l.m_8055_(q)==panel(d,i))l.m_7471_(q,false);
            }
        }else if(s.m_61143_(CELL)!=2 && l.m_46805_(r) && l.m_8055_(r).m_60734_() instanceof Master && l.m_8055_(r).m_61143_(FACE)==d)
            l.m_7471_(r,true);
    }
    static void protect(BlockEvent.BreakEvent e){
        if(!(e.getState().m_60734_() instanceof C2Display screen))return;
        if(!e.getPlayer().m_6144_()){
            e.setCanceled(true);
            e.getPlayer().m_5661_(net.minecraft.network.chat.Component.m_237113_("§e[C2巨幕] 按住 Shift+左键回收巨幕"), true);
            return;
        }
        if(!(screen instanceof Master) && e.getLevel() instanceof ServerLevel level){
            var r=root(e.getState(),e.getPos());
            if(!complete(level,r)){e.setCanceled(true);return;}
            if(e.getPlayer().m_7500_()){e.setCanceled(true);level.m_7471_(r,false);}
        }
    }
    @Override public InteractionResult m_6227_(BlockState s,Level l,BlockPos p,Player actor,InteractionHand hand,BlockHitResult hit){
        BlockPos r=root(s,p);
        if(l.f_46443_ && complete(l,r) && l.m_7702_(r) instanceof C2DisplayEntity screen)
            ClientBridge.map(screen);
        return InteractionResult.SUCCESS;
    }
    static final class Master extends C2Display implements EntityBlock {
        @Override public BlockEntity m_142194_(BlockPos pos,BlockState state){return new C2DisplayEntity(pos,state);}
    }
}

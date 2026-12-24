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
    static final DirectionProperty FACE=BlockStateProperties.HORIZONTAL_FACING;
    static final IntegerProperty CELL=IntegerProperty.create("cell",0,14);
    private static final DeferredRegister<Block> BLOCKS=DeferredRegister.create(ForgeRegistries.BLOCKS,SbwAutoLandMod.MODID);
    private static final DeferredRegister<BlockEntityType<?>> TYPES=DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES,SbwAutoLandMod.MODID);
    static final RegistryObject<Block> MAP=BLOCKS.register("c2_strategic",Master::new);
    static final RegistryObject<Block> BOARD=BLOCKS.register("c2_readiness",Master::new);
    static final RegistryObject<Block> PANEL=BLOCKS.register("c2_panel",C2Display::new);
    static final RegistryObject<BlockEntityType<C2DisplayEntity>> TYPE=TYPES.register("c2_console",
            ()->BlockEntityType.Builder.of(C2DisplayEntity::new,MAP.get(),BOARD.get()).build(null));
    static void register(IEventBus bus){
        BLOCKS.register(bus);
        TYPES.register(bus);
        for(var b:java.util.List.of(MAP,BOARD))
            ModItems.ITEMS.register(b.getId().getPath(),()->new BlockItem(b.get(),new Item.Properties()));
    }
    C2Display(){
        super(BlockBehaviour.Properties.of().strength(2.0f,3600000f).pushReaction(PushReaction.BLOCK).noOcclusion().lightLevel(s->8));
        registerDefaultState(defaultBlockState().setValue(FACE,Direction.NORTH));
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> b){
        b.add(FACE);
        if(!(this instanceof Master))b.add(CELL);
    }
    private static VoxelShape shape(Direction d,boolean base){
        VoxelShape result=Shapes.empty();
        for(var box:C2Policy.boxes(d.getStepX(),d.getStepZ(),base))
            result=Shapes.or(result,Block.box(box[0],box[1],box[2],box[3],box[4],box[5]));
        return result;
    }
    @Override public VoxelShape getShape(BlockState s,BlockGetter l,BlockPos p,CollisionContext c){
        return shape(s.getValue(FACE),this instanceof Master);
    }
    @Override public VoxelShape getCollisionShape(BlockState s,BlockGetter l,BlockPos p,CollisionContext c){
        return getShape(s,l,p,c);
    }
    private static BlockPos offset(BlockPos pos,Direction d,int cell,int sign){
        var delta=C2Policy.cell(d.getStepX(),d.getStepZ(),cell);
        return pos.offset(delta.x()*sign,delta.y()*sign,delta.z()*sign);
    }
    private static BlockPos root(BlockState s,BlockPos p){
        return s.getBlock() instanceof Master?p:offset(p,s.getValue(FACE),s.getValue(CELL),-1);
    }
    static boolean complete(Level l,BlockPos p){
        if(!l.hasChunkAt(p) || !(l.getBlockState(p).getBlock() instanceof Master))return false;
        return inspect(l,p,l.getBlockState(p).getValue(FACE),true)==1;
    }
    private static BlockState panel(Direction facing,int cell){
        return PANEL.get().defaultBlockState().setValue(FACE,facing).setValue(CELL,cell);
    }
    // 0 = wait for neighboring chunks, -1 = obstacle, 1 = valid.
    private static int inspect(Level l,BlockPos p,Direction d,boolean assembled){
        for(int i=0;i<15;i++)if(i!=2){
            var q=offset(p,d,i,1);
            if(!l.isInWorldBounds(q))return -1;
            if(!l.hasChunkAt(q))return 0;
            var s=l.getBlockState(q);
            if(s!=panel(d,i) && (assembled || !s.isAir() || !l.isUnobstructed(null,
                shape(d,false).move(q.getX(),q.getY(),q.getZ()))))return -1;
        }
        return 1;
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext c){
        Direction d=c.getHorizontalDirection().getOpposite();
        return inspect(c.getLevel(),c.getClickedPos(),d,false)==1?defaultBlockState().setValue(FACE,d):null;
    }
    @Override public void onPlace(BlockState s,Level l,BlockPos p,BlockState old,boolean moved){
        if(!l.isClientSide)l.scheduleTick(p,this,this instanceof Master?1:40);
    }
    @Override public void tick(BlockState s,ServerLevel l,BlockPos p,RandomSource random){
        Direction d=s.getValue(FACE);
        if(!(this instanceof Master)){
            var r=root(s,p);
            if(s.getValue(CELL)==2 || l.hasChunkAt(r) && (!(l.getBlockState(r).getBlock() instanceof Master)
                || l.getBlockState(r).getValue(FACE)!=d))l.removeBlock(p,false);
            else l.scheduleTick(p,this,100);
            return;
        }
        boolean assembled=l.getBlockEntity(p) instanceof C2DisplayEntity be && be.assembled;
        int check=inspect(l,p,d,assembled);
        if(check==0){l.scheduleTick(p,this,20);return;}
        if(check<0){l.removeBlock(p,assembled);return;}
        if(!assembled && !l.isUnobstructed(null,shape(d,true).move(p.getX(),p.getY(),p.getZ()))){
            l.removeBlock(p,false);return;
        }
        for(int i=0;i<15;i++)if(i!=2){
            BlockPos q=offset(p,d,i,1);
            if(l.getBlockState(q).isAir())l.setBlock(q,panel(d,i),3);
        }
        if(!complete(l,p)){l.removeBlock(p,false);return;}
        if(l.getBlockEntity(p) instanceof C2DisplayEntity be && !be.assembled){be.assembled=true;be.setChanged();}
        l.scheduleTick(p,this,100);
    }
    @Override public void onRemove(BlockState s,Level l,BlockPos p,BlockState next,boolean moved){
        super.onRemove(s,l,p,next,moved);
        if(l.isClientSide || s==next)return;
        Direction d=s.getValue(FACE);
        BlockPos r=root(s,p);
        if(this instanceof Master){
            for(int i=0;i<15;i++)if(i!=2){
                var q=offset(r,d,i,1);
                if(l.hasChunkAt(q) && l.getBlockState(q)==panel(d,i))l.removeBlock(q,false);
            }
        }else if(s.getValue(CELL)!=2 && l.hasChunkAt(r) && l.getBlockState(r).getBlock() instanceof Master && l.getBlockState(r).getValue(FACE)==d)
            l.removeBlock(r,true);
    }
    static void protect(BlockEvent.BreakEvent e){
        if(!(e.getState().getBlock() instanceof C2Display screen))return;
        if(!e.getPlayer().isShiftKeyDown()){
            e.setCanceled(true);
            e.getPlayer().displayClientMessage(net.minecraft.network.chat.Component.literal("§e[C2巨幕] 按住 Shift+左键回收巨幕"), true);
            return;
        }
        if(!(screen instanceof Master) && e.getLevel() instanceof ServerLevel level){
            var r=root(e.getState(),e.getPos());
            if(!complete(level,r)){e.setCanceled(true);return;}
            if(e.getPlayer().isCreative()){e.setCanceled(true);level.removeBlock(r,false);}
        }
    }
    @Override public InteractionResult use(BlockState s,Level l,BlockPos p,Player actor,InteractionHand hand,BlockHitResult hit){
        BlockPos r=root(s,p);
        if(l.isClientSide && complete(l,r) && l.getBlockEntity(r) instanceof C2DisplayEntity screen)
            ClientBridge.map(screen);
        return InteractionResult.SUCCESS;
    }
    static final class Master extends C2Display implements EntityBlock {
        @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new C2DisplayEntity(pos,state);}
    }
}

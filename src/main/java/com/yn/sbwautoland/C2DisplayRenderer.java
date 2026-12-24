package com.yn.sbwautoland;

import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.EntityRenderersEvent;
import org.joml.Matrix4f;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.DynamicTexture;
import java.util.*;
import static com.yn.sbwautoland.C2Plot.*;
import static com.yn.sbwautoland.C2Policy.Kind;

final class C2DisplayRenderer implements BlockEntityRenderer<C2DisplayEntity>{
    static void register(EntityRenderersEvent.RegisterRenderers e){
        e.registerBlockEntityRenderer(C2Display.TYPE.get(),ctx->new C2DisplayRenderer());
    }
    private static final ResourceLocation WHITE=new ResourceLocation("minecraft","textures/misc/white.png");
    private static final int W=540,H=300;
    private record View(boolean map,boolean global,double x,double z,double span){}
    private record Label(String text,int x,int y,int color){}
    private record Tile(ResourceLocation texture,int x,int y,int size){}
    private static final Map<View,Layer> cache=new LinkedHashMap<>(16,.75f,true);
    static void clear(){
        var manager=Minecraft.m_91087_().m_91097_();
        for(var layer:cache.values())manager.m_118513_(layer.id);
        cache.clear();
    }
    // One transparent overlay for thousands of line samples. Text stays at native font resolution.
    private static final class Layer implements Draw {
        final List<Label> labels=new ArrayList<>();
        final List<Tile> tiles=new ArrayList<>();
        final NativeImage pixels=new NativeImage(W,H,true);
        final ResourceLocation id;
        final DynamicTexture texture;
        long next,revision=-1,images=-1;
        Layer(int slot){
            id=new ResourceLocation("sbw_autoland","wall/"+slot);
            texture=new DynamicTexture(pixels);
            Minecraft.m_91087_().m_91097_().m_118495_(id,texture);
        }
        public void label(String text,int x,int y,int c){labels.add(new Label(text,x,y,c));}
        public void image(ResourceLocation id,int x,int y,int size,int w,int h){tiles.add(new Tile(id,x,y,size));}
        public void rect(int x,int y,int w,int h,int argb){
            if(w==W && h==H)return;
            int a=Math.max(0,x),b=Math.max(0,y),r=Math.min(W,x+w),end=Math.min(H,y+h);
            int abgr=(argb&0xff00ff00)|((argb&255)<<16)|((argb>>16)&255);
            if(r>a && end>b)pixels.m_84997_(a,b,r-a,end-b,abgr);
        }
        void draw(Surface surface){
            surface.rect(0,0,W,H,INK);
            surface.depth=1;
            for(var t:tiles)surface.image(t.texture,t.x,t.y,t.size,W,H);
            surface.depth=2;
            surface.quad(id,0,0,W,H,0,0,1,1,0xffffffff);
            surface.depth=3;
            for(var l:labels)surface.label(l.text,l.x,l.y,l.color);
        }
    }
    @Override public void m_6922_(C2DisplayEntity b,float partial,PoseStack pose,MultiBufferSource buffers,int light,int overlay){
        if(b.m_58904_()==null)return;
        C2Client.watch(b.m_58899_().m_121878_());
        var facing=b.m_58900_().m_61143_(C2Display.FACE);
        pose.m_85836_();
        pose.m_85837_(.5,2.964,.5);
        pose.m_252781_(Axis.f_252436_.m_252977_(-facing.m_122435_()));
        pose.m_85837_(-2.46,0,.513);
        pose.m_85841_(4.92f/W,-2.73f/H,.004f);
        Surface surface=new Surface(pose.m_85850_().m_252922_(),buffers);
        boolean map=b.m_58900_().m_60713_(C2Display.MAP.get());
        var key=new View(map,b.global,b.x,b.z,b.span);
        Layer layer=cache.get(key);
        if(layer==null){
            if(cache.size()>=12){
                layer=cache.remove(cache.keySet().iterator().next());layer.revision=-1;layer.next=0;
            }else layer=new Layer(cache.size());
            cache.put(key,layer);
        }
        long now=C2Client.clock;
        if(layer.revision<0 || now>=layer.next && (layer.revision!=C2Client.revision ||
                layer.images!=JourneyMapTileLoader.changes || now>=layer.next+20)){
            layer.pixels.m_84997_(0,0,W,H,0);
            layer.tiles.clear();layer.labels.clear();
            compose(layer,b,map);
            layer.texture.m_117985_();
            layer.next=now+(map?2:5);
            layer.revision=C2Client.revision;layer.images=JourneyMapTileLoader.changes;
        }
        layer.draw(surface);
        pose.m_85849_();
    }
    private static void compose(Draw s,C2DisplayEntity b,boolean map){
        if(map){
            C2Plot view=new C2Plot(W,H,b.x,b.z,b.span);
            if(b.global)view.fit();
            view.render(s,java.util.Set.of(),null);
        }else board(s,b);
        s.rect(0,0,W,22,0xff0c2032);
        s.rect(0,21,W,1,CYAN);
        s.label(map?"01   /   STRATEGIC     战略态势":"02   /   READINESS     联队战备",10,7,TEXT);
        s.label((b.global?"全域":"战区")+"     "+(C2Client.rows.isEmpty()?"LINK …":"LIVE   "+C2Client.revision),420,7,MINT);
    }
    private static void board(Draw s,C2DisplayEntity b){
        s.rect(0,0,W,H,INK);
        int index=0,ground=0,ace=0,groups=0,armed=0,q5=0;
        for(var r:C2Client.rows.values()){
            if(!C2Policy.visible(b.global,b.x,b.z,b.span,r.x(),r.z()))continue;
            if(r.kind()==Kind.STAND){
                int a=10+index%7*75,y=32+index/7*16;
                s.rect(a,y,71,13,PANEL);
                s.rect(a+2,y+3,3,7,r.state().equals("缓存")?CYAN:r.ready()?MINT:r.state().equals("预约")?GOLD:MUTED);
                s.label(r.label(),a+9,y+2,r.ready()?TEXT:MUTED);
                index++;
            }else if(r.kind()==Kind.SQUAD){
                int a=10+ground%4*131,y=216+ground/4*15;
                s.label(r.label()+" "+r.state(),a,y,color(r));ground++;
            }else if(r.kind()==Kind.ACE){
                s.label("◇ "+r.label()+"  "+r.state()+"   只读",10,263+ace++*15,color(r));
            }else if(r.label().startsWith("Q-5")){
                q5++;if(r.state().contains("核备便"))armed++;
            }
        }
        s.label("强-5 挂弹  "+armed+" / "+q5,382,148,GOLD);
        s.label("活动编队   /   FLIGHTS",10,148,CYAN);
        for(var group:groups().values()){
            var local=group.stream().filter(row->C2Policy.visible(b.global,b.x,b.z,b.span,row.x(),row.z())).toList();
            if(local.isEmpty())continue;
            var r=local.get(0);
            s.label(number(r.group())+" ×"+local.size()+"  "+r.state(),10+groups%3*173,165+groups/3*14,TEXT);
            if(++groups==9)break;
        }
        s.rect(10,207,520,1,PANEL);s.rect(10,253,520,1,PANEL);
    }
    private static final class Surface implements Draw {
        final Matrix4f pose;
        final MultiBufferSource out;
        float depth;
        Surface(Matrix4f pose,MultiBufferSource out){this.pose=pose;this.out=out;}
        public void rect(int x,int y,int w,int h,int c){quad(WHITE,x,y,x+w,y+h,0,0,1,1,c);}
        public void label(String text,int x,int y,int c){
            Minecraft.m_91087_().f_91062_.m_271703_(text,x,y,c,false,new Matrix4f(pose).translate(0,0,depth),
                    out,Font.DisplayMode.NORMAL,0,0xf000f0);
        }
        public void image(ResourceLocation id,int x,int y,int size,int w,int h){
            int a=Math.max(0,x),b=Math.max(0,y),c=Math.min(x+size,w),d=Math.min(y+size,h);
            if(c>a && d>b)quad(id,a,b,c,d,(a-x)/(float)size,(b-y)/(float)size,(c-x)/(float)size,(d-y)/(float)size,0xffffffff);
        }
        void quad(ResourceLocation id,int x,int y,int r,int b,float u,float v,float u2,float v2,int c){
            VertexConsumer vc=out.m_6299_(RenderType.m_110497_(id));

            vertex(vc,x,y,u,v,c);vertex(vc,x,b,u,v2,c);vertex(vc,r,b,u2,v2,c);vertex(vc,r,y,u2,v,c);
        }
        void vertex(VertexConsumer v,int x,int y,float u,float t,int c){
            v.m_252986_(pose,x,y,depth).m_193479_(c).m_7421_(u,t).m_85969_(0xf000f0).m_5752_();
        }
    }
}

package com.yn.sbwautoland;

import java.util.*;
import net.minecraft.resources.ResourceLocation;
import static com.yn.sbwautoland.C2Wire.*;
import static com.yn.sbwautoland.C2Policy.Kind;

final class C2Plot {
    static final int INK=0xff061321, CYAN=0xff68eaff, MINT=0xff67f5b0, GOLD=0xffffcb68,
            TEXT=0xffdaebf5, MUTED=0xff7396ae, PANEL=0xff102738;
    interface Draw {
        void rect(int x,int y,int w,int h,int color);
        void label(String text,int x,int y,int rgb);
        void image(ResourceLocation id,int x,int y,int size,int w,int h);
    }
    double x,z,scale;
    int w,h;
    C2Plot(int w,int h,double x,double z,double span){
        this.w=w;this.h=h;this.x=x;this.z=z;scale=w/span;
    }
    void fit(){
        double[] area=JourneyMapTileLoader.extent();
        double minX=area==null?Double.MAX_VALUE:area[0],maxX=area==null?-Double.MAX_VALUE:area[2];
        double minZ=area==null?Double.MAX_VALUE:area[1],maxZ=area==null?-Double.MAX_VALUE:area[3];
        for(Row r:C2Client.rows.values()){
            minX=Math.min(minX,Math.min(r.x(),r.tx()));maxX=Math.max(maxX,Math.max(r.x(),r.tx()));
            minZ=Math.min(minZ,Math.min(r.z(),r.tz()));maxZ=Math.max(maxZ,Math.max(r.z(),r.tz()));
        }
        if(maxX<minX)return;
        x=(minX+maxX)/2;z=(minZ+maxZ)/2;
        scale=Math.min(w/Math.max(512,maxX-minX),h/Math.max(512,maxZ-minZ))*.78;
    }
    int px(double v){return (int)Math.round((v-x)*scale+w*.5);}
    int py(double v){return (int)Math.round((v-z)*scale+h*.5);}
    double wx(double u){return x+(u-w*.5)/scale;}
    double wz(double v){return z+(v-h*.5)/scale;}
    static int color(Row r){
        return switch(r.kind()){
            case ACE->0xffed98ff;case SQUAD->0xffa6e568;case TRANSPORT->GOLD;
            case STAND->r.ready()?MINT:MUTED;
            default->r.active()?CYAN:r.ready()?MINT:MUTED;
        };
    }
    static String number(UUID id){return id.toString().substring(0,5).toUpperCase(Locale.ROOT);}
    private static final Map<UUID,Integer> slots=new HashMap<>();
    static void reset(){slots.clear();}
    static int shortcut(UUID id){return slots.getOrDefault(id,0);}
    static Map<UUID,List<Row>> groups(){
        Map<UUID,List<Row>> list=new LinkedHashMap<>();
        for(Row r:C2Client.rows.values())if(r.active())list.computeIfAbsent(r.group(),k->new ArrayList<>()).add(r);
        for(var g:list.values())g.sort(Comparator.comparingInt(Row::slot));
        slots.keySet().retainAll(list.keySet());
        for(var id:list.keySet())if(!slots.containsKey(id)){
            int i=1;while(slots.containsValue(i))i++;
            slots.put(id,i);
        }
        Map<UUID,List<Row>> ordered=new LinkedHashMap<>();
        list.keySet().stream().sorted(Comparator.comparingInt(C2Plot::shortcut)).forEach(id->ordered.put(id,list.get(id)));
        return ordered;
    }
    void render(Draw d,Set<UUID> selected,UUID pinned){
        d.rect(0,0,w,h,INK);
        int factor=1;
        while(factor<65536 && (w/scale>512*factor*5 || h/scale>512*factor*5))factor*=4;
        double step=512.0*factor;
        if(factor<=64){
            for(int a=(int)Math.floor(wx(0)/step);a<=Math.floor(wx(w)/step);a++)
                for(int b=(int)Math.floor(wz(0)/step);b<=Math.floor(wz(h)/step);b++){
                    var id=JourneyMapTileLoader.texture(a,b,factor);
                    if(id!=null)d.image(id,px(a*step),py(b*step),(int)Math.ceil(step*scale),w,h);
                }
        }
        double grid=Math.pow(2,Math.floor(Math.log(90/scale)/Math.log(2)));
        for(double a=Math.ceil(wx(0)/grid)*grid;a<wx(w);a+=grid)d.rect(px(a),0,1,h,0x55377487);
        for(double b=Math.ceil(wz(0)/grid)*grid;b<wz(h);b+=grid)d.rect(0,py(b),w,1,0x55377487);
        for(var group:groups().values()){
            Row lead=group.get(0);
            for(Row r:group)if(r!=lead)line(d,px(lead.x()),py(lead.z()),px(r.x()),py(r.z()),CYAN);
        }
        for(Row r:C2Client.rows.values()){
            if(!r.active())continue;
            int a=px(r.tx()),b=py(r.tz());
            line(d,px(r.x()),py(r.z()),a,b,GOLD);
            if(r.radius()>0)for(int i=0;i<64;i++){
                double angle=i*Math.PI/32;
                dot(d,a+(int)(Math.cos(angle)*r.radius()*scale),b+(int)(Math.sin(angle)*r.radius()*scale),CYAN);
            }
        }
        for(Row r:C2Client.rows.values()){
            int a=px(r.x()),b=py(r.z());
            if(a<8||a>w-8||b<8||b>h-8)continue;
            if(r.kind()==Kind.STAND){
                if(scale>.22 && !r.ready())d.rect(a-2,b-2,4,4,MUTED);
                continue;
            }
            boolean lit=r.group().equals(pinned),chosen=selected.contains(r.id());
            int color=pinned!=null && !lit && !chosen?MUTED:color(r);
            if(chosen||lit){
                int frame=lit && r.slot()==0?GOLD:CYAN;
                d.rect(a-6,b-6,13,13,frame);d.rect(a-5,b-5,11,11,INK);
            }
            d.rect(a-3,b-1,7,3,color);d.rect(a-1,b-4,3,9,color);
            if((chosen||lit||r.active()||scale>.36||r.kind()==Kind.ACE) && a<w-90 && b>14){
                String label=(lit && r.slot()==0?"★ ":"")+r.label();
                d.label(label.length()>9?label.substring(0,9):label,a+8,b-10,color);
            }
        }
    }
    private void dot(Draw d,int x,int y,int c){if(x>=0 && x<w && y>=0 && y<h)d.rect(x,y,1,1,c);}
    private void line(Draw d,int a,int b,int c,int e,int color){
        int n=Math.min(160,Math.max(1,(int)Math.hypot(c-a,e-b)/4));
        for(int j=0;j<n;j++)dot(d,a+(int)((c-a)*(double)j/n),b+(int)((e-b)*(double)j/n),color);
    }
}

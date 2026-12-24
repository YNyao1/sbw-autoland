package com.yn.sbwautoland;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraftforge.event.TickEvent;
import static com.yn.sbwautoland.C2Wire.*;

final class C2Client {
    static final Map<UUID,Row> rows=new LinkedHashMap<>();
    private static final Map<Long,Long> watches=new HashMap<>();
    private static long currentSource;
    static long revision,seq,clock,lastWatch=-100,lastUpdate;
    static String notice="";
    static boolean armed;
    static boolean extremeMode;
    static UUID permit=NONE;
    static long acknowledged;
    static long noticeUntil;
    private static Object current;
    static void tick(TickEvent.ClientTickEvent event){
        if(event.phase!=TickEvent.Phase.END)return;
        clock++;
        var level=Minecraft.m_91087_().f_91073_;
        if(current!=level){
            current=level;armed=false;extremeMode=false;permit=NONE;acknowledged=0;rows.clear();notice="";revision=0;lastWatch=-100;
            watches.clear();
            C2Plot.reset();
            C2DisplayRenderer.clear();
            JourneyMapTileLoader.clearCache();
        }
        JourneyMapTileLoader.upload();
        if(clock-lastUpdate>85 && !rows.isEmpty()){rows.clear();revision=0;}
    }
    static void watch(long source){
        JourneyMapTileLoader.prepare();
        if(NetworkHandler.CHANNEL==null||clock-watches.getOrDefault(source,-100L)<25)return;
        watches.values().removeIf(t->clock-t>65);
        watches.put(source,clock);
        send(Op.WATCH,source,0,0,0,List.of());
    }
    static void interact(long source){
        JourneyMapTileLoader.prepare();
        if(NetworkHandler.CHANNEL==null || currentSource==source && clock-lastWatch<25)return;
        currentSource=source;
        lastWatch=clock;
        send(Op.INTERACT,source,0,0,0,List.of());
    }
    static void send(Op op,long source,double x,double z,double span,List<Pick> picks){
        if(!Double.isFinite(x+z+span)||Math.abs(x)>29999000||Math.abs(z)>29999000){
            notify("所选位置超出地图范围");return;
        }
        span=Math.max(0,Math.min(80000,span));
        NetworkHandler.CHANNEL.sendToServer(new Order(op,source,revision,++seq,x,z,span,picks,op==Op.CONFIRM || op==Op.CANCEL?permit:NONE));
    }
    static void sendBombLine(long source,double ax,double az,double bx,double bz,List<Pick> picks){
        if(!Double.isFinite(ax+az+bx+bz)||Math.abs(ax)>29999000||Math.abs(az)>29999000||Math.abs(bx)>29999000||Math.abs(bz)>29999000){
            notify("所选位置超出地图范围");return;
        }
        NetworkHandler.CHANNEL.sendToServer(new Order(Op.BOMB_LINE,source,revision,++seq,ax,az,200,picks,NONE,bx,bz));
    }
    static void apply(Frame frame){
        if(frame.base()==0)rows.clear();
        else if(frame.base()!=revision){revision=0;lastWatch=-100;return;}
        for(UUID id:frame.removed())rows.remove(id);
        for(Row row:frame.rows())rows.put(row.id(),row);
        if(rows.size()>1024){rows.clear();revision=0;lastWatch=-100;return;}
        acknowledged=frame.source();permit=frame.permit();armed=frame.armed();revision=frame.revision();lastUpdate=clock;
        if(!frame.notice().isEmpty())notify(frame.notice());
    }
    static void notify(String text){notice=text;noticeUntil=clock+80;}
}

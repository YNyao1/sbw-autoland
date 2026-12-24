package com.yn.sbwautoland;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import static com.yn.sbwautoland.C2Plot.*;
import static com.yn.sbwautoland.C2Wire.*;
import static com.yn.sbwautoland.C2Policy.Kind;

public final class TacticalStrikeMapScreen extends Screen {
    private final long source;
    private double homeX,homeZ,span;
    private boolean global;
    private C2Plot view;
    private final Set<UUID> selected=new LinkedHashSet<>();
    private UUID pinned;
    private boolean box,drag,right,cardVisible,confirming;
    private UUID follow;
    private double startX,startY,tx,tz;
    private int cx,cy;
    private long pressed,lastClick,armed;
    private String armKey="";
    private record Slice(String label,Op action,int x,int y){}
    private final List<Slice> menu=new ArrayList<>();
    private boolean awaitingBombEnd;
    private double bombAx,bombAz;

    public TacticalStrikeMapScreen(){this(null);}
    private TacticalStrikeMapScreen(C2DisplayEntity b){
        super(Component.m_237113_("联合战术调度台"));
        source=b==null?HAND:b.m_58899_().m_121878_();
        if(b==null){
            var player=Minecraft.m_91087_().f_91074_;
            homeX=player.m_20185_();homeZ=player.m_20189_();span=1500;
        }else{homeX=b.x;homeZ=b.z;span=b.span;global=b.global;}
    }
    static void open(C2DisplayEntity b){Minecraft.m_91087_().m_91152_(new TacticalStrikeMapScreen(b));}
    @Override protected void m_7856_(){
        view=new C2Plot(f_96543_,f_96544_,homeX,homeZ,span);
        menu.clear();
        C2Client.lastWatch=-100;
        C2Client.interact(source);
    }
    @Override public boolean m_7043_(){return false;}
    private void cancel(){
        if(!armKey.isEmpty() && Minecraft.m_91087_().f_91074_!=null)
            C2Client.send(Op.CANCEL,source,0,0,0,List.of());
        armKey="";confirming=false;awaitingBombEnd=false;menu.clear();box=drag=right=false;
    }
    @Override public void m_7861_(){cancel();}
    @Override public void m_86600_(){
        C2Client.interact(source);
        if(!armKey.isEmpty()){
            if(confirming && selection().stream().anyMatch(Row::active)){armKey="";confirming=false;menu.clear();}
            else return;
        }
        if(global)view.fit();
        if(follow!=null){
            var group=groups().get(follow);
            if(group==null)follow=null;
            else{view.x=group.get(0).x();view.z=group.get(0).z();}
        }
        if(!C2Client.rows.isEmpty())selected.retainAll(C2Client.rows.keySet());
        if(pinned!=null && !groups().containsKey(pinned))pinned=null;
    }
    private boolean overlay(double x,double y){
        if(y<22 || y>=view.h-17 || cardVisible && x>=6 && x<=235 && y>=28 && y<=69)return true;
        if(C2Client.clock<C2Client.noticeUntil && y>=view.h-34 && y<view.h-17)return true;
        return x>=view.w-105 && y>=view.h-36-17*(Math.min(9,groups().size())-1) && y<view.h-19;
    }
    private Row hit(double x,double y){
        if(overlay(x,y)||!menu.isEmpty()||!armKey.isEmpty())return null;
        Row best=null;
        double distance=8;
        for(Row r:C2Client.rows.values()){
            if(r.kind()==Kind.STAND)continue;
            double d=Math.hypot(x-view.px(r.x()),y-view.py(r.z()));
            if(d<distance){best=r;distance=d;}
        }
        return best;
    }
    private void selectGroup(UUID id){
        var list=groups().get(id);
        if(list==null)return;
        if(id.equals(pinned) && C2Client.clock-lastClick<8){
            follow=id;view.x=list.get(0).x();view.z=list.get(0).z();view.scale=view.w/700.;global=false;
        }
        if(!id.equals(pinned))follow=null;
        pinned=id;lastClick=C2Client.clock;selected.clear();
        for(Row r:list)selected.add(r.id());
    }
    @Override public boolean m_7933_(int key,int scan,int mods){
        if((!menu.isEmpty() || !armKey.isEmpty()) && key!=256)return true;
        if(key>=49 && key<=57){
            var ids=List.copyOf(groups().keySet());
            for(var id:ids)if(shortcut(id)==key-48)selectGroup(id);
            return true;
        }
        if(key==256 && (!menu.isEmpty() || !armKey.isEmpty() || awaitingBombEnd)){cancel();return true;}
        if(key==256 && pinned!=null){pinned=follow=null;selected.clear();return true;}
        if(key==71){camera(global?Op.LOCAL:Op.GLOBAL);return true;}
        return super.m_7933_(key,scan,mods);
    }
    @Override public boolean m_6375_(double x,double y,int button){
        if(awaitingBombEnd){
            if(button==0){
                List<Pick> picks=selection().stream().map(Row::pick).toList();
                if(!picks.isEmpty() && picks.size()<=64){
                    C2Client.sendBombLine(source,bombAx,bombAz,view.wx(x),view.wz(y),picks);
                    C2Client.notify("已下达 A→B 拉线轰炸航线");
                }
            }
            awaitingBombEnd=false;
            return true;
        }
        if(!menu.isEmpty()){
            Slice clicked=null;
            if(button==0)for(var slice:menu)if(Math.abs(x-slice.x)<36 && Math.abs(y-slice.y)<10){
                clicked=slice;break;
            }
            if(clicked==null || clicked.action==Op.CANCEL)cancel();
            else if(clicked.action==Op.CONFIRM && (C2Client.clock-armed<7 || !C2Client.armed || C2Client.acknowledged!=source || C2Client.permit.equals(NONE))){
                C2Client.notify("请核对目标后再次确认");return true;
            }else invoke(clicked.action);
            menu.clear();return true;
        }
        if(!armKey.isEmpty())return true;
        startX=x;startY=y;
        if(button!=0 && overlay(x,y))return true;
        if(button==1){right=true;pressed=System.nanoTime();return true;}
        if(button!=0)return false;
        if(y<22 && x>=view.w-170 && x<=view.w-80){
            boolean next=!C2Client.extremeMode;
            C2Client.extremeMode=next;
            NetworkHandler.sendToggleExtremeMode(next);
            C2Client.notify(next?"⚡ 极限调度模式已开启：抬轮即放行 + 紧凑五边流水线":"标准调度模式：18m 净空放行 + 稳妥五边间距");
            return true;
        }
        if(y<22 && x>view.w-76){camera(global?Op.LOCAL:Op.GLOBAL);return true;}
        int i=0;
        for(UUID id:groups().keySet()){
            if(i>=9)break;
            if(x>=view.w-105 && y>=view.h-36-i*17 && y<=view.h-21-i*17){selectGroup(id);return true;}
            i++;
        }
        if(overlay(x,y))return true;
        box=m_96638_();
        if(!box){
            Row r=hit(x,y);
            if(r!=null){selected.clear();pinned=follow=null;selected.add(r.id());}
            else drag=true;
        }
        return true;
    }
    @Override public boolean m_7979_(double x,double y,int button,double dx,double dy){
        if(!menu.isEmpty()||!armKey.isEmpty())return true;
        if(drag && button==0){global=false;follow=null;view.x-=dx/view.scale;view.z-=dy/view.scale;}
        return true;
    }
    @Override public boolean m_6348_(double x,double y,int button){
        if(!menu.isEmpty()||!armKey.isEmpty()){box=drag=right=false;return true;}
        if(button==1 && right){
            right=false;
            if(!overlay(x,y) && System.nanoTime()-pressed<420000000 && Math.hypot(x-startX,y-startY)<6)wheel(x,y);
        }
        if(button==0){
            if(drag && Math.hypot(x-startX,y-startY)<3){selected.clear();pinned=follow=null;}
            if(box){
                pinned=follow=null;
                for(Row r:C2Client.rows.values())if(C2Policy.writable(r.kind())){
                    int u=view.px(r.x()),v=view.py(r.z());
                    if(!overlay(u,v) && u>=Math.min(startX,x)-3 && u<=Math.max(startX,x)+3 && v>=Math.min(startY,y)-3 && v<=Math.max(startY,y)+3)
                        selected.add(r.id());
                }
            }
            box=drag=false;
        }
        return true;
    }
    @Override public boolean m_6050_(double x,double y,double delta){
        if(!menu.isEmpty()||!armKey.isEmpty()||overlay(x,y))return true;
        follow=null;double u=view.wx(x),v=view.wz(y);
        global=false;
        view.scale=Math.max(.002,Math.min(14,view.scale*Math.pow(1.16,delta)));
        view.x+=u-view.wx(x);view.z+=v-view.wz(y);
        return true;
    }
    private List<Row> selection(){
        return selected.stream().map(C2Client.rows::get).filter(Objects::nonNull).toList();
    }
    private void wheel(double x,double y){
        Row r=hit(x,y);
        if(r!=null && !selected.contains(r.id())){selected.clear();selected.add(r.id());pinned=follow=null;}
        var units=selection();
        if(units.stream().anyMatch(a->!C2Policy.writable(a.kind()))){
            C2Client.notify("只读态势 · 不可调度");return;
        }
        tx=view.wx(x);tz=view.wz(y);
        cx=Math.max(124,Math.min(view.w-124,(int)x));cy=Math.max(83,Math.min(view.h-83,(int)y));
        boolean idle=units.stream().anyMatch(Row::ready),flight=units.stream().anyMatch(Row::active);
        if(idle && flight){C2Client.notify("待命机与在空飞机请分别下令");return;}
        if(units.stream().anyMatch(a->!a.active()&&!a.ready())){C2Client.notify("包含不可用飞机");return;}
        boolean combat=units.stream().noneMatch(a->a.kind()==Kind.TRANSPORT || a.state().startsWith("RTB") || a.state().contains("核任务"));
        long loadedQ5=units.stream().filter(a->a.state().contains("核备便")).count();
        boolean hasDrone=units.stream().anyMatch(a->a.label().toUpperCase(java.util.Locale.ROOT).contains("MQ-9") || a.label().contains("死神"));
        if(idle)menu.add(new Slice("派出 / 出击",Op.LAUNCH,cx,cy-63));
        if(flight && units.stream().noneMatch(a->a.state().startsWith("RTB")))menu.add(new Slice("返航归建",Op.RTB,cx+86,cy));
        if(flight && combat)menu.add(new Slice("转火",Op.RETARGET,cx+60,cy-44));
        if(!units.isEmpty() && combat){
            menu.add(new Slice("蓝圈空优",Op.CAP,cx-86,cy));
            menu.add(new Slice("红圈清剿",Op.SEARCH_DESTROY,cx-60,cy-44));
            menu.add(new Slice("A→B 轰炸",Op.BOMB_LINE,cx-86,cy-22));
            menu.add(new Slice("盘旋待命",Op.HOLD,cx-86,cy+22));
            if(hasDrone)menu.add(new Slice("侦察天眼",Op.RECON,cx+86,cy-22));
        }
        if(flight && units.size()==1 && units.get(0).active() && !units.get(0).state().startsWith("RTB"))
            menu.add(new Slice("设为长机 ★",Op.SET_LEADER,cx+86,cy+22));
        if(loadedQ5==1 && idle && units.stream().noneMatch(a->a.kind()==Kind.TRANSPORT))
            menu.add(new Slice(units.size()>1?"核突防打击包":"核突防",Op.ARM,cx+60,cy+44));
        menu.add(new Slice(global?"默认战区":"全域态势",global?Op.LOCAL:Op.GLOBAL,cx,cy+64));
        if(source!=HAND)menu.add(new Slice("保存战区",Op.FOCUS,cx-60,cy+44));
    }
    private void camera(Op op){
        follow=null;global=op==Op.GLOBAL;
        if(global)view.fit();
        else if(op==Op.LOCAL){view.x=homeX;view.z=homeZ;view.scale=view.w/span;}
        else{homeX=view.x;homeZ=view.z;span=view.w/view.scale;}
        if(source!=HAND)C2Client.send(op,source,view.x,view.z,view.w/view.scale,List.of());
    }
    private void invoke(Op op){
        
        if(op==Op.GLOBAL || op==Op.LOCAL || op==Op.FOCUS){camera(op);return;}
        List<Pick> picks=selection().stream().map(Row::pick).toList();
        if(picks.isEmpty()||picks.size()>64)return;
        if(op==Op.CONFIRM && (!armKey.equals(picks.toString()) || C2Client.clock-armed>160))return;
        if(op==Op.BOMB_LINE){
            awaitingBombEnd=true;bombAx=tx;bombAz=tz;
            C2Client.notify("已标定起点 A · 请左键点击轰炸终点 B（右键或 ESC 取消）");
            return;
        }
        double radius=(op==Op.CAP?220:(op==Op.SEARCH_DESTROY||op==Op.RECON?200:0));
        C2Client.send(op,source,tx,tz,radius,picks);
        if(op==Op.ARM){C2Client.armed=false;C2Client.permit=NONE;C2Client.notify("等待服务器复核");armed=C2Client.clock;armKey=picks.toString();}
        else if(op==Op.CONFIRM)confirming=true;else armKey="";
    }
    @Override public void m_88315_(GuiGraphics g,int mx,int my,float partial){
        int w=view.w,h=view.h;
        view.render(new Draw(){
            public void rect(int x,int y,int a,int b,int c){g.m_280509_(x,y,x+a,y+b,c);}
            public void label(String s,int x,int y,int c){text(g,s,x,y,c);}
            public void image(ResourceLocation id,int x,int y,int size,int width,int height){
                g.m_280163_(id,x,y,0f,0f,size,size,size,size);
            }
        },selected,pinned);
        if(box){
            g.m_280509_((int)startX,(int)startY,mx,my,0x4435d4e8);
            g.m_280509_((int)startX,(int)startY,mx,(int)startY+1,CYAN);
            g.m_280509_((int)startX,my,mx,my+1,CYAN);
        }
        g.m_280509_(0,0,w,21,INK);g.m_280509_(0,20,w,21,CYAN);
        text(g,"C2  /  联合战术调度台    "+(source==HAND?"手持":"巨幕")+"    已选 "+selected.size(),9,6,TEXT);
        int exX1=w-170,exX2=w-80;
        boolean ex=C2Client.extremeMode;
        int exBorder=ex?0xffff8c24:0xff2e6b7a;
        int exFill=ex?0xff3d1c06:(mx>=exX1 && mx<=exX2 && my>=2 && my<=18?PANEL:0xff0a1d28);
        g.m_280509_(exX1,3,exX2,18,exBorder);
        g.m_280509_(exX1+1,4,exX2-1,17,exFill);
        String exLabel=ex?"⚡ 极限模式":"调度: 标准";
        text(g,exLabel,(exX1+exX2)/2-f_96547_.m_92895_(exLabel)/2,7,ex?GOLD:CYAN);
        text(g,global?"[G] 战区":"[G] 全域",w-64,6,CYAN);
        g.m_280509_(0,h-17,w,h,INK);
        text(g,"X "+(int)view.wx(mx)+"   Z "+(int)view.wz(my)+"    Shift 框选   右键指令",8,h-13,MUTED);
        int i=0;
        for(var group:groups().entrySet()){
            if(i>=9)break;
            int y=h-36-i*17;
            boolean lit=group.getKey().equals(pinned);
            g.m_280509_(w-105,y,w-5,y+15,lit?0xff135969:INK);
            text(g,shortcut(group.getKey())+"  /  "+number(group.getKey())+"   ×"+group.getValue().size(),w-99,y+3,lit?GOLD:CYAN);
            i++;
        }
        Row card=hit(mx,my);
        if(card==null && selected.size()==1)card=C2Client.rows.get(selected.iterator().next());
        cardVisible=card!=null;
        if(card!=null){
            g.m_280509_(6,28,Math.min(235,w),69,0xe60a1b2a);
            text(g,card.label()+(C2Policy.writable(card.kind())?"":"   只读"),12,33,color(card));
            text(g,card.state(),12,45,TEXT);
            text(g,"X "+(int)card.x()+"  Z "+(int)card.z()+"  Y "+(card.located()?Integer.toString((int)card.y()):"未知"),12,57,MUTED);
        }
        if(C2Client.clock<C2Client.noticeUntil)text(g,C2Client.notice,8,h-31,GOLD);
        if(!armKey.isEmpty() && C2Client.clock-armed>160)cancel();
        if(!armKey.isEmpty() && menu.isEmpty()){
            if(!confirming)menu.add(new Slice("确认核突防",Op.CONFIRM,cx,cy-28));
            else text(g,"等待执行",cx-22,cy-30,GOLD);
            menu.add(new Slice("取消",Op.CANCEL,cx,cy+28));
        }
        if(awaitingBombEnd){
            int ax=view.px(bombAx),ay=view.py(bombAz);
            int steps=Math.max(8,(int)(Math.hypot(mx-ax,my-ay)/6));
            for(int k=0;k<=steps;k++){
                int px=ax+(mx-ax)*k/steps,py=ay+(my-ay)*k/steps;
                g.m_280509_(px-1,py-1,px+2,py+2,GOLD);
            }
            text(g,"A 起点",ax+6,ay-8,GOLD);
            text(g,"点击设定 B 终点",mx+8,my-8,GOLD);
        }
        if(!menu.isEmpty()){
            g.m_280509_(cx-26,cy-10,cx+26,cy+10,INK);
            if(armKey.isEmpty())text(g,"指令",cx-10,cy-4,CYAN);
            else text(g,"X "+(int)tx+"  Z "+(int)tz,cx-42,cy-4,GOLD);
            for(var s:menu){
                int color=(s.action==Op.ARM || s.action==Op.CONFIRM || s.action==Op.SEARCH_DESTROY)?0xffff736d
                        :(s.action==Op.BOMB_LINE || s.action==Op.SET_LEADER)?GOLD
                        :(s.action==Op.RECON)?0xffc084fc:CYAN;
                g.m_280509_(s.x-36,s.y-10,s.x+36,s.y+10,color);
                g.m_280509_(s.x-35,s.y-9,s.x+35,s.y+9,Math.abs(mx-s.x)<36 && Math.abs(my-s.y)<10?PANEL:INK);
                text(g,s.label,s.x-f_96547_.m_92895_(s.label)/2,s.y-4,color);
            }
        }
    }
    private void text(GuiGraphics g,String s,int x,int y,int c){g.m_280488_(f_96547_,s,x,y,c);}
}

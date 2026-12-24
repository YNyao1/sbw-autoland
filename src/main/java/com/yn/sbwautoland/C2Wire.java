package com.yn.sbwautoland;

import java.util.*;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import static com.yn.sbwautoland.C2Policy.Kind;

final class C2Wire {
    static final long HAND=Long.MIN_VALUE;
    static final UUID NONE=new UUID(0,0);
    enum Op { WATCH, LAUNCH, HOLD, RETARGET, RTB, ARM, CONFIRM, CANCEL, FOCUS, GLOBAL, LOCAL, INTERACT, CAP, SEARCH_DESTROY, BOMB_LINE, RECON, SET_LEADER }
    static void require(boolean ok){if(!ok)throw new IllegalArgumentException("Invalid C2 payload");}
    static int size(int n,int max){require(n>=0 && n<=max);return n;}
    static double coord(double n){require(Double.isFinite(n) && Math.abs(n)<=29999984);return n;}
    static float finite(float n){require(Float.isFinite(n)&&Math.abs(n)<1e7);return n;}
    static String string(String s,int max){require(s!=null && s.length()<=max);return s;}
    static <T>T value(T[] values,int n){require(n>=0 && n<values.length);return values[n];}
    static <T>T end(FriendlyByteBuf b,T value){require(!b.isReadable() && value!=null);return value;}
    record Pick(UUID id,UUID group,String stand){
        Pick{require(id!=null && group!=null);string(stand,128);}
    }
    record Order(Op op,long source,long revision,long seq,double x,double z,double span,List<Pick> picks,UUID permit,double ex,double ez){
        Order(Op op,long source,long revision,long seq,double x,double z,double span,List<Pick> picks){
            this(op,source,revision,seq,x,z,span,picks,NONE,0,0);
        }
        Order(Op op,long source,long revision,long seq,double x,double z,double span,List<Pick> picks,UUID permit){
            this(op,source,revision,seq,x,z,span,picks,permit,0,0);
        }
        Order{
            require(permit!=null && op!=null && revision>=0 && seq>=0 && picks!=null && picks.size()<=64);
            coord(x);coord(z);coord(ex);coord(ez);require(span>=0 && span<=1e7);
            picks=List.copyOf(picks);
        }
        void encode(FriendlyByteBuf b){
            b.writeByte(op.ordinal());b.writeLong(source);b.writeLong(revision);b.writeLong(seq);
            b.writeDouble(x);b.writeDouble(z);b.writeDouble(span);b.writeByte(picks.size());
            b.m_130077_(permit);
            for(var p:picks){b.m_130077_(p.id);b.m_130077_(p.group);b.m_130070_(p.stand);}
            if(op==Op.BOMB_LINE){b.writeDouble(ex);b.writeDouble(ez);}
        }
        static Order decode(FriendlyByteBuf b){
            Op op=value(Op.values(),b.readUnsignedByte());
            long src=b.readLong(),revision=b.readLong(),seq=b.readLong();
            double x=b.readDouble(),z=b.readDouble(),span=b.readDouble();
            int n=b.readUnsignedByte();
            if(n>64)throw new IllegalArgumentException("selection limit");
            UUID permit=b.m_130259_();
            List<Pick> ids=new ArrayList<>();
            while(n-->0)ids.add(new Pick(b.m_130259_(),b.m_130259_(),b.m_130136_(128)));
            double ex=op==Op.BOMB_LINE?b.readDouble():0;
            double ez=op==Op.BOMB_LINE?b.readDouble():0;
            return end(b,new Order(op,src,revision,seq,x,z,span,ids,permit,ex,ez));
        }
        void handle(Supplier<NetworkEvent.Context> s){
            var ctx=s.get();
            if(ctx.getSender()!=null)C2Server.receive(ctx.getSender(),this);
            ctx.setPacketHandled(true);
        }
    }
    record Row(UUID id,Kind kind,String label,String state,double x,double y,double z,
               double tx,double tz,int radius,UUID group,int slot,boolean ready,String stand){
        Row{
            require(id!=null && kind!=null && group!=null);
            coord(x);coord(z);coord(tx);coord(tz);
            require(Math.abs(y)<=65536 && radius>=0 && radius<=65536 && slot>=0 && slot<=4096);
            string(state,256);string(label,128);string(stand,128);
        }
        boolean located(){return y!=-65536;}
        boolean active(){return !NONE.equals(group);}
        Pick pick(){return new Pick(id,group,stand);}
        void encode(FriendlyByteBuf b){
            b.m_130077_(id);b.writeByte(kind.ordinal());b.m_130070_(label);b.m_130070_(state);
            b.writeDouble(x);b.writeDouble(y);b.writeDouble(z);b.writeDouble(tx);b.writeDouble(tz);
            b.writeInt(radius);b.m_130077_(group);b.writeInt(slot);b.writeBoolean(ready);b.m_130070_(stand);
        }
        static Row decode(FriendlyByteBuf b){
            return new Row(b.m_130259_(),value(Kind.values(),b.readUnsignedByte()),b.m_130136_(128),b.m_130136_(256),
                    b.readDouble(),b.readDouble(),b.readDouble(),b.readDouble(),b.readDouble(),b.readInt(),
                    b.m_130259_(),b.readInt(),b.readBoolean(),b.m_130136_(128));
        }
    }
    record Frame(long base,long revision,long time,List<Row> rows,List<UUID> removed,boolean armed,String notice,long source,UUID permit){
        Frame(long base,long revision,long time,List<Row> rows,List<UUID> removed,boolean armed,String notice){
            this(base,revision,time,rows,removed,armed,notice,HAND,NONE);
        }
        Frame{
            require(permit!=null && base>=0 && revision>base && time>=0 && rows!=null && removed!=null);
            size(rows.size(),1024);size(removed.size(),1024);string(notice,256);
            rows=List.copyOf(rows);removed=List.copyOf(removed);
        }
        void encode(FriendlyByteBuf b){
            b.writeLong(base);b.writeLong(revision);b.writeLong(time);b.writeInt(rows.size());
            for(Row r:rows)r.encode(b);
            b.writeInt(removed.size());for(UUID id:removed)b.m_130077_(id);
            b.writeBoolean(armed);b.m_130070_(notice);b.writeLong(source);b.m_130077_(permit);
        }
        static Frame decode(FriendlyByteBuf b){
            long base=b.readLong(),rev=b.readLong(),time=b.readLong();
            List<Row> rows=new ArrayList<>();
            for(int n=size(b.readInt(),1024);n>0;n--)rows.add(Row.decode(b));
            List<UUID> removed=new ArrayList<>();
            for(int n=size(b.readInt(),1024);n>0;n--)removed.add(b.m_130259_());
            return end(b,new Frame(base,rev,time,rows,removed,b.readBoolean(),b.m_130136_(256),b.readLong(),b.m_130259_()));
        }
        void handle(Supplier<NetworkEvent.Context> s){
            if(net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient())ClientBridge.apply(this);
            s.get().setPacketHandled(true);
        }
    }
}

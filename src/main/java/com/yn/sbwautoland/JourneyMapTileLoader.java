package com.yn.sbwautoland;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.fml.loading.FMLPaths;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** One render-thread LRU shared by both walls and the tablet. Workers only see copied paths and tile keys. */
final class JourneyMapTileLoader {
    private record Tile(int x,int z,int factor){}
    private record Image(Tile tile,NativeImage pixels,Index source){}
    private record Index(Map<Tile,Path> tiles,int generation,Map<Tile,Long> times){}
    private static final ExecutorService worker=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"C2 JourneyMap");t.setDaemon(true);return t;
    });
    private static final Map<Tile,ResourceLocation> textures=new LinkedHashMap<>(128,.75f,true);
    private static final Set<Tile> pending=new HashSet<>();
    private static final Queue<Image> ready=new ConcurrentLinkedQueue<>();
    private static volatile Index index;
    private static volatile int generation;
    private static Path directory;
    private static long refresh;
    static long changes;
    private static final int LIMIT=48;

    static void prepare(){
        var mc=Minecraft.m_91087_();
        if(mc.m_91092_()==null || mc.f_91073_==null || mc.f_91073_ .m_46472_()!=net.minecraft.world.level.Level.f_46428_)return;
        if(directory==null){
            Path save=mc.m_91092_().m_129843_(LevelResource.f_78182_).normalize().getFileName();
            if(save==null)return;
            directory=FMLPaths.GAMEDIR.get().resolve("journeymap/data/sp").resolve(save.toString()).resolve("overworld/day");
        }
        if(System.currentTimeMillis()<refresh)return;
        refresh=System.currentTimeMillis()+60000;
        Path dir=directory;
        int gen=generation;
        worker.execute(()->{
            Map<Tile,Path> paths=new HashMap<>();
            try(var files=Files.list(dir)){
                files.forEach(p->{
                    String name=p.getFileName().toString();
                    if(!name.matches("-?[0-9]+,-?[0-9]+[.]png"))return;
                    String[] xy=name.substring(0,name.length()-4).split(",");
                    try{paths.put(new Tile(Integer.parseInt(xy[0]),Integer.parseInt(xy[1]),1),p);}
                    catch(NumberFormatException ignored){}
                });
            }catch(Exception ignored){}
            Map<Tile,Long> times=new HashMap<>();
            paths.forEach((k,path)->{
                try{times.put(k,Files.getLastModifiedTime(path).toMillis());}
                catch(java.io.IOException ignored){}
            });
            if(gen==generation)index=new Index(Map.copyOf(paths),gen,Map.copyOf(times));
        });
    }
    static double[] extent(){
        Index idx=index;
        if(idx==null || idx.generation!=generation || idx.tiles.isEmpty())return null;
        double x0=Double.MAX_VALUE,z0=x0,x1=-x0,z1=-x0;
        for(Tile t:idx.tiles.keySet()){
            x0=Math.min(x0,t.x*512.0);z0=Math.min(z0,t.z*512.0);
            x1=Math.max(x1,t.x*512.0+512);z1=Math.max(z1,t.z*512.0+512);
        }
        return new double[]{x0,z0,x1,z1};
    }
    static ResourceLocation texture(int x,int z,int factor){
        Tile key=new Tile(x,z,factor);
        if(textures.containsKey(key))return textures.get(key);
        Index idx=index;
        if(idx==null || idx.generation!=generation || pending.size()>=16 || !pending.add(key))return null;
        worker.execute(()->decode(key,idx));
        return null;
    }
    private static void decode(Tile key,Index idx){
        NativeImage out=null;
        int size=512/key.factor;
        if(idx.generation!=generation)return;
        for(var entry:idx.tiles.entrySet()){
            Tile t=entry.getKey();
            int dx=t.x-key.x*key.factor,dz=t.z-key.z*key.factor;
            if(dx<0 || dz<0 || dx>=key.factor || dz>=key.factor)continue;
            try(var in=Files.newInputStream(entry.getValue());var source=NativeImage.m_85058_(in)){
                if(source.m_84982_()!=512 || source.m_85084_()!=512)continue;
                if(out==null)out=new NativeImage(512,512,true);
                if(size==512)out.m_85054_(source);
                else try(var small=new NativeImage(size,size,false)){
                    source.m_85034_(0,0,512,512,small);
                    small.m_260930_(out,0,0,dx*size,dz*size,size,size,false,false);
                }
            }catch(Exception ignored){}
        }
        ready.add(new Image(key,out,idx));
    }
    private static Index applied;
    static void upload(){
        var manager=Minecraft.m_91087_().m_91097_();
        if(applied!=index){
            if(applied!=null && index!=null && !index.times.equals(applied.times)){
                var changed=new HashSet<>(applied.times.keySet());
                changed.addAll(index.times.keySet());
                changed.removeIf(k->Objects.equals(index.times.get(k),applied.times.get(k)));
                textures.entrySet().removeIf(e->{
                    var key=e.getKey();
                    if(changed.stream().noneMatch(t->Math.floorDiv(t.x,key.factor)==key.x && Math.floorDiv(t.z,key.factor)==key.z))return false;
                    if(e.getValue()!=null)manager.m_118513_(e.getValue());
                    return true;
                });
            }
            applied=index;changes++;
            textures.values().removeIf(Objects::isNull);
        }
        for(int n=0;n<2;n++){
            var result=ready.poll();
            if(result==null)return;
            if(result.source.generation!=generation){if(result.pixels!=null)result.pixels.close();continue;}
            pending.remove(result.tile);
            if(result.source!=index){if(result.pixels!=null)result.pixels.close();continue;}
            if(textures.size()>=LIMIT){
                var old=textures.remove(textures.keySet().iterator().next());
                if(old!=null)manager.m_118513_(old);
                changes++;
            }
            ResourceLocation id=null;
            if(result.pixels!=null){
                int slot=0;
                do{id=new ResourceLocation("sbw_autoland","map/"+slot++);}while(textures.containsValue(id));
                changes++;
                manager.m_118495_(id,new DynamicTexture(result.pixels));
            }
            textures.put(result.tile,id);
        }
    }
    static void clearCache(){
        generation++;
        directory=null;refresh=0;index=applied=null;
        var manager=Minecraft.m_91087_().m_91097_();
        for(var id:textures.values())if(id!=null)manager.m_118513_(id);
        textures.clear();pending.clear();changes++;
    }
}

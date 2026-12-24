package com.yn.sbwautoland;

import java.util.*;
import java.util.function.BiConsumer;

/** Server-thread policy. The pure parts can be exercised without a running level. */
final class C2Policy {
    // Level 31 propagates FULL through Chebyshev distance two. Count the union, not ticket centers.
    static boolean fits(Collection<Long> centers,Collection<Long> extra,int cap){
        Set<Long> full=new HashSet<>();
        for(var batch:List.of(centers,extra))for(long key:batch){
            int x=(int)key,z=(int)(key>>32);
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
                full.add(((long)(z+dz)<<32)|Integer.toUnsignedLong(x+dx));
                if(full.size()>cap)return false;
            }
        }
        return true;
    }
    static final class Budget {
        private final int cap;
        private final Map<Long,Integer> counts = new HashMap<>();
        private final Map<UUID,Lease> leases = new HashMap<>();
        private final BiConsumer<Long,Boolean> change;
        private record Lease(String owner, Set<Long> keys, long until) {}
        Budget(int cap, BiConsumer<Long,Boolean> change) { this.cap=cap; this.change=change; }

        UUID acquire(String owner, Collection<Long> requested, long now) {
            Set<Long> keys=Set.copyOf(requested);
            if (keys.isEmpty() || keys.stream().filter(k -> !counts.containsKey(k)).count()+counts.size()>cap) return null;
            UUID id=UUID.randomUUID();
            List<Long> applied=new ArrayList<>();
            try {
                for(long k:keys){
                    if(!counts.containsKey(k)){
                        try{change.accept(k,true);}catch(RuntimeException | Error failure){
                            try{change.accept(k,false);}catch(RuntimeException undo){failure.addSuppressed(undo);}
                            throw failure;
                        }
                    }
                    counts.merge(k,1,Integer::sum);
                    applied.add(k);
                }
            }catch(RuntimeException | Error ex){
                Collections.reverse(applied);
                for(long k:applied)try{drop(k);}catch(RuntimeException suppressed){ex.addSuppressed(suppressed);}
                throw ex;
            }
            leases.put(id,new Lease(owner,keys,now+120));
            return id;
        }
        boolean ready(UUID id,Set<Long> live){
            var lease=leases.get(id);return lease!=null && live.containsAll(lease.keys);
        }
        void renew(UUID id,long now) {
            leases.computeIfPresent(id,(k,l)->new Lease(l.owner,l.keys,now+120));
        }
        void release(UUID id) {
            Lease l=leases.remove(id);
            if (l==null) return;
            RuntimeException error=null;
            for(long k:l.keys)try{drop(k);}catch(RuntimeException failure){
                if(error==null)error=failure;else error.addSuppressed(failure);
            }
            if(error!=null)throw error;
        }
        private void drop(long k){
            if(counts.merge(k,-1,Integer::sum)==0) {
                counts.remove(k);
                change.accept(k,false);
            }
        }
        void expire(long now) {
            leases.keySet().stream().filter(id->leases.get(id).until<=now).toList().forEach(this::release);
        }
    }

    static final class Locks {
        private final Map<String,UUID> owners=new HashMap<>();
        synchronized boolean busy(String key){return owners.containsKey(key);}
        synchronized boolean reserve(UUID owner,String... keys) {
            Objects.requireNonNull(owner);
            for(String key:keys) if(busy(key) && !owner.equals(owners.get(key))) return false;
            for(String key:keys) owners.put(key,owner);
            return true;
        }
        synchronized boolean transfer(UUID from,UUID to,String...keys){
            if(from==null||to==null||keys.length==0)return false;
            for(String key:keys)if(!from.equals(owners.get(key)))return false;
            owners.replaceAll((key,id)->from.equals(id)?to:id);
            return true;
        }
        synchronized void release(UUID owner){owners.values().removeIf(owner::equals);}
        synchronized void retain(Set<UUID> live){owners.values().removeIf(owner->!live.contains(owner));}
        synchronized void clear(){owners.clear();}
    }

    // Server thread owns the maps, but namespace selection is also safe in parallel tests.
    static final class Dimensions<K> {
        final Map<K,Locks> levels=new java.util.concurrent.ConcurrentHashMap<>();
        Locks in(K dimension){return levels.computeIfAbsent(dimension,k->new Locks());}
    }
    static <T> void executeBatch(Collection<T> players, java.util.function.Consumer<T> command,
                                 java.util.function.Consumer<List<T>> broadcast){
        List<T> stable=List.copyOf(players);
        stable.forEach(command);
        broadcast.accept(stable);
    }
    static boolean matches(UUID actor,UUID owner,UUID formation,UUID pack,UUID aircraft,
                           UUID selectedFormation,UUID selectedPackage,UUID selectedAircraft){
        return actor!=null && actor.equals(owner)
            && (selectedFormation==null || selectedFormation.equals(formation))
            && (selectedPackage==null || selectedPackage.equals(pack))
            && (selectedAircraft==null || selectedAircraft.equals(aircraft));
    }
    static final class Authorization {
        private record Arm(String binding,long tick,UUID token) {}
        private final Map<UUID,Arm> armed=new HashMap<>();
        void arm(UUID actor,String binding,long tick){armed.put(actor,new Arm(binding,tick,UUID.randomUUID()));}
        boolean consume(UUID actor,String binding,long tick){
            Arm a=armed.remove(actor);
            return a!=null && a.binding.equals(binding) && tick>=a.tick+5 && tick<=a.tick+160;
        }
        boolean pending(UUID actor,long now){
            Arm a=armed.get(actor);
            return a!=null && now>=a.tick+5 && now<=a.tick+160;
        }
        UUID token(UUID actor){return armed.containsKey(actor)?armed.get(actor).token:null;}
        void cancel(UUID actor){armed.remove(actor);}
        void clear(){armed.clear();}
    }

    static final class Permits {
        record Permit(UUID token,UUID actor,UUID mission,String binding,long expiry){}
        final Map<UUID,Permit> entries=new HashMap<>();
        void issue(UUID plane,UUID token,UUID actor,UUID mission,String binding,long expiry){
            entries.put(plane,new Permit(Objects.requireNonNull(token),actor,mission,binding,expiry));
        }
        void revoke(UUID plane){entries.remove(plane);}
        void cancel(UUID actor){entries.values().removeIf(p->actor.equals(p.actor));}
        boolean release(UUID plane,UUID actor,UUID mission,String binding,long now){
            var permit=entries.remove(plane);
            return permit!=null && now<=permit.expiry && permit.actor.equals(actor)
                && permit.mission.equals(mission) && permit.binding.equals(binding);
        }
    }
    static List<int[]> boxes(int dx,int dz,boolean base){
        int[][] raw=base?new int[][]{{0,3,0,16,16,6},{2,0,3,14,4,9},{0,0,0,16,1,13},{0,1,0,16,3,5}}
            :new int[][]{{0,0,0,16,16,6}};
        var out=new ArrayList<int[]>();
        for(int[] b:raw){
            if(dx!=0)out.add(new int[]{dx<0?b[2]:16-b[5],b[1],b[0],dx<0?b[5]:16-b[2],b[4],b[3]});
            else out.add(new int[]{b[0],b[1],dz<0?b[2]:16-b[5],b[3],b[4],dz<0?b[5]:16-b[2]});
        }
        return out;
    }
    static boolean visible(boolean global,double cx,double cz,double span,double x,double z){
        return global || Math.hypot(x-cx,z-cz)<=span/2;
    }
    record Cell(int x,int y,int z){}
    static Cell cell(int dx,int dz,int index){
        int col=index%5-2;
        return new Cell(dz*col,index/5,-dx*col);
    }
    enum Kind { PLANE, TRANSPORT, SQUAD, ACE, STAND, CONTACT }
    static boolean aceAllowed(UUID actor,UUID owner,boolean device,boolean claim){
        return actor!=null && device && (actor.equals(owner)||claim && owner==null);
    }
    static boolean writable(Kind k){return k==Kind.PLANE || k==Kind.TRANSPORT;}
    static boolean route(UUID actor, UUID owner, UUID group, UUID selectedGroup, UUID aircraft, Set<UUID> selection){
        return actor!=null && actor.equals(owner) && (selectedGroup!=null ? selectedGroup.equals(group) : selection.contains(aircraft));
    }
    static boolean hostile(boolean player,boolean maid,boolean friendly,boolean enemy){
        return !player && !maid && !friendly && enemy;
    }
    static final class Quota {
        int rounds=240,ticks=24000;
        long initial=-1;
        int elapsed;
        void configure(int role,boolean drone){
            rounds=drone?12:switch(role){case 1->16;case 2->24;case 3->160;case 4->360;case 5->48;default->1;};
            ticks=drone?30000:role==4?36000:role==5?32000:24000;
        }
        boolean bingo(long energy,long capacity){return bingo(energy,capacity,0);}
        boolean bingo(long energy,long capacity,double distance){
            if(initial<0)initial=energy;
            int reserve=2400+(int)Math.ceil(distance/1.8);
            ++elapsed;
            long estimated=(long)Math.ceil(Math.max(0,initial-energy)/(double)elapsed*reserve);
            return --ticks<=reserve || rounds<=0 || capacity>0 && energy<=Math.max(capacity/10,estimated);
        }
        boolean fire(){if(rounds<=0)return false;rounds--;return true;}
    }
    static final class AirPicture {
        int clearSamples;
        boolean confirmed;
        boolean sample(boolean covered,boolean threat){
            if(!covered || threat){clearSamples=0;confirmed=false;}
            else if(++clearSamples>=5) confirmed=true;
            return confirmed;
        }
    }
}

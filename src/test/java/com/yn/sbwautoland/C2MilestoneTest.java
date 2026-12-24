package com.yn.sbwautoland;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import io.netty.buffer.Unpooled;
import static com.yn.sbwautoland.C2Wire.*;

public final class C2MilestoneTest {
    private static int count;
    private static void check(boolean result,String label){
        if(!result)throw new AssertionError(label);
        count++;
    }
    private static void reject(Runnable action,String label){
        try{action.run();throw new AssertionError("accepted "+label);}
        catch(IllegalArgumentException | IndexOutOfBoundsException expected){count++;}
    }
    private static final String PKG="com/yn/sbwautoland/";
    private static ClassNode bytecode(String resource) throws Exception {
        ClassNode node=new ClassNode();
        try(var in=C2MilestoneTest.class.getResourceAsStream("/"+resource+".class")){
            new ClassReader(Objects.requireNonNull(in,resource)).accept(node,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        }
        return node;
    }
    private static ClassNode jarBytecode(java.util.zip.ZipFile zf,String resource) throws Exception {
        ClassNode node=new ClassNode();
        var entry=Objects.requireNonNull(zf.getEntry(resource+".class"),resource);
        try(var in=zf.getInputStream(entry)){
            new ClassReader(in).accept(node,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        }
        return node;
    }
    private static MethodNode method(ClassNode owner,String name){
        return owner.methods.stream().filter(m->m.name.equals(name)).findFirst().orElseThrow();
    }
    private static List<String> calls(MethodNode method){
        var names=new ArrayList<String>();
        for(var insn:method.instructions){
            if(insn instanceof MethodInsnNode m)names.add(m.name);
            if(insn instanceof FieldInsnNode f)names.add(f.name);
        }
        return names;
    }
    // Replay the installed SBW health expression. Replace only the two instance getters
    // with float parameters. No mock world, no initialization of the Forge registries.
    private static float nativeHealth(MethodNode method,float hp,float damage,float max) throws Exception {
        var writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(V17,ACC_PUBLIC,PKG+"NativeHealth",null,"java/lang/Object",null);
        var out=writer.visitMethod(ACC_PUBLIC|ACC_STATIC,"apply","(FFF)F",null,null);
        out.visitCode();
        AbstractInsnNode first=null,last=null;
        for(var insn:method.instructions){
            if(insn instanceof MethodInsnNode m && m.name.equals("getHealth"))first=m;
            if(insn instanceof MethodInsnNode m && m.name.equals("setHealth")){last=m;break;}
        }
        check(first!=null && last!=null,"SBW actual HP expression");
        for(var i=first;i!=last;i=i.getNext()){
            if(i.getOpcode()==ALOAD || i.getOpcode()<0)continue;
            if(i instanceof MethodInsnNode m && m.name.equals("getHealth"))out.visitVarInsn(FLOAD,0);
            else if(i instanceof MethodInsnNode m && m.name.equals("getMaxHealth"))out.visitVarInsn(FLOAD,2);
            else i.accept(out);
        }
        out.visitInsn(FRETURN);
        out.visitMaxs(0,0);out.visitEnd();writer.visitEnd();
        var type=java.lang.invoke.MethodHandles.lookup().defineHiddenClass(writer.toByteArray(),true).lookupClass();
        return (float)type.getMethod("apply",float.class,float.class,float.class).invoke(null,hp,damage,max);
    }
    private static void installedContracts() throws Exception {
        String dependencies;
        try(var in=C2MilestoneTest.class.getResourceAsStream("/META-INF/mods.toml")){
            dependencies=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
        for(var entry:Map.of("forge","47.4.20","minecraft","1.20.1","superbwarfare","0.8.9.2").entrySet()){
            int index=dependencies.indexOf("modId=\""+entry.getKey()+"\"");
            int next=dependencies.indexOf("[[dependencies.",index+1);
            String block=next<0?dependencies.substring(index):dependencies.substring(index,next);
            int start=block.indexOf("versionRange=\"")+14;
            String range=block.substring(start,block.indexOf('"',start));
            check(index>=0 && block.contains("mandatory=true") && org.apache.maven.artifact.versioning.VersionRange.createFromVersionSpec(range)
                .containsVersion(new org.apache.maven.artifact.versioning.DefaultArtifactVersion(entry.getValue())),
                "required dependency "+entry+" "+range);
        }
        for(String optionalMod:List.of("dragonrise_reforge","ashvehicle","touhoulittlemaid","journeymap")){
            int index=dependencies.indexOf("modId=\""+optionalMod+"\"");
            if(index>=0){
                int next=dependencies.indexOf("[[dependencies.",index+1);
                String block=next<0?dependencies.substring(index):dependencies.substring(index,next);
                check(block.contains("mandatory=false") && block.contains("ordering=\"AFTER\""),
                    "optional dependency must be mandatory=false ordering=AFTER: "+optionalMod);
            }
        }
        boolean srgMode=false;
        var vehicle=bytecode("com/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity");
        String hurtName=vehicle.methods.stream().anyMatch(m->m.name.equals("m_6469_"))?"m_6469_":"hurt";
        srgMode="m_6469_".equals(hurtName);
        var hits=calls(method(vehicle,hurtName));
        check(hits.contains("VEHICLE_IMMUNE") && hits.indexOf("onHurt")>hits.indexOf("VEHICLE_IMMUNE")
            && hits.lastIndexOf(hurtName)>hits.indexOf("onHurt"),"native damage call order");
        float after=nativeHealth(method(vehicle,"onHurt"),100,11,100);
        check(after==89 && EngagementPolicy.vehicleResult(100,after,false),"SBW native HP loss");
        check(nativeHealth(method(vehicle,"onHurt"),100,800,100)==-1,"SBW native damage clamp");
        var policy=bytecode(PKG+"EngagementPolicy");
        check(calls(method(policy,"damage")).containsAll(List.of("target","scoped","getHealth","vehicleResult")),"packaged damage entry");
        check(policy.methods.stream().anyMatch(m->m.name.startsWith("lambda$damage")&&calls(m).contains(hurtName)),"native hurt invocation");
        var command=bytecode(PKG+"AutoLandCommand");
        for(String forbidden:List.of("callOrStatus","recallToBase","orderStrike","issueOrder")){
            check(command.methods.stream().noneMatch(m->calls(m).contains(forbidden)),"old command "+forbidden);
        }
        check(command.methods.stream().anyMatch(m->calls(m).contains("abortAll")),"abort registration");
        var display=bytecode(PKG+"C2Display");
        check(calls(method(display,"<init>")).containsAll(List.of("BLOCK",srgMode?"m_278166_":"pushReaction",srgMode?"m_60913_":"strength")),"piston and blast properties");
        check(calls(method(display,srgMode?"m_6810_":"onRemove")).containsAll(List.of("root",srgMode?"m_7471_":"removeBlock","panel")),"linked removal");
        check(calls(method(display,srgMode?"m_213897_":"tick")).containsAll(List.of("inspect",srgMode?"m_7731_":"setBlock","complete")),"scheduled assembly");
        check(calls(method(display,"protect")).containsAll(List.of("setCanceled",srgMode?"m_7471_":"removeBlock")),"creative no duplicate drops");
        for(String guard:List.of("MissionCustomBlastMixin","MissionBlastMixin","MissionVehicleMixin","MissionShellMixin","MissionLevelMixin")){
            var mixin=bytecode(PKG+"mixin/"+guard);
            check(mixin.methods.stream().anyMatch(m->{
                var c=calls(m);
                return !Collections.disjoint(c,List.of("deny","guarded","resolving")) &&
                    !Collections.disjoint(c,List.of("cancel","setReturnValue"));
            }),"active terrain guard "+guard);
        }
        check(calls(method(bytecode(PKG+"C2Server"),"tick")).contains("executeBatch"),"C2Server batch separation");
        System.out.println("PASS installed SBW onHurt expression HP 100 -> "+after+", command guards, blast hooks, panels, C2Server batching");
    }

    public static void verifyReobfJar(String modJarPath, String sbwJarPath) throws Exception {
        try(var modZip=new java.util.zip.ZipFile(modJarPath)){
            var refmapEntry=modZip.getEntry("sbw_autoland.refmap.json");
            check(refmapEntry!=null && refmapEntry.getSize()>50,"reobf jar refmap present and non-empty");
            var manifestEntry=modZip.getEntry("META-INF/MANIFEST.MF");
            check(manifestEntry!=null,"reobf jar MANIFEST.MF present");
            String manifest=new String(modZip.getInputStream(manifestEntry).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            check(manifest.contains("MixinConfigs: sbw_autoland.mixins.json"),"MANIFEST.MF MixinConfigs");
            var policy=jarBytecode(modZip,PKG+"EngagementPolicy");
            check(policy.methods.stream().anyMatch(m->m.name.startsWith("lambda$damage")&&calls(m).contains("m_6469_")),"reobf native hurt m_6469_");
            var display=jarBytecode(modZip,PKG+"C2Display");
            check(calls(method(display,"<init>")).containsAll(List.of("BLOCK","m_278166_","m_60913_")),"reobf C2Display properties");
            check(calls(method(display,"m_6810_")).containsAll(List.of("root","m_7471_","panel")),"reobf C2Display linked removal");
            check(calls(method(display,"m_213897_")).containsAll(List.of("inspect","m_7731_","complete")),"reobf C2Display scheduled assembly");
            check(calls(method(display,"protect")).containsAll(List.of("setCanceled","m_7471_")),"reobf C2Display protect");
            check(calls(method(jarBytecode(modZip,PKG+"C2Server"),"tick")).contains("executeBatch"),"reobf C2Server batching");
        }
        if(sbwJarPath!=null && new java.io.File(sbwJarPath).isFile()){
            try(var sbwZip=new java.util.zip.ZipFile(sbwJarPath)){
                var vehicle=jarBytecode(sbwZip,"com/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity");
                var hits=calls(method(vehicle,"m_6469_"));
                check(hits.contains("VEHICLE_IMMUNE") && hits.indexOf("onHurt")>hits.indexOf("VEHICLE_IMMUNE")
                    && hits.lastIndexOf("m_6469_")>hits.indexOf("onHurt"),"SRG SBW native damage call order");
            }
        }
        System.out.println("PASS reobf jar bytecode + refmap + MANIFEST verification: "+modJarPath);
    }
    private static void lifecycle(UUID a,UUID b,UUID group,UUID pack) throws Exception{
        List<String> players=new ArrayList<>(List.of("A","B"));
        List<String> events=new ArrayList<>();
        C2Policy.executeBatch(players,name->{
            events.add(name);players.add("pilot-"+name);
        },stable->{events.add("frame");check(stable.size()==2 && players.size()==4,"post-launch audience");});
        check(events.equals(List.of("A","B","frame")),"exactly one post-command snapshot");
        for(int join:new int[]{150,300,600,1250,4096}){
            var recovery=new C2WorldState.Recovery();
            int[] state={0,0,0,0};
            boolean success=false;
            for(int tick=0;tick<=join+60;tick++){
                if(tick==join)recovery.next=0;
                success=recovery.step(tick,tick>=join,()->{state[0]++;state[1]=1;},()->state[3]++,
                    ()->state[1]=0,()->++state[2]>1);
                if(tick==join-1)check(state[2]==0,"no phantom recovery");
                if(tick==150)check(state[1]==1,"still leased past old timeout");
                if(success)break;
            }
            check(success && state[0]>0 && state[1]==0 && state[2]==2 && state[3]>0,"late handoff "+join);
            if(join>=600)check(state[0]>1,"renewed wake cycle");
        }
        var state=new C2WorldState();
        state.flights.put(a,new C2WorldState.Home(b,"west","H01",2345,6,group));
        state.invalidate(pack);
        var tag=state.save(new CompoundTag());
        var read=C2WorldState.load(tag);
        check(read.flights.equals(state.flights) && read.detachOnJoin(pack) && !read.detachOnJoin(pack),"cargo and deferred unlink");
        tag.putInt("version",1);
        check(C2WorldState.load(tag).flights.get(a).cargo()==null,"v1 migration");
        tag.putInt("version",99);
        reject(()->C2WorldState.load(tag),"unknown schema");
        System.out.println("PASS player mutation, late RTB 150/300/600/1250/4096, retry handoff and NBT migration");

        var dims=new C2Policy.Dimensions<String>();
        var pool=java.util.concurrent.Executors.newFixedThreadPool(4);
        try{
            var gate=new java.util.concurrent.CountDownLatch(1);
            List<java.util.concurrent.Future<Boolean>> attempts=new ArrayList<>();
            for(int i=0;i<32;i++){
                final String key=i%2==0?"overworld":"nether";
                attempts.add(pool.submit(()->{gate.await();return dims.in(key).reserve(UUID.randomUUID(),"H01","v/car");}));
            }
            gate.countDown();int won=0;
            for(var f:attempts)if(f.get())won++;
            check(won==2,"one winner per dimension");
        }finally{pool.shutdownNow();}
        var locks=dims.in("end");
        check(locks.reserve(group,"bay","car","H01"),"dispatch owns bay");
        check(!locks.transfer(a,pack,"bay","car","H01"),"wrong handoff");
        check(!locks.transfer(group,pack,"bay","foreign"),"partial handoff");
        check(locks.transfer(group,pack,"bay","car","H01"),"atomic handoff");
        locks.release(group);
        check(!locks.reserve(a,"H01"),"old cleanup cannot free flight");
        locks.release(pack);check(locks.reserve(a,"bay","car","H01"),"abort cleanup");
        locks.reserve(b,"orphan");
        locks.retain(Set.of(a));
        check(!locks.busy("orphan") && locks.busy("H01"),"reap orphan only");
        check(!C2Policy.fits(List.of(),List.of(0L),24),"propagation footprint");
        check(C2Policy.fits(List.of(0L),List.of(1L),30),"deduplicate overlap");
        check(!C2Policy.fits(List.of(0L),List.of(1L),29),"hard limit");
        for(int i=0;i<16;i++){
            boolean ok=C2Policy.matches(a,(i&1)==0?a:b,group,pack,b,(i&2)==0?group:a,(i&4)==0?pack:b,(i&8)==0?b:a);
            check(ok==(i==0),"precise cancel "+i);
        }
        var m=new AirdropManager.Manifest(group,Set.of(a),Set.of(b));
        check(m.valid(m,false,Set.of()),"manifest unchanged");
        check(!m.valid(null,false,Set.of()),"passenger intrusion");
        check(!m.valid(new AirdropManager.Manifest(group,Set.of(pack),Set.of(b)),false,Set.of()),"crew swap");
        check(!m.valid(new AirdropManager.Manifest(null,Set.of(),Set.of(b)),false,Set.of()),"cargo missed");
        check(m.valid(new AirdropManager.Manifest(null,Set.of(),Set.of()),true,Set.of(b)),"release ledger");
        check(new AirdropManager.Manifest(null,Set.of(),Set.of()).empty(),"no empty sortie");
        System.out.println("PASS concurrent reservations, propagation, handoff rollback, scoped cancellation and cargo roster");

        var permits=new C2Policy.Permits();
        for(int i=0;i<7;i++){
            permits.issue(a,UUID.randomUUID(),b,group,"mount2@20/30",100);
            if(i==1)permits.revoke(a);
            if(i==2)permits.cancel(b);
            check(permits.release(a,i==3?pack:b,i==4?pack:group,i==5?"mount3@20/30":"mount2@20/30",i==6?101:100)==(i==0),"release gate "+i);
            check(!permits.release(a,b,group,"mount2@20/30",100),"spent authorization");
        }
        check(!C2Policy.aceAllowed(a,a,false,true),"old command");
        check(!C2Policy.aceAllowed(a,b,true,true),"commander theft");
        check(C2Policy.aceAllowed(a,a,true,false),"personal radio");
        check(!C2Policy.aceAllowed(a,null,true,false),"anonymous strike");
        check(EngagementPolicy.vehicleResult(100,89,false),"native false return with HP loss");
        check(!EngagementPolicy.vehicleResult(100,100,false),"immune");
        check(EngagementPolicy.vehicleResult(100,100,true),"wreck");
        try{
            EngagementPolicy.scoped(()->{
                check(EngagementPolicy.resolving(),"terrain guard");
                EngagementPolicy.scoped(()->false);
                check(EngagementPolicy.resolving(),"nested guard");
                throw new IllegalStateException();
            });
        }catch(IllegalStateException expected){}
        check(!EngagementPolicy.resolving(),"terrain guard unwound");
        var q=new C2Policy.Quota();q.configure(4,true);
        for(int i=0;i<12;i++)check(q.fire(),"drone allowance");
        check(!q.fire(),"drone cap");
        q.configure(1,false);
        check(q.bingo(100,100,50000),"distant alternate reserve");
        System.out.println("PASS permit revocation, final release, personal command, SBW health outcome, terrain scope and logistics");
    }
    private static void malformed(FriendlyByteBuf b,Row r){
        reject(()->new Order(Op.LAUNCH,HAND,1,1,Double.NaN,0,1,List.of()),"NaN");
        reject(()->new Order(Op.LAUNCH,HAND,1,1,30000000,0,1,List.of()),"border");
        reject(()->new Order(null,HAND,1,1,0,0,1,List.of()),"null op");
        reject(()->new Order(Op.RTB,HAND,1,1,0,0,0,Collections.nCopies(65,r.pick())),"65 picks");
        reject(()->new Pick(r.id(),r.group(),"x".repeat(129)),"overlong stand");
        b.clear().writeByte(255);reject(()->Order.decode(b),"enum");
        b.clear().writeByte(0);reject(()->Order.decode(b),"truncated");
        b.clear();b.writeUUID(r.id());b.writeByte(254);reject(()->Row.decode(b),"row kind");
        b.clear().writeLong(0).writeLong(1).writeLong(2).writeInt(1025);reject(()->Frame.decode(b),"rows");
        b.clear().writeLong(0).writeLong(1).writeLong(2).writeInt(0).writeInt(1025);reject(()->Frame.decode(b),"removals");
        b.clear();new Order(Op.WATCH,HAND,0,1,1,1,1,List.of()).encode(b);b.writeByte(1);
        reject(()->Order.decode(b),"trailing bytes");
        for(int n:new int[]{-1,1000000,Integer.MAX_VALUE}){
            b.clear().writeInt(n);reject(()->NetworkHandler.ChuteSyncPacket.decode(b),"chutes");
            b.clear().writeInt(n);reject(()->NetworkHandler.KuangbiaoSyncPacket.decode(b),"cradles");
            b.clear().writeInt(0).writeInt(n);reject(()->NetworkHandler.MapTelemetryPacket.decode(b),"jets");
        }
        b.clear().writeDouble(Double.POSITIVE_INFINITY).writeDouble(0);reject(()->NetworkHandler.RetargetOrbitPacket.decode(b),"bad laser");
        b.clear();
        System.out.println("PASS malformed orders, frame limits, old packet lengths, bounds and trailing bytes");
    }
    public static void main(String[] args) throws Exception {
        UUID a=UUID.randomUUID(),b=UUID.randomUUID(),x=UUID.randomUUID(),y=UUID.randomUUID();
        installedContracts();
        lifecycle(a,b,x,y);
        Set<Long> callbacks=new HashSet<>();
        var fault=new C2Policy.Budget(3,(k,on)->{
            if(on && callbacks.size()==1)throw new IllegalStateException("fault");
            if(on)callbacks.add(k);else callbacks.remove(k);
        });
        try{fault.acquire("bad",List.of(8L,9L),0);throw new AssertionError("expected failure");}
        catch(IllegalStateException expected){}
        check(callbacks.isEmpty(),"rollback mid-acquisition");
        var retried=fault.acquire("retry",List.of(8L),1);
        check(retried!=null && callbacks.contains(8L),"no residue");
        fault.release(retried);
        var auth=new C2Policy.Authorization();
        check(!auth.consume(a,"plane@A",10),"unarmed");
        auth.arm(a,"plane@A",20);
        check(!auth.consume(a,"plane@B",30),"coordinate change");
        auth.arm(a,"plane@A",40);
        check(!auth.consume(b,"plane@A",50),"other commander");
        check(auth.consume(a,"plane@A",50),"confirmed");
        check(!auth.consume(a,"plane@A",51),"replay");
        auth.arm(a,"plane@A",100);
        check(!auth.consume(a,"plane@A",101),"same click");
        auth.arm(a,"plane@A",110);
        check(!auth.consume(a,"plane@A",271),"expired");
        auth.arm(a,"plane@A",300);
        check(auth.pending(a,309),"second step ready");
        auth.cancel(a);
        check(!auth.pending(a,310) && !auth.consume(a,"plane@A",310),"cancel");
        var q5=AircraftCatalog.lookup("q5");
        check(q5.loadout(AircraftCatalog.AUTO).mode()==AircraftCatalog.MIXED_CAS,"Q5 auto");
        check(q5.loadout(Integer.MAX_VALUE).mode()==AircraftCatalog.MIXED_CAS,"Q5 malformed");
        System.out.println("PASS Q5 conventional fallback and scoped single-use confirmations");

        Set<Long> active=new HashSet<>();
        var budget=new C2Policy.Budget(2,(k,on)->check(on?active.add(k):active.remove(k),"double transition"));
        UUID first=budget.acquire("A",List.of(1L,1L),0),second=budget.acquire("B",List.of(1L,2L),0);
        check(first!=null && second!=null && active.size()==2,"shared");
        check(budget.acquire("C",List.of(1L,3L),2)==null,"atomic refusal");
        budget.release(first);budget.release(first);
        check(active.equals(Set.of(1L,2L)),"shared retained");
        budget.renew(second,100);budget.expire(120);
        check(active.size()==2,"renewed");
        budget.expire(220);
        check(active.isEmpty(),"TTL");
        budget.acquire("D",List.of(-1L),300);
        budget.expire(Long.MAX_VALUE);
        check(active.isEmpty(),"shutdown");
        var locks=new C2Policy.Locks();
        check(locks.reserve(a,"east/H01","jet","bay","ifv"),"reserve");
        for(String key:List.of("east/H01","jet","bay","ifv")){
            check(!locks.reserve(b,"unused",key) && !locks.busy("unused"),"collision "+key);
        }
        locks.release(b);
        check(locks.busy("jet"),"wrong owner");
        locks.release(a);
        check(locks.reserve(b,"jet","bay","ifv"),"unlock");
        System.out.println("PASS ticket overlap, cap, renew, release, TTL and stand/aircraft/bay/IFV locks");

        check(C2Policy.route(a,a,x,x,b,Set.of()),"group");
        check(!C2Policy.route(a,a,y,x,b,Set.of()),"other group");
        check(!C2Policy.route(b,a,x,x,b,Set.of()),"owner");
        check(C2Policy.route(a,a,x,null,b,Set.of(b)),"aircraft");
        check(!C2Policy.route(a,a,x,null,y,Set.of(b)),"other aircraft");
        check(!C2Policy.route(a,a,x,null,b,Set.of()),"empty selection");
        check(!C2Policy.writable(C2Policy.Kind.ACE),"ace read-only");
        for(int flags=0;flags<16;flags++)
            check(C2Policy.hostile((flags&1)!=0,(flags&2)!=0,(flags&4)!=0,(flags&8)!=0)==(flags==8),"IFF");
        var quota=new C2Policy.Quota();
        check(!quota.bingo(0,0),"fallback");
        check(quota.bingo(10,100),"native Bingo");
        for(int i=0;i<240;i++)if(!quota.fire())throw new AssertionError("early exhaustion");
        check(!quota.fire() && quota.bingo(0,0),"Winchester");
        var air=new C2Policy.AirPicture();
        for(int i=0;i<4;i++)check(!air.sample(true,false),"hysteresis");
        check(air.sample(true,false),"clear");
        check(!air.sample(false,false),"unknown");
        check(!air.sample(true,true),"threat");
        System.out.println("PASS owner/formation/aircraft routing, both read-only aces, IFF, quotas and coverage");

        var data=new C2WorldState();
        data.flights.put(a,new C2WorldState.Home(b,"east","H01",1234));
        var saved=data.save(new CompoundTag());
        var item=saved.getList("returns",10).getCompound(0);
        check(item.getAllKeys().equals(Set.of("id","owner","base","stand","chunk")),"return-only schema");
        item.putString("attack","DROP");
        check(C2WorldState.load(saved).flights.equals(data.flights),"ignore legacy attack");
        var defaults=AirportConfig.class.getDeclaredMethod("createDefaults");
        defaults.setAccessible(true);
        Set<String> standIds=new HashSet<>();
        for(Object itemAp:(List<?>)defaults.invoke(null)){
            var base=(AirportConfig.Airport)itemAp;
            for(var h:base.hangars)check(standIds.add(UnitRegistry.stand(base,h)),"unique stand");
        }
        check(standIds.size()==49,"two bases");
        check(!C2Policy.writable(C2Policy.Kind.CONTACT),"observer-only aircraft");
        System.out.println("PASS 49 distinct stable stand IDs and non-catalog aircraft read-only");
        var ap=AirportConfig.createEastCoast();
        var task=new AutoLandController.Task(AutoLandController.MODE_CAS_STRIKE,ap,ap.hangars.get(0));
        AutoLandController.beginReturn(task);
        check(task.phase==AutoLandController.PHASE_RTB_HOLD && task.returnToBase && task.strikeTarget==null,"safe RTB");
        System.out.println("PASS 5.C return manifest NBT round-trip, no attack/drop fields, RTB hold");

        for(int[] dir:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
            var cells=new HashSet<C2Policy.Cell>();
            var wall=C2Policy.boxes(dir[0],dir[1],false).get(0);
            check((wall[3]-wall[0])*(wall[5]-wall[2])==96,"wall shape");
            check(dir[0]==1?wall[0]==10:dir[0]==-1?wall[3]==6:dir[1]==1?wall[2]==10:wall[5]==6,"normal");
            check(C2Policy.boxes(dir[0],dir[1],true).size()==4,"console and supports");
            for(int i=0;i<15;i++){
                var delta=C2Policy.cell(dir[0],dir[1],i);
                check(Math.abs(delta.x())+Math.abs(delta.z())<=2 && delta.y()==i/5,"bounds");
                cells.add(delta);
            }
            check(cells.size()==15 && C2Policy.cell(dir[0],dir[1],2).equals(new C2Policy.Cell(0,0,0)),"root");
        }
        check(C2Policy.visible(false,10,10,100,40,50),"local boundary");
        check(!C2Policy.visible(false,10,10,100,41,50),"outside theater");
        check(C2Policy.visible(true,10,10,100,4100,50),"global");
        var plot=new C2Plot(600,400,13500,450,1200);
        check(plot.wx(plot.px(13300))==13300 && plot.wz(plot.py(520))==520,"projection");
        var row=new Row(x,C2Policy.Kind.PLANE,"强-5","待命",1,2,3,4,5,6,y,0,true,"H-01");
        var frame=new Frame(22,23,44,List.of(row),List.of(a),true,"完成",10023,b);
        FriendlyByteBuf buf=new FriendlyByteBuf(Unpooled.buffer());
        try {
            malformed(buf,row);
            buf.writeLong(0).writeLong(1).writeLong(0).writeInt(-1).writeInt(0).writeBoolean(false).writeByte(0);
            try{Frame.decode(buf);throw new AssertionError("negative frame count");}catch(IllegalArgumentException expected){}
            buf.clear();
            frame.encode(buf);
            check(Frame.decode(buf).equals(frame) && !buf.isReadable(),"delta wire");
            for(Op op:Op.values()){
                var msg=new Order(op,HAND,42,11,123,456,789,List.of(row.pick()),b);
                msg.encode(buf);
                check(Order.decode(buf).equals(msg) && !buf.isReadable(),"command wire "+op);
            }
        }finally{buf.release();}
        C2Client.apply(new Frame(0,1,10,List.of(row),List.of(),false,""));
        check(C2Client.rows.get(x).equals(row),"snapshot");
        C2Client.apply(new Frame(1,2,11,List.of(),List.of(x),true,""));
        check(C2Client.rows.isEmpty() && C2Client.armed,"delta removal");
        C2Client.apply(new Frame(4,5,12,List.of(row),List.of(),false,""));
        check(C2Client.revision==0 && C2Client.rows.isEmpty(),"resync after loss");

        check(net.minecraft.world.level.block.entity.BlockEntityType.Builder.of(C2DisplayEntity::new) != null, "BlockEntityType.Builder.of");
        System.out.println("PASS 4 orientations, projection, delta and order codecs");
        System.out.println("PASS C2MilestoneTest: "+count+" checks");
    }
}

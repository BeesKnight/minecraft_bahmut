package ru.lastbahmut.platform;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.minecraft.world.entity.projectile.Arrow;
import ru.lastbahmut.engineering.Blueprint;
import static ru.lastbahmut.engineering.Blueprint.Kind.*;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.siege.FireControl;
import ru.lastbahmut.siege.FireControl.*;
import java.util.*;

@EventBusSubscriber(modid="lastbahmut")
public final class SmokeAssault {
    private static final String RUN="assault";
    public static volatile int frame=-1000;
    private static int arrows, hits, fired, standing, captured=-1;
    public static volatile boolean done;
    public static volatile String world;
    private static long first, begin, epoch;
    private static int stage, gap;
    private static final int LIMIT=2600;
    private static final long[] tickNs=new long[LIMIT];
    private static List<FieldWorks.Site> sites;
    private static Army army;
    private static final int[] guns={64,72,80,88,96};
    private static FireControl control;
    private static final List<Army.Squad> wave = new ArrayList<>();
    private static final Set<Long> tracked=new HashSet<>();
    private static final Set<Long> flying=new HashSet<>();
    private static long fightTick;
    private static final Random rand=new Random(4330);

    // Only the opt-in benchmark seeds armies, completed structures and preconfirmed orders.
    // Keep this access in the fixture, without exposing a production command for changing armies.
    @SuppressWarnings("unchecked")
    static <T> T get(Object obj,String key){
        try {
            var f=obj.getClass().getDeclaredField(key);f.setAccessible(true);return (T)f.get(obj);
        }catch(Exception e){throw new RuntimeException(e);}
    }

    static void tile(ServerLevel l,int x,int y,int z,Block block) {
        var state=block.defaultBlockState();
        if(block instanceof LeavesBlock)state=state.setValue(LeavesBlock.PERSISTENT,true);
        l.setBlock(new BlockPos(x,y,z),state,2|16|32);
    }

    static void terrain(ServerLevel level) {
        // Keep the battlefield clear. Dress the perimeter and wear paths through the grass.
        for(int x=23;x<137;x++)for(int z=414;z<534;z++){
            double edge=Math.abs(x-80+Math.sin(z*.18)*2);
            boolean road=edge<3.8 || Math.abs(z-486+Math.sin(x*.17)*1.6)<2;
            boolean earth=road || Math.abs(z-480)<4.4 || Math.abs(z-492)<2.7 ||
                    .55*Math.sin(x*.34+z*.12)+.48*Math.sin(z*.55)+.35*Math.cos(x*.18-z*.29)+rand.nextDouble()*.82>.96;
            if(earth){
                int r=rand.nextInt(12);
                tile(level,x,63,z,r<2?Blocks.GRAVEL:r<4?Blocks.DIRT:r<8?Blocks.COARSE_DIRT:r<10?Blocks.ROOTED_DIRT:Blocks.PACKED_MUD);
            } else if(rand.nextInt(9)==0 && (edge>29 || z>501 || z<435))tile(level,x,64,z,Blocks.SHORT_GRASS);
            if((edge>34 || z>509 || z<428) && rand.nextInt(34)==0) {
                int h=6+rand.nextInt(10);
                for(int y=0;y<h;y++) tile(level,x,64+y,z,Blocks.SPRUCE_LOG);
                for(int t=0;t<h-3;t++){
                    int r=t==0?0:1+t/4+t%2;
                    for(int i=-r;i<=r;i++)for(int j=-r;j<=r;j++)
                        if(i*i+j*j<=r*r+1 && (i!=0 || j!=0 || t==0))
                            tile(level,x+i,64+h-t,z+j,Blocks.SPRUCE_LEAVES);
                }
            }
        }
        for(int side:new int[]{-1,1})for(int z=434;z<503;z+=7) {
            int x=80+side*(28+rand.nextInt(4));
            for(int i=0;i<5;i++){
                tile(level,x,64,z+i,Blocks.SPRUCE_FENCE);
                if(i==2){tile(level,x,65,z+i,Blocks.SPRUCE_FENCE);tile(level,x,66,z+i,Blocks.LANTERN);}
            }
            if(z%2==0)tile(level,x-side,64,z,Blocks.BARREL);
        }
        // Use the actual flag plaza for the exercise, including both elevated standards.
        var plan=new ru.lastbahmut.maps.MapPlan(ru.lastbahmut.maps.BattleMap.load("blitz"));
        for(var f:plan.fills()) {
            for(int x=Math.max(77,f.x());x<Math.min(84,f.x()+f.dx());x++)
                for(int z=Math.max(497,f.z());z<Math.min(504,f.z()+f.dz());z++)
                    for(int y=Math.max(63,f.y());y<Math.min(71,f.y()+f.dy());y++)
                        level.setBlock(new BlockPos(x,y,z),ru.lastbahmut.platform.map.MapBuilder.state(f.tile()),2|16|32);
        }
    }

    static void site(ServerLevel l,Blueprint.Kind kind,int x,int z) {
        var bp=new Blueprint(kind,x,z,0,kind==GUN?1:-1,kind.line()?4:0);
        var s=new FieldWorks.Site(bp);s.key=sites.size()+1;s.complete=true;
        s.health=kind.maxHealth;s.ammunition=kind==GUN?6:0;
        sites.add(s);
        Construction.project(l,s,sites);
    }

    static Army.Squad group(boolean human,int x,int z,List<String> roles,String order,double tx,double tz) {
        var squad=army.form(human?Army.GUARD:Army.ENEMY,roles,x+.5,z+.5);
        for(long id:squad.members)tracked.add(id);
        squad.issue(order,tx,tz,army.lead(squad));
        return squad;
    }
    static void setup(ServerLevel l,Match m) {
        var p=l.players().getFirst();
        terrain(l);
        m.build("blitz","normal",1,false,p);
        m.builder=null;
        m.s.team.put(Match.id(p),new Match.Member("Observer"));
        m.start();
        // The observer is already beyond the preparation line. Close preparation
        // before the paused warm-up so the server keeps this battlefield loaded.
        m.campaign.skipPreparation();
        // skipPreparation leaves the signal tick pending. Run it before adding
        // the benchmark squads, at the same refresh boundary used by Actors.
        m.campaign.tick(List.of(new ru.lastbahmut.campaign.Campaign.Player(
                Match.id(p),p.getX(),p.getZ(),false)),List.of());
        if(TruceLine.closed(m))throw new IllegalStateException("Assault started before the signal");
        army=get(m.campaign,"army");
        System.out.println("RAID initial roster="+army.fighters().size()+" observer="+p.position());
        sites=get(m.s.works,"sites");control=get(m.s.works.siege,"control");
        for(int x:guns)site(l,GUN,x,438);
        for(int x:new int[]{61,80,99})site(l,BUNKER,x,486);
        for(int x:new int[]{56,60,64,68,76,80,84,92,96,100,104}) {
            site(l,DITCH,x,480);
            if(x==60 || x==100)site(l,ROOF,x,480);
        }
        for(int x:new int[]{64,72,88,96})site(l,WALL,x,493);
        for(int x:new int[]{48,112}) {
            site(l,STORE,x,489);
            site(l,FORT,x,466);
            site(l,STORE,x,445);
        }
        try{
            var f=FieldWorks.class.getDeclaredField("nextOrder"); f.setAccessible(true);f.setInt(m.s.works,sites.size());
        }catch(Exception e){throw new RuntimeException(e);}
        // Two crew per gun. Fourteen files of ten infantry.
        for(int x:guns) {
            var sq=group(true,x+1,434,List.of("infantry","infantry"),"hold",x+1.5,433.5);
            for(int j=0;j<2;j++){var f=army.fighter(sq.members.get(j));f.x=x-.5+j;f.z=434.5;}
        }
        for(int r=0;r<2;r++)for(int i=0;i<7;i++){
            int x=59+i*7,z=456-r*9;
            var roles=new ArrayList<String>();
            for(int j=0;j<10;j++)roles.add(j<2||j==4?"heavy":r==1 && j>=7?"archer":"infantry");
            var sq=group(true,x,z,roles,"hold",x+.5,z+.5-1);
            for(int j=0;j<10;j++) {
                var f=army.fighter(sq.members.get(j));f.x=x+.5+(j%5-2)*1.23; f.z=z+.5-j/5*1.6;
            }
            wave.add(sq);
        }
        for(int x:new int[]{56,60,64,68,76,80,84,92,96,100,104}){
            var s=group(false,x,480,List.of("archer"),"hold",x+2.5,481.5);
            var f=army.lead(s); f.x=x+.5;f.z=480.5;
        }
        for(int i=0;i<9;i++){
            int x=56+i*6,z=482;
            var roles=new ArrayList<String>();
            for(int j=0;j<(i==4?9:10);j++)roles.add(j==0?"vindicator":j==1?"pillager":j==2?"heavy":"infantry");
            var sq=group(false,x,z,roles,"cover",x+.5,z+1.5);
            for(int j=0;j<roles.size();j++){
                var f=army.fighter(sq.members.get(j));f.x=x+.5+(j%5-2)*1.13;
                f.z=j<5?481.55:491.35;
            }
        }
        m.s.works.tick(l,m);
        m.actors.update(l,m,List.of(p));
        verifyDeployment(l,m,"setup");
    }

    private static void verifyDeployment(ServerLevel level, Match m, String phase) {
        var active=m.actors.presence();
        var missing=new TreeSet<>(tracked);
        var extra=new TreeSet<Long>();
        for(var unit:active)if(!missing.remove(unit.id()))extra.add(unit.id());
        System.out.println("RAID "+phase+" local="+active.size()+" tracked="+tracked.size()
                +" missing="+missing.size()+" extra="+extra.size()+" observer="+level.players().getFirst().position());
        if(tracked.size()!=250 || !missing.isEmpty() || !extra.isEmpty()) {
            var nav=m.campaign.navigation();
            for(long id:missing.stream().limit(8).toList()) {
                var f=army.fighter(id);
                if(f==null) { System.out.println("RAID missing fighter "+id);continue; }
                System.out.println("RAID missing "+id+" "+f.role+" at "+f.x+","+f.z
                        +" ticking="+level.isPositionEntityTicking(BlockPos.containing(f.x,64,f.z))
                        +" fits="+nav.canProject(f.role,f.x,f.z)+" floor="+nav.floor(f.x,f.z));
            }
            throw new IllegalStateException("Expected 250 active combatants at "+phase+
                    ", local="+active.size()+", tracked="+tracked.size()+", missing="+missing+", extra="+extra);
        }
    }

    private static boolean arenaReady(ServerLevel level) {
        for(int x=3;x<=6;x++)for(int z=27;z<=31;z++)
            if(!level.isPositionEntityTicking(new BlockPos(x*16,64,z*16)))return false;
        return true;
    }

    static void launch(Match m) {
        for(int i=0;i<wave.size();i++) {
            var s=wave.get(i);
            s.issue("assault",78.5+(i%7-3)*1.85,498.5+i%3,army.lead(s));
        }
        for(int i=0;i<5;i++) {
            var site=sites.get(i);
            int x=new int[]{61,68,80,92,99}[i];
            int z=i%2==0?486:480;
            control.schedule(new Station(site.plan,6,0,true,true),m.s.leader,x,z,
                i%2==0?Round.SIEGE:Round.HE,i%2==0?3:2,new int[]{6,3,2,9,10}[i],m.time()+1,true);
        }
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void pre(ServerTickEvent.Pre e){
        begin=System.nanoTime();
    }
    @SubscribeEvent
    public static void spawned(EntityJoinLevelEvent e) {
        if(e.getLevel() instanceof ServerLevel && e.getEntity() instanceof Arrow && frame>=0)arrows++;
    }
    @SubscribeEvent
    public static void damaged(LivingDamageEvent.Post e) {
        if(e.getEntity().getTags().contains(Actors.ACTOR) && frame>=0)hits++;
    }

    // Run after sampling, on the real observer in this disposable world. No inventory or match is imported.
    private static void exchange(ServerLevel level,Match m,net.minecraft.server.level.ServerPlayer player) {
        var guard=net.minecraft.world.entity.EntityType.VINDICATOR.create(level);
        var second=net.minecraft.world.entity.EntityType.VINDICATOR.create(level);
        for(var unit:List.of(guard,second)) {
            unit.addTag(Actors.ACTOR);
            unit.addTag(Actors.ENEMY);
            unit.getPersistentData().putLong("lbUnit",Long.MAX_VALUE-unit.getId());
            unit.setNoAi(true);
            unit.setNoGravity(true);
        }
        player.setGameMode(GameType.ADVENTURE);
        player.setHealth(20);
        player.getInventory().clearContent();
        var pos=player.position();
        guard.moveTo(pos.x,pos.y,pos.z-1.6,0,0);
        second.moveTo(pos.x+1.6,pos.y,pos.z,-90,0);
        var slot=net.minecraft.world.entity.EquipmentSlot.OFFHAND;
        guard.setItemSlot(slot,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD));
        guard.startUsingItem(net.minecraft.world.InteractionHand.OFF_HAND);
        for(int i=0;i<7;i++)guard.tick();
        if(!guard.isBlocking())throw new IllegalStateException("Shield not raised");
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,
                new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_AXE));
        var strike=level.damageSources().playerAttack(player);
        float initial=guard.getHealth();
        guard.hurt(strike,7);
        if(guard.getHealth()!=initial || m.actors.fight.of(guard).canBlock(m.time()))
            throw new IllegalStateException("Axe did not open a frontal guard");
        guard.invulnerableTime=0;
        var state=m.actors.fight.of(guard);
        state.start(player.getId(),m.time(),pos.x,pos.z);
        guard.hurt(strike,4);
        if(guard.getHealth()>=initial || state.aiming())throw new IllegalStateException("Draw test failed, hp="+guard.getHealth()+" aiming="+state.aiming());
        player.invulnerableTime=0;
        player.hurt(level.damageSources().mobAttack(guard),4);
        float first=20-player.getHealth();
        player.invulnerableTime=0;
        player.hurt(level.damageSources().mobAttack(second),4);
        float side=20-first-player.getHealth();
        if(first<=0 || Math.abs(side-first*1.35f)>.01)
            throw new IllegalStateException("Unexpected flank "+first+" / "+side);
        System.out.println("RAID EXCHANGE PASS first="+first+" flank="+side+" guard opened, draw cancelled");
        player.setHealth(20);
        player.getInventory().clearContent();
        player.setGameMode(GameType.SPECTATOR);
        m.actors.fight.clear();
        guard.discard();
        second.discard();
    }

    private static void tally(ServerLevel l,Match m){
        int a=0,b=0,passed=0;
        var active=m.actors.presence();
        for(var unit:active) {
            if(!tracked.contains(unit.id()))continue;
            var fighter=army.fighter(unit.id());if(fighter==null) continue;
            if(fighter.human){a++; if (unit.z()>481)passed++;} else b++;
        }
        var flag=m.campaign.objectives().get(6);
        if(captured==-1 && flag.owner().equals("human")) {
            captured=frame;
            System.out.println("RAID capture "+frame+" "+l.getBlockState(new BlockPos(80,64,500)));
        }
        int intact=0;
        for(var s:sites)if(s.health>0)intact++;
        if(intact!=standing || frame%100==0) {
            StringBuilder d=new StringBuilder();
            for(int i=5;i<8;i++)d.append(" ").append(sites.get(i).health);
            System.out.printf(Locale.ROOT,"RAID tick=%d live=%d/%d local=%d z481=%d arrows=%d hurt=%d shots=%d fort=%s lost=%d flag=%s:%d%n",
                frame,a,b,active.size(),passed,arrows,hits,fired,d,sites.size()-intact,flag.owner(),flag.progress());
        }
        standing=intact;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void post(ServerTickEvent.Post e) {
        if(done || world==null || !e.getServer().getWorldData().getLevelName().equals(world))return;
        var server=e.getServer();
        var l=server.getLevel(MatchServer.FRONT);
        if(l==null || server.getPlayerList().getPlayers().isEmpty())return;
        var p=server.getPlayerList().getPlayers().getFirst();
        if(stage==0) {
            p.setGameMode(GameType.SPECTATOR);
            p.teleportTo(l,80.5,72,468.5,0,13);
            stage=1;
            return;
        }
        if(l.players().isEmpty())return;
        var m=Match.of(l);
        if(stage==1){
            if(++gap<38)return;
            if(!arenaReady(l)) {
                if(gap<240)return;
                throw new IllegalStateException("Assault arena did not begin ticking");
            }
            System.out.println("RAID setup ticking "+l.isPositionEntityTicking(new BlockPos(80,64,480)));
            setup(l,m);m.s.paused=true;stage=2;frame=-80;return;
        }
        if(stage==2) {
            if(++frame<0)return;
            verifyDeployment(l,m,"after warm-up");
            tally(l,m);
            m.s.paused=false;
            launch(m);
            stage=3;first=System.nanoTime();epoch=first;fightTick=server.getTickCount();return;
        }
        int t=(int)(server.getTickCount()-fightTick);
        frame=t;
        // Only the opening order is scripted. Both sides react to contact on their own.
        if(t%40==10 && t<=650) {
            var tasks=new java.util.EnumMap<ru.lastbahmut.military.Approach.Task,Integer>(ru.lastbahmut.military.Approach.Task.class);
            for(var s:wave)if(!s.members.isEmpty())tasks.merge(m.campaign.task(s.id),1,Integer::sum);
            long displaced=tracked.stream().filter(m.campaign::sheltering).count();
            System.out.println("RAID orders "+t+" "+tasks+" shelter="+displaced);
        }
        for(var shot:control.flights())if(flying.add(shot.id())) {
            fired++;
            System.out.println("RAID launch "+frame+" "+shot.path());
        }
        if(t%5==0)tally(l,m);
        long now=System.nanoTime();
        tickNs[t-1]=now-begin;
        if(t%100==0||t==LIMIT){
            var a=Arrays.copyOfRange(tickNs,t-1-(t-1)%100,t);Arrays.sort(a);
            System.out.printf(Locale.ROOT,"RAID METRIC %d tps %.3f ms %.3f p95 %.3f p99 %.3f max %.3f%n",t,
                a.length*1e9/(now-epoch),Arrays.stream(a).average().orElse(0)/1e6,
                a[(int)(a.length*.95)-1]/1e6,a[(int)(a.length*.99)-1]/1e6,a[a.length-1]/1e6);
            epoch=now;
        }
        if(t%20==0 && captured!=-1) System.out.println("RAID owner="+l.getBlockState(new BlockPos(80,64,500))+" posts="+
            l.getBlockState(new BlockPos(77,68,503))+" "+l.getBlockState(new BlockPos(83,68,503)));
        if(t>=LIMIT || (captured>0 && t>=captured+135)) {
            System.out.printf(Locale.ROOT,"RAID END ticks %d TPS %.3f seconds %.3f capture %d%n",t,t*1e9/(now-first),(now-first)*1e-9,captured);
            try {
                var out=new StringBuilder("tick,ns\n");
                for(int i=0;i<t;i++)out.append(i+1).append(",").append(tickNs[i]).append("\n");
                java.nio.file.Files.writeString(java.nio.file.Path.of(RUN+"-ticks.csv"),out);
            } catch(Exception ex){throw new RuntimeException(ex);}
            if (captured<=0) throw new IllegalStateException("Assault failed to capture the objective");
            for (int dx:new int[]{-3,0,3}) {
                var point=dx==0?new BlockPos(80,64,500):new BlockPos(80+dx,68,503);
                if (!l.getBlockState(point).is(Blocks.BLUE_BANNER))
                    throw new IllegalStateException("Mismatched captured standard at "+point);
            }
            if (arrows==0 || hits==0 || fired==0 || sites.subList(5,8).stream().allMatch(s->s.health>0))
                throw new IllegalStateException("Expected live combat, projectiles and a breach");
            exchange(l,m,p);
            done=true;
        }
    }
}

package ru.lastbahmut.platform;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.platform.map.CampaignChunks;
import ru.lastbahmut.platform.map.MapBuilder;

/** Disposable dedicated world only. Server actors have no actual client connection. */
@EventBusSubscriber(modid="lastbahmut",value=Dist.DEDICATED_SERVER)
public final class SmokeCompany {
    private static final List<FakePlayer> players=new ArrayList<>();
    private static long begin;
    private static boolean restarted;
    private static int activeTicks,highWater;
    private static final int X=406,Z=270;
    private static final int[][] AT={{X-5,Z},{160,244},{168,250},{484,150},{516,160},{846,254},
            {840,243},{450,420},{480,360},{538,196},{488,240},{520,300}};
    private static String id(int n) {return new UUID(2,n+1).toString();}
    private static void check(boolean ok,String message) {
        if(!ok)throw new IllegalStateException("LB-COMPANY "+message);
    }

    private static String issue(ServerLevel level,Match m,int index,String line) {
        var p=players.get(index);
        long start=System.nanoTime();
        String result=Orders.execute(level,p,m,line);
        m.s.revision++;
        m.commit(UUID.randomUUID());
        MatchServer.metrics.order(System.nanoTime()-start);
        return result;
    }

    private static void prepare(ServerLevel level,Match m) {
        m.map=BattleMap.load("long");
        m.s.profile="long";
        m.s.mapVersion=m.map.version();
        m.s.buildVersion=MapBuilder.version(m.map);
        CampaignChunks.bind(level,m.map);
        m.s.leader=m.s.founder=id(0);
        populate(level,m);
        start(level,m);
    }

    private static void populate(ServerLevel level,Match m) {
        for(int i=0;i<AT.length;i++) {
            var p=new FakePlayer(level,new GameProfile(UUID.fromString(id(i)),"Probe"+(i+1)));
            if(!restarted) {
                var member=new Match.Member(p.getGameProfile().getName());
                member.kit=i==0?"officer":i==1?"engineer":i==2?"medic":"knight";
                member.number=++m.s.nextMember;
                m.s.team.put(id(i),member);
            }
            level.getChunk(AT[i][0]>>4,AT[i][1]>>4);
            p.setPos(AT[i][0]+.5,64,AT[i][1]+.5);
            level.addNewPlayer(p);
            players.add(p);
        }
    }

    private static void start(ServerLevel level,Match m) {
        m.start();
        // Clear only the test gun emplacement and its adjacent trench.
        for(int x=X-3;x<=X+4;x++)for(int z=Z-3;z<=Z+20;z++)for(int y=62;y<=68;y++)
            level.setBlock(new BlockPos(x,y,z),(y<64?Blocks.DIRT:Blocks.AIR).defaultBlockState(),2);
        String gun=issue(level,m,0,"plan gun "+X+" "+Z+" 2 1 0 2");
        check(m.s.works.queue(2).size()==1,"gun denied "+gun);
        issue(level,m,0,"works crew 2");
        var roster=players.stream().map(p->new Campaign.Player(Match.id(p),p.getX(),p.getZ(),true)).toList();
        for(int i=0;i<7000 && !m.s.works.queue(1).isEmpty();i++) {
            m.s.works.tick(level,m);
            m.campaign.tick(roster,List.of());
        }
        check(m.s.works.queue(1).isEmpty(),"gun unfinished "+m.s.works.queue(2));
        String works=issue(level,m,0,"plan ditch "+(X-2)+" "+(Z+12)+" 2 4 0 1");
        check(m.s.works.queue(1).size()==1,"construction denied "+works);
        for(int i=0;i<4;i++)issue(level,m,i,"recruit 3");
        for(var item:List.of(Depot.Item.ARROWS,Depot.Item.FOOD)) {
            int amount=item==Depot.Item.ARROWS?128:40;
            int request=m.campaign.logistics().order(Logistics.Mode.ONCE,0,1,item,amount,amount,
                    1,Transport.WAGON,0,Logistics.Path.AUTO,null,60,"");
            check(request>0,"order "+item);
        }
        m.campaign.skipPreparation();
        m.campaign.tick(roster,List.of());
        m.s.intel.record(id(0),"range","Пехота",X,Z+50,m.time());
        String fire=issue(level,m,0,"fire "+X+" "+(Z+50)+" smoke 3 2");
        check(fire.startsWith("Огневая задача"),"fire denied "+fire);
        begin=m.time();
        System.out.println("LB-COMPANY READY "+begin+" players="+level.players().size());
    }

    private static void verify(Match m) {
        check(m.s.team.size()==12,"roster "+m.s.team.size());
        check(m.campaign.logistics().trips().size()>=2,"missing trips "+m.campaign.logistics().orders());
        check(!m.s.works.queue(1).isEmpty(),"no construction");
        check(!m.s.works.siege.report(m.time()).isEmpty(),"no battery");
        check(m.campaign.squads(id(0)).size()>0,"no squad");
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void verify(ServerTickEvent.Post event) {
        if(!Boolean.getBoolean("lastbahmut.companyCheck"))return;
        var server=event.getServer();
        if(server.getTickCount()<10)return;
        var level=server.getLevel(MatchServer.FRONT);
        var m=Match.of(level);
        if(players.isEmpty()) {
            if(m.s.phase==Match.Phase.EMPTY)prepare(level,m);
            else {
                check(m.active() && m.s.paused && id(0).equals(m.s.founder),"wrong checkpoint");
                verify(m);
                System.out.println("LB-COMPANY RESTORED tick="+m.time()+" reserve="+m.campaign.reserve()+
                        " trips="+m.campaign.logistics().trips().size()+" jobs="+m.s.works.queue(8).size()+
                        " battery="+m.s.works.siege.report(m.time()));
                restarted=true;
                populate(level,m);
                issue(level,m,0,"pause off");
                check(!m.s.paused,"resume rejected");
                begin=m.time();
                MatchServer.metrics=new ru.lastbahmut.core.Timings();
            }
            return;
        }
        ++activeTicks;
        if(activeTicks%20==0) {
            int stuck=0;
            for(var p:players) {
                var snapshot=Views.forPlayer(p,m);
                check(snapshot.member() && snapshot.players()==12 && snapshot.field().operation()!=null
                        && snapshot.field().operation().wing()!=null,"missing wing in participant view");
                stuck+=m.campaign.stragglers(Match.id(p)).size();
            }
            highWater=Math.max(stuck,highWater);
            var ids=m.campaign.squads(id(0));
            check(!ids.isEmpty(),"no squad for follow");
            String order=issue(level,m,0,"command "+ids.getFirst()+" follow");
            check(order.startsWith("Приказ принят"),"follow rejected "+order);
        }
        if(activeTicks<(restarted?1200:140))return;
        check(m.time()==begin+activeTicks,"missing ticks: "+(m.time()-begin));
        if(!restarted)verify(m);
        else check(!m.s.paused && m.s.team.size()==12,"could not resume");
        issue(level,m,0,"pause on");
        check(m.s.paused,"checkpoint pause rejected");
        m.checkpoint();
        System.out.println("LB-COMPANY "+(restarted?"RESUMED":"CHECKPOINT")+" tick="+m.time()+" reserve="+m.campaign.reserve()+
                " trips="+m.campaign.logistics().trips().size()+" jobs="+m.s.works.queue(8).size()+
                " battery="+m.s.works.siege.report(m.time())+" stragglersMax="+highWater);
        System.out.println("LB-COMPANY METRICS "+MatchServer.metrics.report()+" "+m.actors.projectionReport());
        server.halt(false);
    }
}

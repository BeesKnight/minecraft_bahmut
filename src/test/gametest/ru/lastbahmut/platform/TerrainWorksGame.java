package ru.lastbahmut.platform;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.platform.map.ChunkFixture;
import ru.lastbahmut.platform.map.MapBuilder;

/** Test source set only. Run in a fresh NeoForge game-test profile with this class on the mod path. */
@GameTestHolder(LastBahmut.ID)
@PrefixGameTestTemplate(false)
public final class TerrainWorksGame {
    private final Match m = new Match();
    private final ServerLevel level;
    private final FakePlayer player;
    private final GameTestHelper test;
    private final String line;
    private final BlockPos bed;

    private TerrainWorksGame(GameTestHelper test) {
        this.test=test;
        level=test.getLevel();
        player=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"Foreman"));
        m.s.leader=Match.id(player);
        m.s.team.put(m.s.leader,new Match.Member("Foreman"));
        m.s.profile="long";
        m.map=BattleMap.load(m.s.profile);
        m.s.mapVersion=m.map.version();
        m.s.buildVersion=MapBuilder.version(m.map);
        m.s.terrain.bind(level);
        m.start();
        var a=m.map.point("hollowWest");
        var b=m.map.point("hollowEast");
        player.setPos(a.x()+.5,a.y(),a.z()+.5);
        line=a.x()+" "+a.z()+" "+b.x()+" "+b.z();
        int x=m.map.point("hollowLog").x();
        bed=new BlockPos(x,m.map.feet(x,a.z())-1,a.z());
    }

    private void order(String command) {
        String result=Orders.execute(level,player,m,"works "+command);
        System.out.println("LB-TERRAIN "+command+" -> "+result);
    }

    private void reload() {
        m.restore(m.bytes());
        m.s.terrain.bind(level);
        m.s.terrain.reconcile(level);
        test.assertTrue(m.s.works.crewSize()==2,"Lost builders");
    }

    private int timber() {
        return m.campaign.logistics().available(0).getOrDefault(Item.TIMBER,0);
    }

    private double travel() {
        var route=m.campaign.navigation().routing().route(m.map.point("hollowWest"),
                m.map.point("hollowEast"),Routing.Profile.wagon(.4,.2));
        test.assertTrue(route.status()==Routing.Status.READY,"Missing road");
        return route.ticks();
    }

    private void work(boolean clearing) {
        for(int tick=1;tick<=30000;tick++) {
            m.campaign.navigation().advance();
            m.s.works.tick(level,m);
            var terrain=m.s.works.terrain;
            if(tick==350 || !clearing && tick==2500)reload();
            if(tick%2000==0)System.out.println("LB-TERRAIN "+tick+" "+m.s.works.queue(3)+" "+terrain.clearance.orders());
            if(clearing?terrain.clearance.orders().isEmpty():terrain.roads.active().isEmpty()) {
                System.out.println("LB-TERRAIN completed in "+tick+" crew ticks");
                return;
            }
        }
        test.fail("Crew did not complete its order: "+m.s.works.queue(4));
    }

    private void run() {
        int initial=timber(),materials=m.campaign.materials();
        var detourRun = new SawmillGame(test,m,player).run("detour");
        order("crew 2");
        double detour=travel();
        order("clearance quote strip "+line+" 2");
        String request = "works clearance order 0 1 strip "+line+" 2";
        String leader = m.s.leader;
        m.s.leader = "";
        Orders.execute(level,player,m,request);
        test.assertTrue(m.s.works.terrain.clearance.orders().isEmpty(),"A private ordered clearance");
        m.s.leader = leader;
        var id = UUID.randomUUID();
        var receipt = m.s.requests.issue(player.getUUID(),id,0,0,request,()->Orders.issue(level,player,m,request));
        var repeat = m.s.requests.issue(player.getUUID(),id,0,1,request,()->{
            throw new IllegalStateException("Duplicate request executed");
        });
        test.assertTrue(receipt.equals(repeat),"Duplicate request returned a different receipt");
        System.out.println("LB-TERRAIN "+request+" -> "+receipt.reply());
        test.assertTrue(m.s.works.terrain.clearance.orders().size()==1,"No clearance order");
        work(true);
        reload();
        test.assertTrue(timber()==initial+10,"Incorrect salvage payment");
        // The GameTest dimension starts at Y=-60. Supply the front generator's subsoil.
        for(int x=m.map.point("hollowWest").x()-2;x<=m.map.point("hollowEast").x()+2;x++)
            for(int z=bed.getZ()-2;z<=bed.getZ()+2;z++)
                for(int y=58;y<=62;y++)
                    level.setBlock(new BlockPos(x,y,z),(y==58 ? Blocks.STONE : Blocks.DIRT).defaultBlockState(),2);
        for(int cx=(m.map.point("hollowWest").x()-2)>>4;cx<=(m.map.point("hollowEast").x()+2)>>4;cx++)
            ChunkFixture.paint(level,m.map,cx,bed.getZ()>>4);
        test.assertTrue(level.getBlockState(bed.above()).isAir(),"Log survived first chunk visit");
        order("road quote "+line);
        int free = m.campaign.logistics().available(0).get(Item.MATERIAL);
        order("road order 0 1 "+line);
        order("road order 0 1 "+line);
        test.assertTrue(m.campaign.logistics().available(0).get(Item.MATERIAL)==free-37,"Duplicate road reservation");
        test.assertTrue(m.s.works.terrain.roads.active().size()==1,"Road authorization failed");
        work(false);
        reload();
        test.assertTrue(materials-m.campaign.materials()==37,"Incorrect payment for road");
        test.assertTrue(level.getBlockState(bed).is(Blocks.POLISHED_ANDESITE),"Missing pavement");
        double paved=travel();
        test.assertTrue(paved<detour,"Road did not improve travel");
        var pavedRun = new SawmillGame(test,m,player).run("paved");
        test.assertTrue(TerrainWorks.damage(level,m,bed.getX(),bed.getY()+1,bed.getZ(),3),"Damage failed");
        test.assertTrue(level.getBlockState(bed.above()).is(Blocks.COBBLESTONE),"Missing rubble");
        test.assertTrue(travel()==detour,"Wagon did not return to bypass");
        var damagedRun = new SawmillGame(test,m,player).run("damaged");
        order("road repair "+m.s.works.terrain.roads.revision()+" 1 "+line);
        test.assertTrue(m.s.works.terrain.roads.active().size()==1,"Repair was rejected");
        work(false);
        reload();
        test.assertTrue(level.getBlockState(bed).is(Blocks.POLISHED_ANDESITE)
                && level.getBlockState(bed.above()).isAir() && travel()==paved,"Repair did not restore road");
        test.assertTrue(timber()==initial+10,"Salvage was credited twice");
        var repairedRun = new SawmillGame(test,m,player).run("repaired");
        test.assertTrue(detourRun.crossing()<510 && damagedRun.crossing()<510
                && pavedRun.crossing()>550 && repairedRun.crossing()>550,"Wrong route at Z=460");
        test.assertTrue(pavedRun.movingTicks()<detourRun.movingTicks()
                && damagedRun.movingTicks()>pavedRun.movingTicks()
                && repairedRun.movingTicks()==pavedRun.movingTicks(),"Road did not change travel time");
        TerrainImpactGame.run(test,level,m);
        new GateRepairGame(test,m).run();
        System.out.println("LB-TERRAIN PASS actual crew + shipment + restore + damage + repair "+detour+" -> "+paved);
    }

    @GameTest(template="stand",batch="terrain",timeoutTicks=200)
    public static void winterRoad(GameTestHelper test) {
        if(!(test.getLevel().getServer() instanceof GameTestServer)) {
            test.fail("Disposable GameTest server required");
            return;
        }
        var story=new TerrainWorksGame(test);
        try {
            story.run();
            test.succeed();
        } finally {
            story.m.s.works.clear();
            Battlefield.detach(story.level);
            story.player.discard();
        }
    }
}

package ru.lastbahmut.platform;

import com.google.gson.Gson;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.opening.Muster;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.maps.ConvoyApproach;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.SiteAccess;
import ru.lastbahmut.platform.map.ChunkFixture;
import ru.lastbahmut.platform.map.MapBuilder;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.siege.FireControl.Round;

/** Use one paid repair twice, starting each branch from the same saved campaign and breach. */
final class GateRepairGame {
    private final GameTestHelper test;
    private final Match match=new Match();
    private final String leader;
    private BattleDamage damage=new BattleDamage();
    private final Gson json=new Gson();

    GateRepairGame(GameTestHelper test,Match source) {
        this.test=test;
        leader=source.s.leader;
        match.map=source.map;
        match.s.profile="long";
        match.s.terrain.bind(test.getLevel());
        match.campaign=Campaign.reserveWinter(1,List.of(leader),1,4107,true);
        var yard=ConvoyApproach.winter(match.campaign.navigation()).yard().iterator();
        var places=new LinkedHashMap<Long,Muster.Position>();
        yard.next(); // The first position is reserved for the player.
        for(var member:match.campaign.muster().crew()) {
            var p=yard.next();
            places.put(member.id(),new Muster.Position(p.x(),p.y(),p.z()));
        }
        test.assertTrue(match.campaign.land(1,places),"Settlement did not land");
        bind();
    }

    private void bind() {
        match.campaign.fieldDamage(damage);
        match.s.terrain.impacts.changed(damage);
        match.campaign.navigation().changes("craters",match.s.terrain.craters());
    }

    private void tick() {
        match.campaign.tick(List.of(new Campaign.Player(leader,496.5,113.5,true)),List.of());
    }

    void run() {
        var level=test.getLevel();
        var gate=SiteAccess.entrances(match.map,"fort").getFirst();
        for(int cx=(gate.x()-2)>>4;cx<=(gate.x()+16)>>4;cx++)
            for(int cz=(gate.z()-8)>>4;cz<=(gate.z()+8)>>4;cz++)
                ChunkFixture.paint(level,match.map,cx,cz);
        var original=match.campaign.navigation();
        SiegeTerrain.strike(level,match,damage,new Shell.Position(gate.x()+7.5,gate.y()+7,gate.z()+.5),Round.HE);
        test.assertTrue(damage.damage().isEmpty(),"A hit above the arch opened a lower breach");
        SiegeTerrain.strike(level,match,damage,new Shell.Position(gate.x()+7.5,gate.y()+1,gate.z()+.5),Round.HE);
        var breach=damage.damage().getFirst();
        var cell=breach.cells().getFirst();
        var pos=new BlockPos(cell.x(),cell.y(),cell.z());
        test.assertTrue(level.getBlockState(pos).isAir() && original.tileAt(cell.x(),cell.y(),cell.z())==MapPlan.Tile.AIR,
                "The breach was not projected");
        for(int i=0;i<2400 && !match.campaign.settlement().canRestoreGate(breach.id());i++)tick();
        var town=match.campaign.settlement();
        test.assertTrue(town.canRestoreGate(breach.id()) && town.prepaidGate(breach.id()),
                "Gate work did not finish: "+town.repairs()+" "+town.staff());
        var campaign=match.campaign.save();
        var ledger=json.toJson(damage);
        int materials=match.campaign.materials();
        for(boolean manual:new boolean[]{false,true}) {
            match.campaign=Campaign.load(campaign);
            damage=json.fromJson(ledger,BattleDamage.class);
            bind();
            var nav=match.campaign.navigation();
            long revision=nav.routing().revision();
            level.setBlock(pos,Blocks.STONE.defaultBlockState(),2);
            do tick(); while(match.time()%20!=0);
            SiegeTerrain.repair(level,match,damage);
            test.assertTrue(damage.damage(breach.id())!=null && level.getBlockState(pos).is(Blocks.STONE),
                    "Repair overwrote an occupied cell");
            level.setBlock(pos,Blocks.AIR.defaultBlockState(),2);
            var base=pos.below();
            var support=level.getBlockState(base);
            level.setBlock(base,Blocks.AIR.defaultBlockState(),2);
            for(int i=0;i<20;i++)tick();
            SiegeTerrain.repair(level,match,damage);
            test.assertTrue(damage.damage(breach.id())!=null && level.getBlockState(pos).isAir()
                    && match.campaign.materials()==materials,"An unsupported breach consumed a repair");
            level.setBlock(base,support,2);
            for(int i=0;i<20;i++)tick();
            if(manual) {
                var order=damage.assign(breach.id(),leader,match.time(),false);
                test.assertTrue(!match.campaign.settlement().restoreGate(damage,breach.id(),true),
                        "Automatic repair took a manual job");
                while(match.time()<order.due())tick();
                test.assertTrue(SiegeTerrain.finishManual(level,match,damage,order),"Manual repair failed");
                test.assertTrue(!SiegeTerrain.finishManual(level,match,damage,order),"Manual repair repeated");
            } else SiegeTerrain.repair(level,match,damage);
            for(int i=0;i<20;i++)tick();
            SiegeTerrain.repair(level,match,damage);
            test.assertTrue(damage.damage().isEmpty() && match.campaign.settlement().repairs().isEmpty()
                    && match.campaign.materials()==materials && !level.getBlockState(pos).isAir()
                    && nav.tileAt(cell.x(),cell.y(),cell.z())!=MapPlan.Tile.AIR && nav.routing().revision()!=revision,
                    "Missing gate, stale navigation or duplicate payment");
            var plan=MapPlan.forMap(match.map);
            for(var c:breach.cells()) {
                var cellPos=new BlockPos(c.x(),c.y(),c.z());
                test.assertTrue(level.getBlockState(cellPos)==MapBuilder.state(plan.tileAt(c.x(),c.y(),c.z())),
                        "Gate repair lost a template state at "+cellPos);
            }
            if(!manual)for(var c:breach.cells())
                level.setBlock(new BlockPos(c.x(),c.y(),c.z()),Blocks.AIR.defaultBlockState(),2);
        }
        System.out.println("LB-GATE PASS automatic and manual repair after reload, obstruction and single payment");
    }
}

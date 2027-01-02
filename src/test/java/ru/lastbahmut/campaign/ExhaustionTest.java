package ru.lastbahmut.campaign;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.medical.MedicalStation;
import static org.junit.jupiter.api.Assertions.*;

class ExhaustionTest {
    private static final List<Campaign.Player> WAITING=List.of(new Campaign.Player("p",250,50,false));
    private static void run(Campaign c,int ticks) {
        for(int i=0;i<ticks;i++)c.tick(WAITING,List.of());
    }

    private static Campaign battle() {
        var c=Campaign.start("blitz",0,6,4107);
        assertTrue(c.skipPreparation());
        run(c,1);
        return c;
    }

    private static void redirect(Campaign c,int store) {
        c.commanders("p","");
        c.withdraw("p",new String[]{"withdraw","base","0",Integer.toString(store),"10","0"});
        var preview=c.withdrawal().preview("p",c.ticks());
        assertNotNull(preview);
        assertTrue(c.logistics().open(0));
        var answer=c.withdraw("p",("withdraw "+preview.confirm()).split(" "));
        assertFalse(c.logistics().open(0),answer);
        assertFalse(c.withdrawal().active(),answer);
    }

    @Test void baseClosureNeedsPersonalAndUninterruptedAuthority() {
        var c=battle();
        c.commanders("p","d");
        String[] base="withdraw base 0 2 10 0".split(" ");
        c.withdraw("other",base);
        assertNull(c.withdrawal().preview("other",c.ticks()));
        c.withdraw("d",base);
        var estimate=c.withdrawal().preview("d",c.ticks());
        assertNotNull(estimate);
        String[] command=("withdraw "+estimate.confirm()).split(" ");
        c.withdraw("p",command);
        assertTrue(c.logistics().open(0));
        c.commanders("p","");
        c.withdraw("d",command);
        c.commanders("p","d");
        c.withdraw("d",command);
        assertTrue(c.logistics().open(0));
        assertNull(c.withdrawal().preview("d",c.ticks()));
        c.withdraw("d",base);
        var current=c.withdrawal().preview("d",c.ticks());
        c.withdraw("d",("withdraw "+current.confirm()).split(" "));
        assertFalse(c.logistics().open(0));
    }

    private static void spendLives(Campaign c) {
        int reserve=c.reserve();
        for(int i=0;i<reserve;i++)assertTrue(c.respawn());
        assertEquals(0,c.reserve());
        assertFalse(c.respawn());
    }

    private static void eliminateArmies(Campaign c) {
        for(var f:c.units())c.killed(f.id());
        assertTrue(c.units().isEmpty());
        spendLives(c);
        assertTrue(c.rescue().wounded()>0);
        assertFalse(c.exhausted(false,false));
        run(c,MedicalStation.DOWN_TICKS);
        assertEquals(0,c.rescue().wounded());
        assertFalse(c.finished());
    }

    @Test void exhaustedOnlyAfterFinalInjuryAndNoDeliverableReinforcements() {
        var c=battle();
        redirect(c,2);
        assertTrue(Logistics.slots(c.logistics().nextSupplies())>c.logistics().store(2).slots());
        eliminateArmies(c);
        assertTrue(c.enemyReserve()>0);
        assertFalse(c.exhausted(true,false));
        assertFalse(c.exhausted(false,true));
        assertTrue(c.exhausted(false,false));
        assertTrue(c.council().stream().anyMatch(row->row.contains("нет места")));
        assertFalse(c.council().stream().anyMatch(row->row.contains("распустить") || row.contains("отправка обоза")));
        assertTrue(Campaign.load(c.save()).exhausted(false,false));
        run(c,30*Profile.MINUTE-(int)c.ticks()+1000);
        assertTrue(c.convoys().stream().anyMatch(t->t.human() && t.boxes()>0));
        assertEquals(0,c.reserve());
        assertTrue(c.exhausted(false,false));
        assertFalse(c.finished());
    }

    @Test void timerRecruitsEvenWithZeroPeopleThroughARedirectedWarehouse() {
        var c=battle();
        redirect(c,1);
        eliminateArmies(c);
        assertFalse(c.exhausted(false,false));
        assertTrue(c.council().stream().anyMatch(row->row.contains("отправка обоза")));
        run(c,30*Profile.MINUTE-(int)c.ticks());
        assertEquals(0,c.reserve());
        assertFalse(c.exhausted(false,false));
        c=Campaign.load(c.save());
        run(c,1200);
        assertEquals(5,c.reserve());
        assertFalse(c.exhausted(false,false));
        assertTrue(c.respawn());
    }

    private static void fill(Campaign c) {
        var depot=c.logistics().store(0);
        int free=depot.slots()-Logistics.slots(depot.goods());
        assertTrue(c.logistics().deposit(0,Map.of(Item.STONE,free*Logistics.units(Item.STONE))));
    }

    @Test void accessibleButFullStoreCannotReleaseRecruits() {
        var c=battle();
        eliminateArmies(c);
        fill(c);
        assertTrue(c.ready("store"));
        assertTrue(c.exhausted(false,false));
        assertTrue(c.logistics().withdraw(0,Map.of(Item.STONE,20*Logistics.units(Item.STONE))));
        assertFalse(c.exhausted(false,false));
    }

    @Test void aShiftCanReleaseAnImmediateReplacement() {
        var c=battle();
        c.workforce("FARM",1);
        redirect(c,2);
        eliminateArmies(c);
        assertFalse(c.exhausted(false,false));
        c.workforce("FARM",0);
        assertEquals(1,c.reserve());
        assertTrue(c.respawn());
        assertTrue(c.exhausted(false,false));
    }

    @Test void aPlayerSquadHoldingAMagnetCanStillBeDisbanded() {
        var c=battle();
        c.recruit("p",4);
        long squad=c.squads("p").getFirst();
        c.order("p",squad,"hold",250,38);
        for(var f:c.units())if(f.squad()!=squad)c.killed(f.id());
        spendLives(c);
        run(c,MedicalStation.DOWN_TICKS);
        assertTrue(c.spendRations(c.rations()));
        fill(c);
        assertFalse(c.exhausted(false,false));
        assertTrue(c.council().stream().anyMatch(row->row.contains("распустить")));
        c.demobilize("p",squad);
        assertFalse(c.exhausted(false,false));
        c=Campaign.load(c.save());
        run(c,600);
        assertEquals(4,c.reserve());
        assertTrue(c.respawn());
    }

    @Test void stationaryFortressGuardsCanFreeSpaceByEatingButCannotDisband() {
        var c=battle();
        for(var f:c.units())if(!f.human())c.killed(f.id());
        spendLives(c);
        run(c,1000);
        assertFalse(c.units().isEmpty());
        fill(c);
        assertFalse(c.exhausted(false,false));
        assertTrue(c.council().stream().noneMatch(row->row.contains("распустить")));
        assertTrue(c.spendRations(c.rations()));
        fill(c);
        assertTrue(c.exhausted(false,false));
    }

    @Test void anOfficerOnMagnetDutyCanStillSucceedAndLaunchAnAttack() {
        var c=Campaign.start("blitz",0,6,4107);
        for(var f:c.units())if(f.human() || c.enemyGunners().contains(f.id()))c.killed(f.id());
        run(c,MedicalStation.DOWN_TICKS);
        assertTrue(c.skipPreparation());
        redirect(c,2);
        spendLives(c);
        for(var f:c.units())if(c.isGeneral(f.id()))c.killed(f.id());
        run(c,300);
        assertTrue(c.units().stream().noneMatch(f->c.isGeneral(f.id())));
        assertTrue(c.units().stream().anyMatch(f->c.isOfficer(f.id())));
        assertFalse(c.exhausted(false,false));
        int potential=c.enemyReserve();
        run(c,600);
        assertTrue(c.units().stream().anyMatch(f->c.isGeneral(f.id())));
        assertTrue(potential-c.enemyReserve()>=3);
    }
}

package ru.lastbahmut.campaign;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.economy.FacilityBook;
import ru.lastbahmut.maps.BattleMap;

import static org.junit.jupiter.api.Assertions.*;

class LongCampaignTest {
    private static final BattleMap MAP=BattleMap.load("long");
    private static final List<Campaign.Player> BASE=List.of(new Campaign.Player("lead",500,100,true));
    private static final List<Campaign.Player> LINE=line();
    private static List<Campaign.Player> line() {
        var players=new ArrayList<Campaign.Player>();
        for(int i=4;i<=25;i+=3) {
            var f=MAP.flags().get(i);
            players.add(new Campaign.Player(i==25?"engineer":"unit"+i,f.x(),f.z(),true));
        }
        return players;
    }
    private static Campaign approach() {
        var c=Campaign.start("long",1,8,7);
        for(int i=0;i<2000;i++)c.tick(BASE,List.of());
        assertTrue(c.skipPreparation());
        return c;
    }
    private static void hold(Campaign c,int steps) {
        hold(c,steps,LINE);
    }
    private static void hold(Campaign c,int steps,List<Campaign.Player> party) {
        for(int i=0;i<steps;i++) {
            // The test party actively clears the centre. Workshop guards withdraw on their own.
            if(i%20==0)for(var f:c.units())
                if(!f.human() && party.stream().anyMatch(p->Math.hypot(p.x()-f.x(),p.z()-f.z())<25))c.killed(f.id());
            c.tick(party,List.of());
        }
    }
    private static Campaign.Player at(int index) {
        var f=MAP.flags().get(index);
        return new Campaign.Player("unit"+index,f.x(),f.z(),true);
    }

    @Test void firstChoiceChangesTheShiftAndTheNextSuppliedApproach() {
        for(int lane=0;lane<2;lane++) {
            var c=Campaign.start("long",1,2,7);
            var lead=at(3+lane);
            c.roster(List.of(lead.id(),"scout"));
            c.commanders(lead.id(),"scout");
            assertTrue(c.openFront(lead.id(),lane));
            assertTrue(c.skipPreparation());
            hold(c,1910,List.of(lead));
            assertTrue(c.operation("scout").summary().contains(lane==0?"зерна":"древесину"));
            assertTrue(c.startShift(lead.id(),lane));
            var recipe=lane==0?Depot.Recipe.FARM:Depot.Recipe.LUMBER;
            assertEquals(recipe.site,c.logistics().location(recipe));
            assertTrue(c.redirect(lead.id(),6+lane));
            assertFalse(c.redirect(lead.id(),lane==0?7:6));
            assertEquals(lane==0?"снабжение":"мука",c.operation("scout").target().benefit());
        }
    }

    @Test void isolatedRaidDoesNotCreateSupplyButTakingTheMissingPostOpensTheMill() {
        var c=approach();
        hold(c,1910,List.of(at(7)));
        assertEquals("human",c.objectives().get(7).owner());
        assertFalse(c.ready("mill"));
        assertEquals(4,c.defence().index());
        hold(c,1910,List.of(at(4),at(7)));
        assertTrue(c.ready("mill"));
        assertNull(c.defence());
    }

    @Test void lossOfTheVillageCutsTheMillButEvacuatedSuppliesRemainAtTheRear() {
        var c=approach();
        hold(c,1910,List.of(at(4),at(7)));
        var stock=c.logistics();
        int front=stock.create(500,530,100);
        assertTrue(front>0);
        var load=Map.of(Depot.Item.TIMBER,16);
        assertTrue(stock.withdraw(0,load));
        assertTrue(stock.deposit(front,load));
        int rear=stock.available(0).get(Depot.Item.TIMBER);
        c.withdraw("lead",("withdraw move "+front+" 0 180 1 bridge 1 timber").split(" "));
        assertTrue(c.withdrawal().active());
        for(int i=0;i<180 && c.withdrawal().wagons().getFirst().loading();i++)
            hold(c,20,List.of(at(4),at(7)));
        assertEquals(1,c.withdrawal().wagons().getFirst().boxes());
        assertTrue(stock.available(front).isEmpty());
        var attacker=c.units().stream().filter(u->!u.human() && u.z()>4000).findFirst().orElseThrow();
        var raid=List.of(new Campaign.Presence(attacker.id(),508,750,20));
        // Cover the mill during the counterattack so there is no competing immediate rescue task.
        var mill=at(7);
        for(int i=0;i<1300;i++) {
            if(i%20==0)for(var f:c.units())
                if(!f.human() && Math.hypot(f.x()-mill.x(),f.z()-mill.z())<25)c.killed(f.id());
            c.tick(List.of(mill),raid);
        }
        c=Campaign.load(c.save());
        assertEquals("mob",c.objectives().get(4).owner());
        assertEquals(4,c.defence().index());
        assertFalse(c.ready("mill"));
        for(int i=0;i<4000 && c.withdrawal().active();i++)c.tick(BASE,List.of());
        c=Campaign.load(c.save());
        assertEquals(rear+16,c.logistics().available(0).get(Depot.Item.TIMBER));
        assertTrue(c.council().stream().anyMatch(row->row.contains("Склад №0 · 1 ящ.")));
        assertTrue(c.logistics().withdraw(0,load));
    }
    private static Campaign.Convoy evacuation(Campaign c) {
        var waves=c.convoys().stream().filter(t->!t.human() && t.cargo().startsWith("Вывоз")).toList();
        assertEquals(1,waves.size(),c.enemyLogistics());
        return waves.getFirst();
    }

    @Test void priorityCargoLeavesOnceAndInterceptionDoesNotSupplyEitherSide() {
        var c=approach();
        int shells=c.enemyShells();
        int stock=c.logistics().available(0).getOrDefault(Depot.Item.SHELLS,0);
        hold(c,500);
        var trip=evacuation(c);
        assertTrue(trip.cargo().contains("Снаряды"));
        assertTrue(trip.boxes()>0);
        var intact=Campaign.load(c.save());
        c.destroyConvoy(trip.id());
        c=Campaign.load(c.save());
        c.destroyConvoy(trip.id());
        hold(c,3000);
        hold(intact,3000);
        assertEquals(shells,c.enemyShells());
        assertTrue(intact.enemyShells()>shells);
        assertEquals(stock,c.logistics().available(0).getOrDefault(Depot.Item.SHELLS,0));
        assertTrue(c.convoys().stream().noneMatch(t->t.cargo().startsWith("Вывоз")));
        assertTrue(c.wrecks().stream().anyMatch(w->w.id()==trip.id()));
        assertEquals("human",c.objectives().get(25).owner());
        assertEquals(LINE.size(),c.gains(true));
    }

    @Test void fireAtTheLargeSawmillCostsARealRepairShiftAndDoesNotStopTheVillageMill() {
        var c=approach();
        var party=List.of(at(4),at(7),at(10));
        hold(c,1920,party);
        assertTrue(c.ready("largeSawmill"));
        var site=MAP.point("largeSawmill");
        var intact=Campaign.load(c.save());
        assertTrue(FacilityBook.order(intact,MAP,"largeSawmill",true,"LUMBER",4,0,1,1).contains("4/4"));
        c.commanders("unit4","unit7");
        c.shell(site.x(),site.z(),Set.of(),true,10,6);
        hold(c,120,party);
        assertFalse(c.ready("largeSawmill"));
        assertTrue(c.ready("sawmill"));
        assertTrue(c.plantLock("largeSawmill").contains("Снабжение"));
        assertEquals(60,c.millRepair().seconds());
        var quote=c.millRepair();
        int reserve=c.reserve();
        c.repairMill("unit10",quote.revision(),false);
        assertEquals(reserve,c.reserve());
        c.shell(site.x(),site.z(),Set.of(),false,15,6);
        assertEquals(90,c.millRepair().seconds());
        assertTrue(c.repairMill("unit4",quote.revision(),false).contains("недоступна"));
        var revised=c.millRepair();
        assertTrue(Campaign.load(c.save()).repairMill("unit10",revised.revision(),true).startsWith("Начат ремонт"));
        assertTrue(c.repairMill("unit7",revised.revision(),false).startsWith("Начат ремонт"));
        c.repairMill("unit7",revised.revision(),false);
        assertEquals(reserve-1,c.reserve());
        hold(c,300,party);
        c=Campaign.load(c.save());
        assertEquals(75,c.millRepair().seconds());
        assertTrue(c.millRepair().working());
        hold(c,1500,party);
        assertNull(c.millRepair());
        assertEquals(reserve,c.reserve());
        assertTrue(c.ready("largeSawmill"));
        assertTrue(FacilityBook.order(c,MAP,"largeSawmill",true,"LUMBER",4,0,1,1).contains("4/4"));
        assertEquals("largeSawmill",Campaign.load(c.save()).logistics().location(Depot.Recipe.LUMBER));
    }

    @Test void damagedCapturedPlantNeedsInspectionSupplyAndActualWorkers() {
        var c=approach();
        hold(c,1900);
        assertTrue(c.council().stream().anyMatch(row->row.contains("Передышка")));
        assertFalse(c.ready("siege"));
        assertTrue(c.plantLock("siege").contains("inspect"));
        assertEquals("Нет доступа к производству",FacilityBook.order(c,MAP,"siege",true,"ARROWS",4,0,1,1));
        var site=MAP.point("siege");
        c.shell(site.x(),site.z(),Set.of(),true,10,6);
        var flag=MAP.flags().get(25);
        c.inspect("engineer",flag.x(),flag.z());
        hold(c,300);
        c=Campaign.load(c.save());
        assertTrue(c.plantLock("siege").contains("Ремонт"));
        hold(c,1200);
        assertTrue(c.ready("siege"));
        int reserve=c.reserve();
        var stock=c.logistics().available(0);
        assertTrue(FacilityBook.order(c,MAP,"siege",true,"ARROWS",4,0,1,1).contains("4/4"));
        assertEquals(reserve-4,c.reserve());
        hold(c,20);
        c=Campaign.load(c.save());
        assertEquals("siege",c.logistics().location(Depot.Recipe.ARROWS));
        assertEquals(stock.get(Depot.Item.TIMBER)-16,c.logistics().available(0).get(Depot.Item.TIMBER));
        assertTrue(c.logistics().progress(Depot.Recipe.ARROWS).reserved());
        c.bridge(false);
        assertFalse(c.ready("siege"));
        assertEquals(16,c.defence().index());
        var left=c.logistics().progress(Depot.Recipe.ARROWS).left();
        hold(c,80);
        assertEquals(left,c.logistics().progress(Depot.Recipe.ARROWS).left());
        c.bridge(true);
        assertTrue(c.ready("siege"));
        assertNull(c.defence());
        hold(c,40);
        assertEquals(left-2,c.logistics().progress(Depot.Recipe.ARROWS).left());
    }
    @Test void aGarrisonCallsForOneCounterattackAndReleasesItWhenSafe() {
        var c=approach();
        var enemy=c.units().stream().filter(f->!f.human()).findFirst().orElseThrow();
        var f=MAP.flags().get(1);
        var visible=List.of(new Campaign.Presence(enemy.id(),f.x(),f.z(),20));
        c.tick(BASE,visible);
        assertEquals(1,c.defence().index());
        c.tick(BASE,List.of(new Campaign.Presence(enemy.id(),500,4800,20)));
        assertNull(c.defence());
    }
    @Test void zeroReserveOffersARealShiftAndDoesNotEndTheCampaign() {
        var c=approach();
        c.workforce("FARM",6);
        assertTrue(c.hireWorkers(c.reserve()));
        c.tick(BASE,List.of());
        assertEquals(0,c.reserve());
        assertFalse(c.finished());
        assertTrue(c.council().stream().anyMatch(row->row.contains("смену")));
        c.workforce("FARM",0);
        assertEquals(6,c.reserve());
        assertTrue(c.council().stream().noneMatch(row->row.contains("смену")));
    }
    @Test void theHamletCrewAndTwoPatientsAreCountedExactlyOnceAcrossSaves() {
        var c=Campaign.start("long",1,6,7);
        int reserve=c.reserve();
        assertFalse(c.hamletCrew(false));
        assertTrue(c.hamletCrew(true));
        assertFalse(c.hamletCrew(true));
        assertEquals(reserve-1,c.reserve());
        assertFalse(c.hamletPatient(-1));
        assertTrue(c.hamletPatient(0));
        assertFalse(c.hamletPatient(2));
        c=Campaign.load(c.save());
        assertFalse(c.hamletPatient(0));
        assertTrue(c.hamletPatient(1));
        assertEquals(2,c.rescue().wounded());
        assertTrue(c.hamletCrew(false));
        assertFalse(c.hamletCrew(false));
        assertEquals(reserve,c.reserve());
        c.tick(BASE,List.of());
        c=Campaign.load(c.save());
        for(int i=0;i<1200;i++)c.tick(BASE,List.of());
        assertEquals(2,c.rescue().saved());
        assertEquals(reserve+2,c.reserve());
        c=Campaign.load(c.save());
        assertFalse(c.hamletPatient(1));
        assertEquals(0,c.rescue().wounded());
    }
}

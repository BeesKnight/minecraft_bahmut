package ru.lastbahmut.medical;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;

import static org.junit.jupiter.api.Assertions.*;

class HospitalSupplyTest {
    private final BattleMap map=BattleMap.load("blitz");
    private final BattleMap.Point ward=map.point("hospital");
    private final Depot depot=new Depot(Profile.BLITZ,6,1);
    private final Army army=new Army();
    private final Rescue rescue=new Rescue();
    private final List<String> messages=new ArrayList<>();
    private final Logistics stores;
    private long time;

    HospitalSupplyTest(){
        var front=new Front(true,map.point("bridge").z());
        for(var flag:map.flags())front.addFlag(flag.x(),flag.z(),Front.HUMAN);
        front.supply();
        var traffic=new Convoys(6);
        traffic.attach(front,true);
        stores=traffic.logistics(map,depot);
    }

    private void run(int n){
        while(n-->0)rescue.tick(++time,map,true,true,army,depot,stores,messages::add);
    }
    private void dispatch(){
        army.onLoss(f->rescue.down(f,time,messages::add));
        var s=army.form("owner",2,250,104,true);
        long id=s.members.getFirst();
        army.kill(id,time,messages::add);
        run(105);
        rescue.request(id,time,map,true,depot,messages::add);
    }
    private int stock(int distance,int n){
        int id=stores.create(ward.x()-distance,ward.z(),30);
        assertTrue(id>0);
        assertTrue(stores.deposit(id,Map.of(Item.BANDAGE,n)));
        return id;
    }

    @Test void preferNearestUnreservedBandageWithinRadiusThenTakeTwoMaterials(){
        int near=stock(12,2),limit=stock(24,1),outside=stock(32,3);
        int start=depot.get(Item.MATERIAL);
        assertTrue(stores.reserve(near,Map.of(Item.BANDAGE,1)));
        assertEquals(Rescue.Supply.BANDAGE,Rescue.payForBed(ward,stores));
        assertEquals(1,stores.store(near).goods().get(Item.BANDAGE));
        assertEquals(Rescue.Supply.BANDAGE,Rescue.payForBed(ward,stores));
        assertEquals(0,stores.store(limit).goods().get(Item.BANDAGE));
        assertEquals(start,depot.get(Item.MATERIAL));
        assertEquals(Rescue.Supply.MATERIAL,Rescue.payForBed(ward,stores));
        assertEquals(start-2,depot.get(Item.MATERIAL));
        assertEquals(3,stores.store(outside).goods().get(Item.BANDAGE));
        assertTrue(stores.close(0,1));
        assertEquals(Rescue.Supply.MISSING,Rescue.payForBed(ward,stores));
        assertEquals(start-2,stores.store(0).goods().get(Item.MATERIAL));
    }

    @Test void shortageDoesNotSpendSingleMaterialOrReserveBedAndDeliveryUnlocksAdmission(){
        dispatch();
        assertTrue(depot.spend(Item.MATERIAL,depot.get(Item.MATERIAL)-1));
        run(800);
        assertEquals(Rescue.Phase.QUEUED,rescue.patients().getFirst().phase());
        assertEquals(-1,rescue.patients().getFirst().bed());
        assertEquals(1,messages.stream().filter(s->s.contains(Rescue.SHORTAGE)).count());
        int id=stock(12,2);
        run(1);
        assertEquals(Rescue.Phase.IN_BED,rescue.patients().getFirst().phase());
        run(1200);
        assertEquals(1,rescue.saved());
        assertEquals(1,stores.store(id).goods().get(Item.BANDAGE));
        assertEquals(1,depot.get(Item.MATERIAL));
    }

    @Test void allBedsOccupiedMeansNoChargeUntilLastTick(){
        dispatch();
        int id=stock(10,1);
        rescue.playerBeds(Set.of("hospital/0","hospital/1","hospital/2","hospital/3","hospital/4","hospital/5"));
        long deadline=rescue.patients().getFirst().deadline();
        run((int)(deadline-time)-1);
        assertEquals(Rescue.Phase.QUEUED,rescue.patients().getFirst().phase());
        assertEquals(1,stores.store(id).goods().get(Item.BANDAGE));
        rescue.playerBeds(Set.of());
        run(1);
        assertEquals(Rescue.Phase.IN_BED,rescue.patients().getFirst().phase());
        assertEquals(0,stores.store(id).goods().get(Item.BANDAGE));
    }

    @Test void sharedWardCannotReuseTheBandageJustPaidByAPlayer(){
        dispatch();
        int id=stock(15,1);
        assertTrue(depot.spend(Item.MATERIAL,depot.get(Item.MATERIAL)));
        assertEquals(Rescue.Supply.BANDAGE,Rescue.payForBed(ward,stores));
        rescue.playerBeds(Set.of("hospital/0"));
        run(700);
        assertEquals(0,stores.store(id).goods().get(Item.BANDAGE));
        assertEquals(Rescue.Phase.QUEUED,rescue.patients().getFirst().phase());
        assertTrue(stores.deposit(id,Map.of(Item.BANDAGE,1)));
        assertTrue(stores.close(id,0));
        run(10);
        assertEquals(1,stores.store(id).goods().get(Item.BANDAGE));
        assertTrue(stores.reopen(id));
        run(1);
        assertEquals(1,rescue.patients().getFirst().bed());
        assertEquals(0,stores.store(id).goods().get(Item.BANDAGE));
    }

    @Test void ambulanceReroutesWhenMainWardClosesAndUsesOneOfTwoFieldBeds(){
        assertTrue(stores.deposit(1,Map.of(Item.BANDAGE,4,Item.MATERIAL,8)));
        rescue.ward("1",stores,map);
        assertEquals(1,rescue.field().store());
        assertEquals(0,stores.store(1).goods().get(Item.MATERIAL));
        assertEquals(2,stores.store(1).goods().get(Item.BANDAGE));
        rescue.ward("1",stores,map);
        rescue.playerBeds(Set.of("field/0"));
        assertEquals(1,rescue.freeFieldBeds(0));
        dispatch();
        for(int i=0;i<800;i++)rescue.tick(++time,map,true,false,army,depot,stores,messages::add);
        var p=rescue.patients().getFirst();
        assertEquals(Rescue.Phase.IN_BED,p.phase());
        assertEquals(7,p.bed());
        assertEquals(0,rescue.freeFieldBeds(time));
        assertEquals(1,stores.store(1).goods().get(Item.BANDAGE));
        rescue.validate(map,army,time);
        assertTrue(stores.close(1,0));
        assertFalse(rescue.fieldOpen(stores));
        run(1200);
        assertEquals(1,rescue.saved());
    }

    @Test void deploymentAndChoiceRespectStockControlAndOccupiedBeds(){
        assertTrue(stores.deposit(1,Map.of(Item.BANDAGE,1,Item.MATERIAL,8)));
        rescue.ward("1",stores,map);
        assertNull(rescue.field());
        assertEquals(8,stores.store(1).goods().get(Item.MATERIAL));
        assertTrue(stores.deposit(1,Map.of(Item.BANDAGE,2)));
        rescue.ward("1",stores,map);
        assertFalse(rescue.useField(true,stores,map,time));
        rescue.ward("field",stores,map);
        assertTrue(rescue.useField(true,stores,map,time));
        rescue.playerBeds(Set.of("field/0","field/1"));
        assertFalse(rescue.useField(true,stores,map,time));
        rescue.playerBeds(Set.of());
        assertEquals(Rescue.Supply.BANDAGE,rescue.payField(stores));
        assertFalse(rescue.useField(true,stores,map,time));
        assertEquals(Rescue.Supply.MISSING,rescue.payField(stores));
    }

    @Test void aTransferKeepsTheOriginalDeadlineAndCannotBeReversedByAReplay() {
        dispatch();
        rescue.playerBeds(Set.of("hospital/0","hospital/1","hospital/2","hospital/3","hospital/4","hospital/5"));
        run(900);
        var patient=rescue.patients().getFirst();
        assertTrue(rescue.queued(patient.id()));
        int reserve=depot.reserve();
        rescue.transfer(patient.id(),time,map,true,stores,depot,messages::add);
        assertEquals(reserve,depot.reserve());
        assertTrue(stores.deposit(1,Map.of(Item.BANDAGE,4,Item.MATERIAL,8)));
        rescue.ward("1",stores,map);
        rescue.transfer(patient.id(),time,map,true,stores,depot,messages::add);
        rescue.transfer(patient.id(),time,map,true,stores,depot,messages::add);
        assertEquals(reserve-3,depot.reserve());
        assertEquals(1,rescue.wagons().size());
        assertEquals(patient.deadline(),rescue.patients().getFirst().deadline());
        rescue.playerBeds(Set.of("field/0","field/1"));
        run(1400);
        assertEquals(reserve,depot.reserve());
        assertTrue(rescue.queued(patient.id()));
        assertTrue(rescue.careStatus(patient.id(),time).field());
        assertEquals(patient.deadline(),rescue.patients().getFirst().deadline());
        rescue.transfer(patient.id(),time,map,true,stores,depot,messages::add);
        assertEquals(reserve,depot.reserve());
        assertEquals(0,rescue.staff());
        rescue.playerBeds(Set.of());
        run(1);
        assertEquals(6,rescue.patients().getFirst().bed());
        assertEquals(1,stores.store(1).goods().get(Item.BANDAGE));
        run(1200);
        assertEquals(1,rescue.saved());
    }
}

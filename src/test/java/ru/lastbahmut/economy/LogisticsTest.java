package ru.lastbahmut.economy;

import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Chronicle;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.economy.Logistics.Mode;
import ru.lastbahmut.economy.Logistics.Path;
import ru.lastbahmut.economy.Logistics.Shipment;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;

import static org.junit.jupiter.api.Assertions.*;

class LogisticsTest {
    private final BattleMap map=BattleMap.load("blitz");
    private final Army army=new Army();
    private final Depot depot=new Depot(Profile.LONG,6,1);
    private final Convoys traffic=new Convoys(6);
    private final Logistics network=traffic.logistics(map,depot);
    private final List<String> events=new ArrayList<>();
    private long time;
    private void run(int ticks) {
        while (ticks-->0) traffic.tick(++time,map,depot,army,6,s->true,events::add);
    }
    private int stock(int id,Item item) { return network.store(id).goods().getOrDefault(item,0); }
    private int order(Mode mode,int source,int target,int quantity,Transport type) {
        return network.order(mode,source,target,Item.ARROWS,quantity,quantity,2,type,0,Path.AUTO,null,60,"");
    }
    private static void run(Campaign c,int ticks) {
        var online=List.of(new Campaign.Player("clerk",250.5,50.5,true));
        while (ticks-->0) c.tick(online,List.of());
    }

    @Test void stockPolicyPreservesTheUnderlyingRequestsAndSavedChoice() {
        assertTrue(network.deposit(1,Map.of(Item.ARROWS,124)));
        assertTrue(network.order(Mode.REQUEST,-1,1,Item.ARROWS,64,128,3,null,0,Path.AUTO,null,60,"")>0);
        assertEquals(0,network.orders().getFirst().need());
        network.policy(Freight.Policy.DEFEND);
        assertEquals(4,network.orders().getFirst().need());
        assertEquals(2,network.orders().getFirst().priority());
        network.policy(Freight.Policy.ASSAULT);
        assertEquals(0,network.orders().getFirst().need());
        assertEquals(3,network.orders().getFirst().priority());
        assertEquals(64,network.orders().getFirst().minimum());
        network.policy(Freight.Policy.DEFEND);
        run(300);
        assertEquals(4,network.incoming(1,Item.ARROWS));
        assertEquals(0,network.orders().getFirst().need());
        assertEquals(1,network.orders().size());
        var c=Campaign.start("long",1,6,42);
        c.logistics().policy(Freight.Policy.WITHDRAW);
        assertEquals(Freight.Policy.WITHDRAW,Campaign.load(c.save()).logistics().policy());
    }

    @Test void unloadingWaitsForWorkAndLossCancelsTheSamePhysicalDelivery() {
        var requests=new ArrayList<Long>();
        var cancelled=new ArrayList<Long>();
        network.unloading((trip,store,boxes)->{
            assertEquals(1,store);
            assertEquals(1,boxes);
            requests.add(trip);
            return false;
        },cancelled::add);
        assertTrue(order(Mode.ONCE,0,1,128,Transport.WAGON)>0);
        run(900);
        long trip=network.trips().getFirst().id();
        assertTrue(requests.size()>1);
        assertTrue(requests.stream().allMatch(id->id==trip));
        assertEquals(0,stock(1,Item.ARROWS));
        assertNull(network.lastReceipt());
        assertEquals(128,network.incoming(1,Item.ARROWS));
        traffic.destroy(trip,depot,events::add);
        traffic.destroy(trip,depot,events::add);
        assertEquals(List.of(trip),cancelled);
        assertEquals(0,network.incoming(1,Item.ARROWS));
        network.unloading((id,store,boxes)->true,cancelled::add);
        run(1500);
        assertEquals(128,stock(1,Item.ARROWS));
        assertEquals(0,network.incoming(1,Item.ARROWS));
        assertEquals(1,traffic.arrivals());
        var receipt=network.lastReceipt();
        assertEquals(1,receipt.id());
        assertNotEquals(trip,receipt.trip());
        assertEquals(1,receipt.destination());
        assertEquals(1,receipt.boxes());
        assertEquals(List.of(receipt),network.receiptsAfter(0));
        assertTrue(network.receiptsAfter(receipt.id()).isEmpty());
        traffic.validate(map,depot,true);
    }

    @Test void lastShipmentFollowsExplicitUrgencyAndIdentifiesTheDelayedRequest() {
        network.policy(Freight.Policy.ASSAULT);
        assertTrue(network.deposit(2,Map.of(Item.SHELLS,6)));
        int fresh=network.create(220,119,30);
        int low=network.order(Mode.REQUEST,2,1,Item.SHELLS,6,6,3,null,0,Path.AUTO,null,60,"");
        int high=network.order(Mode.REQUEST,2,fresh,Item.SHELLS,6,6,3,null,0,Path.AUTO,null,60,"");
        assertTrue(network.manage(high,"urgent"));
        assertTrue(network.manage(low,"ford"));
        assertFalse(network.manage(low,"wrong"));
        run(300);
        assertEquals(6,network.incoming(fresh,Item.SHELLS));
        assertEquals(0,network.incoming(1,Item.SHELLS));
        var delayed=network.orders().stream().filter(o->o.id()==low).findFirst().orElseThrow();
        assertEquals(Path.FORD,delayed.path());
        assertTrue(delayed.status().contains("№"+fresh),delayed::status);
    }

    @Test void allSixSizesPartialCratesAndAtomicReservations() {
        assertEquals(1000,network.store(0).slots());
        assertEquals(300,network.store(1).slots());
        assertEquals(8,network.store(2).slots());
        for (int n:List.of(2,30,100)) {
            int id=network.create(99+n,123,n);
            assertTrue(id>2);
            assertTrue(network.deposit(id,Map.of(Item.SHELLS,n*6-1)));
            assertFalse(network.deposit(id,Map.of(Item.ARROWS,1)));
            assertTrue(network.deposit(id,Map.of(Item.SHELLS,1)));
            assertFalse(network.deposit(id,Map.of(Item.SHELLS,1)));
            assertTrue(network.reserve(id,Map.of(Item.SHELLS,3)));
            assertEquals(6*n,stock(id,Item.SHELLS));
            assertEquals(6*n-3,network.available(id).get(Item.SHELLS));
            assertFalse(network.withdraw(id,Map.of(Item.SHELLS,1,Item.FOOD,1)));
            assertFalse(network.withdraw(id,Map.of(Item.SHELLS,6*n-2)));
            assertTrue(network.close(id,0));
            assertFalse(network.close(0,id));
            network.release(id,Map.of(Item.SHELLS,3));
            assertTrue(network.withdraw(id,Map.of(Item.SHELLS,6*n)));
            assertTrue(network.reopen(id));
        }
        int before=depot.get(Item.MATERIAL);
        assertTrue(network.reserve(0,Map.of(Item.MATERIAL,before-1)));
        assertFalse(depot.fund(2,0));
        assertTrue(depot.fund(1,0));
        network.release(0,Map.of(Item.MATERIAL,before-1));
        assertEquals(before-1,depot.get(Item.MATERIAL));
        traffic.validate(map,depot,true);
    }

    @Test void engineeringPickupCannotSpendAClosedOrPartiallyReservedBill() {
        var bill=Map.of(Item.MATERIAL,12,Item.REINFORCED,3);
        assertTrue(network.reserve(0,bill));
        var stock=network.store(0).goods();
        var available=network.available(0);
        assertFalse(network.issue(0,Map.of(Item.MATERIAL,12,Item.REINFORCED,4)));
        assertEquals(stock,network.store(0).goods());
        assertEquals(available,network.available(0));
        assertTrue(network.close(0,1));
        assertFalse(network.issue(0,bill));
        assertFalse(network.withdraw(0,bill));
        assertFalse(network.reserve(0,bill));
        assertTrue(network.evacuate(0,bill));
        assertFalse(network.evacuate(0,bill));
        assertTrue(network.reserveEvacuation(0,bill));
        network.release(0,bill);
        assertTrue(network.reopen(0));
        assertFalse(network.reserveEvacuation(0,bill));
        assertEquals(available,network.available(0));
        assertEquals(stock.get(Item.MATERIAL)-12,depot.get(Item.MATERIAL));
        assertEquals(stock.get(Item.REINFORCED)-3,depot.get(Item.REINFORCED));
        traffic.validate(map,depot,true);
    }

    @Test void manualShiftCannotConsumeProtectedMaterialsAndOnlyPaysOnceAfterReplenishment() {
        assertTrue(depot.opening(0,0,0,1,1,20));
        assertTrue(depot.spend(Item.MATERIAL,depot.get(Item.MATERIAL)-20));
        assertTrue(network.production(Recipe.REINFORCED,4,0,1,1));
        int iron=depot.get(Item.IRON);
        depot.second(0,site->true);
        assertFalse(network.progress(Recipe.REINFORCED).reserved());
        assertEquals(iron,depot.get(Item.IRON));
        assertEquals(20,depot.get(Item.MATERIAL));
        assertTrue(network.deposit(0,Map.of(Item.MATERIAL,20)));
        depot.second(0,site->true);
        assertTrue(network.progress(Recipe.REINFORCED).reserved());
        assertEquals(iron-10,depot.get(Item.IRON));
        assertEquals(20,depot.get(Item.MATERIAL));
        depot.second(0,site->true);
        assertEquals(iron-10,depot.get(Item.IRON));
    }

    @Test void reattachingTheSameFieldStoreCannotCreditItsBuildingStockAgain() {
        int id=network.field(7,163,120,30,true,8,2,158,120);
        assertTrue(network.withdraw(id,Map.of(Item.MATERIAL,3)));
        assertEquals(id,network.field(7,163,120,30,false,8,2,158,120));
        assertFalse(network.open(id));
        assertEquals(id,network.field(7,163,120,30,true,8,2,158,120));
        assertEquals(5,stock(id,Item.MATERIAL));
        assertEquals(2,stock(id,Item.REINFORCED));
        assertThrows(IllegalStateException.class,()->network.field(7,163,120,30,true,0,0,159,120));
    }

    @Test void disruptedPickupRetainsItsCargoAndCrewUntilTheFlagIsSafe() {
        var front=new ru.lastbahmut.front.Front(true,map);
        for(var flag:map.flags())front.addFlag(flag.x(),flag.z(),1);
        front.supply();
        traffic.attach(front,true);
        traffic.logistics(map,depot);
        int stock=depot.get(Item.ARROWS);
        assertTrue(order(Mode.ONCE,0,1,128,Transport.WAGON)>0);
        run(20);
        long trip=network.trips().getFirst().id();
        assertFalse(network.carrying(trip));
        var source=network.store(0);
        var flag=front.flag(front.slot(source.x(),source.z()));
        front.present(flag.x,flag.z,true,true);
        front.present(flag.x,flag.z,false,true);
        front.advance(21,events::add);
        assertTrue(flag.disputed());
        assertFalse(network.supplied(0));
        run(100);
        assertEquals(trip,network.trips().getFirst().id());
        assertEquals(1,depot.drivers());
        assertEquals(stock,stock(0,Item.ARROWS));
        assertEquals(128,network.incoming(1,Item.ARROWS));
        front.advance(121,events::add);
        assertTrue(network.supplied(0));
        run(30);
        assertTrue(network.carrying(trip));
        run(1200);
        assertFalse(network.carrying(trip));
        assertEquals(stock-128,stock(0,Item.ARROWS));
        assertEquals(128,stock(1,Item.ARROWS));
        assertEquals(0,depot.drivers());
        assertEquals(1,network.receiptsAfter(0).size());
        traffic.validate(map,depot,true);
    }

    @Test void confirmedStockMeans644ArrowsInSixBoxesAndNeverDoubleShipment() {
        assertTrue(network.deposit(1,Map.of(Item.ARROWS,124)));
        assertTrue(order(Mode.ONCE,0,1,256,Transport.PORTER)>0);
        run(20);
        assertEquals(256,network.incoming(1,Item.ARROWS));
        int id=order(Mode.REQUEST,-1,1,1024,Transport.WAGON);
        assertEquals(644,network.orders().stream().filter(o->o.id()==id).findFirst().orElseThrow().need());
        assertTrue(order(Mode.REQUEST,-1,1,1024,Transport.WAGON)<0);
        run(280);
        assertEquals(900,network.incoming(1,Item.ARROWS));
        assertEquals(6,network.trips().stream().filter(t->t.type()==Transport.WAGON).findFirst().orElseThrow().boxes());
        run(4500);
        assertEquals(1024,stock(1,Item.ARROWS));
        assertEquals(0,network.incoming(1,Item.ARROWS));
        assertEquals(0,depot.drivers());
    }

    @Test void priorityWinsAndDestroyingAnUnloadedVehicleReleasesTheReservation() {
        assertTrue(network.deposit(2,Map.of(Item.SHELLS,6)));
        int low=network.order(Mode.REQUEST,2,1,Item.SHELLS,6,6,5,null,0,Path.AUTO,null,60,"");
        int fresh=network.create(220,119,30);
        int high=network.order(Mode.REQUEST,2,fresh,Item.SHELLS,6,6,1,null,0,Path.AUTO,null,60,"");
        assertTrue(high>low);
        run(300);
        assertEquals(6,network.incoming(fresh,Item.SHELLS));
        assertEquals(0,network.incoming(1,Item.SHELLS));
        assertEquals(6,stock(2,Item.SHELLS));
        assertFalse(network.withdraw(2,Map.of(Item.SHELLS,1)));
        traffic.destroy(traffic.view().getFirst().id(),depot,events::add);
        assertTrue(traffic.wrecks().isEmpty());
        assertTrue(network.manage(high,"cancel"));
        run(300);
        assertEquals(6,network.incoming(1,Item.SHELLS));
        assertEquals(1,depot.lostDrivers());
    }

    @Test void losingLoadedWagonReopensOrderAndLeavesOneRecoverableManifest() {
        assertTrue(order(Mode.REQUEST,0,1,128,Transport.WAGON)>0);
        run(350);
        long id=traffic.view().getFirst().id();
        traffic.destroy(id,depot,events::add);
        traffic.destroy(id,depot,events::add);
        assertEquals(1,traffic.wrecks().size());
        assertTrue(traffic.wrecks().getFirst().cargo().contains("64"));
        assertEquals(128,network.orders().getFirst().need());
        run(1500);
        assertEquals(128,stock(1,Item.ARROWS));
        assertEquals(1,traffic.lost(true));
        traffic.validate(map,depot,true);
    }

    @ParameterizedTest @EnumSource(value=Transport.class,names="TRAIN",mode=EnumSource.Mode.EXCLUDE)
    void everyBaseTransportRunsTheReturnLegAndReleasesItsCrew(Transport vehicle) {
        assertTrue(network.deposit(1,Map.of(Item.REPAIR,2)));
        int staff=depot.reserve(),repair=depot.get(Item.REPAIR);
        assertTrue(network.order(Mode.ONCE,0,1,Item.FOOD,30,30,1,vehicle,1,Path.AUTO,Item.REPAIR,60,"")>0);
        run(20);
        int crew=vehicle==Transport.HEAVY_WAGON?3:2;
        assertEquals(staff-crew,depot.reserve());
        assertEquals(vehicle,network.trips().getFirst().type());
        run(3000);
        assertEquals(staff,depot.reserve());
        assertEquals(30,stock(1,Item.FOOD));
        assertEquals(repair+2,depot.get(Item.REPAIR));
        assertEquals(0,stock(1,Item.REPAIR));
        assertTrue(network.trips().isEmpty());
        traffic.validate(map,depot,true);
    }

    @Test void controlledConvoyWaitsForItsGuideAndCanBeDivertedOrRecalled() {
        var log=new Chronicle();
        var service=new Chronicle.Contribution();
        log.bind(key->service);
        network.chronicle(log);
        assertTrue(network.order(Mode.ONCE,0,1,Item.IRON,16,16,2,Transport.WAGON,0,Path.AUTO,null,60,"clerk")>0);
        run(200);
        var v=network.trips().getFirst();
        assertEquals(map.spawn(true).z(),v.z());
        traffic.witnesses(List.of(new Campaign.Player("clerk",250.5,65,true)),null);
        run(60);
        assertTrue(network.trips().getFirst().z()>v.z());
        assertTrue(network.control(v.id(),"pause",-1));
        int z=network.trips().getFirst().z();
        run(60);
        assertEquals(z,network.trips().getFirst().z());
        assertTrue(network.manage(1,"cancel"));
        assertTrue(network.control(v.id(),"auto",-1));
        assertTrue(network.close(1,2));
        run(1900);
        assertEquals(16,stock(2,Item.IRON));
        assertEquals(0,stock(1,Item.IRON));
        assertEquals(0,depot.drivers());
        assertTrue(service.report().isEmpty());
        assertNull(log.first(Chronicle.Kind.FREIGHT));
    }

    @Test void guideEarnsOneReceiptOnlyWhenGoodsActuallyReachTheStore() {
        var log=new Chronicle();
        var driver=new Chronicle.Contribution();
        log.bind(key->"driver".equals(key)?driver:null);
        network.chronicle(log);
        int target=network.create(250,109,30);
        assertTrue(network.order(Mode.ONCE,0,target,Item.FOOD,30,30,2,Transport.WAGON,0,Path.AUTO,null,60,"driver")>0);
        run(200);
        assertTrue(driver.report().isEmpty());
        for(int tick=0;tick<800 && stock(target,Item.FOOD)==0;tick++) {
            var wagon=network.trips().getFirst();
            traffic.witnesses(List.of(new Campaign.Player("driver",250.5,Math.min(109.5,wagon.z()+10),true)),null);
            run(1);
        }
        assertEquals(30,stock(target,Item.FOOD));
        assertEquals(time,log.first(Chronicle.Kind.FREIGHT).tick());
        run(2000);
        driver.validate();
        assertEquals(1,driver.report().size());
        assertTrue(driver.report().getFirst().contains("возницу 1"));
    }

    @Test void anInterceptedLoadCrossingTheBridgeDoesNotRefillTheBatteryAndFordCanReplaceIt() {
        var log=new Chronicle();
        network.chronicle(log);
        int south=network.create(250,460,100);
        assertTrue(network.deposit(1,Map.of(Item.SHELLS,60)));
        assertTrue(network.order(Mode.REQUEST,-1,south,Item.SHELLS,60,60,1,Transport.WAGON,0,Path.AUTO,null,60,"")>0);
        for (int i=0;i<5000 && traffic.view().stream().noneMatch(t->Math.abs(t.z()-330)<2);i++) run(1);
        assertFalse(traffic.view().isEmpty());
        traffic.bridge(map,depot,false,events::add);
        assertEquals(1,traffic.lost(true));
        assertEquals(0,stock(south,Item.SHELLS));
        assertNull(log.first(Chronicle.Kind.FORD));
        assertEquals(60,network.orders().getFirst().need());
        assertTrue(network.deposit(2,Map.of(Item.SHELLS,48)));
        run(5400);
        assertEquals(60,stock(south,Item.SHELLS));
        assertTrue(log.first(Chronicle.Kind.FORD).text().contains("№"+south));
        assertEquals(0,network.incoming(south,Item.SHELLS));
        traffic.validate(map,depot,false);
    }

    @Test void shipmentMixIsFrozenAtEntryAndFrontBonusCannotStack() {
        int original=Logistics.slots(Depot.supplies(6));
        for (int n=1;n<=12;n++) for (var option:Shipment.values())
            assertEquals(Logistics.slots(Depot.supplies(n)),Logistics.slots(Logistics.supplies(option,n)));
        network.shipment(Shipment.FOOD);
        network.frontNews(true,99);
        network.frontNews(true,99);
        int food=depot.get(Item.FOOD);
        assertEquals(original+1,Logistics.slots(network.nextSupplies()));
        var expected=network.nextSupplies();
        traffic.reinforcement(map,6);
        assertFalse(network.bonus());
        assertEquals(Shipment.MIXED,network.shipment());
        network.shipment(Shipment.SIEGE);
        run(220);
        assertEquals(food+expected.get(Item.FOOD),depot.get(Item.FOOD));
        assertEquals(1,depot.delivered());
        assertEquals(Shipment.SIEGE,network.shipment());
    }

    @Test void limitedShiftReservesOutputAndDeliversOnlyToItsRecipient() {
        int id=network.create(125,110,2),workers=depot.reserve();
        assertTrue(network.deposit(0,Map.of(Item.CLOTH,16)));
        assertTrue(network.production(Recipe.BANDAGE,2,id,1,1));
        for (int i=0;i<599;i++) depot.second(0,s->true,true);
        assertEquals(0,network.space(id,Item.ARROWS));
        assertEquals(0,depot.get(Item.CLOTH));
        depot.second(0,s->true,true);
        assertTrue(depot.waiting(Recipe.BANDAGE));
        assertEquals(workers,depot.reserve());
        traffic.dispatch(map,depot,army,s->true);
        run(1800);
        assertEquals(32,stock(id,Item.BANDAGE));
        assertEquals(1,network.shifts(s->true).get(Recipe.BANDAGE.ordinal()).completed());
        traffic.validate(map,depot,true);
    }

    @Test void unsignedSaveUpgradesAndMalformedManifestIsRejected() {
        var c=Campaign.start("blitz",1,6,11);
        var json=JsonParser.parseString(c.save()).getAsJsonObject();
        json.getAsJsonObject("traffic").remove("network");
        for (String id:List.of("BANDAGE","SHELLS","CHARGE","REPAIR","CLOTH","ARMOUR")) {
            json.getAsJsonObject("depot").getAsJsonObject("items").remove(id);
            json.getAsJsonObject("depot").getAsJsonObject("jobs").remove(id);
        }
        c=Campaign.load(json.toString());
        assertEquals(0,c.logistics().store(0).goods().get(Item.SHELLS));
        c.logistics().order(Mode.ONCE,0,1,Item.ARROWS,128,128,1,Transport.WAGON,0,Path.AUTO,null,60,"");
        run(c,20);
        var bad=JsonParser.parseString(c.save()).getAsJsonObject();
        bad.getAsJsonObject("traffic").getAsJsonObject("network").getAsJsonObject("freight")
            .getAsJsonObject("vehicles").getAsJsonObject("1").addProperty("count",65536);
        assertThrows(IllegalArgumentException.class,()->Campaign.load(bad.toString()));
    }

    @Test void resumeDuringLoadingAndDuringTravelWithActualTerrainAndConserveStock() {
        var c=Campaign.start("blitz",1,6,7);
        var l=c.logistics();
        l.appoint("clerk");
        l.order(Mode.ONCE,0,1,Item.ARROWS,128,128,1,Transport.WAGON,0,Path.AUTO,null,60,"");
        int supply=c.arrows(),staff=c.reserve();
        run(c,23);
        assertEquals(supply-128,c.arrows());
        assertEquals(supply,l.store(0).goods().get(Item.ARROWS));
        String snapshot=c.save();
        c=Campaign.load(snapshot);
        assertEquals(snapshot,c.save());
        run(c,60);
        assertEquals(supply-128,c.logistics().store(0).goods().get(Item.ARROWS));
        c=Campaign.load(c.save());
        assertEquals("clerk",c.logistics().officer());
        run(c,2100);
        assertEquals(staff,c.reserve());
        assertEquals(128,c.logistics().store(1).goods().get(Item.ARROWS));
        assertTrue(c.logistics().orders().isEmpty());
        assertEquals(c.save(),Campaign.load(c.save()).save());
    }

    @Test void withdrawalSurvivorsAreNotHalvedTwice() {
        network.wreck(220,95,Map.of(Item.ARROWS,19,Item.MATERIAL,50));
        assertEquals(1,traffic.wrecks().size());
        assertTrue(traffic.wrecks().getFirst().cargo().contains("19"));
        traffic.validate(map,depot,true);
    }

    @Test void cancellationBeforeDispatchUnbooksWithoutDebitingOrLosingCrew() {
        int before=depot.get(Item.ARROWS),crew=depot.reserve();
        int id=order(Mode.ONCE,0,1,100,Transport.HEAVY_WAGON);
        run(20);
        assertEquals(crew-2,depot.reserve());
        assertEquals(before-100,depot.get(Item.ARROWS));
        assertTrue(network.manage(id,"cancel"));
        assertFalse(network.manage(id,"cancel"));
        assertTrue(network.trips().isEmpty());
        assertEquals(crew,depot.reserve());
        assertEquals(before,depot.get(Item.ARROWS));
    }

    @Test void regularScheduleHonoursPauseAndShipmentLimit() {
        int id=order(Mode.REGULAR,0,1,30,Transport.WAGON);
        run(800);
        assertEquals(30,stock(1,Item.ARROWS));
        assertTrue(network.manage(id,"pause"));
        run(1200);
        assertEquals(30,stock(1,Item.ARROWS));
        assertTrue(network.manage(id,"resume"));
        run(800);
        assertEquals(60,stock(1,Item.ARROWS));
        assertTrue(network.manage(id,"cancel"));
        run(1200);
        assertEquals(60,stock(1,Item.ARROWS));
    }

    @Test void localBatteryNeverDrawsRemoteOrReservedCharges() {
        var s=network.store(1);
        assertFalse(network.takeNear(s.x(),s.z(),Item.SHELLS,1,24));
        assertTrue(network.deposit(1,Map.of(Item.SHELLS,6)));
        assertTrue(network.reserve(1,Map.of(Item.SHELLS,3)));
        assertEquals(3,network.accessibleBatch(s.x(),s.z(),Item.SHELLS,24));
        assertEquals(0,network.accessibleBatch(s.x(),s.z()+25,Item.SHELLS,24));
        assertFalse(network.takeNear(s.x(),s.z(),Item.SHELLS,4,24));
        assertTrue(network.takeNear(s.x(),s.z(),Item.SHELLS,3,24));
        assertEquals(3,stock(1,Item.SHELLS));
    }

    @Test void aFriendlyRampAcrossTheBoundaryCannotSupplyFromAnEnemyWarehouse() {
        var front=new ru.lastbahmut.front.Front(true,map.point("bridge").z());
        for (var point:map.flags()) front.addFlag(point.x(),point.z(),point.x()<160?-1:1);
        front.supply();
        traffic.attach(front,true);
        traffic.logistics(map,depot);
        int id=network.field(7,163,120,30,true,0,0,158,120);
        assertTrue(network.deposit(id,Map.of(Item.SHELLS,6)));
        assertFalse(network.open(id));
        assertFalse(network.supplied(id));
        assertFalse(network.takeNear(164,120,Item.SHELLS,1,24));
        assertFalse(network.reserve(id,Map.of(Item.SHELLS,1)));
        assertFalse(network.withdraw(id,Map.of(Item.SHELLS,1)));
        assertEquals(6,stock(id,Item.SHELLS));
        assertEquals(163,network.store(id).x());
        assertFalse(network.open(network.field(8,158,136,30,true,0,0,163,136)));
    }

    @Test void filledFortressWaitsForRoomBeforeCreditingReturns() {
        int free=1000-Logistics.slots(network.store(0).goods());
        assertTrue(network.deposit(0,Map.of(Item.CLOTH,free*50)));
        int kits=depot.get(Item.KIT);
        int n=(8-kits%8)%8;
        if (n>0) assertTrue(network.deposit(0,Map.of(Item.KIT,n)));
        depot.returnKit();
        assertEquals(kits+n,depot.get(Item.KIT));
        assertEquals(1,network.incoming(0,Item.KIT));
        assertTrue(network.withdraw(0,Map.of(Item.CLOTH,50)));
        depot.second(0,site->true,true);
        assertEquals(kits+n+1,depot.get(Item.KIT));
        assertEquals(0,network.incoming(0,Item.KIT));
        traffic.validate(map,depot,true);
    }

    @Test void aNearbyMagazineSuppliesArchersBeforeTheFortress() {
        var s=network.store(1);
        assertTrue(network.deposit(1,Map.of(Item.ARROWS,50)));
        var squad=army.form("a",4,s.x()+5,s.z()+1,true);
        var archer=army.fighter(squad.members.getLast());
        archer.arrows=1;
        int rear=depot.get(Item.ARROWS);
        traffic.dispatch(map,depot,army,site->true);
        assertEquals(27,stock(1,Item.ARROWS));
        assertEquals(rear,depot.get(Item.ARROWS));
        run(120);
        assertEquals(24,archer.arrows);
        assertEquals(0,traffic.active());
    }

    @Test void aKnownThreatCallsAnEscortAndStrictBridgeRouteWaitsForRepairs() {
        int south=network.create(250,460,100);
        int id=network.order(Mode.REQUEST,-1,south,Item.FOOD,30,30,1,Transport.WAGON,-1,Path.BRIDGE,null,60,"");
        assertTrue(id>0);
        traffic.bridge(map,depot,false,events::add);
        run(300);
        assertTrue(network.trips().isEmpty());
        assertTrue(network.orders().getFirst().status().contains("Мост"));
        traffic.bridge(map,depot,true,events::add);
        network.threat(250,330,time);
        run(300);
        assertEquals(3,network.trips().getFirst().crew());
        assertEquals(3,depot.drivers());
        assertTrue(network.manage(id,"cancel"));
        assertEquals(0,depot.drivers());
    }

    @Test void closingTheRearRedirectsAnInFlightStateShipmentExactlyOnce() {
        traffic.reinforcement(map,6);
        run(50);
        int before=stock(0,Item.FOOD);
        assertTrue(network.close(0,1));
        run(850);
        assertEquals(100,stock(1,Item.FOOD));
        assertEquals(before,stock(0,Item.FOOD));
        assertEquals(0,depot.get(Item.FOOD));
        assertTrue(network.reopen(0));
        assertEquals(before,depot.get(Item.FOOD));
        assertEquals(1,depot.delivered());
        traffic.validate(map,depot,true);
    }
}

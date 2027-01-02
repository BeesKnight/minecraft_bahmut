package ru.lastbahmut.evacuation;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.military.Army;

import static org.junit.jupiter.api.Assertions.*;

class WithdrawalTest {
    private final BattleMap map=BattleMap.load("blitz");
    private final Depot depot=new Depot(Profile.BLITZ,6,1);
    private final Front front=new Front(true,map.point("bridge").z());
    private final Army army=new Army();
    private final Convoys traffic=new Convoys(6);
    private final Rescue rescue=new Rescue();
    private final Logistics stock;
    private final List<String> events=new ArrayList<>();
    private Withdrawal order=new Withdrawal();
    private long time;

    WithdrawalTest(){
        for(var p:map.flags())front.addFlag(p.x(),p.z(),Front.HUMAN);
        front.supply();
        traffic.attach(front,true);
        stock=traffic.logistics(map,depot);
        army.onLoss(f->rescue.down(f,time,events::add));
    }
    private String cmd(String line){
        return order.execute("commander",("withdraw "+line).split(" "),time,map,front,army,depot,stock,rescue,events::add);
    }
    private int quantity(int store,Item i){return stock.store(store).goods().getOrDefault(i,0);}
    private void run(int n){
        while(n-->0){
            order.tick(++time,map,front,army,depot,stock,rescue,events::add);
            rescue.tick(time,map,front.bridgeOpen(),true,army,depot,stock,events::add);
        }
    }
    private void restore(){
        var json=new Gson();
        order=json.fromJson(json.toJson(order),Withdrawal.class);
        rescue.validate(map,army,time);
        order.validate(time,map,front,army,stock);
        order.validatePatients(rescue);
    }
    private Withdrawal.Wagon first(){return order.wagons().getFirst();}

    @Test void reserveThenLoadThenCancelOnlyUnfinishedCrates(){
        assertTrue(stock.deposit(1,Map.of(Item.IRON,66)));
        int staff=depot.reserve(),before=quantity(0,Item.IRON);
        cmd("move 1 0 180 1 bridge 3 iron");
        assertTrue(order.active());
        assertEquals(66,quantity(1,Item.IRON));
        assertEquals(0,stock.available(1).getOrDefault(Item.IRON,0));
        assertFalse(stock.withdraw(1,Map.of(Item.IRON,1)));
        assertEquals(2,order.staff());
        run(280+39);
        restore();
        assertEquals(0,first().boxes());
        run(1);
        assertEquals(1,first().boxes());
        assertEquals(34,quantity(1,Item.IRON));
        run(39);
        cmd("cancel");
        restore();
        assertEquals(34,stock.available(1).get(Item.IRON));
        run(600);
        assertEquals(before+32,quantity(0,Item.IRON));
        assertEquals(staff,depot.reserve());
        assertFalse(order.active());
        assertEquals(34,quantity(1,Item.IRON));
        restore();
        assertTrue(order.recovery().contains("Склад №0 · 1 ящ."));
    }

    @Test void baseClosesAndGarrisonLeavesAfterLastCart(){
        var g=army.form(Army.GUARD,4,278,106,true);
        assertTrue(stock.deposit(1,Map.of(Item.ARROWS,300)));
        int arrows=quantity(0,Item.ARROWS);
        cmd("base 1 0 120 2 ford 20 arrows 0 244 60");
        assertFalse(stock.open(1));
        assertTrue(order.closed(map,"store"));
        assertTrue(g.action.equals("cover"));
        run(320);
        restore();
        assertEquals("cover",g.action);
        run(40);
        assertEquals("retreat",g.action);
        assertEquals(244,g.x);
        assertEquals(60,g.z);
        cmd("reopen 1");
        assertFalse(stock.open(1));
        run(400);
        assertEquals(arrows+300,quantity(0,Item.ARROWS));
        assertEquals(0,quantity(1,Item.ARROWS));
        cmd("reopen 1");
        assertTrue(stock.open(1));
        assertFalse(order.closed(map,"store"));
        restore();
    }

    @Test void collapseReroutesInPlaceAwayFromSpan(){
        int rear=stock.create(250,401,100);
        assertTrue(stock.deposit(rear,Map.of(Item.FOOD,15)));
        cmd("move "+rear+" 0 500");
        run(900);
        double x=first().x(),z=first().z();
        front.bridge(false);
        run(1);
        assertTrue(first().ford());
        assertTrue(Math.hypot(first().x()-x,first().z()-z)<=.30001);
        restore();
        run(800);
        assertEquals(70,first().x(),.001);
        run(5200);
        assertFalse(order.active());
        assertEquals(0,quantity(rear,Item.FOOD));
    }

    @Test void emergencyAndExpiryDoNotInventBoxes(){
        int food=quantity(0,Item.FOOD);
        cmd("move 0 1 10 1 bridge 12 food");
        run(201);
        assertEquals(0,first().boxes());
        assertEquals(food,stock.available(0).get(Item.FOOD));
        run(300);
        assertFalse(order.active());
        cmd("move 0 1 120 1 bridge 12 food");
        run(361);
        cmd("rush");
        restore();
        run(500);
        assertEquals(60,quantity(1,Item.FOOD));
        assertEquals(food-60,quantity(0,Item.FOOD));
    }

    @Test void unattendedWagonCallsOneTowTeamAfterOneMinuteAndKeepsItsManifest() {
        int staff=depot.reserve(),kits=quantity(0,Item.REPAIR),iron=quantity(0,Item.IRON);
        assertTrue(stock.deposit(1,Map.of(Item.IRON,32)));
        cmd("move 1 0");
        run(320);
        order.impact(278,106,5,time,events::add);
        long source=order.breakdowns(stock).getFirst().incident();
        run(1199);
        restore();
        assertEquals(source,order.breakdowns(stock).getFirst().incident());
        assertEquals(staff-2,depot.reserve());
        assertEquals(1,first().boxes());
        run(1);
        assertEquals(staff-3,depot.reserve());
        assertTrue(order.breakdowns(stock).isEmpty());
        restore();
        cmd("tow 1");
        run(320);
        assertEquals("на буксире",first().phase());
        restore();
        run(1200);
        assertFalse(order.active());
        assertEquals(iron+32,quantity(0,Item.IRON));
        assertEquals(staff,depot.reserve());
        assertEquals(kits,quantity(0,Item.REPAIR));
        assertEquals(1,events.stream().filter(s->s.contains("Штатная буксировка")).count());
    }

    @Test void disabledCartNeedsOneRealKitOrOneEmptyTowTeam(){
        int staff=depot.reserve(),kits=quantity(0,Item.REPAIR);
        assertTrue(stock.deposit(1,Map.of(Item.IRON,32)));
        cmd("move 1 0");
        run(320);
        order.impact(278,106,5,time,events::add);
        cmd("repair 1");
        cmd("repair 1");
        assertEquals(kits-1,quantity(0,Item.REPAIR));
        assertEquals(3,order.staff());
        run(280+599);
        assertTrue(first().broken());
        restore();
        run(1);
        assertFalse(first().broken());
        run(321);
        assertEquals(staff,depot.reserve());
        assertFalse(order.active());
        assertTrue(stock.deposit(1,Map.of(Item.IRON,32)));
        cmd("move 1 0");
        run(320);
        order.impact(278,106,5,time,events::add);
        cmd("tow 1");
        run(280);
        assertEquals("на буксире",first().phase());
        restore();
        run(280);
        assertTrue(order.active());
        run(321);
        assertEquals(staff,depot.reserve());
        assertEquals(kits-1,quantity(0,Item.REPAIR));
        assertFalse(order.active());
    }

    @Test void oneCasualtyCannotBeBookedTwiceAndSharesTheHospital(){
        var unit=army.form("commander",2,278,106,true);
        long id=unit.members.getFirst();
        army.kill(id,0,events::add);
        run(110);
        assertEquals(Rescue.Phase.STABLE,rescue.patients().getFirst().phase());
        long deadline=rescue.patients().getFirst().deadline();
        cmd("move 1 0");
        assertEquals(3,order.staff());
        rescue.request(id,time,map,true,depot,events::add);
        assertEquals(0,rescue.staff());
        run(400);
        assertEquals(1,first().passengers());
        assertEquals(deadline,rescue.patients().getFirst().deadline());
        restore();
        run(360);
        assertEquals(Rescue.Phase.IN_BED,rescue.patients().getFirst().phase());
        run(1300);
        assertEquals(1,rescue.saved());
        assertEquals(0,army.losses(true));
        restore();
    }

    @Test void fullDestinationPausesThenRedirectsWithoutDuplicating(){
        assertTrue(stock.deposit(2,Map.of(Item.STONE,400)));
        assertTrue(stock.deposit(1,Map.of(Item.IRON,31)));
        int before=quantity(0,Item.IRON);
        cmd("move 1 2");
        run(1300);
        assertEquals("нет приёмки",first().phase());
        restore();
        cmd("route bridge 0");
        run(800);
        assertFalse(order.active());
        assertEquals(before+31,quantity(0,Item.IRON));
        assertEquals(0,quantity(1,Item.IRON));
        assertEquals(0,quantity(2,Item.IRON));
    }

    @Test void integratedCampaignSurvivesLoadingAndRejectsGhostReservation(){
        Campaign c=Campaign.start("blitz",1,6,4532);
        int reserve=c.reserve();
        c.withdraw("commander","withdraw move 0 1 120 1 bridge 4 food".split(" "));
        assertTrue(c.withdrawal().active());
        c=Campaign.load(c.save());
        var invalid=JsonParser.parseString(c.save()).getAsJsonObject();
        invalid.getAsJsonObject("withdrawal").getAsJsonArray("carts").get(0).getAsJsonObject()
            .getAsJsonArray("pending").get(0).getAsJsonObject().addProperty("amount",31);
        assertThrows(IllegalArgumentException.class,()->Campaign.load(invalid.toString()));
        for(int i=0;i<1000;i++){
            c.tick(List.of(new Campaign.Player("commander",250,50,true)),List.of());
            if(i%87==0)c=Campaign.load(c.save());
        }
        assertFalse(c.withdrawal().active());
        assertEquals(reserve,c.reserve());
        assertEquals(120,c.logistics().store(1).goods().get(Item.FOOD));
    }

    @Test void footFallbackClosesProductionWithoutSpendingCargoOrPersonnel(){
        var g=army.form(Army.GUARD,4,278,106,true);
        assertTrue(stock.deposit(1,Map.of(Item.FOOD,33)));
        assertTrue(depot.enlist(depot.reserve(),false));
        cmd("base 1 0 90 1");
        assertTrue(stock.open(1));
        cmd("base 1 0 90 0");
        assertFalse(stock.open(1));
        assertFalse(order.active());
        assertEquals(33,quantity(1,Item.FOOD));
        assertEquals("retreat",g.action);
        assertEquals(0,order.staff());
        restore();
    }

    @Test void portersCarryBeforeLoadingAndASecondHitLeavesOneRecoverableWreck(){
        var unit=army.form("commander",2,298,106,true);
        long id=unit.members.getFirst();
        army.kill(id,0,events::add);
        run(110);
        assertTrue(stock.deposit(1,Map.of(Item.IRON,32)));
        cmd("move 1 0");
        run(280+120);
        restore();
        assertEquals(Rescue.Phase.CARRIED,rescue.patients().getFirst().phase());
        assertTrue(rescue.patients().getFirst().x()<296);
        assertTrue(rescue.patients().getFirst().x()>278);
        while(first().boxes()==0 && time<1600)run(1);
        assertEquals(1,first().boxes());
        assertEquals(1,first().passengers());
        long deadline=rescue.patients().getFirst().deadline();
        order.impact(278,106,5,time,events::add);
        run(22);
        order.impact(278,106,5,time,events::add);
        restore();
        run(1);
        assertFalse(order.active());
        assertEquals(0,order.staff());
        assertEquals(1,traffic.wrecks().size());
        assertEquals(Rescue.Phase.STABLE,rescue.patients().getFirst().phase());
        assertEquals(0,rescue.patients().getFirst().cart());
        assertEquals(deadline,rescue.patients().getFirst().deadline());
        restore();
        order.impact(278,106,5,time,events::add);
        run(30);
        assertEquals(1,traffic.wrecks().size());
    }

    @Test void displacedAndEnemySquadsCannotBeCommandeered(){
        var other=army.form("other",4,278,106,true);
        assertTrue(stock.deposit(1,Map.of(Item.IRON,32)));
        cmd("base 1 0 120 1 bridge 4 auto "+other.id);
        assertFalse(order.active());
        assertTrue(stock.open(1));
        assertEquals("hold",other.action);
        assertEquals(32,stock.available(1).get(Item.IRON));
    }

    @Test void fullMainWardDivertsTheColumnWithoutResettingTheEvacuationClock(){
        assertTrue(stock.deposit(2,Map.of(Item.BANDAGE,4,Item.MATERIAL,8)));
        cmd("ward 2");
        assertEquals(2,rescue.field().store());
        var unit=army.form("commander",2,278,106,true);
        army.kill(unit.members.getFirst(),0,events::add);
        run(110);
        cmd("move 1 0");
        run(405);
        long deadline=rescue.patients().getFirst().deadline();
        rescue.playerBeds(java.util.Set.of("hospital/0","hospital/1","hospital/2","hospital/3","hospital/4","hospital/5"));
        run(20);
        restore();
        assertEquals("в лазарет",first().phase());
        assertEquals(deadline,rescue.patients().getFirst().deadline());
        run(630);
        assertEquals(6,rescue.patients().getFirst().bed());
        assertEquals(1,quantity(2,Item.BANDAGE));
        restore();
        assertTrue(order.recovery().contains("Передано в лазарет 1"));
        assertFalse(order.recovery().contains("госпиталь"));
    }

    @Test void livePanelReflectsTheActualOrderAndPriorityCannotDuplicateCargo(){
        assertTrue(stock.deposit(1,Map.of(Item.FOOD,30,Item.REPAIR,1,Item.IRON,32)));
        cmd("move 1 0 121 1 ford 4 food");
        var gson=new Gson();
        var p=gson.fromJson(order.display(stock,time),Withdrawal.Panel.class);
        assertEquals(121,p.seconds());
        assertEquals(4,p.limit());
        assertEquals(1,p.count());
        assertEquals(Item.FOOD,p.preferred());
        assertTrue(p.ford());
        assertTrue(p.queued().contains(Item.IRON));
        run(319);
        cmd("priority iron");
        restore();
        run(1);
        assertEquals(0,first().boxes());
        run(39);
        assertEquals(0,quantity(1,Item.IRON));
        assertEquals(30,quantity(1,Item.FOOD));
        assertEquals(1,first().boxes());
        cmd("priority auto");
        run(40);
        assertEquals(0,quantity(1,Item.REPAIR));
        assertEquals(30,quantity(1,Item.FOOD));
        run(500);
        assertFalse(order.active());
    }
}

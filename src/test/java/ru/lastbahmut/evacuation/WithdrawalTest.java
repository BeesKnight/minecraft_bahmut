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

    private Withdrawal.Panel panel() {
        return new Gson().fromJson(order.display(stock,time,rescue),Withdrawal.Panel.class);
    }
    private Withdrawal.Panel panel(String owner,boolean allowed) {
        return new Gson().fromJson(order.display(stock,time,rescue,owner,allowed,map,front),Withdrawal.Panel.class);
    }
    private Withdrawal.Bay bay(int id) {
        return panel("commander",true).sites().stream().filter(site->site.id()==id).findFirst().orElseThrow();
    }

    @Test void panelUsesFreeMaterialsAndPeopleForWardRepairAndTowing() {
        assertTrue(bay(0).ward().contains("местный"));
        assertTrue(bay(2).ward().contains("8 строймат."));
        assertTrue(bay(2).reliefIssue(1,false).contains("ремкомпл."));
        assertTrue(bay(2).reliefIssue(1,true).isEmpty());
        assertTrue(stock.deposit(2,Map.of(Item.BANDAGE,2,Item.MATERIAL,8,Item.REPAIR,1)));
        assertTrue(bay(2).ward().isEmpty());
        assertTrue(bay(2).reliefIssue(1,false).isEmpty());
        assertTrue(bay(2).reliefIssue(0,true).contains("резерва"));
        assertTrue(bay(2).reliefIssue(0,false).contains("резерва"));
        var held=Map.of(Item.BANDAGE,1,Item.REPAIR,1);
        assertTrue(stock.reserve(2,held));
        assertTrue(bay(2).ward().contains("2 бинта"));
        assertFalse(bay(2).reliefIssue(1,false).isEmpty());
        cmd("ward 2");
        assertNull(rescue.field());
        stock.release(2,held);
        assertTrue(bay(2).ward().isEmpty());
        cmd("ward 2");
        assertEquals(2,rescue.field().store());
    }

    @Test void panelRejectsRiverWardAndIsolatedDestinationLikeServer() {
        int site=stock.create(63,map.point("bridge").z(),30);
        assertTrue(site>0);
        assertTrue(stock.deposit(site,Map.of(Item.BANDAGE,2,Item.MATERIAL,8)));
        assertTrue(bay(site).ward().contains("берег"));
        assertFalse(bay(site).destinationIssue(site).isEmpty());
        assertTrue(bay(site).destinationIssue(0).isEmpty());
        cmd("ward "+site);
        assertNull(rescue.field());
        var isolated=new Front(true,map.point("bridge").z());
        int i=0;
        for(var p:map.flags())isolated.addFlag(p.x(),p.z(),i++<3?Front.MOB:Front.HUMAN);
        isolated.supply();
        var view=new Gson().fromJson(order.display(stock,time,rescue,"commander",true,map,isolated),Withdrawal.Panel.class);
        var blocked=view.sites().stream().filter(s->s.id()==site).findFirst().orElseThrow();
        assertTrue(blocked.destinationIssue(0).contains("снабжения"));
        assertTrue(blocked.reliefIssue(1,true).contains("снабжения"));
        int source=stock.create(87,map.point("bridge").z(),30);
        assertTrue(source>0 && stock.open(source));
        assertTrue(order.execute("commander",("withdraw base "+source+" "+site+" 90 0").split(" "),time,map,isolated,
                army,depot,stock,rescue,events::add).contains("назначения закрыт или отрезан"));
        assertNull(order.preview("commander",time));
    }

    @Test void onlyTheLastPersonalQuoteCanLaunchAndOnlyOnce() {
        assertTrue(stock.deposit(1,Map.of(Item.FOOD,33)));
        var g=army.form(Army.GUARD,4,278,106,true);
        int people=depot.reserve();
        var before=Map.copyOf(stock.available(1));
        String base="base 1 0 90 1 bridge 4 auto";
        cmd(base);
        var old=order.preview("commander",time);
        assertNotNull(old);
        var message=cmd(base);
        var current=order.preview("commander",time);
        assertNotEquals(old.id(),current.id());
        assertTrue(message.contains("/lb withdraw "+current.confirm()));
        assertTrue(message.contains("люди из резерва 2"));
        assertTrue(message.contains("останутся 0"));
        assertTrue(message.contains("отрядов 1"));
        assertEquals(current,panel("commander",true).preview());
        assertNull(panel("commander",false).preview());
        assertNull(panel("other",true).preview());
        order.execute("other",("withdraw "+current.confirm()).split(" "),time,map,front,army,depot,stock,rescue,events::add);
        cmd(old.confirm());
        cmd(current.confirm()+" extra");
        assertTrue(stock.open(1));
        assertEquals("hold",g.action);
        assertEquals(before,stock.available(1));
        assertEquals(people,depot.reserve());
        assertFalse(order.active());
        assertTrue(events.isEmpty());
        cmd(current.confirm());
        assertFalse(stock.open(1));
        assertEquals("cover",g.action);
        assertNull(order.preview("commander",time));
        assertEquals(people-2,depot.reserve());
        assertTrue(cmd(current.confirm()).contains("Нет вашего расчёта"));
        assertEquals(people-2,depot.reserve());
    }

    @Test void dismissInvalidatesOnlyTheIdentifiedPersonalQuote() {
        cmd("base 1 0 90 0");
        var first=order.preview("commander",time);
        cmd("base 1 0 120 0");
        var next=order.preview("commander",time);
        cmd(first.dismiss());
        order.execute("other",("withdraw "+next.dismiss()).split(" "),time,map,front,army,depot,stock,rescue,events::add);
        assertEquals(next,order.preview("commander",time));
        assertTrue(cmd(next.dismiss()).contains("отменён"));
        assertNull(order.preview("commander",time));
        cmd(next.confirm());
        assertFalse(order.active());
        assertTrue(stock.open(1));
        assertTrue(events.isEmpty());
    }

    @Test void changedLoadOrCoverRequiresNewQuoteWithoutSpendingAnything() {
        var guard=army.form("commander",4,278,106,true);
        int people=depot.reserve();
        assertTrue(stock.deposit(1,Map.of(Item.FOOD,33)));
        String base="base 1 0 90 1 bridge 4 auto "+guard.id;
        cmd(base);
        var a=order.preview("commander",time);
        assertNotNull(a);
        assertTrue(stock.deposit(1,Map.of(Item.IRON,32)));
        assertTrue(cmd(a.confirm()).contains("изменились"));
        assertTrue(stock.open(1));
        assertEquals(32,stock.available(1).get(Item.IRON));
        assertNull(order.preview("commander",time));
        cmd(base);
        var b=order.preview("commander",time);
        guard.issue("hold",265,99,army.lead(guard));
        assertTrue(cmd(b.confirm()).contains("изменились"));
        assertTrue(stock.open(1));
        assertEquals(people,depot.reserve());
        assertFalse(order.active());
        assertNull(order.preview("commander",time));
    }

    @Test void personalDraftPersistsAcrossReloadButClosureAuthorityExpiresAndIsNeverSaved() {
        String plan="1 0 120 2 ford 20 arrows 0 244 60";
        cmd("draft "+plan);
        var saved=panel("commander",true).drafts().getFirst();
        assertEquals(new Withdrawal.Draft(1,0,120,2,true,20,Item.ARROWS,0,244,60,false),saved);
        assertTrue(panel("other",true).drafts().isEmpty());
        assertTrue(panel("commander",false).drafts().isEmpty());
        assertTrue(stock.open(1));
        assertNull(order.preview("commander",time));
        cmd("base "+saved.options());
        var first=order.preview("commander",time);
        assertEquals(saved,first.draft());
        restore();
        assertEquals(List.of(saved),panel("commander",true).drafts());
        assertNull(order.preview("commander",time));
        cmd(first.confirm());
        assertTrue(stock.open(1));
        cmd("base "+saved.options());
        var second=order.preview("commander",time);
        assertNotEquals(first.id(),second.id());
        run(600);
        assertNull(panel("commander",true).preview());
        assertTrue(cmd(second.confirm()).contains("истёк"));
        assertTrue(stock.open(1));
        cmd("base 1 0 90 0");
        var walking=order.preview("commander",time);
        assertTrue(walking.lines().stream().anyMatch(line->line.contains("Пеший")));
        cmd(walking.confirm());
        assertFalse(stock.open(1));
        cmd("base 1 0 90 0");
        assertNull(order.preview("commander",time));
    }
    private Withdrawal.Wagon wagon(int id) {
        return order.wagons().stream().filter(c->c.id()==id).findFirst().orElseThrow();
    }
    // Cart 1 has a kit and an iron crate. It leaves 80 ticks early. Cart 2 has four iron crates.
    private void separated(int limit) {
        assertTrue(stock.deposit(1,Map.of(Item.REPAIR,1,Item.IRON,224)));
        cmd("move 1 0 180 2 bridge "+limit+" repair");
        run(360);
        cmd("send 1");
        run(80);
        assertEquals(2,wagon(1).boxes());
        assertEquals(4,wagon(2).boxes());
        assertEquals(24,Math.hypot(wagon(1).x()-wagon(2).x(),wagon(1).z()-wagon(2).z()),.001);
    }
    private void hit(int cart) {
        var c=wagon(cart);
        order.impact(c.x(),c.z(),.5,time,events::add);
    }

    @Test void pickupUsesRealRoadAndOneFreeSlotAndReloadsAtTheLastTickOfHandling() {
        int staff=depot.reserve(),kits=quantity(0,Item.REPAIR),iron=quantity(0,Item.IRON);
        separated(5);
        hit(1);
        var offer=panel().transfers().getFirst();
        assertEquals(order.breakdowns(stock).getFirst().transfer(),offer);
        assertEquals(1,offer.wagon());
        assertEquals(2,offer.receiver());
        assertEquals(1,offer.boxes());
        assertTrue(offer.first().startsWith(Logistics.name(Item.REPAIR)));
        assertFalse(offer.ordered());
        assertEquals(6,offer.seconds());
        assertFalse(cmd("transfer 1 2 1 1 repair").contains("заберёт"));
        assertFalse(cmd("transfer 1 1 "+offer.incident()+" "+offer.revision()+" repair").contains("заберёт"));
        assertTrue(cmd(offer.command()).contains("заберёт"));
        assertFalse(cmd(offer.command()).contains("заберёт"));
        assertTrue(order.breakdowns(stock).isEmpty());
        run(74);
        var arrived=wagon(2);
        assertTrue(Math.hypot(first().x()-arrived.x(),first().z()-arrived.z())<=2);
        assertEquals(2,first().boxes());
        assertEquals(4,arrived.boxes());
        run(39);
        restore();
        assertEquals(arrived.x(),wagon(2).x());
        assertEquals(arrived.z(),wagon(2).z());
        assertEquals(2,first().boxes());
        assertTrue(panel().transfers().getFirst().ordered());
        assertFalse(cmd(offer.command()).contains("заберёт"));
        run(1);
        assertEquals(1,first().boxes());
        assertEquals(5,wagon(2).boxes());
        assertEquals(staff-4,depot.reserve());
        assertEquals(kits,quantity(0,Item.REPAIR));
        assertEquals(64,quantity(1,Item.IRON));
        assertTrue(panel().transfers().isEmpty());
        assertFalse(cmd(offer.command()).contains("заберёт"));
        restore();
        run(600);
        assertEquals(kits+1,quantity(0,Item.REPAIR));
        assertEquals(iron+128,quantity(0,Item.IRON));
        assertTrue(first().broken());
        run(2200);
        restore();
        assertFalse(order.active());
        assertEquals(kits+1,quantity(0,Item.REPAIR));
        assertEquals(iron+160,quantity(0,Item.IRON));
        assertEquals(staff,depot.reserve());
        assertEquals(1,events.stream().filter(s->s.startsWith("Штатная буксировка")).count());
        assertTrue(order.report(time).get(1).contains("погрузка 6/8 · сдано 6"));
    }

    @Test void commanderChoosesWhichRealCrateTakesTheLastSlot() {
        int kits=quantity(0,Item.REPAIR),iron=quantity(0,Item.IRON);
        separated(5);
        hit(1);
        var offer=panel().transfers().getFirst();
        assertEquals(List.of(Item.REPAIR,Item.IRON),offer.choices());
        assertTrue(cmd(offer.command(Item.FOOD)).contains("нет в повозке"));
        assertTrue(cmd(offer.command(Item.IRON)).contains("заберёт"));
        restore();
        assertTrue(panel().transfers().getFirst().first().startsWith(Logistics.name(Item.IRON)));
        run(74+40+600);
        assertEquals(kits,quantity(0,Item.REPAIR));
        assertEquals(iron+160,quantity(0,Item.IRON));
        assertEquals(1,first().boxes());
        assertTrue(first().manifest().contains(Logistics.name(Item.REPAIR)));
    }

    @Test void fullCartCannotBeCommandeeredForPickup() {
        separated(4);
        hit(1);
        assertTrue(panel().transfers().isEmpty());
        assertFalse(cmd("transfer 1 2 "+order.breakdowns(stock).getFirst().incident()+" 1 repair").contains("заберёт"));
        assertEquals(4,wagon(2).boxes());
    }

    @Test void nearbyCartThatAlreadyPassedCannotReceiveFreightFromBehind() {
        separated(5);
        hit(1);
        var offer=panel().transfers().getFirst();
        run(81);
        assertTrue(Math.hypot(first().x()-wagon(2).x(),first().z()-wagon(2).z())<1);
        assertTrue(panel().transfers().isEmpty());
        assertFalse(cmd(offer.command()).contains("заберёт"));
        var route=new EvacRoute(3,5);
        route.path.add(new EvacRoute.Stop(30,5));
        assertFalse(Double.isFinite(route.distanceTo(7,6)));
        assertEquals(4,route.distanceTo(7,5));
    }

    @Test void rerouteAndRepairAbortPickupWithoutGivingAwayTheCargo() {
        int staff=depot.reserve(),kits=quantity(0,Item.REPAIR);
        separated(6);
        hit(1);
        var firstOffer=panel().transfers().getFirst();
        assertTrue(cmd(firstOffer.command()).contains("заберёт"));
        run(90);
        cmd("route ford");
        assertFalse(cmd(firstOffer.command()).contains("заберёт"));
        var changed=panel().transfers().getFirst();
        assertNotEquals(firstOffer.revision(),changed.revision());
        assertFalse(changed.ordered());
        assertTrue(cmd(changed.command()).contains("заберёт"));
        run(39);
        assertEquals(2,first().boxes());
        cmd("repair 1");
        restore();
        assertTrue(panel().transfers().isEmpty());
        run(80);
        assertEquals(2,first().boxes());
        assertEquals(4,wagon(2).boxes());
        assertEquals(kits-1,quantity(0,Item.REPAIR));
        run(2200);
        assertEquals(kits,quantity(0,Item.REPAIR));
        assertEquals(staff,depot.reserve());
    }

    @Test void lostCartLeavesOnlyItsUntransferredLoadInOneWreck() {
        int staff=depot.reserve(),kits=quantity(0,Item.REPAIR),iron=quantity(0,Item.IRON);
        separated(6);
        hit(1);
        var offer=panel().transfers().getFirst();
        assertEquals(2,offer.boxes());
        cmd(offer.command());
        run(74+40+39);
        assertEquals(1,first().boxes());
        assertEquals(5,wagon(2).boxes());
        hit(1);
        restore();
        run(1);
        assertEquals(1,traffic.wrecks().size());
        assertTrue(panel().transfers().isEmpty());
        run(800);
        restore();
        assertEquals(kits+1,quantity(0,Item.REPAIR));
        assertEquals(iron+128,quantity(0,Item.IRON));
        assertEquals(staff,depot.reserve());
        assertTrue(order.report(time).get(1).contains("разбито 1"));
    }

    @Test void pickupLeavesTheStretcherAtTheBreakdownUntilATowActuallyArrives() {
        var unit=army.form("commander",2,278,106,true);
        army.kill(unit.members.getFirst(),0,events::add);
        run(110);
        int staff=depot.reserve();
        assertTrue(stock.deposit(1,Map.of(Item.IRON,384)));
        cmd("move 1 0 180 2 bridge 8 iron");
        run(440);
        cmd("send 1");
        run(40);
        cmd("send 2");
        assertEquals(1,first().passengers());
        hit(1);
        var patient=rescue.patients().getFirst();
        var offer=panel().transfers().getFirst();
        assertEquals(1,offer.boxes());
        cmd(offer.command());
        run(100);
        restore();
        assertEquals(0,first().boxes());
        assertEquals(6,wagon(2).boxes());
        assertEquals(1,first().passengers());
        assertEquals(0,wagon(2).passengers());
        assertEquals(5,order.staff());
        var waiting=rescue.patients().getFirst();
        assertEquals(101,waiting.cart());
        assertEquals(patient.deadline(),waiting.deadline());
        assertEquals(patient.x(),waiting.x());
        assertEquals(patient.z(),waiting.z());
        cmd("tow 1");
        run(2400);
        restore();
        assertFalse(order.active());
        assertEquals(1,rescue.saved());
        assertEquals(staff+1,depot.reserve());
    }

    @Test void noMedicalDetourForFreightAndNoDuplicateStretchers() {
        var unit=army.form("commander",2,278,106,true);
        army.kill(unit.members.getFirst(),0,events::add);
        run(110);
        int staff=depot.reserve();
        assertTrue(stock.deposit(1,Map.of(Item.IRON,160)));
        cmd("move 1 0 180 2 bridge 6 iron");
        run(360);
        cmd("send 2");
        run(40);
        cmd("send 1");
        assertEquals(1,first().passengers());
        hit(2);
        assertTrue(panel().transfers().isEmpty());
        restore();
        assertEquals(1,rescue.patients().size());
        assertEquals(101,rescue.patients().getFirst().cart());
        cmd("tow 2");
        run(1600);
        restore();
        assertFalse(order.active());
        assertEquals(1,rescue.saved());
        assertEquals(staff+1,depot.reserve()); // one treated veteran returns in addition to the crew
        assertTrue(order.recovery().contains("Передано в госпиталь 1"));
    }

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

    @Test void aSecondTripCanTakeTheRemainingCrateFromAnEvacuatedBase() {
        assertTrue(stock.deposit(1,Map.of(Item.FOOD,60)));
        int before = quantity(0,Item.FOOD);
        cmd("base 1 0 90 1 bridge 1 food");
        cmd(order.preview("commander",time).confirm());
        run(900);
        assertFalse(order.active());
        assertFalse(stock.open(1));
        assertEquals(30,quantity(1,Item.FOOD));
        assertEquals(before+30,quantity(0,Item.FOOD));
        assertTrue(cmd("move 1 0 90 1 bridge 1 food").contains("Вывоз"));
        assertEquals(0,stock.available(1).getOrDefault(Item.FOOD,0));
        restore();
        run(900);
        assertFalse(order.active());
        assertEquals(0,quantity(1,Item.FOOD));
        assertEquals(before+60,quantity(0,Item.FOOD));
    }

    @Test void baseClosesAndGarrisonLeavesAfterLastCart(){
        var g=army.form(Army.GUARD,4,278,106,true);
        assertTrue(stock.deposit(1,Map.of(Item.ARROWS,300)));
        int arrows=quantity(0,Item.ARROWS);
        cmd("base 1 0 120 2 ford 20 arrows 0 244 60");
        assertTrue(stock.open(1));
        cmd(order.preview("commander",time).confirm());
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
        assertTrue(stock.open(1));
        cmd(order.preview("commander",time).confirm());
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

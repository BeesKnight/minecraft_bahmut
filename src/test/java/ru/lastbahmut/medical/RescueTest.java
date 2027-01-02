package ru.lastbahmut.medical;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;

import static org.junit.jupiter.api.Assertions.*;

class RescueTest {
    private final BattleMap map = BattleMap.load("blitz");
    private final Army army = new Army();
    private final Depot depot = new Depot(Profile.BLITZ,6,1);
    private final List<String> events = new ArrayList<>();
    private Rescue rescue = new Rescue();
    private long time;
    private boolean open = true, hospital = true;

    RescueTest() {
        army.onLoss(f -> rescue.down(f,time,events::add));
    }

    private long[] casualties(int count, int companions, int x, int z) {
        assertTrue(depot.enlist(count+companions,true));
        var squad = army.form("guard",count+companions,x,z,true);
        long[] ids = squad.members.stream().limit(count).mapToLong(Long::longValue).toArray();
        for (long id : ids) army.kill(id,time,events::add);
        return ids;
    }

    private void step(int ticks) {
        while (ticks-- > 0) rescue.tick(++time,map,open,hospital,army,depot,events::add);
    }
    private void dispatch(long id) { rescue.request(id,time,map,open,depot,events::add); }

    @Test void localEvacuationOfferRequiresAnOpenFundedWardAndTimeForTheRoundTrip() {
        var c=Campaign.start("long",1,3,452);
        var winter=BattleMap.load("long");
        var stores=c.logistics();
        long first=casualties(1,0,500,1300)[0];
        assertTrue(rescue.aid(first,"medic",true,0));
        assertTrue(rescue.continueAid(rescue.dressings().getFirst(),true,60));
        long deadline=rescue.patients().getFirst().deadline();
        var before=stores.available(0);
        assertTrue(rescue.canEvacuate(first,60,winter,true,true,stores));
        assertFalse(rescue.canEvacuate(first,60,winter,true,false,stores));
        assertFalse(rescue.canEvacuate(first,deadline-20,winter,true,true,stores));
        assertEquals(before,stores.available(0));
        assertEquals(0,rescue.staff());
        long late=casualties(1,0,500,4200)[0];
        assertTrue(rescue.aid(late,"medic",true,0));
        assertTrue(rescue.continueAid(rescue.dressings().getFirst(),true,60));
        assertFalse(rescue.canEvacuate(late,60,winter,true,true,stores));
        assertFalse(rescue.canEvacuate(late,60,winter,false,true,stores));
        var bill=new java.util.EnumMap<Depot.Item,Integer>(Depot.Item.class);
        for(var item:List.of(Depot.Item.BANDAGE,Depot.Item.MATERIAL))if(before.getOrDefault(item,0)>0)
            bill.put(item,before.get(item));
        assertTrue(stores.withdraw(0,bill));
        assertFalse(rescue.canEvacuate(first,60,winter,true,true,stores));
    }

    @Test void healOnceAndRestoreRealManpowerEquipmentAndElapsedTime() {
        int reserve = depot.reserve(), kits = depot.get(Depot.Item.KIT);
        var ids = casualties(3,3,250,151);
        step(105);
        assertEquals(3,rescue.patients().stream().filter(p -> p.phase()==Rescue.Phase.STABLE).count());
        dispatch(ids[0]);
        dispatch(ids[0]);
        assertEquals(3,rescue.staff());
        assertEquals(reserve-9,depot.reserve());
        assertEquals(3,rescue.wagons().getFirst().reserved());
        var gson = new Gson();
        for (int i=0; i<2700; i++) {
            step(1);
            if (i%37 != 0) continue;
            rescue = gson.fromJson(gson.toJson(rescue),Rescue.class);
            rescue.validate(map,army,time);
        }
        assertEquals(3,rescue.saved());
        assertEquals(0,rescue.wounded());
        assertEquals(0,rescue.staff());
        assertEquals(0,army.losses(true));
        assertEquals(reserve-3,depot.reserve());
        assertEquals(kits-3,depot.get(Depot.Item.KIT));
    }

    @Test void failedOrInterruptedDressingDoesNotTakeMaterialAndCanBeRetried() {
        int stock = depot.get(Depot.Item.MATERIAL);
        long id = casualties(1,1,240,200)[0];
        step(40);
        assertTrue(rescue.aid(id,"doctor",true,time));
        assertFalse(rescue.aid(id,"other",true,time));
        var first = rescue.dressings().getFirst();
        assertFalse(rescue.continueAid(first,false,time+1));
        assertTrue(rescue.aid(id,"other",false,time));
        step(99);
        var second = rescue.dressings().getFirst();
        assertFalse(rescue.continueAid(second,true,time));
        assertTrue(rescue.continueAid(second,true,time+1));
        assertFalse(rescue.continueAid(second,true,time+1));
        step(1);
        assertEquals(time+MedicalStation.EVACUATION_TICKS,rescue.patients().getFirst().deadline());
        assertEquals(stock,depot.get(Depot.Item.MATERIAL));
    }

    @Test void rescueTeamTreatsAnIsolatedSoldierBeforeCarrying() {
        dispatch(casualties(1,0,248,134)[0]);
        step(320);
        assertEquals(Rescue.Phase.CARRIED,rescue.patients().getFirst().phase());
        step(2400);
        assertEquals(1,rescue.saved());
    }

    @Test void bridgeLossForcesRealDetourWithoutTeleportOrDeadlineExtension() {
        long id = casualties(1,1,235,450)[0];
        step(110);
        long deadline = rescue.patients().getFirst().deadline();
        dispatch(id);
        step(720);
        open = false;
        boolean west = false;
        for (int i=0; i<6800 && !rescue.wagons().isEmpty(); i++) {
            var before = rescue.wagons().getFirst();
            step(1);
            if (rescue.wagons().isEmpty()) break;
            var after = rescue.wagons().getFirst();
            assertTrue(Math.hypot(after.x()-before.x(),after.z()-before.z()) < .30001);
            if (Math.abs(after.z()-330)<1) {
                assertEquals(70,after.x());
                west = true;
            }
            assertEquals(deadline,rescue.patients().getFirst().deadline());
        }
        assertTrue(west);
        assertEquals(0,rescue.staff());
        step(1200);
        assertEquals(1,rescue.saved());
    }

    @Test void lastTickHospitalBedSharedWithPlayers() {
        dispatch(casualties(1,1,249,150)[0]);
        hospital = false;
        step(1200);
        var p = rescue.patients().getFirst();
        assertEquals(Rescue.Phase.QUEUED,p.phase());
        hospital = true;
        rescue.playerBeds(Set.of("hospital/0","hospital/1","hospital/2","hospital/3","hospital/4","hospital/5"));
        step((int)(p.deadline()-time-1));
        assertEquals(Rescue.Phase.QUEUED,rescue.patients().getFirst().phase());
        rescue.playerBeds(Set.of("hospital/0","hospital/1"));
        step(1);
        assertEquals(2,rescue.patients().getFirst().bed());
        step(1200);
        assertEquals(1,rescue.saved());
    }

    @Test void deathCancelsPickupButDoesNotInstantlyReleaseCrew() {
        dispatch(casualties(1,0,250,520)[0]);
        step(600);
        assertEquals(1,rescue.lost());
        assertEquals(3,rescue.staff());
        rescue.validate(map,army,time);
        step(700);
        assertEquals(0,rescue.staff());
        assertEquals(1,army.losses(true));
    }

    @Test void noStaffOrMedicalMaterialCannotCreateAFreeTripOrRecovery() {
        var id = casualties(1,1,249,150)[0];
        step(105);
        assertTrue(depot.spend(Depot.Item.MATERIAL,depot.get(Depot.Item.MATERIAL)));
        assertTrue(depot.enlist(depot.reserve()-2,false));
        dispatch(id);
        assertEquals(2,depot.reserve());
        assertTrue(rescue.wagons().isEmpty());
        depot.releaseStaff(1);
        dispatch(id);
        step(1400);
        assertEquals(Rescue.Phase.QUEUED,rescue.patients().getFirst().phase());
        step(8300);
        assertEquals(3,depot.reserve());
        assertEquals(1,rescue.lost());
        assertEquals(0,rescue.saved());
    }

    @Test void bothWagonsShareWaitingRequestsWithoutDuplicatingPassengers() {
        var ids = casualties(6,6,250,151);
        step(230);
        dispatch(0);
        dispatch(0);
        assertEquals(6,rescue.staff());
        assertEquals(2,rescue.wagons().size());
        assertTrue(rescue.patients().stream().allMatch(p -> p.cart() > 0));
        rescue.validate(map,army,time);
        step(3500);
        assertEquals(ids.length,rescue.saved());
        assertEquals(0,rescue.lost());
        assertEquals(0,rescue.staff());
    }

    @Test void campaignLoadPreservesBothCrewAndWoundHooks() {
        var campaign = Campaign.start("blitz",1,6,87);
        long[] ids = campaign.units().stream().filter(Campaign.Unit::human).mapToLong(Campaign.Unit::id).toArray();
        campaign.killed(ids[0]);
        campaign.killed(ids[0]);
        campaign.rescue(0);
        var loaded = Campaign.load(campaign.save());
        assertEquals(1,loaded.rescue().wounded());
        assertEquals(3,loaded.rescue().staff());
        loaded.killed(ids[1]);
        assertEquals(2,loaded.rescue().wounded());
        var raw = JsonParser.parseString(loaded.save()).getAsJsonObject();
        var trips = raw.getAsJsonObject("rescue").getAsJsonArray("trips");
        trips.get(0).getAsJsonObject().getAsJsonArray("pickups").add(ids[0]);
        assertThrows(IllegalArgumentException.class,() -> Campaign.load(raw.toString()));
    }

    @Test void savedCampaignCompletesARealDispatchAcrossPauseAndRestarts() {
        var battle = Campaign.start("blitz",1,6,56);
        var players = List.of(new Campaign.Player("a",250,50,true));
        long id = battle.units().stream().filter(Campaign.Unit::human).findFirst().orElseThrow().id();
        battle.killed(id);
        assertTrue(battle.rescue().aid(id,"a",true,0));
        battle.rescue(id);
        for (int tick=1; tick<=2600; tick++) {
            for (var dressing : battle.rescue().dressings()) battle.rescue().continueAid(dressing,true,tick);
            battle.tick(players,List.of());
            if (tick%333 == 0) {
                var trips = battle.rescue().wagons();
                battle.tick(List.of(),List.of());
                assertEquals(tick,battle.ticks());
                battle = Campaign.load(battle.save());
                assertEquals(trips,battle.rescue().wagons());
            }
        }
        assertEquals(1,battle.rescue().saved());
        assertEquals(0,battle.losses(true));
        assertEquals(0,Campaign.load(battle.save()).rescue().staff());
    }
}

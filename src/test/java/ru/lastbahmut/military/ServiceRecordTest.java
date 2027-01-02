package ru.lastbahmut.military;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.medical.VeteranReserve;
import ru.lastbahmut.simulation.Navigation;

import static org.junit.jupiter.api.Assertions.*;

class ServiceRecordTest {
    private final BattleMap map = BattleMap.load("blitz");
    private final Navigation nav = new Navigation(map);
    private Army army = new Army();

    @Test void passengersKeepTheirRouteAndCannotReleaseAQueuedStageFromTheCoach() {
        army.bind(nav);
        var squad=army.form("chief",3,250,159,true);
        String selection=Long.toString(squad.id);
        CommandPlan.apply(army,"chief",selection,"gather",250,159,map,0,false,s->true,nav);
        CommandPlan.apply(army,"chief",selection,"add_ARRIVAL_hold",250,180,map,0,false,s->true,nav);
        squad.plan.assigned=true;
        var lead=army.lead(squad);
        long revision=squad.orderRevision();
        army.passengerRoster(java.util.Set.of(lead.id));
        army.adjustTarget(squad,lead);
        assertTrue(lead.local);
        assertEquals(lead.y,lead.targetY);
        assertEquals(CommandPlan.Progress.ADVANCING,CommandPlan.status(army,squad,nav,5).progress());
        assertFalse(CommandPlan.apply(army,"chief",selection,"patrol",250,175,map,5,false,s->true,nav)
                .startsWith("Приказ принят"));
        CommandPlan.update(army,5,false,400,s->true,s->{},nav);
        assertEquals(revision,squad.orderRevision());
        army.passengerRoster(null);
        CommandPlan.update(army,10,false,400,s->true,s->{},nav);
        assertEquals("hold",squad.action);
        assertEquals(revision+1,squad.orderRevision());
        army.kill(lead.id,11,s->{});
        army.successors(111,s->{});
        assertEquals(revision+1,squad.orderRevision());
    }

    private void reload() {
        var gson = new Gson();
        army = gson.fromJson(gson.toJson(army), Army.class);
        army.validate(map.width(),map.length());
        army.bind(nav);
    }

    @Test void openingRosterHasOneIdentitySpaceAndAnIndependentSergeant() {
        army.bind(nav);
        long start = army.nextId();
        var squad = army.muster(Army.SERGEANT,5,250,159);
        assertEquals(start,squad.id);
        assertEquals(List.of(start+1,start+2,start+3,start+4,start+5),squad.members);
        assertEquals("medic",army.fighter(start+2).duty);
        assertTrue(army.fighter(start+4).archer());
        long driver = army.issueStaff("driver");
        assertEquals(start+6,driver);
        assertFalse(army.wasIssued(driver));
        assertFalse(army.badge(squad.id,"chief","Дозор",2));
        assertTrue(army.assign(squad.id,"chief"));
        assertFalse(army.assign(squad.id,"other"));
        assertTrue(army.badge(squad.id,"chief","Дозор",2));
        assertFalse(army.badge(squad.id,"other","Стража",3));
        reload();
        assertEquals("Дозор",army.squad(squad.id).name());
        assertEquals(2,army.squad(squad.id).emblem());
        assertTrue(army.staff(driver,"driver"));
        assertTrue(army.releaseStaff(driver));
        assertFalse(army.releaseStaff(driver));
        assertFalse(army.wasIssued(driver));
    }

    @Test void serviceAndAppearanceSurviveWoundDischargeAndReassignment() {
        var squad = army.form("chief",6,250,159,true);
        var leader = army.lead(squad);
        leader.service = 11;
        var record = army.serviceRecord(leader.id);
        assertTrue(record.sergeant());
        army.kill(leader.id,5,s->{});
        assertEquals(ServiceRecord.State.WOUNDED,army.serviceRecord(leader.id).state());
        army.successors(105,s->{});
        assertTrue(army.serviceRecord(squad.leader).sergeant());
        reload();
        army.recover(leader.id);
        assertThrows(IllegalStateException.class,()->army.recover(leader.id));
        army.veterans().add(VeteranReserve.Record.of(leader));
        var next = army.form("other",6,250,159,true);
        assertEquals(leader.id,next.leader);
        assertEquals(6,army.dismiss(next));
        reload();
        var last = army.form("chief",6,250,159,true);
        var returned = army.serviceRecord(leader.id);
        assertEquals(record.name(),returned.name());
        assertEquals(record.variant(),returned.variant());
        assertEquals(last.id,returned.squad());
        assertEquals(1,returned.wounds());
        assertEquals(3,returned.tours());
        assertEquals(11,returned.service());
        army.kill(leader.id,200,s->{});
        army.patientLost(leader.id);
        assertThrows(IllegalStateException.class,()->army.recover(leader.id));
        assertEquals(ServiceRecord.State.DEAD,army.serviceRecord(leader.id).state());
    }

    @Test void aLostDriverCannotBeRehiredAsAVeteranOrCountedAsACombatCasualty() {
        long id = army.issueStaff("driver");
        assertTrue(army.staffLost(id));
        assertFalse(army.releaseStaff(id));
        assertFalse(army.staffLost(id));
        reload();
        assertEquals(ServiceRecord.State.DEAD,army.serviceRecord(id).state());
        assertFalse(army.wasIssued(id));
        assertFalse(army.staff(id,"driver"));
        assertEquals(0,army.losses(true));
    }

    @Test void groupOrderRejectsAnUnavailableShelterWithoutReplacingEitherRoute() {
        army.bind(nav);
        var a = army.form("chief",3,250,159,true);
        var b = army.form("chief",3,250,159,true);
        String selection = a.id+","+b.id;
        var changes = new ArrayList<MapPlan.Change>();
        for (int x=246; x<=254; x++) {
            changes.add(new MapPlan.Change(x,64,176,MapPlan.Tile.COBBLESTONE));
            changes.add(new MapPlan.Change(x,65,176,MapPlan.Tile.COBBLESTONE));
        }
        nav.changes("wall",changes);
        assertTrue(CommandPlan.apply(army,"chief",selection,"shelter",250,175,map,0,false,s->true,nav)
                .startsWith("Приказ принят"));
        for (var f : army.fighters()) army.adjustTarget(army.squad(f.squad),f);
        var targets = army.fighters().stream().map(f->List.of(f.targetX,f.targetY,f.targetZ)).toList();
        assertEquals(6,targets.stream().distinct().count());
        reload();
        nav.changes("wall",List.of());
        assertEquals("Нет свободного укрытия",
                CommandPlan.apply(army,"chief",selection,"shelter",0,0,map,0,false,s->true,nav));
        assertEquals("shelter",army.squad(a.id).action);
        assertEquals("shelter",army.squad(b.id).action);
        assertEquals(targets,army.fighters().stream().map(f->List.of(f.targetX,f.targetY,f.targetZ)).toList());
    }

    @Test void aDelayedRearRankDoesNotConfirmArrivalOrReleaseTheNextStage() {
        army.bind(nav);
        var squad = army.form("chief",3,250,159,true);
        String selection = Long.toString(squad.id);
        CommandPlan.apply(army,"chief",selection,"gather",250,159,map,0,false,s->true,nav);
        CommandPlan.apply(army,"chief",selection,"add_ARRIVAL_hold",250,180,map,0,false,s->true,nav);
        var lead = army.lead(squad);
        var rear = army.fighter(squad.members.getLast());
        rear.z += 38;
        army.adjustTarget(squad,lead);
        assertTrue(lead.waitingForRear);
        squad.plan.assigned = true;
        var before = CommandPlan.status(army,squad,nav,5);
        assertEquals(CommandPlan.Progress.ADVANCING,before.progress());
        CommandPlan.update(army,5,false,400,s->true,s->{},nav);
        assertEquals("gather",squad.action);
        rear.z = 159;
        army.adjustTarget(squad,lead);
        assertFalse(lead.waitingForRear);
        assertEquals(CommandPlan.Progress.COMPLETE,CommandPlan.status(army,squad,nav,10).progress());
        CommandPlan.update(army,10,false,400,s->true,s->{},nav);
        assertEquals("hold",squad.action);
        assertTrue(squad.revision()>before.revision());
        assertEquals(CommandPlan.Progress.ACCEPTED,CommandPlan.status(army,squad,nav,10).progress());
        army.kill(lead.id,11,s->{});
        assertEquals("lastbahmut.04.order.leader",CommandPlan.status(army,squad,nav,12).reasonKey());
        army.closeOrders();
        reload();
        assertTrue(CommandPlan.views(army,"chief",12).get(squad.id).queue().isEmpty());
    }
}

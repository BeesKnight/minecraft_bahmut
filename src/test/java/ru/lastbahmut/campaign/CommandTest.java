package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.campaign.Campaign.Presence;
import ru.lastbahmut.campaign.Campaign.Unit;
import static org.junit.jupiter.api.Assertions.*;

class CommandTest {
    private static final List<Player> OBSERVER = List.of(new Player("alex",250,50,false));

    private static void run(Campaign c,int ticks) {
        for (int i=0;i<ticks;i++) c.tick(OBSERVER,List.of());
    }

    private static List<Long> staff(Campaign c) {
        return c.units().stream().map(Unit::id).filter(id -> c.isGeneral(id) || c.isOfficer(id)).toList();
    }

    @Test void commandPassesAfterThirtySecondsWithoutAFreeUnitOrInformationLeak() {
        var c = Campaign.start("blitz",1,6,9);
        c.skipPreparation();
        run(c,1);
        assertTrue(c.enemyFireReady());
        var chief = c.units().stream().map(Unit::id).filter(c::isGeneral).findFirst().orElseThrow();
        var deputies = c.units().stream().map(Unit::id).filter(c::isOfficer).toList();
        assertTrue(deputies.size() >= 2);
        int size = c.units().size(), reserve = c.enemyReserve();
        c.killed(chief);
        c.killed(chief);
        assertFalse(c.enemyFireReady());
        assertTrue(c.reports().isEmpty());
        run(c,300);
        c = Campaign.load(c.save());
        run(c,299);
        assertFalse(c.enemyFireReady());
        assertEquals(0,c.units().stream().map(Unit::id).filter(c::isGeneral).count());
        run(c,1);
        assertEquals(1,c.units().stream().map(Unit::id).filter(c::isGeneral).count());
        assertTrue(deputies.stream().anyMatch(c::isGeneral));
        assertTrue(c.enemyFireReady());
        assertEquals(size-1,c.units().size());
        assertEquals(reserve,c.enemyReserve());
        assertEquals(1,c.losses(false));
        assertEquals(c.save(),Campaign.load(c.save()).save());
    }

    @Test void theLastOrderSurvivesWhenAllOfficersHaveFallen() {
        var c = Campaign.start("blitz",1,6,813);
        c.skipPreparation();
        run(c,2);
        var patrol = c.units().stream().filter(u -> u.role().equals("spider")).findFirst().orElseThrow();
        staff(c).forEach(c::killed);
        int reserve = c.enemyReserve();
        run(c,1500);
        assertEquals(reserve,c.enemyReserve());
        assertFalse(c.enemyFireReady());
        assertTrue(c.commandReport().startsWith("Последний приказ"));
        assertTrue(staff(c).isEmpty());
        assertTrue(c.units().stream().anyMatch(u -> u.id()==patrol.id() && u.z() < patrol.z()-100));
        assertEquals(c.save(),Campaign.load(c.save()).save());
    }

    @Test void aLostGunnerMustBePaidForAndTravelAgain() {
        var c = Campaign.start("blitz",1,6,4);
        c.skipPreparation();
        run(c,1201);
        var ids = c.enemyGunners();
        assertEquals(2,ids.size());
        for (var unit : c.units()) if (ids.contains(unit.id()))
            assertTrue(Math.hypot(unit.x()-c.enemyBattery().x(),unit.z()-c.enemyBattery().z()) <= 3);
        int stock = c.enemyShells();
        assertFalse(c.enemyFireMission(-1));
        assertFalse(c.enemyFireMission(stock+1));
        assertTrue(c.enemyFireMission(6));
        assertEquals(stock-6,c.enemyShells());
        c.killed(ids.getFirst());
        assertFalse(c.enemyFireMission(1));
        c = Campaign.load(c.save());
        run(c,3599);
        assertEquals(1,c.enemyGunners().size());
        int reserve = c.enemyReserve();
        run(c,1);
        assertEquals(2,c.enemyGunners().size());
        assertTrue(c.enemyGunners().contains(ids.getLast()));
        assertFalse(c.enemyGunners().contains(ids.getFirst()));
        assertEquals(reserve-1,c.enemyReserve());
        assertEquals(c.save(),Campaign.load(c.save()).save());
    }

    @Test void smokeScreensBothHeadquartersAndRemoteShellsRespectProjectionAndSide() {
        var c = Campaign.start("blitz",1,6,5);
        c.shellDamage((x,z) -> false,(x,z) -> z>=55 && z<=60);
        var observed = c.units().stream().map(u -> new Presence(u.id(),250,u.human() ? 50 : 64,20)).toList();
        c.skipPreparation();
        for (int i=0;i<1500;i++) c.tick(OBSERVER,observed);
        assertTrue(c.enemyTargets().isEmpty());
        assertTrue(c.reports().isEmpty());
        c.shellDamage(null,null);
        // The hostile observers are isolated at our headquarters. Allow travel and relay delay.
        for (int i=0;i<2000;i++) c.tick(OBSERVER,observed);
        assertFalse(c.reports().isEmpty());
        assertFalse(c.enemyTargets().isEmpty());
        c = Campaign.load(c.save());
        var protectedId = observed.getFirst().id();
        int enemyLosses = c.losses(false);
        c.shell(250,50,Set.of(protectedId),false,50,35);
        assertTrue(c.losses(true)>0);
        assertEquals(enemyLosses,c.losses(false));
        assertTrue(c.units().stream().anyMatch(u -> u.id()==protectedId));
    }

    @Test void aSapperOnlyDisappearsAfterATargetWasActuallyBreached() {
        var c = Campaign.start("blitz",1,6,2);
        c.breach((x,z) -> false);
        c.skipPreparation();
        run(c,1100);
        var sapper = c.units().stream().filter(u -> u.role().equals("sapper")).findFirst().orElseThrow();
        AtomicInteger hits = new AtomicInteger();
        c.breach((x,z) -> hits.incrementAndGet() > 0);
        run(c,20);
        assertTrue(hits.get() > 0);
        assertTrue(c.units().stream().noneMatch(u -> u.id()==sapper.id()));
        assertTrue(c.losses(false)>0);
        Campaign.load(c.save());
    }

    @Test void aCorruptChainOfCommandCannotPromoteAnAllyOrChangeItsIdentity() {
        var c = Campaign.start("blitz",1,6,5);
        var raw = JsonParser.parseString(c.save()).getAsJsonObject();
        raw.getAsJsonObject("command").addProperty("general",c.units().getFirst().id());
        assertThrows(IllegalArgumentException.class, () -> Campaign.load(raw.toString()));
        raw.addProperty("schema",2);
        raw.remove("command");
        var depot = raw.getAsJsonObject("depot");
        depot.getAsJsonObject("items").remove("REINFORCED");
        depot.getAsJsonObject("jobs").remove("REINFORCED");
        var legacy = Campaign.load(raw.toString());
        assertEquals(c.units().size(),legacy.units().size());
        assertEquals(0,legacy.reinforced());
        assertEquals(1,legacy.units().stream().map(Unit::id).filter(legacy::isGeneral).count());
    }

    @Test void aWarehouseHitStopsIssuingRoundsUntilItsRepairSurvivesReload() {
        var c = Campaign.start("blitz",1,6,2);
        c.skipPreparation();
        run(c,1);
        assertTrue(c.enemyFireReady());
        int shells = c.enemyShells();
        c.shell(226,539,Set.of(),true,10,5);
        assertFalse(c.enemyFireMission(1));
        assertTrue(c.enemyLogistics().contains("склад на ремонте"));
        run(c,800);
        c = Campaign.load(c.save());
        run(c,399);
        assertFalse(c.enemyFireReady());
        assertEquals(shells,c.enemyShells());
        run(c,1);
        assertTrue(c.enemyFireReady());
    }

    @Test void witchSupportsOneNearbyWoundedUnitAndRemoteMarchRespectsCraters() {
        var c = Campaign.start("blitz",1,6,2);
        c.skipPreparation();
        run(c,901);
        var witch = c.units().stream().filter(u -> u.role().equals("witch")).findFirst().orElseThrow();
        var other = c.units().stream().filter(u -> u.squad()==witch.squad() && u.id()!=witch.id()).findFirst().orElseThrow();
        var flat = Campaign.load(c.save());
        c.shellDamage((x,z) -> true,null);
        run(c,100);
        run(flat,100);
        var slow = c.units().stream().filter(u -> u.id()==witch.id()).findFirst().orElseThrow();
        var fast = flat.units().stream().filter(u -> u.id()==witch.id()).findFirst().orElseThrow();
        assertTrue(slow.z() > fast.z());
        var next = List.of(new Presence(witch.id(),250,500,20),new Presence(other.id(),250,502,9));
        for (int i=0;i<100;i++) c.tick(OBSERVER,next);
        assertTrue(c.healed(other.id()));
        assertEquals(14,c.units().stream().filter(u -> u.id()==other.id()).findFirst().orElseThrow().health());
        Campaign.load(c.save());
    }
}

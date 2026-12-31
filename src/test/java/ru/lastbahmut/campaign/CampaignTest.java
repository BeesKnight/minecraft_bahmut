package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.campaign.Campaign.Presence;

import static org.junit.jupiter.api.Assertions.*;

class CampaignTest {
    private static final List<Player> HERE = List.of(new Player("alex", 250, 50, true));
    private static final List<Player> SPECTATING = List.of(new Player("alex", 250, 50, false));

    private static void run(Campaign c, List<Player> players, int ticks) {
        for (int i=0; i<ticks; i++) c.tick(players, List.of());
    }

    @Test void liveApproachesAndShellCoverSurviveReloadAndAnOrderOverridesThem() {
        var c=Campaign.start("blitz",1,6,4107);
        c.recruit("alex",6);
        long squad=c.squads("alex").getFirst();
        c.skipPreparation();
        c.tick(HERE,List.of());
        var team=c.units().stream().filter(u->u.squad()==squad)
                .map(u->new Presence(u.id(),80,455,20)).toList();
        long first=team.getFirst().id();
        c.order("alex",squad,"assault",80,500);
        for(int i=0;i<12;i++)c.tick(HERE,team);
        assertNotEquals(ru.lastbahmut.military.Approach.Task.MARCH,c.task(squad));
        c.shell(82,455,Set.of(first),false,10,5);
        assertTrue(c.sheltering(first));
        var copy=Campaign.load(c.save());
        assertEquals(c.task(squad),copy.task(squad));
        assertTrue(copy.sheltering(first));
        assertEquals(c.save(),copy.save());
        copy.order("alex",squad,"retreat",80,430);
        assertFalse(copy.sheltering(first));
        assertEquals(ru.lastbahmut.military.Approach.Task.MARCH,copy.task(squad));
        assertEquals(0,copy.pursuit(first));
    }

    @Test void commandsBoundHowFarInfantryCanBeDrawnFromTheirPost() {
        var c=Campaign.start("blitz",1,6,4107);
        c.recruit("alex",4);
        long squad=c.squads("alex").getFirst();
        long id=c.units().stream().filter(u->u.squad()==squad).findFirst().orElseThrow().id();
        assertTrue(c.anchored(id));
        c.order("alex",squad,"hold",250,65);
        assertEquals(4,c.pursuit(id));
        c.order("alex",squad,"cover",250,65);
        assertEquals(7,c.pursuit(id));
        c.order("alex",squad,"retreat",250,50);
        assertEquals(0,c.pursuit(id));
    }

    @Test void emptyFrontAllowsANewcomerButManualPauseStillHolds() {
        var c=Campaign.start("blitz",1,4,4107);
        c.tick(List.of(),List.of());
        int reserve=c.reserve();
        c.pause(true);
        assertFalse(c.admitReinforcement());
        c.pause(false);
        assertFalse(c.respawn());
        assertTrue(c.admitReinforcement());
        assertEquals(reserve-1,c.reserve());
        assertEquals(0,c.ticks());
        c=Campaign.load(c.save());
        c.tick(HERE,List.of());
        assertEquals(1,c.ticks());
    }

    @Test void allProfilesAndBudgetsSurviveReload() {
        for (var profile : Profile.values()) for (int difficulty = 0; difficulty <= 3; difficulty++) {
            for (int size : List.of(1, 4, 6, 12)) {
                var c = Campaign.start(profile.key, difficulty, size, 17);
                assertEquals(profile.sectors*3 + 6, c.objectives().size());
                assertEquals(profile.men(size), c.reserve() + c.units().stream().filter(Campaign.Unit::human).count());
                assertEquals(profile.potential(size, difficulty),
                    c.enemyReserve() + c.units().stream().filter(u -> !u.human()).count());
                assertEquals(profile.preparation/20, c.preparationLeft());
                assertEquals(c.save(), Campaign.load(c.save()).save());
            }
        }
        assertThrows(IllegalArgumentException.class, () -> Campaign.start("mill", 0, 6, 0));
        assertThrows(IllegalArgumentException.class, () -> Campaign.start("blitz", 1, 13, 0));
    }

    @Test void twoIndependentPausesNoRefillAndNoCaptureDuringPreparation() {
        var c = Campaign.start("long", 1, 6, 4107);
        var invader = List.of(new Player("alex", 500, 4920, true));
        run(c, invader, 19*1200);
        assertEquals(60, c.preparationLeft());
        assertTrue(c.objectives().stream().noneMatch(o -> o.disabled() || o.progress() != 0));
        c.pause(true);
        run(c, List.of(), 200);
        c = Campaign.load(c.save());
        run(c, HERE, 100);
        assertTrue(c.paused());
        c.pause(false);
        int stock = c.reserve();
        run(c, List.of(), 4000);
        assertTrue(c.paused());
        assertEquals(60, c.preparationLeft());
        run(c, HERE, 1200);
        assertFalse(c.paused());
        assertEquals(0, c.preparationLeft());
        assertEquals(stock, c.reserve());
        assertEquals(20*1200, c.ticks());
        assertFalse(c.skipPreparation());
    }

    @Test void winRequiresThreeDifferentMagnetsAndIsFinal() {
        var c = Campaign.start("blitz", 1, 6, 17);
        c.skipPreparation();
        for (int x : List.of(228, 250, 272)) {
            var near = List.of(new Player("a",x,570,true),new Player("b",x,570,true));
            run(c, near, 580);
            assertFalse(c.finished());
            c = Campaign.load(c.save());
            run(c, near, 20);
        }
        assertEquals("human", c.winner());
        long end = c.ticks();
        run(c,HERE,600);
        assertEquals(end,c.ticks());
        assertFalse(c.respawn());
        assertEquals(1, c.drainEvents().stream().filter(e -> e.startsWith("Победа")).count());
        assertEquals("human", Campaign.load(c.save()).winner());
    }

    @Test void squadsUseOnePoolAndMicromanagementCannotOverrideAnotherPlayer() {
        Campaign c = Campaign.start("long", 1, 6, 0);
        int initial = c.reserve();
        c.recruit("alex",4);
        c.recruit("alex",4);
        long first = c.squads("alex").getFirst();
        c.order("alex",first,"hold",495,105);
        c.order("alex",0,"follow",500,110);
        assertEquals("Нет доступных отрядов", c.order("steve",first,"hold",220,44));
        assertEquals(initial-8, c.reserve());
        c.recruit("alex",4);
        c.recruit("alex",4);
        assertEquals(3,c.squads("alex").size());
        c.setOfficer("alex",true);
        c.recruit("alex",4);
        assertEquals(4,c.squads("alex").size());
        var follower = c.squads("alex").get(1);
        long sergeant = c.units().stream().filter(u -> u.squad()==follower).findFirst().orElseThrow().id();
        c.killed(sergeant);
        c.killed(sergeant);
        assertEquals(1,c.losses(true));
        var march = List.of(new Player("alex", 500, 210, true));
        run(c,march,220);
        assertTrue(c.units().stream().filter(u -> u.squad()==first).allMatch(u -> u.z() < 110));
        assertTrue(c.units().stream().filter(u -> u.squad()==follower).allMatch(u -> u.z() > 110));
        assertTrue(c.demobilize("alex",follower).contains("распустится"));
        assertTrue(c.commands("alex").get(follower).demobilizing());
        c.order("alex",follower,"follow",0,0);
        assertTrue(c.demobilize("alex",first).contains("распустится"));
        assertEquals(initial-16,c.reserve());
        run(c,march,600);
        assertFalse(c.squads("alex").contains(first));
        assertEquals(initial-12,c.reserve());
        assertTrue(c.respawn());
        assertEquals(initial-13,Campaign.load(c.save()).reserve());
    }

    @Test void projectionsHaveSingleOwnersAndDeadOnesCannotReturn() {
        Campaign c = Campaign.start("blitz",1,4,0);
        var soldier = c.units().getFirst();
        long id = soldier.id();
        int count = c.units().size();
        for (int i=0;i<10;i++) {
            c.tick(HERE,List.of(new Presence(id,232,65,11),new Presence(id,250,42,19)));
            var live = c.units().getFirst();
            assertEquals(232,live.x());
            assertEquals(65,live.z());
            assertEquals(11,live.health());
            c.tick(HERE,List.of());
            c = Campaign.load(c.save());
            assertEquals(count,c.units().size());
        }
        c.killed(id);
        c.tick(HERE, List.of(new Presence(id,250,60,20)));
        Set<Long> alive = c.units().stream().map(Campaign.Unit::id).collect(Collectors.toSet());
        assertEquals(count-1,alive.size());
        assertFalse(alive.contains(id));
    }

    @Test void attackersMarchFromTheirSideToARealFinalEvenIfNoHumanCanFight() {
        Campaign c = Campaign.start("blitz",1,6,0);
        for (var unit : c.units()) if (unit.human()) c.killed(unit.id());
        c.skipPreparation();
        c.tick(SPECTATING,List.of());
        assertTrue(c.units().stream().allMatch(u -> !u.human() && u.z() >= 540));
        run(c,SPECTATING,1500);
        assertFalse(c.finished());
        Campaign restored = Campaign.load(c.save());
        run(c,SPECTATING,12000);
        run(restored,SPECTATING,12000);
        assertEquals(c.save(),restored.save());
        assertEquals("mob",c.winner());
        assertEquals(25,c.respawnSeconds());
    }

    @Test void malformedSnapshotsFailClosed() {
        Campaign c = Campaign.start("blitz",1,6,0);
        String snapshot = c.save();
        for (String key : List.of("schema","mapVersion","potential")) {
            var json = JsonParser.parseString(snapshot).getAsJsonObject();
            json.addProperty(key,9999);
            assertThrows(IllegalArgumentException.class, () -> Campaign.load(json.toString()));
        }
        assertThrows(IllegalArgumentException.class, () -> Campaign.load("{}"));
        assertThrows(IllegalArgumentException.class, () -> Campaign.load("broken"));
    }

    @Test void loadingMidResupplyKeepsShotsAndDriverBoundToOneTrip() {
        var c = Campaign.start("blitz", 1, 6, 0);
        c.recruit("alex", 4);
        var squad = c.squads("alex").getFirst();
        assertTrue(c.order("alex",squad,"hold",250,199).startsWith("Приказ получен"));
        var archer = c.units().stream().filter(u -> u.squad()==squad && u.role().equals("archer"))
            .findFirst().orElseThrow();
        for (int i=0;i<24;i++) assertTrue(c.shoot(archer.id()));
        assertFalse(c.shoot(archer.id()));
        assertFalse(c.armed(archer.id()));
        int before = c.reserve();
        run(c,HERE,320);
        assertEquals(1,c.convoys().size());
        assertEquals(before-1,c.reserve());
        var restored = Campaign.load(c.save());
        assertEquals(c.convoys(),restored.convoys());
        run(restored,HERE,1800);
        assertTrue(restored.armed(archer.id()));
        assertEquals(before,restored.reserve());
        assertEquals(0,restored.convoys().size());
        Campaign.load(restored.save());
    }

    @Test void shellHitsOnlyRemoteEnemiesAndExcludesFreshlySpawnedProjections() {
        Campaign c = Campaign.start("blitz", 1, 6, 0);
        c.skipPreparation();
        c.tick(HERE,List.of());
        var enemy = c.units().stream().filter(u -> !u.human()).findFirst().orElseThrow();
        c.shell(enemy.x(),enemy.z(),Set.of(enemy.id()));
        assertTrue(c.losses(false)>0);
        assertEquals(20, c.units().stream().filter(u -> u.id()==enemy.id()).findFirst().orElseThrow().health());
        assertEquals(0,c.losses(true));
        Campaign.load(c.save());
    }

    @Test void aBrokenBridgeCannotStopTheEnemyFromUsingTheWesternFord() {
        Campaign c = Campaign.start("blitz",1,4,0);
        for (var unit : c.units()) if (unit.human()) c.killed(unit.id());
        c.bridge(false);
        c.skipPreparation();
        boolean usedFord = false;
        for (int i=0;i<2400 && !c.finished();i++) {
            run(c,SPECTATING,10);
            for (var unit : c.units()) if (Math.abs(unit.z()-330)<5) {
                assertTrue(Math.abs(unit.x()-70)<4);
                usedFord = true;
            }
        }
        assertTrue(usedFord);
        assertEquals("mob",c.winner());
    }

    @Test void sixHoursOfStalemateWithRepeatedSavesDoNotGrantVictory() {
        Campaign c = Campaign.start("long",1,6,104);
        // Freeze projected formations on both sides to isolate the clock from a real capture.
        List<Presence> projected = List.of();
        for (int tick=0; tick<=432000; tick++) {
            if (tick%300 == 0) projected = c.units().stream()
                .map(u -> new Presence(u.id(),u.x(),u.z(),u.health())).toList();
            c.tick(HERE,projected);
            if (tick%12000 == 0) c = Campaign.load(c.save());
        }
        assertEquals(432001,c.ticks());
        assertEquals("none",c.winner());
        // The twelfth reinforcement convoy has only just entered the map.
        assertEquals(300-24+11*5,c.reserve());
        assertEquals(1200+11*100-24*24,c.rations());
        assertEquals(1,c.convoys().stream().filter(Campaign.Convoy::human).count());
    }
}

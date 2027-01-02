package ru.lastbahmut.campaign;

import com.google.gson.Gson;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Chronicle.Contribution;
import ru.lastbahmut.campaign.Chronicle.Kind;
import ru.lastbahmut.maps.BattleMap;
import static org.junit.jupiter.api.Assertions.*;

class ChronicleTest {
    @Test void onlyFriendlyControlTransitionsAreVisibleAndDisabledMagnetsLeaveTheMap() {
        var log = new Chronicle();
        var ours = new Campaign.Objective("magnet", true, "human", 20, 40, 0, 600, false, true);
        var disabled = new Campaign.Objective("magnet", true, "human", 20, 40, 0, 600, true, true);
        var hidden = new Campaign.Objective("hidden", false, "mob", 50, 80, 0, 1200, false, true);
        log.snapshot(0, List.of(ours, hidden), List.of());
        log.front(2, List.of(disabled, hidden));
        log.front(3, List.of(ours, hidden));
        log.loss(4, 9, 3, false);
        log.evacuation(5, 2, 1, "medic", 0);
        log.finish(new Campaign.Outcome(6, "none", 1, 0, 0, 1, 0, 0, 0, 0, 1, 0,
                List.of(), List.of(ours, hidden), java.util.Map.of("medic", new Campaign.Contribution(0, null))));
        var view = log.publicReplay("medic");
        assertEquals(List.of(new Chronicle.PublicPoint(20,40)),view.initial());
        assertEquals(List.of(Chronicle.PublicKind.LOST, Chronicle.PublicKind.CLAIM,
                Chronicle.PublicKind.EVACUATION, Chronicle.PublicKind.FINISH),
                view.changes().stream().map(Chronicle.PublicChange::kind).toList());
        assertEquals(1,view.changes().get(2).quantity());
        assertTrue(view.changes().get(2).personal());
        assertEquals(0,view.changes().getLast().quantity());
        assertFalse(view.truncated());
    }

    @Test void publicReplayFiltersBeforeTrimmingAndRetainsPersonalTotalsAcrossReload() {
        var log = new Chronicle();
        var home = new Campaign.Objective("home", false, "human", 20, 40, 0, 1200, false, true);
        var hidden = new Campaign.Objective("secret", true, "mob", 999, 777, 0, 600, true, true);
        var secret = new Campaign.Unit(10, false, "general", 11, 999, 777, 20, 999, 777);
        log.snapshot(0, List.of(home, hidden), List.of(secret));
        log.loss(1, secret.id(), secret.squad(), false);
        log.revived(2, "other", "private-name");
        log.revived(3, "medic", "patient");
        log.front(4, List.of(new Campaign.Objective("home", false, "mob", 20, 40, 0, 1200, false, false)));
        for (int tick = 5; tick < 2100; tick++) log.receipt(tick, tick, 0, 1);
        log.revived(2100, "other", "another");
        log.revived(2101, "medic", "patient");
        assertNull(log.publicReplay("medic"));
        var service = new Chronicle.Personal(0, 2, 0, 0, 0, 0, 0, 0);
        log.finish(new Campaign.Outcome(2102, "none", 1, 0, 0, 1, 2095, 0, 12, 0, 0, 0,
                List.of(), List.of(), java.util.Map.of("medic", new Campaign.Contribution(2, service),
                "other", new Campaign.Contribution(0, null))));
        assertNull(log.publicReplay("stranger"));
        var replay = log.publicReplay("medic");
        assertTrue(replay.truncated());
        assertTrue(replay.initial().isEmpty());
        assertEquals(96, replay.changes().size());
        assertEquals(2, replay.captures());
        assertEquals(service, replay.personal());
        assertEquals(1, replay.changes().stream().filter(Chronicle.PublicChange::personal).count());
        assertEquals(1, replay.earlier().stream().filter(Chronicle.PublicTotal::personal)
                .mapToLong(Chronicle.PublicTotal::events).sum());
        assertEquals(2095, replay.earlier().stream().filter(e -> e.kind() == Chronicle.PublicKind.DELIVERY)
                .mapToLong(Chronicle.PublicTotal::quantity).sum()
                + replay.changes().stream().filter(e -> e.kind() == Chronicle.PublicKind.DELIVERY)
                .mapToLong(Chronicle.PublicChange::quantity).sum());
        assertTrue(replay.changes().stream().allMatch(e -> e.x() == -1 && e.z() == -1));
        var codec = new Gson();
        var saved = codec.fromJson(codec.toJson(log), Chronicle.class);
        saved.validate(2102);
        assertEquals(replay, saved.publicReplay("medic"));
        String packet = codec.toJson(replay);
        for (var secretValue : List.of("999", "777", "secret", "general", "patient", "other", "medic"))
            assertFalse(packet.contains(secretValue), secretValue);
        assertTrue(packet.length() < 16_384);
    }

    @Test void boundedReplayFoldsOldChangesIntoItsFirstFrame() {
        var log = new Chronicle();
        var start = new Campaign.Objective("flag1", false, "human", 20, 40, 0, 1200, false, true);
        var captured = new Campaign.Objective("flag1", false, "mob", 20, 40, 0, 1200, false, true);
        var unit = new Campaign.Unit(2, true, "infantry", 1, 20, 40, 20, 20, 40);
        log.snapshot(0, List.of(start), List.of(unit));
        log.front(2, List.of(captured));
        log.front(3, List.of(captured));
        log.loss(4, 2, 1, true);
        for (int tick = 5; tick < 2053; tick++) log.evacuation(tick, 1, 1);
        var copy = new Gson().fromJson(new Gson().toJson(log), Chronicle.class);
        copy.validate(2052);
        assertEquals(log.replay(), copy.replay());
        assertEquals(2048, copy.replay().changes().size());
        assertEquals(3, copy.replay().firstSequence());
        assertEquals("mob", copy.replay().initial().front().getFirst().owner());
        assertTrue(copy.replay().initial().people().isEmpty());
    }

    @Test void theClosingFrameIsImmutableAndCannotBeReplayedTwice() {
        var log = new Chronicle();
        log.snapshot(0, List.of(), List.of());
        var result = new Campaign.Outcome(50, "human", 3, 0, 2, 4, 7, 0, 12, 1, 2, 0,
                List.of(), List.of(), java.util.Map.of());
        log.finish(result);
        log.finish(result);
        log.loss(51, 10, 4, true);
        assertEquals(1, log.replay().changes().size());
        assertEquals(Chronicle.Change.FINISH, log.replay().changes().getFirst().kind());
        var copy = new Gson().fromJson(new Gson().toJson(log), Chronicle.class);
        copy.validate(50);
        assertEquals(result, copy.replay().outcome());
    }

    @Test void firstFlagHasRealCaptureTickAndSurvivesAChangeOfHands() {
        var battle=Campaign.start("long",1,1,7);
        var log=new Chronicle();
        battle.chronicle(log);
        battle.solo("player");
        assertTrue(battle.openFront("player",1));
        var flag=BattleMap.load("long").flags().get(4);
        var online=List.of(new Campaign.Player("player",flag.x()+.5,flag.z()+.5,true));
        for(int i=0;i<1800 && battle.captures("player")==0;i++) {
            if(i%20==0)for(var f:battle.units())
                if(!f.human() && Math.hypot(f.x()-flag.x(),f.z()-flag.z())<24)battle.killed(f.id());
            battle.tick(online,List.of());
        }
        assertEquals(1,battle.captures("player"));
        var first=log.first(Kind.FLAG);
        assertEquals(battle.ticks(),first.tick());
        assertTrue(first.text().contains(flag.x()+" / "+flag.z()));
        log.captured(battle.ticks()+300,1,2);
        assertEquals(first,log.first(Kind.FLAG));
    }

    @Test void onlySurvivorsOfADamagedSquadActuallyBackAtTheBarracksCount() {
        var battle=Campaign.start("blitz",1,6,1);
        var log=new Chronicle();
        var service=new Contribution();
        log.bind(key->service);
        battle.chronicle(log);
        var rear=BattleMap.load("blitz").spawn(true);
        var online=List.of(new Campaign.Player("officer",rear.x(),rear.z()+100,true));
        battle.recruit("officer",4);
        long id=battle.squads("officer").getFirst();
        for(int t=0;t<500;t++)battle.tick(online,List.of());
        battle.killed(battle.units().stream().filter(u->u.squad()==id).findFirst().orElseThrow().id());
        battle.demobilize("officer",id);
        battle.order("officer",id,"follow",0,0);
        assertNull(log.first(Kind.SQUAD));
        assertTrue(service.report().isEmpty());
        battle.demobilize("officer",id);
        var codec=new Gson();
        battle=Campaign.load(battle.save());
        log=codec.fromJson(codec.toJson(log),Chronicle.class);
        log.bind(key->service);
        battle.chronicle(log);
        for(int t=0;t<3000 && !battle.squads("officer").isEmpty();t++)battle.tick(online,List.of());
        assertNotNull(log.first(Kind.SQUAD));
        assertTrue(log.first(Kind.SQUAD).text().contains("№"+id));
        assertEquals(List.of("Выведено в резерв после потерь · 3"),service.report());
        log.returned(battle.ticks(),"officer",id,3,true);
        assertEquals(List.of("Выведено в резерв после потерь · 3"),service.report());
        log.validate(battle.ticks());
    }

    @Test void completedDressingsFollowTheHelperIntoTheDepartedRosterAndSurviveReload() {
        var battle=Campaign.start("blitz",1,6,56);
        var log=new Chronicle();
        var doctor=new Contribution();
        var active=new HashMap<String,Contribution>();
        var departed=new HashMap<String,Contribution>();
        active.put("medic",doctor);
        log.bind(id->active.getOrDefault(id,departed.get(id)));
        battle.chronicle(log);
        var players=List.of(new Campaign.Player("medic",250,50,true));
        long id=battle.units().stream().filter(Campaign.Unit::human).findFirst().orElseThrow().id();
        battle.killed(id);
        var rescue=battle.rescue();
        assertTrue(rescue.aid(id,"medic",true,0));
        assertFalse(rescue.continueAid(rescue.dressings().getFirst(),false,1));
        assertTrue(doctor.report().isEmpty());
        assertTrue(rescue.aid(id,"medic",true,1));
        var attempt=rescue.dressings().getFirst();
        battle.rescue(id);
        for(int tick=1;tick<=334;tick++) {
            rescue.continueAid(attempt,true,tick);
            battle.tick(players,List.of());
        }
        assertFalse(rescue.continueAid(attempt,true,335));
        assertEquals(List.of("Перевязок 1 · подъёмов 0"),doctor.report());
        assertNull(log.first(Kind.CARE));
        var gson=new Gson();
        departed.put("medic",gson.fromJson(gson.toJson(active.remove("medic")),Contribution.class));
        battle=Campaign.load(battle.save());
        battle.chronicle(log);
        var observer=List.of(new Campaign.Player("other",250,50,true));
        for(int tick=335;tick<=3000;tick++)battle.tick(observer,List.of());
        assertEquals(1,battle.rescue().saved());
        var saved=departed.get("medic");
        saved.validate();
        assertEquals(2,saved.report().size());
        assertEquals("medic",log.first(Kind.CARE).actor());
        assertTrue(log.summary(key->"Лекарь").getFirst().contains("Лекарь"));
    }
}

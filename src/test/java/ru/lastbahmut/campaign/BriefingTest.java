package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BriefingTest {
    private static final List<Campaign.Player> ONLINE = List.of(new Campaign.Player("a",250,50,true));

    @Test void commandReturnsOnlyAfterFiveSecondsAndSurvivesSaving() {
        var battle = Campaign.start("blitz",1,6,9);
        battle.recruit("a",4);
        var squad = battle.squads("a").getFirst();
        var team = battle.units().stream().filter(u -> u.squad()==squad).map(Campaign.Unit::id).toList();
        assertTrue(battle.isCommander(team.getFirst()));
        battle.killed(team.getFirst());
        var restored = Campaign.load(battle.save());
        for (int tick=0; tick<99; tick++) restored.tick(ONLINE,List.of());
        assertFalse(team.stream().anyMatch(restored::isCommander));
        restored.tick(ONLINE,List.of());
        assertTrue(restored.isCommander(team.get(1)));
        assertFalse(restored.isCommander(team.getFirst()));
    }

    @Test void fieldReportsRespectSightDelayAndExpiryAcrossSave() {
        var c = Campaign.start("blitz",1,6,44);
        assertEquals("Данных недостаточно",c.forecast());
        c.skipPreparation();
        var contact = c.units().stream().map(u -> new Campaign.Presence(u.id(),250,u.human() ? 50 : 64,20)).toList();
        c.sight((a,b) -> false);
        for (int i=0;i<200;i++) c.tick(ONLINE,contact);
        assertTrue(c.reports().isEmpty());
        c.sight((a,b) -> true);
        c.tick(ONLINE,contact);
        long observation = c.ticks();
        assertTrue(c.reports().isEmpty());
        c = Campaign.load(c.save());
        c.sight((a,b) -> false);
        for (int i=0;i<100;i++) c.tick(ONLINE,contact);
        var mark = c.reports().getFirst();
        assertEquals(observation,mark.seen());
        assertEquals(64,mark.z());
        String bulletin = c.forecast();
        for (int i=0;i<2300;i++) c.tick(ONLINE,contact);
        assertEquals("Данных недостаточно",c.forecast());
        assertEquals(List.of("Штаб • " + bulletin), c.drainEvents().stream()
            .filter(s -> s.startsWith("Штаб • ")).toList());
    }

    @Test void playersControlOnlyTheirOwnDoctrineWithoutResettingTheOrder() {
        var c = Campaign.start("blitz",1,6,44);
        c.recruit("a",8);
        var id = c.squads("a").getFirst();
        assertTrue(c.squadInfo("x",id).isEmpty());
        c.order("a",id,"patrol",100,100);
        c.order("a",id,"laststand",50,50);
        c.order("x",id,"cautious",50,50);
        c = Campaign.load(c.save());
        var lines = c.squadInfo("a",id);
        assertTrue(lines.contains("Стрелы 48/48 • пайки тыла " + c.rations()));
        assertTrue(lines.stream().anyMatch(s -> s.startsWith("Патруль (100, 100)")));
        assertTrue(lines.getLast().startsWith("Последний рубеж"));
    }

    @Test void anOldSaveCanUpgradeWithoutDisclosingPositionsAndInvalidIntelligenceIsRejected() {
        var c = Campaign.start("blitz",1,6,44);
        var raw = JsonParser.parseString(c.save()).getAsJsonObject();
        raw.remove("rescue");
        var plan = raw.getAsJsonObject("general");
        for (String field : List.of("friendly","enemy","staff","lastFailure","cost")) plan.remove(field);
        c = Campaign.load(raw.toString());
        assertTrue(c.reports().isEmpty());
        c.intelligence(140,90,1);
        assertTrue(c.reports().isEmpty());
        c.intelligence(140,90,0);
        assertEquals(1,c.reports().size());
        var json = JsonParser.parseString(c.save()).getAsJsonObject();
        json.getAsJsonObject("general").getAsJsonObject("friendly")
            .getAsJsonArray("latest").get(0).getAsJsonObject().addProperty("x",-1);
        assertThrows(IllegalArgumentException.class, () -> Campaign.load(json.toString()));
    }
}

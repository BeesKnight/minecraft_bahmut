package ru.lastbahmut.military;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import static org.junit.jupiter.api.Assertions.*;

class SquadOrdersTest {
    private static final List<Campaign.Player> HERE=List.of(new Campaign.Player("a",250,50,true));
    private static void ticks(Campaign c,int ticks) {for(int i=0;i<ticks;i++)c.tick(HERE,List.of());}

    @Test void delegationRespectsOwnershipStaffLimitsAndOrderContinuity() {
        var c=Campaign.start("blitz",1,6,0);
        c.commanders("staff","deputy");
        c.recruit("a",4);
        long id=c.squads("a").getFirst();
        c.command("a","0","hold",250,70);
        c.command("a","0","add_SIGNAL_hold",250,94);
        c.transfer("b",id,"b");
        assertTrue(c.squads("b").isEmpty());
        c.transfer("staff",id,"b");
        assertTrue(c.squads("a").isEmpty());
        assertTrue(c.squadInfo("a",id).isEmpty());
        assertEquals("Нет доступных отрядов",c.order("a",id,"follow",250,50));
        assertTrue(c.demobilize("b",id).contains("владелец"));
        assertTrue(c.demobilize("a",id).contains("владелец"));
        c=Campaign.load(c.save());
        c.commanders("staff","deputy");
        assertEquals(List.of(id),c.squads("b"));
        assertEquals(1,c.commands("b").get(id).queue().size());
        assertTrue(c.commands("staff",true,k->k).get(id).queue().isEmpty());
        c.transfer("staff",id,null);
        assertEquals(List.of(id),c.squads("a"));
        for(int i=0;i<3;i++)c.recruit("b",3);
        assertTrue(c.transfer("staff",id,"b").contains("нет места"));
        c.setOfficer("b",true);
        c.transfer("staff",id,"b");
        assertEquals(4,c.squads("b").size());
        assertTrue(c.commands("a").isEmpty());
    }

    @Test void deputyTakesOverAbsentCommanderAndHandsBackOnReturn() {
        var c=Campaign.start("blitz",1,4,0);
        c.commanders("chief","deputy");
        c.recruit("a",3);
        long id=c.squads("a").getFirst();
        c.tick(List.of(new Campaign.Player("deputy",250,50,true)),List.of());
        assertEquals(List.of(id),c.squads("deputy"));
        assertTrue(c.commands("deputy").get(id).temporary());
        assertEquals("hold",c.assignments("deputy").getFirst().action());
        c.command("deputy","0","add_SIGNAL_cover",260,70);
        ticks(c,20);
        assertEquals(List.of(id),c.squads("a"));
        assertEquals(1,c.commands("a").get(id).queue().size());
        assertTrue(c.squads("deputy").isEmpty());
    }

    @Test void campaignAppliesItsNormalPermissionPreparationAndPauseRulesToAQueuedAssault() {
        var c=Campaign.start("blitz",1,4,0);
        c.recruit("a",8);
        var id=c.squads("a").getFirst();
        assertTrue(c.command("a","0","add_SIGNAL_assault",250,173).contains("подготовка"));
        c.skipPreparation();
        ticks(c,1);
        c.command("a","0","form_SHIELD",0,0);
        c.command("a","0","hold",250,50);
        c.command("a","0","add_SIGNAL_assault",250,173);
        ticks(c,30);
        assertEquals(1,c.commands("a").get(id).queue().size());
        assertTrue(c.commands("b").isEmpty());
        c.command("b",""+id,"signal",0,0);
        assertFalse(c.commands("a").get(id).released());
        c.command("a","0","signal",0,0);
        c.pause(true);
        var copy=Campaign.load(c.save());
        ticks(copy,100);
        assertEquals(c.ticks(),copy.ticks());
        assertTrue(copy.commands("a").get(id).released());
        copy.pause(false);
        ticks(copy,10);
        assertEquals(CommandPlan.Formation.SHIELD,copy.commands("a").get(id).formation());
        assertTrue(copy.commands("a").get(id).queue().isEmpty());
        assertEquals("assault",copy.assignments("a").getFirst().action());
    }

    @Test void malformedStageCoordinatesAreRejectedButOlderSquadRecordsStillLoad() {
        var c=Campaign.start("blitz",1,4,51);
        c.recruit("a",8);
        var id=c.squads("a").getFirst();
        c.command("a","0","add_GROUP_hold",250,172);
        var json=JsonParser.parseString(c.save()).getAsJsonObject();
        var squad=json.getAsJsonObject("army").getAsJsonObject("squads").getAsJsonObject(""+id);
        squad.getAsJsonObject("plan").getAsJsonArray("queue").get(0).getAsJsonObject().addProperty("x",700);
        assertThrows(IllegalArgumentException.class,()->Campaign.load(json.toString()));
        squad.remove("plan");
        var old=Campaign.load(json.toString());
        assertTrue(old.commands("a").get(id).queue().isEmpty());
        assertEquals(CommandPlan.Formation.LINE,old.commands("a").get(id).formation());
    }
}

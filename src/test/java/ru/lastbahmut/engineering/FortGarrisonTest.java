package ru.lastbahmut.engineering;

import com.google.gson.Gson;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.engineering.FortGarrison.Ally;
import ru.lastbahmut.engineering.FortGarrison.Guard;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.engineering.Blueprint.Kind.*;

final class FortGarrisonTest {
    @Test void theActualHoldOrderReportsArrivalAndDepartureAcrossARealCampaignReload() {
        var c=Campaign.start("blitz",1,2,4107);
        c.roster(List.of("alex","engineer"));
        var players=List.of(new Campaign.Player("alex",250,65,true),new Campaign.Player("engineer",252,65,true));
        c.recruit("alex",8);
        long id=c.squads("alex").getFirst();
        var fort=new Blueprint(BUNKER,225,172,0,1);
        c.navigation().works(List.of(fort));
        c.order("alex",id,"hold",fort.x(),fort.z());
        c.tick(players,List.of());
        assertFalse(c.guardsAtWorks().isEmpty());
        assertEquals("Своих нет",new FortGarrison(c.guardsAtWorks(),List.of()).describe(fort));
        for(int i=0;i<1400;i++)c.tick(players,List.of());
        String expected="Отряд №"+id+" × 4";
        assertEquals(expected,new FortGarrison(c.guardsAtWorks(),List.of()).describe(fort),c.guardsAtWorks().toString());
        var stationed=c.guardsAtWorks().stream().filter(g->!g.role().equals("Внешний дозор")).findFirst().orElseThrow();
        c.passengerRoster(Set.of(stationed.fighter()));
        assertEquals("Отряд №"+id+" × 3",new FortGarrison(c.guardsAtWorks(),List.of()).describe(fort));
        c.passengerRoster(null);
        c=Campaign.load(c.save());
        c.navigation().works(List.of(fort));
        c.tick(players,List.of());
        assertEquals(expected,new FortGarrison(c.guardsAtWorks(),List.of()).describe(fort),c.guardsAtWorks().toString());
        c.order("alex",id,"follow",250,65);
        assertEquals("Своих нет",new FortGarrison(c.guardsAtWorks(),List.of()).describe(fort));
    }

    @Test void aPatrolOrAnAssignmentAloneCannotOccupyAWork() {
        var fort=new Blueprint(BUNKER,100,150,0,1);
        var guards=List.of(new Guard(1,8,100,150,101,151,"Вход",101.5,151.5),
                new Guard(2,8,100,150,101,152,"Медик",101.5,152.5),
                new Guard(3,9,100,150,99,150,"Внешний дозор",99.5,150.5),
                new Guard(4,9,100,150,99,151,"Щит",101.5,151.5),
                new Guard(5,9,100,150,102,150,"Щит",103.1,150.5),
                new Guard(6,7,100,151,101,151,"Вход",101.5,151.5));
        var defenders=new FortGarrison(guards,List.of(new Ally("Ира",100,64,150),new Ally("На крыше",100,68,150)));
        assertEquals("Отряд №8 × 2 · Ира",defenders.describe(fort));
        assertEquals("",defenders.describe(new Blueprint(STORE,100,150,0,1)));
        assertEquals("",defenders.describe(new Blueprint(GUN,100,150,0,1)));
    }

    @Test void aWallProtectsItsRearAndACutRequiresStandingOnTheTrenchFloor() {
        for(int[] axis:new int[][]{{0,1},{1,0},{0,-1},{-1,0}}) {
            var wall=new Blueprint(WALL,100,150,axis[0],axis[1]);
            var back=new Ally("За стеной",100.5-axis[0],64,150.5-axis[1]);
            var front=new Ally("Перед стеной",100.5+axis[0],64,150.5+axis[1]);
            assertEquals(back.name(),new FortGarrison(List.of(),List.of(front,back)).describe(wall));
            var cut=new Blueprint(TRENCH,100,150,axis[0],axis[1],2);
            var team=new FortGarrison(List.of(),List.of(new Ally("Рядом",100.5,64,150.5),new Ally("Боец",100.5,63,150.5)));
            var report=new Planner.Plot(cut,0,100,100,true,team.describe(cut));
            assertEquals("Боец",report.garrison());
            var json=new Gson();
            assertEquals(report,json.fromJson(json.toJson(report),Planner.Plot.class));
        }
    }
}

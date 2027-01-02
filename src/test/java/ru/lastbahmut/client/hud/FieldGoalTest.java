package ru.lastbahmut.client.hud;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board.Mark;
import ru.lastbahmut.api.Board.Arrow;
import static org.junit.jupiter.api.Assertions.*;

class FieldGoalTest {
    private final Mark mission=new Mark(100,300,"",0,"mission");
    private final Mark ally=new Mark(10,30,"VeryLongPlayer99",0,"friend");
    private final Mark medical=new Mark(200,20,"",0,"return");
    private final Mark personal=new Mark(5,5,"",0,"personal");
    private final Mark order=new Mark(90,20,"",0,"priority");
    private final List<Arrow> squads=List.of(new Arrow(2,5,3,200,30,"hold"),new Arrow(6,7,9,92,12,"cover"));

    @Test void personalRouteAndMedicalPreviewDoNotOverwriteSquadOrSharedGoal() {
        var marks=List.of(ally,mission,order,medical);
        assertSame(medical,FieldGoal.choose(marks,true,personal,ally.label(),true,true,squads,6));
        assertNull(FieldGoal.choose(List.of(ally),true,personal,ally.label(),false,true,squads,6));
        assertSame(personal,FieldGoal.choose(marks,false,personal,ally.label(),false,true,squads,6));
        assertSame(ally,FieldGoal.choose(marks,false,null,ally.label(),true,true,squads,6));
        assertSame(order,FieldGoal.choose(marks,false,null,"",false,false,squads,6));
    }

    @Test void recoveryPointsToSelectedLeaderNotTheirDestinationOrTheFirstOtherSquad() {
        var marks=List.of(ally,mission,order);
        var leader=FieldGoal.choose(marks,false,null,"absent",false,true,squads,6);
        assertEquals(new Mark(7,9,"6",Mark.ALLY,"regroup"),leader);
        assertSame(order,FieldGoal.choose(marks,false,null,"absent",false,true,squads,99));
        assertSame(mission,FieldGoal.choose(List.of(mission),false,null,"",false,false,squads,6));
    }

    @Test void capturedObjectiveStopsAutomaticGuidanceButDeliberateDefenceRemains() {
        var friendly=new Mark(100,300,"",Mark.ALLY,"flag");
        var marks=List.of(mission,friendly);
        assertNull(FieldGoal.choose(marks,false,null,"",false,false,List.of(),-1));
        assertSame(mission,FieldGoal.choose(marks,false,null,"",true,false,List.of(),-1));
        var hq=new Mark(100,300,"",0,"priority");
        assertSame(hq,FieldGoal.choose(List.of(friendly,hq,mission),false,null,"",false,false,List.of(),-1));
    }

    @Test void classGuidanceOnlyAppearsWhenThereIsNoHigherPriorityGoal() {
        var duty=new Mark(50,60,"",0,"duty",false,false,"lastbahmut.04.duty.rearm",List.of());
        assertSame(duty,FieldGoal.choose(List.of(duty),false,null,"",false,false,squads,6));
        assertSame(mission,FieldGoal.choose(List.of(mission,duty),false,null,"",false,false,squads,6));
        assertSame(order,FieldGoal.choose(List.of(order,duty),false,null,"",false,false,squads,6));
        assertSame(personal,FieldGoal.choose(List.of(duty),false,personal,"",false,false,squads,6));
        assertNull(FieldGoal.choose(List.of(duty),true,null,"",false,false,squads,6));
    }
}

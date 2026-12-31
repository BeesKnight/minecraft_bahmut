package ru.lastbahmut.strategy;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import static org.junit.jupiter.api.Assertions.*;

class GuardRecoveryTest {
    private final BattleMap map=BattleMap.load("blitz");
    private final GuardRecovery aid=new GuardRecovery();
    private final Army army=new Army();
    private Army.Squad pickup() {
        var group=army.form(Army.ENEMY,List.of("infantry","heavy","infantry"),250,320);
        group.issue("assault",250,100,army.lead(group));
        army.onLoss(f->aid.down(army,f,0));
        army.kill(group.members.get(1),0,text->{});
        assertEquals(1,aid.active());
        aid.tick(army,map,20,true);
        assertTrue(group.pinned());
        return group;
    }
    @Test void bothBearersAndTheWardAreRequired() {
        var group=pickup();
        var ward=map.point("necropolis");
        for(var f:army.fighters()) { f.x=ward.x()-6; f.z=ward.z(); }
        assertEquals(0,aid.tick(army,map,80,true));
        assertEquals("assault",group.action);
        assertEquals(0,aid.tick(army,map,1279,true));
        assertEquals(1,aid.tick(army,map,1280,true));
        assertEquals(0,aid.tick(army,map,1281,true));
        assertEquals(0,army.losses(false));
        assertEquals(1,aid.saved());
    }
    @Test void interruptedCarryCannotCreateReserves() {
        var group=pickup();
        army.kill(group.members.getLast(),30,text->{});
        aid.tick(army,map,40,true);
        assertEquals(0,aid.active());
        assertEquals(2,army.losses(false));
        assertEquals(0,aid.saved());
    }
}

package ru.lastbahmut.platform;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Campaign;

class ArmyDutiesTest {
    @Test void allNineKitsHaveFieldWorkDuringTheOpeningAndOnTheMarch() {
        var c=Campaign.reserveWinter(91,List.of("a","b"),1,4107,true);
        assertTrue(c.land(91));
        var opening=c.openingBattle();
        for(var kit:Board.KITS) {
            var duty=ArmyDuties.forKit(c,"a",kit,true);
            assertEquals("lastbahmut.04.duty.opening."+kit,duty.key());
            assertEquals(c.navigation().map().feet(duty.x(),duty.z()),duty.y());
            if(!kit.equals("engineer"))assertEquals(opening.x(),duty.x());
        }
        var march=Campaign.start("long",1,2,4107);
        march.roster(List.of("a","b"));
        march.skipPreparation();
        for(var kit:Board.KITS) {
            var duty=ArmyDuties.forKit(march,"a",kit,true);
            assertEquals("lastbahmut.04.duty.march."+kit,duty.key());
            assertEquals(march.operation("a").target().x(),duty.x());
            assertEquals(march.operation("a").target().z(),duty.z());
        }
    }

    @Test void adviceIsPersonalAndHasNoCostOrEffectOnTheSquads() {
        var c=Campaign.reserveWinter(91,List.of("a","b"),1,4107,true);
        assertTrue(c.land(91));
        var before=c.save();
        assertNull(ArmyDuties.forKit(c,"outsider","knight",true));
        assertNull(ArmyDuties.forKit(c,"a","unknown",true));
        assertEquals("lastbahmut.04.duty.rearm",ArmyDuties.forKit(c,"a","archer",false).key());
        assertEquals(before,c.save());
        c.pause(true);
        assertNull(ArmyDuties.forKit(c,"a","knight",true));
    }
}

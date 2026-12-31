package ru.lastbahmut.strategy;

import ru.lastbahmut.campaign.Profile;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.strategy.General.Occupation.*;

class MobilizationTest {
    @Test void deploymentAndTrainingConserveHeadcount() {
        var army=new Mobilization(12000);
        assertEquals(800,army.guards());
        assertEquals(9000,army.pool());
        assertEquals(2200,army.available());
        army.deploy(20,true);
        army.deploy(2100,false);
        army.muster(180);
        army.validate(9880);
        assertEquals(280,army.available());
        assertThrows(IllegalStateException.class,()->army.deploy(281,false));
    }
    @Test void largeOperationsAreBudgetsAcrossWaves() {
        assertEquals(350,General.budget(Profile.NORMAL,6,3,6,400));
        assertEquals(800,General.budget(Profile.LONG,10,3,6,400));
        assertEquals(400,General.budget(Profile.LONG,10,0,6,400));
        assertTrue(General.budget(Profile.LONG,10,3,6,15)<800);
        assertTrue(General.budget(Profile.BLITZ,10,3,6,400)<=150);
    }
    @Test void aBrokenCrossingChangesTheGarrisonOrder() {
        assertEquals(INSPECT,General.occupation(false,true,false,true,false,false));
        assertEquals(FORTIFY,General.occupation(true,true,false,true,false,false));
        assertEquals(REOPEN,General.occupation(true,true,true,true,false,false));
        assertEquals(FALL_BACK,General.occupation(true,false,true,true,true,true));
        assertEquals(RECOVER,General.occupation(true,true,false,false,true,false));
        assertEquals(RELEASE,General.occupation(true,true,false,false,false,false));
    }
}

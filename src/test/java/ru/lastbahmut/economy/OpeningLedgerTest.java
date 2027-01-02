package ru.lastbahmut.economy;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.economy.Depot.Item.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.military.Army;

class OpeningLedgerTest {
    @Test void winterStaffIsPaidOnceAndEmergencyReserveSurvivesProduction() {
        for(int players=1;players<=12;players++)for(int difficulty=0;difficulty<=3;difficulty++) {
            var d=new Depot(Profile.LONG,players,difficulty);
            int people=d.reserve();
            int crews=players==1?1:players<=3?2:players<=6?3:players<=9?4:5;
            int workers=new int[]{0,4,6,8,12,16}[crews];
            int builders=crews+1;
            int protectedPeople=players+3;
            var shifts=d.openingShifts(workers);
            assertTrue(d.opening(builders,crews,workers,protectedPeople,players,20));
            assertFalse(d.opening(builders,crews,workers,protectedPeople,players,20));
            assertEquals(people,d.reserve()+d.builders()+d.workers()+d.drivers());
            assertEquals(workers,d.storekeepers()+shifts.values().stream().mapToInt(Integer::intValue).sum());
            assertEquals(players,d.protectedStock(BANDAGE));
            assertEquals(20,d.protectedStock(MATERIAL));
            assertFalse(d.hire(d.hireable()+1));
            assertTrue(d.hire(d.hireable()));
            assertEquals(protectedPeople,d.reserve());
            for(int i=0;i<crews;i++)assertTrue(d.driver(1));
            assertFalse(d.driver(1));
            assertEquals(protectedPeople,d.reserve());
            d.validate();
        }
    }

    @Test void rosterDriversReturnToTheirPostsAndLossConsumesTheirId() {
        var d=new Depot(Profile.LONG,1,3);
        var army=new Army();
        d.staff(army);
        assertTrue(d.opening(2,1,4,4,1,20));
        long id=army.issueStaff("driver");
        d.bindDrivers(List.of(id));
        int reserve=d.reserve();
        assertTrue(d.driver(17));
        assertEquals(Map.of(id,17L),d.driverTrips());
        d.releaseDriver(17,true);
        assertEquals(Map.of(id,0L),d.driverTrips());
        assertEquals(reserve,d.reserve());
        assertTrue(d.driver(18));
        d.releaseDriver(18,false);
        assertTrue(d.driverTrips().isEmpty());
        assertFalse(army.staff(id,"driver"));
        assertEquals(ru.lastbahmut.military.ServiceRecord.State.DEAD,army.serviceRecord(id).state());
        assertEquals(1,d.lostDrivers());
        assertEquals(0,d.drivers());
        assertEquals(reserve,d.reserve());
        d.validate();
    }

    @Test void winterPreparationCannotCreatePhantomMaterialAfterLanding() {
        var d=new Depot(Profile.LONG,1,3);
        int initial=d.get(STONE);
        assertTrue(initial<Depot.Recipe.WORKSHOP.inputs().get(STONE));
        assertTrue(d.opening(2,1,4,4,1,20));
        d.winterStart();
        assertEquals(initial,d.get(STONE));
        assertFalse(d.fundRepair(d.get(MATERIAL)-20+1,1));
        assertTrue(d.fundRepair(d.get(MATERIAL)-20,1));
        assertEquals(20,d.get(MATERIAL));
    }

    @Test void externalCrewCannotDemobilizeGateRepairStaff() {
        var d=new Depot(Profile.LONG,1,3);
        assertTrue(d.opening(2,1,4,4,1,20));
        assertEquals(2,d.openingBuilders());
        assertEquals(0,d.constructionWorkers());
        assertThrows(IllegalArgumentException.class,()->d.releaseBuilders(1));
        int reserve=d.reserve();
        assertTrue(d.hire(3));
        assertEquals(5,d.builders());
        assertEquals(3,d.constructionWorkers());
        assertThrows(IllegalArgumentException.class,()->d.releaseBuilders(4));
        d.releaseBuilders(3);
        assertEquals(reserve,d.reserve());
        assertEquals(2,d.builders());
        d.validate();
    }

    @Test void emergencyTransferOnlyTakesUnoccupiedStorekeepers() {
        var d=new Depot(Profile.LONG,1,3);
        assertTrue(d.opening(2,1,4,4,1,20));
        assertEquals(4,d.storekeepers());
        assertTrue(d.hire(d.hireable()));
        d.busyStorekeepers(()->2);
        assertFalse(d.order(Depot.Recipe.LUMBER,3,0,1,1));
        assertEquals(4,d.storekeepers());
        assertTrue(d.order(Depot.Recipe.LUMBER,2,0,1,1));
        assertEquals(2,d.storekeepers());
        assertEquals(4,d.workers());
        assertEquals(0,d.availableWorkers());
    }

    @Test void noPartialRepairBill() {
        var d=new Depot(Profile.LONG,1,3);
        int material=d.get(MATERIAL),timber=d.get(TIMBER);
        assertFalse(d.fundRepair(1,timber+1));
        assertFalse(d.fundRepair(material+1,1));
        assertEquals(material,d.get(MATERIAL));
        assertEquals(timber,d.get(TIMBER));
        assertTrue(d.fundRepair(2,1));
        assertEquals(material-2,d.get(MATERIAL));
        assertEquals(timber-1,d.get(TIMBER));
    }
}

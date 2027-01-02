package ru.lastbahmut.medical;

import com.google.gson.Gson;
import java.util.HashSet;
import java.util.function.Supplier;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.BattleMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FieldCareTest {
    @Test void aSoldierCannotCompleteAPlayersDressingOrRestartEvacuationTime() {
        var care=new FieldCare();
        assertTrue(care.begin("player",true,false));
        assertThrows(IllegalStateException.class,care::stabilizeByMedic);
        care.release("player");
        assertEquals(MedicalStation.EVACUATION_TICKS,care.stabilizeByMedic());
        assertThrows(IllegalStateException.class,care::stabilizeByMedic);
        assertEquals(FieldCare.Phase.STABLE,care.phase());
    }
    private static FieldCare stabilized() {
        var care = new FieldCare();
        assertTrue(care.begin("medic", true, false));
        for (int i = 0; i < 59; i++) {
            var step = care.tick(60 - i, true);
            assertEquals(FieldCare.Event.NONE, step.event());
        }
        var end = care.tick(1, true);
        assertEquals(FieldCare.Event.BANDAGED, end.event());
        assertEquals(9600, end.remaining());
        assertNull(care.helper());
        return care;
    }

    @Test
    void interruptedAidCannotConsumeAnotherMedicsBandage() {
        var care = new FieldCare();
        assertTrue(care.begin("friend", false, false));
        assertEquals(100, care.work());
        assertFalse(care.begin("other", true, false));
        assertEquals(FieldCare.Event.INTERRUPTED, care.tick(600, false).event());
        assertNull(care.helper());
        assertTrue(care.begin("other", true, false));
        assertEquals(60, care.work());
        assertEquals("other", care.helper());
    }

    @Test
    void assistedReturnNeedsAMedicAndCannotRepeatBeforeAClinic() {
        var care = stabilized();
        assertFalse(care.begin("friend", false, false));
        assertFalse(care.begin("medic", true, true));
        assertTrue(care.begin("medic", true, false));
        assertFalse(care.carry("other"));
        assertEquals(160, care.work());
        for (int i = 0; i < 159; i++) assertEquals(FieldCare.Event.NONE, care.tick(160 - i, true).event());
        assertEquals(FieldCare.Event.REVIVED, care.tick(1, true).event());
        assertEquals(FieldCare.Phase.RECOVERED, care.phase());
        assertThrows(IllegalStateException.class, () -> care.tick(0, true));
    }

    @Test
    void losingKitAtTheLastMomentNeverRevivesOrExtendsTime() {
        var care = stabilized();
        assertTrue(care.begin("medic", true, false));
        for (int i = 0; i < 159; i++) care.tick(160 - i, true);
        assertEquals(FieldCare.Event.DIED, care.tick(1, false).event());
        assertEquals(FieldCare.Phase.LOST, care.phase());
    }

    @Test
    void stretcherCannotBeInTwoPlacesAndSurvivesReconnection() {
        var care = stabilized();
        assertTrue(care.carry("first"));
        assertFalse(care.carry("first"));
        assertTrue(care.carry("second"));
        assertFalse(care.carry("third"));
        assertFalse(care.begin("medic", true, false));
        var json = new Gson();
        care = json.fromJson(json.toJson(care), FieldCare.class);
        assertEquals("first", care.lead());
        assertEquals("second", care.partner());
        assertEquals(369, care.tick(370, false).remaining());
        care.release("second");
        assertNull(care.partner());
        assertTrue(care.carry("third"));
        care.release("first");
        assertNull(care.lead());
        assertNull(care.partner());
        assertEquals(368, care.tick(369, false).remaining());
    }

    @Test
    void aReviveInProgressCannotBeSilentlyReplacedByABed() {
        var care=stabilized();
        assertTrue(care.begin("medic",true,false));
        for(int i=0;i<159;i++)care.tick(160-i,true);
        var beds=new HashSet<String>();
        assertFalse(care.interruptRevive(1,true));
        assertEquals(Rescue.Supply.MISSING,care.admit("field/0",beds,()->fail("Billed a busy patient")));
        assertTrue(beds.isEmpty());
        assertEquals(FieldCare.Event.REVIVED,care.tick(1,true).event());
    }

    @Test
    void anInterruptedOrLateReviveLeavesTheLastTickForHospitalAdmission() {
        for(boolean hasHoney:java.util.List.of(false,true)) {
            var care=stabilized();
            assertTrue(care.begin("medic",true,false));
            if(!hasHoney)for(int i=0;i<159;i++)care.tick(160-i,true);
            assertTrue(care.interruptRevive(1,hasHoney));
            assertNull(care.helper());
            assertEquals(Rescue.Supply.BANDAGE,care.admit("field/1",new HashSet<>(),()->Rescue.Supply.BANDAGE));
            assertEquals(FieldCare.Phase.IN_BED,care.phase());
        }
    }

    @Test
    void onlyOnePatientCanPayForTheLastSpotAndShortagesNeverStopTheClock() {
        var c=Campaign.start("long",1,3,4107);
        var ward=BattleMap.load("long").point("hospital");
        Supplier<Rescue.Supply> pay=()->Rescue.payForBed(ward,c.logistics());
        var first=stabilized();
        var later=stabilized();
        assertTrue(first.carry("one"));
        assertTrue(later.carry("two"));
        var beds=new HashSet<String>();
        assertTrue(c.spendMaterial(c.materials()-1));
        assertEquals(Rescue.Supply.MISSING,first.admit("hospital/1",beds,pay));
        assertTrue(beds.isEmpty());
        assertEquals(1,c.materials());
        assertEquals("one",first.lead());
        assertEquals(1,first.tick(2,false).remaining());
        c.refundWork(3,0);
        assertEquals(Rescue.Supply.MATERIAL,first.admit("hospital/1",beds,pay));
        assertEquals(2,c.materials());
        assertNull(first.lead());
        assertEquals(Rescue.Supply.MISSING,later.admit("hospital/1",beds,pay));
        assertEquals("two",later.lead());
        assertEquals(2,c.materials());
        assertEquals(1,beds.size());
        var gson=new Gson();
        first=gson.fromJson(gson.toJson(first),FieldCare.class);
        assertEquals(Rescue.Supply.MISSING,first.admit("hospital/2",beds,pay));
        assertEquals(2,c.materials());
        assertEquals("hospital/1",first.bed());
        assertEquals(FieldCare.Event.DISCHARGED,first.tick(1,false).event());
        beds.remove("hospital/1");
        assertEquals(Rescue.Supply.MATERIAL,later.admit("hospital/1",beds,pay));
        assertEquals(0,c.materials());
    }

    @Test
    void admissionReleasesCrewAndOnlyTheAssignedBedCompletesTreatment() {
        var care = stabilized();
        assertTrue(care.carry("first"));
        var beds=new HashSet<String>();
        assertEquals(Rescue.Supply.DRILL,care.admit("hospital/3",beds,()->Rescue.Supply.DRILL));
        assertNull(care.lead());
        assertEquals("hospital/3", care.bed());
        assertEquals(Rescue.Supply.MISSING,care.admit("hospital/4",beds,()->fail("Billed twice")));
        assertFalse(care.begin("medic", true, false));
        for (int i = MedicalStation.TREATMENT_TICKS; i > 1; i--)
            assertEquals(FieldCare.Event.NONE, care.tick(i, false).event());
        assertEquals(FieldCare.Event.DISCHARGED, care.tick(1, false).event());
        assertNull(care.bed());
    }
}

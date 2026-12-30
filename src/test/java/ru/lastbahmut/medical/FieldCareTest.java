package ru.lastbahmut.medical;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FieldCareTest {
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
    void admissionReleasesCrewAndOnlyTheAssignedBedCompletesTreatment() {
        var care = stabilized();
        assertTrue(care.carry("first"));
        assertTrue(care.admit("hospital/3"));
        assertNull(care.lead());
        assertEquals("hospital/3", care.bed());
        assertFalse(care.admit("hospital/4"));
        assertFalse(care.begin("medic", true, false));
        for (int i = MedicalStation.TREATMENT_TICKS; i > 1; i--)
            assertEquals(FieldCare.Event.NONE, care.tick(i, false).event());
        assertEquals(FieldCare.Event.DISCHARGED, care.tick(1, false).event());
        assertNull(care.bed());
    }
}

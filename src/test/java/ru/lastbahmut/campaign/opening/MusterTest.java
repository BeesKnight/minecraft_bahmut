package ru.lastbahmut.campaign.opening;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Depot;

import static org.junit.jupiter.api.Assertions.*;

class MusterTest {
    private static List<String> roster(int players) {
        return IntStream.rangeClosed(1, players).mapToObj(i -> "player" + i).toList();
    }

    @Test void allWinterBudgetsFundTheManifestOnceAndLeaveTheProtectedReserve() {
        for (int difficulty = 0; difficulty <= 3; difficulty++) {
            for (int players = 1; players <= 12; players++) {
                var c = Campaign.reserveWinter(1, roster(players), difficulty, 4107, true);
                var bill = c.muster();
                int groups = players == 1 ? 1 : players <= 3 ? 2 : players <= 6 ? 3 : players <= 9 ? 4 : 5;
                assertEquals(groups,bill.groups());
                assertEquals(groups == 2 ? 5 : 6,bill.size());
                assertEquals(groups+1,bill.builders());
                assertEquals(groups,bill.drivers());
                assertEquals(List.of(4,6,8,12,16).get(groups-1),bill.workers());
                assertTrue(bill.cuts().isEmpty());
                assertEquals(groups,bill.crew().stream().filter(p -> p.role() == Muster.Role.MEDIC).count());
                int people = c.reserve(), kits = c.kits(), arrows = c.arrows();
                assertFalse(c.admitReinforcement());
                assertTrue(c.land(1));
                assertEquals(people - bill.kits() - bill.builders() - bill.workers() - bill.drivers(), c.reserve());
                assertEquals(kits - bill.kits(), c.kits());
                assertEquals(arrows - bill.arrows(), c.arrows());
                assertEquals(bill.builders(),c.workersHired());
                assertEquals(bill.builders()+bill.workers()+bill.drivers(),c.settlement().staff().size());
                assertTrue(c.reserve() >= bill.protectedPeople());
                assertTrue(c.materials() >= bill.protectedMaterials());
                assertEquals(players == 1,c.solo()!=null);
                assertEquals(1,c.preparationLeft());
                for (var lot : bill.lots()) {
                    assertEquals(lot.quantity(),c.logistics().store(0).goods().get(lot.item()));
                }
                var restored = Campaign.load(c.save());
                var before = restored.save();
                assertTrue(restored.land(1));
                assertFalse(restored.land(2));
                assertEquals(before,restored.save());
            }
        }
    }

    @Test void cancellingAReservedDepartureDoesNotSpendTheBill() {
        var c = Campaign.reserveWinter(12,roster(2),3,4107,false);
        var bill = c.muster();
        int reserve = c.reserve(), kits = c.kits(), arrows = c.arrows();
        assertFalse(c.cancelDeparture(13));
        assertTrue(c.cancelDeparture(12));
        var loaded = Campaign.load(c.save());
        assertEquals(Muster.State.CANCELLED,loaded.muster().state());
        assertEquals(bill.crew(),loaded.muster().crew());
        assertFalse(loaded.land(12));
        assertEquals(reserve,loaded.reserve());
        assertEquals(kits,loaded.kits());
        assertEquals(arrows,loaded.arrows());
    }

    @Test void winterPreparationUsesTheNormalClockWhenRequested() {
        var c = Campaign.reserveWinter(9,roster(2),2,4107,false);
        assertTrue(c.land(9));
        assertEquals(Profile.LONG.preparation / Profile.SECOND,c.preparationLeft());
        assertNull(c.openingBattle());
        assertTrue(c.ready("player1",true));
        assertTrue(c.ready("player2",true));
        assertEquals(10,c.preparationLeft());
        assertTrue(c.ready("player1",false));
        assertEquals(Profile.LONG.preparation / Profile.SECOND,c.preparationLeft());
    }

    @Test void expensiveOptionalShiftsAreCutBeforeFieldGroups() {
        var depot = new Depot(Profile.LONG,1,3);
        assertTrue(depot.enlist(35,false));
        var bill = Muster.quote(1,roster(1),true,depot,1);
        assertEquals(1,bill.groups());
        assertEquals(2,bill.workers());
        assertEquals(List.of(Muster.Cut.WORKERS),bill.cuts());
    }
}

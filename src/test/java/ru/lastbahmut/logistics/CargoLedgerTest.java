package ru.lastbahmut.logistics;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CargoLedgerTest {
    @Test
    void captureAndRetriesLeaveExactlyOnePhysicalBatch() {
        var stock = new CargoLedger();
        stock.addHolder("yard", 10);
        stock.addHolder("wagon", 1);
        stock.receive("a", CargoLedger.Kind.RATIONS, 30, "yard");
        stock.receive("b", CargoLedger.Kind.ARROWS, 4, "yard");
        assertTrue(stock.book("yard", List.of("a"), "first"));
        assertFalse(stock.book("yard", List.of("a", "b"), "second"));
        assertNull(stock.get("b").booking());
        assertFalse(stock.move("transfer", "a", "yard", "wagon", "second"));
        assertTrue(stock.move("transfer", "a", "yard", "wagon", "first"));
        assertTrue(stock.move("transfer", "a", "yard", "wagon", "first"));
        assertFalse(stock.move("transfer", "b", "yard", "wagon", null));
        assertEquals(0, stock.free("wagon"));
        assertTrue(stock.book("yard", List.of("b"), "first"));
        stock.revokeBookings("yard");
        assertNull(stock.get("b").booking());
        assertEquals("wagon", stock.get("a").holder());
        assertEquals("yard", stock.get("b").holder());
        assertTrue(stock.split("a", "small", 7, "yard"));
        assertFalse(stock.split("a", "small", 7, "yard"));
        assertEquals(30, stock.get("a").amount() + stock.get("small").amount());
    }

    @Test
    void partialCratesAndInTransitOrdersCountOnce() {
        assertEquals(new CargoLedger.Request(644, 6), CargoLedger.request(CargoLedger.Kind.ARROWS, 1024, 1024, 124, 256));
        assertEquals(new CargoLedger.Request(0, 0), CargoLedger.request(CargoLedger.Kind.ARROWS, 1024, 1024, 124, 900));
    }

    @Test
    void travelAndSeatsUsePhysicalLimits() {
        assertEquals(5000, Transport.WAGON.ticksFor(1500, Transport.Surface.DIRT, 20));
        assertEquals(3000, Transport.WAGON.ticksFor(360, Transport.Surface.DEEP_SNOW, 20));
        assertEquals(400, Transport.PORTER.ticksFor(30, Transport.Surface.DIRT, 2));
        assertTrue(Transport.WAGON.fits(14, 3));
        assertFalse(Transport.WAGON.fits(15, 3));
        assertFalse(Transport.WAGON.fits(0, 4));
    }
}

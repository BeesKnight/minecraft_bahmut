package ru.lastbahmut.client.interactions;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.evacuation.Hamlet;
import ru.lastbahmut.evacuation.Hamlet.Cargo;
import ru.lastbahmut.evacuation.Hamlet.Phase;

import static org.junit.jupiter.api.Assertions.*;

class CartOfferTest {
    private final Hamlet wagon=new Hamlet();
    private int crew;
    private final Hamlet.Services services=new Hamlet.Services() {
        public boolean crew(boolean hire) {crew+=hire?1:-1;return true;}
        public boolean deliver(Cargo cargo) {return true;}
        public boolean clear(double x,double z,double endX,double endZ) {return true;}
        public boolean exposed(double x,double z) {return false;}
    };

    private CartOffer offer() {return new CartOffer(17,wagon.view(true));}
    private void run(String command) {
        String[] parts=command.split(" ");
        assertEquals(3,parts.length);
        assertEquals("hamlet",parts[0]);
        wagon.command(Integer.parseInt(parts[1]),parts[2],true,services);
        wagon.validate();
    }

    @Test void patientAndCrateFillFourPlacesWithoutHiringUntilDispatch() {
        var before=offer();
        assertEquals("",before.dispatch());
        run(before.toggle(Cargo.FIRST));
        run(before.toggle(Cargo.GRAIN)); // Second helper has the old snapshot.
        assertEquals(1,wagon.passengers());
        assertEquals(0,wagon.boxes());
        assertEquals(2,offer().free());
        run(offer().toggle(Cargo.TOOLS));
        var filled=offer();
        assertEquals(0,filled.free());
        assertEquals("",filled.toggle(Cargo.GRAIN));
        assertEquals(Cargo.SECOND.bit()|Cargo.GRAIN.bit(),filled.left());
        assertEquals(0,crew);
        run(filled.dispatch());
        run(filled.dispatch());
        assertEquals(1,crew);
        assertEquals(Phase.OUT,offer().cart().phase());
        assertEquals("",offer().dispatch());
        assertEquals("",offer().toggle(Cargo.FIRST));
    }

    @Test void changingCargoOrBoardRevisionInvalidatesConfirmationAndAllowsUnloading() {
        run(offer().toggle(Cargo.FIRST));
        var preview=offer();
        assertFalse(preview.sameLoad(new CartOffer(18,wagon.view(true))));
        assertFalse(preview.sameLoad(new CartOffer(17,wagon.view(false))));
        assertEquals("",new CartOffer(17,wagon.view(false)).dispatch());
        assertTrue(preview.sameLoad(offer()));
        run(offer().toggle(Cargo.FIRST));
        assertFalse(preview.sameLoad(offer()));
        run(preview.dispatch());
        assertEquals(0,crew);
        assertEquals(4,offer().free());
    }

    @Test void marksReserveSeatsAndCancellingLoadingReturnsOnlyTheDriver() {
        run(offer().toggle(Cargo.SECOND));
        run("hamlet 1 mark-FIRST");
        assertEquals(CartOffer.Action.UNMARK,offer().action(Cargo.FIRST));
        assertEquals(0,offer().free());
        assertEquals(1,wagon.passengers());
        run(offer().dispatch());
        assertEquals(1,crew);
        assertEquals(Phase.LOADING,offer().cart().phase());
        assertEquals("",offer().toggle(Cargo.SECOND));
        run(offer().stop());
        assertEquals(0,crew);
        assertEquals(Cargo.SECOND.bit(),offer().cart().aboard());
        assertEquals(2,offer().free());
    }
}

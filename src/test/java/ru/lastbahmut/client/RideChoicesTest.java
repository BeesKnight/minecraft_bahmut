package ru.lastbahmut.client;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.TransportView.Option;
import static org.junit.jupiter.api.Assertions.*;

class RideChoicesTest {
    private final RideChoices menu=new RideChoices();
    private final List<Option> routes=IntStream.rangeClosed(1,5).mapToObj(i->new Option(
            "ride aid "+i+" patient","Ward "+i,"",true,1,1,5,i,"road-"+i)).toList();

    @Test void fourthHospitalIsReachableAndSelectionFollowsItAcrossPages() {
        menu.update(routes,0,11);
        assertEquals(2,menu.pages());
        menu.turn(1);
        assertEquals(2,menu.shown().size());
        assertTrue(menu.chooseSeen(0,menu.shown(),11));
        menu.update(routes.reversed(),0,11);
        assertEquals(0,menu.page());
        assertTrue(menu.selected(routes.get(3)));
        assertEquals("ride aid 4 patient @road-4",menu.confirm());
    }

    @Test void aRowReplacedBetweenDrawingAndClickCannotRedirectBoarding() {
        menu.update(routes,0,11);
        var visible=menu.shown();
        menu.update(routes.reversed(),0,11);
        assertFalse(menu.chooseSeen(0,visible,11));
        assertFalse(menu.chooseSeen(0,menu.shown(),10));
        assertEquals("",menu.confirm());
    }

    @Test void pendingBookingIgnoresAnotherClickEvenWhenAnUnrelatedRevisionArrives() {
        menu.update(routes,0,11);
        menu.turn(1);
        menu.cycle(-1);
        assertEquals("ride aid 5 patient @road-5",menu.confirm());
        menu.update(routes,0,12);
        menu.choose(0);
        assertEquals("",menu.confirm());
        menu.rejected();
        assertEquals("",menu.confirm());
        menu.choose(0);
        assertTrue(menu.ready());
    }
}

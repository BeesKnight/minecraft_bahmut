package ru.lastbahmut.client;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.FieldExchange.*;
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
        assertTrue(menu.chooseSeen(0,menu.rows(),11));
        menu.update(routes.reversed(),0,11);
        assertEquals(0,menu.page());
        assertTrue(menu.selected(routes.get(3)));
        assertEquals("ride aid 4 patient @road-4",menu.confirm());
    }

    @Test void aRowReplacedBetweenDrawingAndClickCannotRedirectBoarding() {
        menu.update(routes,0,11);
        var visible=menu.rows();
        menu.update(routes.reversed(),0,11);
        assertFalse(menu.chooseSeen(0,visible,11));
        assertFalse(menu.chooseSeen(0,menu.rows(),10));
        assertEquals("",menu.confirm());
    }

    @Test void pendingBookingIgnoresAnotherClickEvenWhenAnUnrelatedRevisionArrives() {
        menu.update(routes,0,11);
        menu.turn(1);
        menu.cycle(-1);
        assertEquals("ride aid 5 patient @road-5",menu.confirm());
        UUID id=UUID.randomUUID();
        menu.requested(id);
        menu.update(routes,0,12);
        menu.choose(0);
        assertEquals("",menu.confirm());
        assertTrue(menu.reply(new Reply(id,"",12,Outcome.REPLY,"",List.of())));
        assertEquals("",menu.confirm());
        menu.choose(0);
        assertTrue(menu.ready());
    }

    private static final Option WAGON=new Option("ride board -19","Wagon","Seat",true,40,50,5,6,"end/seat");
    private static final Option JOIN=new Option("ride join -19","Escort","Seat",true,40,50,5,6,"7");

    private static Offer offer(Action action,long target,int x,int z) {
        return new Offer(UUID.randomUUID(),"match",9,160,action,target,0,List.of(new Cell(x,73,z)),
                Hand.MAIN,0,1,"",true);
    }

    private void update(Option option,Offer... offers) {
        menu.update(List.of(option),0,9,List.of(offers),"match",150);
    }

    @Test void boardAndJoinOnlySendTheOpaqueTokenForTheirOwnActionAndTarget() {
        var board=offer(Action.BOARD,-19,40,50);
        var join=offer(Action.JOIN,-19,40,50);
        for(var option:List.of(WAGON,JOIN)) {
            update(option,join,board);
            assertEquals("",menu.confirm());
            assertTrue(menu.chooseSeen(0,menu.rows(),9));
            assertEquals("offer "+(option==WAGON?board:join).id(),menu.confirm());
            UUID id=UUID.randomUUID();
            menu.requested(id);
            assertTrue(menu.reply(new Reply(id,"match",9,Outcome.REFUSED,"",List.of())));
            assertFalse(menu.ready());
        }
    }

    @Test void noDirectBoardingWhenTheOfferIsMissingBlockedAmbiguousOrFromAnotherCell() {
        var good=offer(Action.BOARD,-19,40,50);
        var denied=new Offer(good.id(),"match",9,160,Action.BOARD,-19,0,good.cells(),Hand.MAIN,0,1,"blocked",true);
        for(var offers:List.of(List.<Offer>of(),List.of(denied),List.of(offer(Action.JOIN,-19,40,50)),
                List.of(offer(Action.BOARD,19,40,50)),List.of(offer(Action.BOARD,-19,41,50)),
                List.of(offer(Action.BOARD,-19,40,49)),List.of(good,offer(Action.BOARD,-19,40,50)))) {
            menu.update(List.of(WAGON),0,9,offers,"match",150);
            assertFalse(menu.rows().getFirst().enabled());
            menu.cycle(1);
            menu.choose(0);
            assertEquals("",menu.confirm());
        }
        update(JOIN,good);
        assertFalse(menu.rows().getFirst().enabled());
        update(new Option("ride board -19","","",false,40,50,5,6,"end/seat"),good);
        assertFalse(menu.rows().getFirst().enabled());
        update(new Option("ride board -19","","",true,40,50,5,6,""),good);
        assertFalse(menu.rows().getFirst().enabled());
    }

    @Test void expiryRevisionAndCampaignAreCheckedBeforeConfirmation() {
        var offers=List.of(offer(Action.BOARD,-19,40,50));
        menu.update(List.of(WAGON),0,9,offers,"match",159);
        menu.choose(0);
        assertTrue(menu.ready());
        menu.update(List.of(WAGON),0,9,offers,"match",160);
        assertEquals("",menu.confirm());
        assertFalse(menu.rows().getFirst().enabled());
        menu.update(List.of(WAGON),0,10,offers,"match",150);
        assertFalse(menu.rows().getFirst().enabled());
        menu.update(List.of(WAGON),0,9,offers,"other",150);
        assertFalse(menu.rows().getFirst().enabled());
    }

    @Test void replacementIdInvalidatesBothPreviewAndPointerEvenWhenTermsAreUnchanged() {
        var original=offer(Action.JOIN,-19,40,50);
        update(JOIN,original);
        var rendered=menu.rows();
        menu.choose(0);
        update(JOIN,offer(Action.JOIN,-19,40,50));
        assertEquals("",menu.confirm());
        assertFalse(menu.chooseSeen(0,rendered,9));
        assertFalse(menu.select(rendered.getFirst()));
        assertEquals("",menu.confirm());
    }

    @Test void fieldEntryPreselectsTheMatchingOfferAcrossPagesWithoutSending() {
        var board=offer(Action.BOARD,-19,40,50);
        var planned=List.of("ride home","ride front 0","ride squad 3 2").stream()
                .map(a->new Option(a,a,"",true,20,20,20,20,"")).toList();
        menu.update(List.of(planned.get(0),planned.get(1),planned.get(2),WAGON),3,9,List.of(board),"match",150);
        assertTrue(menu.select(new RideChoices.Row(WAGON,board)));
        assertEquals(1,menu.page());
        assertTrue(menu.ready());
        assertFalse(menu.pending());
        menu.clearSelection();
        assertEquals("",menu.confirm());
    }

    @Test void onlyTheCorrespondingReceiptUnlocksAnotherExplicitSelection() {
        var original=offer(Action.BOARD,-19,40,50);
        var replacement=offer(Action.BOARD,-19,40,50);
        update(WAGON,original);
        menu.choose(0);
        assertEquals(original.command(),menu.confirm());
        var id=UUID.randomUUID();
        menu.requested(id);
        update(WAGON,replacement);
        assertFalse(menu.reply(new Reply(UUID.randomUUID(),"match",10,Outcome.REPLY,"",List.of())));
        assertFalse(menu.reply(new Reply(id,"other",9,Outcome.APPLIED,"",List.of())));
        assertFalse(menu.reply(new Reply(id,"match",8,Outcome.STALE,"",List.of())));
        assertTrue(menu.pending());
        menu.choose(0);
        assertEquals("",menu.confirm());
        var expired=new Reply(id,"match",9,Outcome.EXPIRED,"",List.of());
        assertTrue(menu.reply(expired));
        assertFalse(menu.pending());
        assertEquals("",menu.confirm());
        menu.choose(0);
        assertEquals(replacement.command(),menu.confirm());
        menu.requested(UUID.randomUUID());
        assertFalse(menu.reply(expired));
        assertTrue(menu.pending());
    }
}

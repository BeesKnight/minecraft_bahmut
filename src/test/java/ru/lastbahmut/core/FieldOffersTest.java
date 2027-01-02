package ru.lastbahmut.core;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.FieldExchange;
import ru.lastbahmut.api.TransportView.Option;
import static org.junit.jupiter.api.Assertions.*;

final class FieldOffersTest {
    private final FieldOffers offers=new FieldOffers();
    private final Option cart=new Option("ride board 5","","",true,8,7,9,10,"9/10/2");
    private FieldExchange.Offer publish(long tick) {
        return offers.publish("winter",7,tick,List.of(cart),(x,z)->68).getFirst();
    }

    @Test void ownerScopeSingleUseAndServerBooking() {
        var offer=publish(30);
        assertEquals(68,offer.cells().getFirst().y());
        assertEquals(offer.id(),publish(39).id());
        assertTrue(new FieldOffers().consume(offer.id(),"winter",7,40).isEmpty());
        assertEquals(cart.booking(),offers.consume(offer.id(),"winter",7,40).orElseThrow());
        assertTrue(offers.consume(offer.id(),"winter",7,40).isEmpty());
    }

    @Test void invalidationOnChangedSessionRevisionTimeAndVisibility() {
        assertTrue(offers.consume(publish(30).id(),"other",7,31).isEmpty());
        assertTrue(offers.consume(publish(30).id(),"winter",8,31).isEmpty());
        var expired=publish(30);
        assertTrue(offers.consume(expired.id(),"winter",7,expired.validUntilTick()).isEmpty());
        var id=publish(31).id();
        assertTrue(offers.publish("winter",7,32,List.of(cart),(x,z)->0).isEmpty());
        assertTrue(offers.consume(id,"winter",7,32).isEmpty());
    }

    @Test void replayIsResolvedBeforeReadingAnAlreadyConsumedOffer() {
        var requests=new Requests();
        UUID player=UUID.randomUUID(),id=UUID.randomUUID();
        var offer=publish(1);
        var first=requests.execute(player,id,7,7,offer.command(),()->offers.consume(offer.id(),"winter",7,2).orElseThrow());
        assertEquals(cart.booking(),first);
        assertEquals(first,requests.execute(player,id,7,8,offer.command(),()->fail("Repeated boarding")));
    }
}

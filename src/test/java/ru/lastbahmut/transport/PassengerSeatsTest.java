package ru.lastbahmut.transport;

import com.google.gson.Gson;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.transport.PassengerSeats.Control.*;

final class PassengerSeatsTest {
    private static final UUID FIRST=UUID.randomUUID(),SECOND=UUID.randomUUID();
    private static final Gson JSON=new Gson();

    @Test void freightAndConstructionOfferOneSeatWithNoRightToDrive() {
        for(long vehicle:new long[]{7,-7}) {
            var seats=new PassengerSeats(vehicle);
            assertFalse(seats.reserve(FIRST,SECOND,0));
            assertTrue(seats.reserve(FIRST,null,0));
            assertFalse(seats.reserve(SECOND,null,0));
            assertFalse(seats.reserve(SECOND,null,1));
            assertFalse(seats.control(FIRST,1,TAKE,5,true,true));
            assertTrue(seats.remove(FIRST));
            assertFalse(seats.reserve(SECOND,null,0));
            assertTrue(seats.reserve(SECOND,null,2));
            assertEquals(0,seats.slot(SECOND));
            seats.validate(vehicle);
        }
    }

    @Test void medicalPartyClaimsTwoDifferentIdentitiesAndCannotShare() {
        var seats=new PassengerSeats(0);
        assertFalse(seats.reserve(FIRST,FIRST,0));
        assertTrue(seats.reserve(FIRST,SECOND,0));
        assertTrue(seats.contains(SECOND));
        assertEquals(SECOND,seats.patient());
        assertEquals(PassengerSeats.Owner.MEDICAL,seats.owner());
        assertFalse(seats.reserve(UUID.randomUUID(),null,1));
        assertFalse(seats.control(FIRST,1,TAKE,6,true,true));
        seats.validate(0);
    }

    @Test void absentBearerKeepsBothReservationsUntilTheActiveTickLimitAcrossReload() {
        var seats=new PassengerSeats(0);
        assertTrue(seats.reserve(FIRST,SECOND,0));
        for(int tick=1;tick<1200;tick++)assertFalse(seats.bearerExpired(false,4800-tick));
        var restored=JSON.fromJson(JSON.toJson(seats),PassengerSeats.class);
        restored.validate(0);
        assertTrue(restored.contains(FIRST));
        assertTrue(restored.contains(SECOND));
        assertTrue(restored.bearerExpired(false,3600));
        assertTrue(restored.remove(FIRST));
        assertFalse(restored.contains(SECOND));
        restored.validate(0);
    }

    @Test void returningBearerResetsGraceAndTheShorterMedicalDeadlineWins() {
        var seats=new PassengerSeats(0);
        assertTrue(seats.reserve(FIRST,SECOND,0));
        for(int tick=1;tick<1200;tick++)assertFalse(seats.bearerExpired(false,4800-tick));
        assertFalse(seats.bearerExpired(true,3600));
        assertFalse(seats.bearerExpired(false,2));
        assertFalse(seats.bearerExpired(false,1));
        assertTrue(seats.bearerExpired(false,0));
        assertTrue(seats.remove(FIRST));
        assertFalse(seats.bearerExpired(false,0));
        seats.validate(0);
    }

    @Test void fourPlayersOneDispatchAndIndependentExitAfterReload() {
        var trip=PassengerTrip.board(new PassengerTrip.Vehicle(0,"A","",500.5,64,100.5,500.5,200.5,0,0,.83),
                List.of(731L),-99);
        var riders=List.of(FIRST,SECOND,UUID.randomUUID(),UUID.randomUUID());
        for(int i=0;i<4;i++)assertTrue(trip.seats().reserve(riders.get(i),null,i));
        assertFalse(trip.seats().reserve(UUID.randomUUID(),null,4));
        trip.seats().requestExit(SECOND);
        var copy=JSON.fromJson(JSON.toJson(trip),PassengerTrip.class);
        copy.validate(BattleMap.load("long"));
        assertTrue(copy.seats().leaving(SECOND));
        assertFalse(copy.leaving());
        assertTrue(copy.seats().remove(SECOND));
        assertFalse(copy.seats().reserve(FIRST,null,6));
        assertTrue(copy.seats().reserve(SECOND,null,6));
        for(int i=0;i<4;i++)assertEquals(i,copy.seats().slot(riders.get(i)));
        assertEquals(-99,copy.id());
        assertEquals(List.of(731L),copy.guards());
    }

    @Test void aFullEscortCannotLoseSoldiersWhenAnotherPassengerRequestsASeat() {
        var trip = PassengerTrip.board(new PassengerTrip.Vehicle(0,"A","",500.5,64,100.5,500.5,200.5,0,0,.83),
                List.of(1L,2L,3L,4L,5L,6L),-99);
        assertEquals(1,trip.freeSeats());
        assertTrue(trip.seats().reserve(FIRST,null,0));
        assertFalse(trip.canBoard());
        assertEquals(6,trip.guards().size());
        assertTrue(trip.seats().control(FIRST,1,TAKE,5,true,true));
        assertTrue(trip.seats().control(FIRST,2,TROT,6,true,true));
        assertFalse(trip.stopped(7));
        assertFalse(trip.seats().control(FIRST,3,RELEASE,7,true,true));
        assertTrue(trip.stopped(19));
        assertTrue(trip.seats().control(FIRST,3,RELEASE,19,true,true));
    }

    @Test void onlyStoppedSafeHandoverAcceptsTheNewDriverAndOldInputExpires() {
        var seats=new PassengerSeats(0);
        seats.reserve(FIRST,null,0);
        seats.reserve(SECOND,null,1);
        assertFalse(seats.control(FIRST,2,TAKE,10,false,true));
        assertTrue(seats.control(FIRST,2,TAKE,10,true,true));
        assertFalse(seats.control(SECOND,3,TROT,10,true,true));
        assertTrue(seats.control(FIRST,3,WALK,10,true,true));
        assertFalse(seats.control(FIRST,3,WALK,11,false,true));
        assertEquals(.5,seats.throttle(15));
        assertEquals(0,seats.throttle(23));
        assertFalse(seats.control(FIRST,4,RELEASE,23,true,false));
        assertTrue(seats.control(FIRST,4,RELEASE,24,true,true));
        assertTrue(seats.control(SECOND,5,TAKE,25,true,true));
        assertFalse(seats.control(FIRST,6,TROT,26,true,true));
        assertTrue(seats.control(SECOND,6,AUTO,26,true,true));
        assertFalse(seats.manual());
    }
}

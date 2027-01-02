package ru.lastbahmut.platform;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.arrival.scene.ConvoyRoute;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.opening.Muster;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.simulation.Navigation;

import static org.junit.jupiter.api.Assertions.*;

class ArrivalPortTest {
    private static Contract.Departure departure(String profile, int count) {
        var members = IntStream.rangeClosed(1,count)
                .mapToObj(i -> new Contract.Member(new UUID(0,i),"Player" + i,"engineer",true))
                .toList();
        var rules = new Contract.Rules(profile,"normal",1,"dynamic","auto","dynamic","safe",null,null,false);
        return new Contract.Departure(1,2,members.getFirst().id(),rules,members,profile.equals("long"));
    }

    private static Convoy.Delivery delivery(Contract.Departure departure, Convoy.Manifest manifest, ConvoyRoute route) {
        var places = route.yard().iterator();
        var players = new LinkedHashMap<UUID,ConvoyRoute.Point>();
        var crew = new LinkedHashMap<Long,ConvoyRoute.Point>();
        departure.members().forEach(member -> players.put(member.id(),places.next()));
        manifest.crew().forEach(person -> crew.put(person.id(),places.next()));
        return new Convoy.Delivery(departure.id(),manifest,players,crew);
    }

    @ParameterizedTest
    @ValueSource(ints={1,3,6,9,12})
    void winterRosterAndManifestSurviveReservationAndHandover(int count) {
        var departure = departure("long", count);
        var route = ArrivalPlan.approach(new Navigation(BattleMap.load("long"))).orElseThrow();
        var reservation = ArrivalPlan.quote(departure,route).orElseThrow();
        var campaign = Campaign.load(reservation.campaign().save());
        assertEquals(Muster.State.RESERVED, campaign.muster().state());
        assertTrue(route.fits(reservation.wagons()));
        var delivery = delivery(departure,reservation.manifest(),route);
        assertTrue(ArrivalPlan.matches(departure,campaign,route,delivery));
        var wrong = new Convoy.Delivery(2,delivery.manifest(),delivery.players(),delivery.crew());
        assertFalse(ArrivalPlan.matches(departure,campaign,route,wrong));
        var missing = new Convoy.Manifest(delivery.manifest().crew(),List.of());
        assertFalse(ArrivalPlan.matches(departure,campaign,route,
                new Convoy.Delivery(1,missing,delivery.players(),delivery.crew())));
        var people = new LinkedHashMap<Long,Muster.Position>();
        delivery.crew().forEach((id,p) -> people.put(id,new Muster.Position(p.x(),p.y(),p.z())));
        assertTrue(campaign.land(departure.id(),people));
        var restored = Campaign.load(campaign.save());
        assertTrue(ArrivalPlan.matches(departure,restored,route,delivery));
        int reserve = restored.reserve();
        assertTrue(restored.land(departure.id(),people));
        assertEquals(reserve,restored.reserve());
    }

    @ParameterizedTest
    @ValueSource(strings={"blitz","normal","mill"})
    void shortTripRequiresDistinctWalkablePlacesForTheWholeParty(String profile) {
        var departure = departure(profile,12);
        var yard = ArrivalPlan.approach(new Navigation(BattleMap.load(profile))).orElseThrow();
        var reservation = ArrivalPlan.quote(departure,yard).orElseThrow();
        assertNull(reservation.campaign());
        assertEquals(0,yard.length());
        var delivery = delivery(departure,reservation.manifest(),yard);
        assertTrue(ArrivalPlan.matches(departure,null,yard,delivery));
        var small = new ConvoyRoute(List.of(),yard.yard().subList(0,11));
        assertTrue(ArrivalPlan.quote(departure,small).isEmpty());
        assertFalse(ArrivalPlan.matches(departure,null,small,delivery));
    }
}

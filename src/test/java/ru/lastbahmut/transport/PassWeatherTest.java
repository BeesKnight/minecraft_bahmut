package ru.lastbahmut.transport;

import com.google.gson.Gson;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.transport.PassengerTrip.Result;
import ru.lastbahmut.transport.PassengerTrip.Stop;
import static org.junit.jupiter.api.Assertions.*;

final class PassWeatherTest {
    private static final BattleMap MAP=BattleMap.load("long");
    private static final int CLEAR=2000, STORM=6500, END=7800;
    private static final double X=500.5;

    @Test void theEscortCanWaitForVisibilityOrCrossNowAtHalfSpeed() {
        assertEquals(Winter.Weather.BLIZZARD,Winter.at(STORM).now());
        assertTrue(Winter.at(STORM).sight(120)<Winter.at(CLEAR).sight(120));
        // The router can spend several server ticks planning before the wheels turn.
        int normal=drive(CLEAR,3500.5,3999.5).moving();
        int whiteout=drive(STORM,3500.5,3999.5).moving();
        assertEquals(normal*2,whiteout,4);
        assertEquals(whiteout,drive(STORM,3999.5,3500.5).moving(),4);
        assertEquals(normal,drive(END,3500.5,3999.5).moving(),4);
    }

    @Test void forecastUsesTheStormAtArrivalAndOnlyCountsTheSlowedSection() {
        var east=new Stop(600.5,3720.5);
        assertEquals(120,PassWeather.delay(STORM,X,3720.5,List.of(east),0));
        assertEquals(50,PassWeather.delay(END-100,X,3720.5,List.of(east),0));
        assertEquals(0,PassWeather.delay(STORM,X,3400.5,List.of(new Stop(X,3499.5)),0));
        assertEquals(0,PassWeather.delay(STORM,X,4000.5,List.of(new Stop(X,4199.5)),0));
        int before=drive(STORM-120,3400.5,4100.5).elapsed();
        int after=drive(END-100,3400.5,4100.5).elapsed();
        assertTrue(before>after+550);
    }

    @Test void aFreightSeatKeepsTheDriversActualPositionAndSchedule() {
        var vehicle=new PassengerTrip.Vehicle(99,"Обоз","",X,64,3700.5,X,3850.5,0,3,.6);
        var ride=PassengerTrip.board(vehicle,List.of(),-5);
        assertEquals(ride.seconds(CLEAR),ride.seconds(STORM));
        assertFalse(ride.slowed(STORM));
        var live=new PassengerTrip.Vehicle(99,"Обоз","",X,64,3701.1,X,3850.5,0,3,.6);
        assertEquals(Result.MOVING,ride.advance(MAP,new Navigation(MAP),true,live,(x,z)->true,(x,z)->true,STORM));
        assertEquals(live.z(),ride.z());
    }

    private record Journey(int elapsed, int moving) {}

    private static Journey drive(long departure,double start,double end) {
        var road=new PassengerRoad(MAP,X,start,true,false,i->true,i->false,departure);
        var route=road.route(new Stop(X,end));
        assertNotNull(route);
        var nav=new Navigation(MAP);
        var ride=PassengerTrip.scheduled(MAP,nav,X,start,route,"На перевал",List.of(11L,12L),-312);
        assertNotNull(ride);
        assertEquals(route.seconds(),ride.seconds(departure),1);
        int moving=0;
        for(int tick=1;tick<=2100;tick++) {
            nav.advance();
            if(tick==290) {
                var json=new Gson();
                ride=json.fromJson(json.toJson(ride),PassengerTrip.class);
                ride.validate(MAP);
                assertEquals(List.of(11L,12L),ride.guards());
                assertEquals(route.seconds(),ride.seconds(departure+tick)+tick/20,1);
            }
            var result=ride.advance(MAP,nav,true,null,(x,z)->true,(x,z)->true,departure+tick);
            if(!ride.stopped())moving++;
            if(result==Result.ARRIVED) {
                assertEquals(route.seconds(),tick/20.0,1.3);
                return new Journey(tick,moving);
            }
            assertEquals(Result.MOVING,result);
        }
        throw new AssertionError("Колонна не вышла с перевала");
    }
}

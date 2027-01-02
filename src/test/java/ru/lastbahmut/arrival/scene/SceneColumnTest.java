package ru.lastbahmut.arrival.scene;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.arrival.scene.Convoy.Crew;
import ru.lastbahmut.arrival.scene.Convoy.Kind;
import ru.lastbahmut.arrival.scene.Convoy.Role;
import ru.lastbahmut.arrival.scene.Convoy.Wagon;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Point;

import static org.junit.jupiter.api.Assertions.*;

class SceneColumnTest {
    private static ConvoyRoute winter() {
        return new ConvoyRoute(List.of(new Point(500.5,64,341.5),new Point(500.5,64,101.5)),
                List.of(new Point(504.5,64,109.5)),new Point(500.5,64,124.5));
    }

    @Test void ambulanceAndFootpathLeaveTheLanternRowAndMainColumnClear() {
        var road = winter();
        for (int count : List.of(3,5,8,10)) {
            double previous = Double.NEGATIVE_INFINITY;
            for (int tick = 200; tick <= 600; tick++) {
                double distance = SceneColumn.ambulance(road,count,tick);
                var heading = SceneColumn.returning(road,distance);
                assertEquals(495.5,heading.at().x(),1.e-6);
                assertTrue(heading.at().z() > previous);
                previous = heading.at().z();
                if (tick == SceneColumn.PASS) assertEquals(245.5,heading.at().z(),1.e-6);
                assertTrue(heading.offset(0,4.3).z() > heading.at().z());
                assertTrue(heading.at().x()-1.2 >= 494 && heading.at().x()+1.2 < 497);
                assertEquals(492.5,road.pose(distance+5.25).offset(8,0).x(),1.e-6);
                assertEquals(491.5,road.pose(distance+8).offset(9,0).x(),1.e-6);
            }
        }
    }

    @Test void blastReachesTheNearestTeamFirstAndTheColumnNeverReverses() {
        int first = 2;
        assertEquals(-1,SceneColumn.reaction(Convoy.BLAST,first,first));
        assertEquals(0,SceneColumn.reaction(Convoy.BLAST+1,first,first));
        assertEquals(-1,SceneColumn.reaction(Convoy.BLAST+1,first+1,first));
        assertEquals(-1,SceneColumn.reaction(Convoy.BLAST+1,first-1,first));
        assertTrue(SceneColumn.reaction(Convoy.ORDER,9,first) > 35);
        for (double t = Convoy.BOARD; t < Convoy.STOP; t+=.5)
            assertTrue(ConvoyRoute.progress(t+.5) >= ConvoyRoute.progress(t));
        assertEquals(ConvoyRoute.progress(Convoy.STOP),ConvoyRoute.progress(Convoy.LENGTH));
    }

    @Test void liftingAnOddOrEvenLoadPreservesEveryLotAndTheDriversSeat() {
        var driver = new Crew(47,Role.DRIVER);
        for (int n = 1; n <= 12; n++) {
            var cargo = LongStream.rangeClosed(1,n).boxed().toList();
            var full = new Wagon(Kind.SUPPLIES,List.of(),cargo,driver);
            var packageIds = SceneColumn.packageIds(full);
            var left = SceneColumn.aboard(full,0,true);
            assertEquals(n%2 == 0 ? 2 : 1,packageIds.size());
            assertSame(driver,left.driver());
            var accounted = new ArrayList<>(left.cargo());
            accounted.addAll(packageIds);
            assertEquals(cargo,accounted);
            assertEquals(cargo,full.cargo());
        }
    }

    @Test void aRestoredBenchKeepsExactlyOneViewOfEachMemberAndTheSamePlayerSeat() {
        var crew = List.of(new Crew(1,Role.BUILDER),new Crew(2,Role.MEDIC),
                new Crew(3,Role.SOLDIER),new Crew(4,Role.SOLDIER),new Crew(5,Role.DRIVER));
        var manifest = new Convoy.Manifest(crew,List.of(81L,82L,83L));
        var trip = Convoy.start(16,List.of(new UUID(2,1)),true,manifest);
        var gson = new Gson();
        for (int tick : List.of(1420,1422,1431,1432,1478,1490,1499)) {
            var snapshot = new Convoy.Save(16,trip.save().passengers(),true,manifest,tick,0,true,null,java.util.Set.of());
            var restored = Convoy.restore(gson.fromJson(gson.toJson(snapshot),Convoy.Save.class));
            assertEquals(trip.seats(),restored.seats());
            assertEquals(trip.wagons(),restored.wagons());
            assertTrue(restored.viewed().isEmpty());
            assertNull(restored.delivery());
            var carts = restored.wagons();
            assertEquals(tick < 1422 ? 0 : tick < 1432 ? 1 : 2,SceneColumn.dismounts(carts,0,tick));
            assertTrue(SceneColumn.carries(carts,1));
            assertFalse(SceneColumn.carries(carts,0));
            assertEquals(tick < 1422 ? 0 : 1,SceneColumn.dismounts(carts,1,tick));
            for (int i = 0; i < carts.size(); i++) {
                var original = carts.get(i);
                int off = SceneColumn.dismounts(carts,i,tick);
                var projection = SceneColumn.aboard(original,off,tick >= SceneColumn.LIFT);
                var all = new ArrayList<>(projection.riders());
                all.addAll(original.riders().subList(original.riders().size()-off,original.riders().size()));
                assertEquals(original.riders(),all);
            }
            assertEquals(manifest,restored.save().manifest());
        }
    }

    @Test void noGuardMeansNoPhantomPorterAndAStretcherAlwaysStaysOnBoard() {
        var empty = new Wagon(Kind.PEOPLE,List.of(),List.of(),null);
        var wounded = new Wagon(Kind.AMBULANCE,List.of(new Crew(1,Role.WOUNDED)),List.of(),null);
        var freight = new Wagon(Kind.SUPPLIES,List.of(),List.of(82L),null);
        for (var cart : List.of(empty,wounded)) {
            var pair = List.of(cart,freight);
            assertFalse(SceneColumn.carries(pair,0));
            assertEquals(0,SceneColumn.dismounts(pair,0,1499));
        }
    }
}

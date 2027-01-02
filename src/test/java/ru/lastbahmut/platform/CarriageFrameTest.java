package ru.lastbahmut.platform;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleBinaryOperator;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.transport.WagonRoute;

class CarriageFrameTest {
    private static final double EPS=1e-6;
    private static final DoubleBinaryOperator LEVEL=(x,z)->97.125;

    @Test void axleContactsDriveBodyAndBenchPitchOnEitherSideOfTheCrest() {
        for(int grade:new int[]{-1,1}) {
            var frame=CarriageFrame.fit(0,0,0,(x,z)->83+grade*z/4);
            assertEquals(83,frame.y(),EPS);
            assertEquals(-Math.toDegrees(Math.atan(grade/4.)),frame.pitch(),EPS);
            for(int axle:new int[]{-1,1})for(int side:new int[]{-1,1})
                assertEquals(83+grade*axle*CarriageFrame.AXLE/4+CarriageFrame.RADIUS,
                        frame.hub(axle,side).y(),EPS);
            var front=frame.bench(1);
            var back=frame.local(-.66,1.82,-.465);
            assertEquals(grade/4.,(front.y()-back.y())/(front.z()-back.z()),EPS);
        }
    }

    @Test void wheelCentresFollowIndividualRutsAndNotTheMillYard() {
        var frame=CarriageFrame.fit(0,0,90,(x,z)->(z>0?51.875:52));
        assertEquals(51.875+CarriageFrame.RADIUS,frame.hub(-1,1).y(),EPS);
        assertEquals(52+CarriageFrame.RADIUS,frame.hub(-1,-1).y(),EPS);
        assertEquals(51.9375,frame.y(),EPS);
        assertEquals(0,frame.pitch(),EPS);
    }

    @Test void shaftsKeepTheirLengthAndHorseStaysOnTheRoad() {
        for(int yaw=0;yaw<360;yaw+=15)for(double rise:new double[]{-.7,0,.7}) {
            var frame=CarriageFrame.fit(0,0,yaw,(x,z)->98+(Math.hypot(x,z)>2?rise:0));
            var h=frame.hitch();
            var horse=frame.horse();
            assertEquals(98+rise,horse.y(),EPS);
            double distance=Math.hypot(Math.hypot(h.x()-horse.x(),h.z()-horse.z()),h.y()-horse.y()-.78);
            assertEquals(CarriageFrame.HORSE-CarriageFrame.HITCH,distance,EPS);
        }
    }

    @Test void sevenSeatsAndDriverNeverOverlapAndRemainInsideTheSweptBodyOnTurns() {
        for(int angle=-180;angle<=180;angle+=15) {
            var frame=CarriageFrame.fit(0,0,angle,LEVEL);
            List<CarriageFrame.Point> occupied=new ArrayList<>();
            for(int i=-1;i<=CarriageFrame.LAST_SEAT;i++) {
                var point=frame.bench(i);
                for(var other:occupied)
                    assertTrue(Math.hypot(point.x()-other.x(),point.z()-other.z())>.8);
                occupied.add(point);
                double yaw=Math.toRadians(angle);
                double left=point.x()*Math.cos(yaw)+point.z()*Math.sin(yaw);
                double forward=point.z()*Math.cos(yaw)-point.x()*Math.sin(yaw);
                assertTrue(Math.abs(left)+.31<WagonRoute.COACH.width()/2);
                assertTrue(Math.abs(forward)+.31<WagonRoute.COACH.rear());
                assertTrue(point.y()+1.25-frame.y()<WagonRoute.COACH.height());
            }
            assertThrows(IllegalArgumentException.class,()->frame.bench(-2));
            assertThrows(IllegalArgumentException.class,()->frame.bench(7));
        }
    }

    @Test void boxSeatClearsDriverAndSixEscortsWithoutRotatingThePlayer() {
        var frame=CarriageFrame.fit(0,0,0,LEVEL);
        var seat=frame.bench(0);
        for(int i=-1;i<=CarriageFrame.LAST_SEAT;i++) {
            if(i==0)continue;
            var actor=frame.crew(i);
            assertTrue(actor.z()<=seat.z());
            assertTrue(actor.y()+2.13<seat.y()+1.02);
            assertTrue(Math.hypot(actor.x()-seat.x(),actor.z()-seat.z())>.90);
        }
    }

    @Test void wheelSpinUsesTheDistanceAndSignedShortestTurnAcrossNorth() {
        var origin=CarriageFrame.fit(0,0,0,LEVEL);
        var lap=CarriageFrame.fit(0,2*Math.PI*CarriageFrame.RADIUS,0,LEVEL);
        assertEquals(360,lap.spin(origin,1),EPS);
        assertEquals(-360,origin.spin(lap,1),EPS);
        assertEquals(0,origin.spin(origin,1),EPS);
        var before=CarriageFrame.fit(0,0,179,LEVEL);
        var after=CarriageFrame.fit(0,-1,-179,LEVEL);
        assertEquals(Math.toDegrees(1/CarriageFrame.RADIUS),(after.spin(before,1)+after.spin(before,-1))/2,EPS);
        assertEquals(4*CarriageFrame.TRACK/CarriageFrame.RADIUS,after.spin(before,1)-after.spin(before,-1),EPS);
    }
}

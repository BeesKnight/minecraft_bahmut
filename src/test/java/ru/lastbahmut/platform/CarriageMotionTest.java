package ru.lastbahmut.platform;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.transport.WagonRoute;

class CarriageMotionTest {
    @Test void driverRespondsAfterTheHorseAndLoosensTheReinsBeforeTheRadio() {
        assertSame(CarriageMotion.STILL,CarriageMotion.sample(0,0,-1,false));
        assertFalse(CarriageMotion.rearing(-1));
        assertTrue(CarriageMotion.rearing(0));
        var startled=CarriageMotion.sample(0,0,2,false);
        assertTrue(startled.flinch()>0);
        assertEquals(0,startled.pull());
        var taut=CarriageMotion.sample(0,0,8,false);
        assertTrue(taut.driverArm()<startled.driverArm());
        assertTrue(CarriageMotion.rearing(12));
        assertFalse(CarriageMotion.rearing(13));
        var recovery=CarriageMotion.sample(0,0,24,false);
        assertEquals(0,recovery.flinch());
        assertTrue(recovery.pull()>0 && recovery.pull()<taut.pull());
        assertSame(CarriageMotion.STILL,CarriageMotion.sample(0,0,CarriageMotion.SETTLED,false));
        assertTrue(Convoy.BLAST+CarriageMotion.SETTLED<Convoy.ORDER);
    }

    @Test void reloadingMidBlastSamplesTheCurrentMomentAndDoesNotRestartTheRear() {
        var restored=CarriageMotion.sample(270,2,18,true);
        for(int i=0;i<18;i++)CarriageMotion.sample(15*i,2,i,true);
        assertEquals(restored,CarriageMotion.sample(270,2,18,true));
        assertFalse(CarriageMotion.rearing(18));
        assertEquals(0,CarriageMotion.sample(270,2,Convoy.ORDER-Convoy.BLAST,true).pull());
        assertSame(CarriageMotion.STILL,CarriageMotion.sample(270,2,-1,false));
    }

    @Test void bothReinsStayBelowTheViewAndEndAtTheDriversHandOnAClimbOrTurn() {
        for(int yaw=-180;yaw<180;yaw+=30)for(int grade:new int[]{-1,0,1}) {
            double a=Math.toRadians(yaw);
            var frame=CarriageFrame.fit(0,0,yaw,(x,z)->91+grade*(z*Math.cos(a)-x*Math.sin(a))*.14);
            var box=frame.bench(0);
            for(int t=-1;t<=CarriageMotion.SETTLED;t++) {
                var motion=CarriageMotion.sample(17*t,11,t,true);
                for(int side:new int[]{-1,1}) {
                    var rein=motion.rein(frame,side);
                    var bit=rein.bit();
                    double pitch=Math.toRadians(rein.pitch());
                    double direction=Math.toRadians(rein.yaw());
                    double length=CarriageMotion.Rein.LENGTH;
                    double handY=bit.y()+length*Math.sin(pitch);
                    double handX=bit.x()+length*Math.cos(pitch)*Math.sin(direction);
                    double handZ=bit.z()-length*Math.cos(pitch)*Math.cos(direction);
                    assertEquals(frame.local(0,1.56+.21*motion.pull(),2.01).y(),handY,1e-5);
                    assertEquals(length,Math.hypot(handY-bit.y(),Math.hypot(handX-bit.x(),handZ-bit.z())),1e-5);
                    assertTrue(Math.max(handY,bit.y())<box.y()+1.02);
                    assertTrue(Math.abs(bit.x()*Math.cos(a)+bit.z()*Math.sin(a))<WagonRoute.COACH.width()/2);
                    assertTrue(bit.z()*Math.cos(a)-bit.x()*Math.sin(a)<WagonRoute.COACH.front());
                    assertTrue(handX*Math.cos(a)+handZ*Math.sin(a)<0);
                }
            }
        }
    }

    @Test void reactionNeverChangesTheFootingOrReassignsASeat() {
        var frame=CarriageFrame.fit(8,3,35,(x,z)->77.5+z*.10);
        var horse=frame.horse();
        var neighbour=frame.bench(1);
        for(int t=0;t<=CarriageMotion.SETTLED;t++) {
            var motion=CarriageMotion.sample(0,-29,t,false);
            motion.rein(frame,1);
            motion.rein(frame,-1);
            assertEquals(horse,frame.horse());
            assertEquals(neighbour,frame.bench(1));
            assertTrue(Math.abs(motion.horseLook())<=19);
        }
    }
}

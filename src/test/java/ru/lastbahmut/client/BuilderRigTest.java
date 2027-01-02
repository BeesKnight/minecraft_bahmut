package ru.lastbahmut.client;

import javax.imageio.ImageIO;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class BuilderRigTest {
    @Test void costumesAndSharedPaletteArePackaged() throws Exception {
        for (String file : new String[]{"builders", "regiment"}) {
            try (var stream=getClass().getResourceAsStream("/assets/lastbahmut/textures/entity/"+file+".png")) {
                assertNotNull(stream,file);
                var texture=ImageIO.read(stream);
                assertEquals(256,texture.getWidth());
                assertEquals(128,texture.getHeight());
                if (file.equals("regiment")) {
                    // Sample the centre of each collar, away from the shared brown shoulder strap.
                    int enemy=texture.getRGB(16,9), ally=texture.getRGB(80,9);
                    assertTrue(((enemy>>16)&255) > (enemy&255));
                    assertTrue((ally&255) > ((ally>>16)&255));
                    for (int x=128;x<256;x++) for (int y=0;y<128;y++) assertEquals(-1,texture.getRGB(x,y));
                }
            }
        }
    }

    @Test void unrelatedOrMalformedLabelsKeepTheOriginalRenderer() {
        for (String invalid : new String[]{null,"","lb.uniform.guard","lastbahmut:builder:6:idle:0",
                "lastbahmut:builder:0:fall:3","lastbahmut:builder:0::0","lastbahmut:builder:0:dig:z",
                "lastbahmut:builder:::","lastbahmut:builder:-1:dig:1"}) assertNull(BuilderRig.assignment(invalid));
    }

    @Test void feetClearTheGroundAcrossTheEntireAnimationCycle() {
        for (int number=0;number<6;number++) {
            var model=new BuilderModel(number);
            for (var phase:BuilderRig.Phase.values()) {
                var job=BuilderRig.assignment("lastbahmut:builder:"+number+":"+phase+":100");
                assertEquals(new BuilderRig.Assignment(number,phase,100),job);
                boolean moving=switch(phase) {
                    case walk,run,carry,fetch -> true;
                    default -> false;
                };
                for (int i=-4;i<640;i++) {
                    var pose=BuilderRig.sample(job,100+Math.floorDiv(i,4),Math.floorMod(i,4)/4f,
                            phase==BuilderRig.Phase.dig);
                    assertTrue(pose.tool().isFinite());
                    model.draw(pose,(matrix,boxes)->{
                        assertTrue(matrix.isFinite());
                        assertEquals(1f,matrix.determinant(),.001f);
                    });
                    for (var leg:new BuilderRig.Limb[]{pose.leftLeg(),pose.rightLeg()}) {
                        // The long toe swings downwards when the boot tilts. Check both ends
                        // of both sole edges using the shared near/distant boot dimensions.
                        for (int corner=0;corner<4;corner++) {
                            float x=(corner&1)==0?-2:2, z=(corner&2)==0?-3.46f:2.26f;
                            float sole=leg.end().transformPosition(new Vector3f(x,2.25f,z)).y;
                            assertTrue(sole<=.001f);
                            if (!moving) assertEquals(0f,sole,.001f);
                        }
                    }
                }
            }
        }
    }

    @Test void bothHandsKeepTheirGripOnTheLoadDuringEachStride() {
        for (var phase:new BuilderRig.Phase[]{BuilderRig.Phase.carry,BuilderRig.Phase.hold}) {
            var job=new BuilderRig.Assignment(3,phase,0);
            for(int t=0;t<48;t++) {
                var pose=BuilderRig.sample(job,t,.4f,false);
                var right=pose.rightArm().end().getTranslation(new Vector3f());
                var left=pose.leftArm().end().getTranslation(new Vector3f());
                var bundle=pose.tool().getTranslation(new Vector3f());
                assertEquals(11.52f,left.distance(right),.001f);
                assertEquals(bundle.distance(left),bundle.distance(right),.001f);
                assertTrue(bundle.z<-7 && bundle.y<-14 && bundle.y>-18);
            }
        }
    }

    @Test void allSixRidersStayInTheirSeatEnvelopeInBothMeshes() {
        // Placement in ConstructionCrew is two seats across (0.88) and three rows deep (0.82).
        for (int i=0;i<6;i++) {
            var assignment=BuilderRig.assignment("lastbahmut:builder:"+i+":ride:0");
            assertEquals(BuilderRig.Phase.ride,assignment.phase());
            var near=new BuilderModel(i);
            var far=new BuilderModel(i,true);
            float[] extent={0,0,0};
            int[] counts=new int[2];
            for (int tick=0;tick<90;tick++) {
                var pose=BuilderRig.sample(assignment,tick,.5f,false);
                for (var model : new BuilderModel[]{near,far}) model.draw(pose,(m,boxes)->{
                    counts[model==near?0:1]+=boxes.size();
                    for (var b:boxes) for (int corner=0;corner<8;corner++) {
                        var p=m.transformPosition(new Vector3f((corner&1)==0?b.x0():b.x1(),
                                (corner&2)==0?b.y0():b.y1(),(corner&4)==0?b.z0():b.z1()));
                        extent[0]=Math.max(Math.abs(p.x),extent[0]);
                        extent[1]=Math.min(p.z,extent[1]);
                        extent[2]=Math.max(p.z,extent[2]);
                        assertTrue(p.y<=.001f);
                    }
                });
            }
            assertTrue(extent[0]*2<.88*16);
            assertTrue(extent[2]-extent[1]<.82*16);
            assertTrue(counts[1]>0 && counts[1]*4<counts[0]);
        }
    }
}

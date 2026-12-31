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
                        float sole=leg.end().transformPosition(new Vector3f(0,2.25f,0)).y;
                        assertTrue(sole<=.001f);
                        if (!moving) assertEquals(0f,sole,.001f);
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
}

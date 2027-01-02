package ru.lastbahmut.client.uniform;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.uniform.KitShape.Posture;
import static org.junit.jupiter.api.Assertions.*;

final class KitShapeTest {
    @Test void hatsLeaveTurningRoomBetweenAdjacentRowsOfTheCoach() {
        // CarriageFrame.row uses a pitch of .93 blocks. The closest two riders
        // can turn independently, so use a full circumscribed circle per level head.
        for (var shape:KitShape.values()) for (var b:shape.bake()) {
            if (b.part()!=KitShape.Part.HAT && b.part()!=KitShape.Part.TRIM) continue;
            var cap=b.seated();
            assertEquals(b.y(),cap.y());
            assertEquals(b.h(),cap.h());
            double radius=Math.hypot(Math.max(-cap.x(),cap.x()+cap.w()),Math.max(-cap.z(),cap.z()+cap.d()));
            assertTrue(radius*2<.93*16,shape.name());
            assertTrue(cap.z()>=4 || cap.y()+cap.h()<=-6,shape.name());
        }
    }

    @Test void posturePutsAwayOnlyEquipmentThatWouldObstructTheAction() {
        assertEquals(Posture.FOOT,Posture.of(false,false,false,"carry join p1"));
        assertTrue(Posture.FOOT.pack());
        assertTrue(Posture.FOOT.chest());
        assertEquals(Posture.STRETCHER,Posture.of(false,false,false,"carry drop p1"));
        assertEquals(Posture.CLIMB,Posture.of(false,true,false,null));
        assertEquals(Posture.PRONE,Posture.of(false,false,true,null));
        for (var pose:new Posture[]{Posture.CLIMB,Posture.PRONE,Posture.STRETCHER}) {
            assertFalse(pose.pack());
            assertFalse(pose.chest());
        }
        assertEquals(Posture.SEATED,Posture.of(true,false,false,"carry drop p1"));
        assertTrue(Posture.SEATED.chest());
        assertFalse(Posture.SEATED.pack());
    }

    @Test void nineDistinctSilhouettesSurviveDistanceAndDoNotMaskEyes() {
        var unique=new HashSet<String>();
        assertEquals(9,Board.KITS.size());
        for (String id:Board.KITS) {
            var shape=KitShape.forKit(id);
            assertNotNull(shape,id);
            var blocks=shape.bake();
            assertTrue(blocks.size()<=12,id);
            var outline=new StringBuilder();
            int distant=0;
            for (var box:blocks) {
                assertTrue(box.w()>0 && box.h()>0 && box.d()>0,id);
                if (box.part()==KitShape.Part.HAT || box.part()==KitShape.Part.TRIM)
                    assertTrue(box.z()>=4 || box.y()+box.h()<=-6,id);
                if (box.part()==KitShape.Part.HAT) {
                    distant++;
                    outline.append(box.x()).append('/').append(box.y()).append('/').append(box.z())
                            .append('/').append(box.w()).append('/').append(box.h()).append('/').append(box.d());
                }
                if (box.part()==KitShape.Part.PACK) {
                    assertTrue(box.z()>=3 && box.y()>=0 && box.y()+box.h()<12,id);
                    assertTrue(box.x()>=-4 && box.x()+box.w()<=4,id);
                }
            }
            assertTrue(distant>0 && distant<=3,id);
            assertTrue(unique.add(outline.toString()),id);
        }
        assertNull(KitShape.forKit(null));
        assertNull(KitShape.forKit("unknown"));
    }
}

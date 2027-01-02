package ru.lastbahmut.client.uniform;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import static org.junit.jupiter.api.Assertions.*;

final class KitShapeTest {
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
                    assertTrue(box.z()>=3 && box.y()+box.h()<12,id);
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

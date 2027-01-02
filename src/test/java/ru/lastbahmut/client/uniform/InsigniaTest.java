package ru.lastbahmut.client.uniform;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class InsigniaTest {
    @Test void promotionAndReprojectionKeepTheSameFaceAndCloth() {
        var variants=new HashSet<Integer>();
        for (long id=1;id<=64;id++) {
            var soldier=Insignia.read("lb.uniform.guard:"+id+":regular");
            var promoted=Insignia.read("lb.uniform.guard:"+id+":sergeant");
            assertEquals(soldier.variant(),promoted.variant());
            assertEquals(soldier.variant(),Insignia.read("lb.uniform.officer:"+id+":regular").variant());
            assertFalse(soldier.sergeant());
            assertTrue(promoted.sergeant());
            assertSame(promoted,Insignia.read("lb.uniform.guard:"+id+":sergeant"));
            variants.add(soldier.variant());
        }
        assertEquals(Insignia.VARIANTS,variants.size());
        assertEquals(Insignia.Rank.GENERAL,Insignia.read("lb.uniform.general:"+Long.MAX_VALUE+":regular").rank());
        assertEquals(-1,Insignia.read("lb.uniform.line").variant());
    }

    @Test void commandRankOverridesTheServerPromotionFlagOnEveryMesh() {
        var guard=Insignia.read("lb.uniform.guard:42:sergeant");
        var officer=Insignia.read("lb.uniform.officer:42:sergeant");
        var general=Insignia.read("lb.uniform.general:42:sergeant");
        assertTrue(guard.stripes());
        assertFalse(officer.stripes());
        assertFalse(general.stripes());
        assertEquals(0,guard.commandBands());
        assertEquals(1,officer.commandBands());
        assertEquals(2,general.commandBands());
        assertEquals(guard.variant(),officer.variant());
        assertEquals(officer.variant(),general.variant());
    }

    @Test void unrelatedOrDamagedMetadataLeavesTheVanillaModel() {
        assertNull(Insignia.read(null));
        for (String end:new String[]{"s",":",":1",":1:",":0:regular",":1:extra:regular",
                ":3:officer",":+1:regular",":-1:regular",":9223372036854775808:regular",
                ":foobar:regular","::regular",":1:sergeant!"})
            assertNull(Insignia.read("lb.uniform.guard"+end),end);
    }
}

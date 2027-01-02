package ru.lastbahmut.client.uniform;

import java.util.HashSet;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.logistics.Transport;

import static org.junit.jupiter.api.Assertions.*;

final class FieldIconTest {
    @Test void everySupplyTransportHasItsOwnSign() {
        var assigned=new HashSet<FieldIcon>();
        assertEquals(FieldIcon.CARGO,FieldIcon.transport(null));
        assigned.add(FieldIcon.CARGO);
        for (var type:Transport.values()) assertTrue(assigned.add(FieldIcon.transport(type)),type.name());
    }

    @Test void distinctSilhouettesAtOneToOneInGreyscaleOnSnowAndCharcoal() throws Exception {
        try (var stream=getClass().getResourceAsStream("/assets/lastbahmut/"+FieldIcon.PATH)) {
            assertNotNull(stream);
            var atlas=ImageIO.read(stream);
            int size=FieldIcon.SIZE;
            assertEquals(size*FieldIcon.COLUMNS,atlas.getWidth());
            assertEquals(size*FieldIcon.ROWS,atlas.getHeight());
            assertEquals(FieldIcon.COLUMNS*FieldIcon.ROWS,FieldIcon.values().length);
            var silhouettes=new HashSet<String>();
            for (var icon:FieldIcon.values()) {
                int u=icon.ordinal()%FieldIcon.COLUMNS*size,v=icon.ordinal()/FieldIcon.COLUMNS*size;
                int bright=0,ink=0;
                var shape=new StringBuilder();
                for(int y=0;y<size;y++) for(int x=0;x<size;x++) {
                    int color=atlas.getRGB(u+x,v+y);
                    int grey=((color>>16&255)*21+(color>>8&255)*72+(color&255)*7)/100;
                    boolean light=grey>=170;
                    shape.append(light?'1':'0');
                    if ((color>>>24)==0) continue;
                    assertEquals(255,color>>>24);
                    if (light) {
                        bright++;
                        assertTrue(x>0 && x<size-1 && y>0 && y<size-1);
                        for (int a=-1;a<=1;a++) for (int b=-1;b<=1;b++)
                            assertEquals(255,atlas.getRGB(u+x+a,v+y+b)>>>24);
                    } else {
                        assertTrue(grey<45);
                        ink++;
                    }
                }
                assertTrue(bright>=20 && ink>=20,icon.name());
                assertTrue(silhouettes.add(shape.toString()),icon.name());
            }
        }
    }
}

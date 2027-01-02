package ru.lastbahmut.client.cartography;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.client.cartography.SquadFrame.Dot;
import static org.junit.jupiter.api.Assertions.*;

class SquadFrameTest {
    private final List<Dot> icons=List.of(new Dot(11,14,30,true),
            new Dot(12,18,30,false),new Dot(13,40,28,true),new Dot(14,32,12,true));

    @Test void backwardsBoxIncludesBothEdgesWithoutTakingGarrisonOffPost() {
        assertEquals(List.of(11L,13L),SquadFrame.boxed(icons,id->false,40,30,14,28));
    }

    @Test void additiveFrameKeepsOnlyStillMobileSelections() {
        assertEquals(List.of(11L,13L),SquadFrame.boxed(icons,id->id==11 || id==12,35,25,48,30));
        assertEquals(List.of(),SquadFrame.boxed(icons,id->false,0,0,5,4));
    }

    @Test void directClickNeedsAnUnambiguousSergeant() {
        assertEquals(11,SquadFrame.nearest(icons,13,31));
        assertEquals(0,SquadFrame.nearest(icons,16,30));
        assertEquals(0,SquadFrame.nearest(icons,-18,30));
        assertEquals(0,SquadFrame.nearest(List.of(new Dot(1,70,44,true),new Dot(2,70,44,true)),70,44));
    }
}

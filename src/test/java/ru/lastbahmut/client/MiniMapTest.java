package ru.lastbahmut.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board.Mark;
import ru.lastbahmut.client.MiniMap.Pin;
import ru.lastbahmut.client.MiniMap.Sign;
import static org.junit.jupiter.api.Assertions.*;

class MiniMapTest {
    private static Mark mark(String kind) {
        return new Mark(450,419,"Дозор",0xffed7159,kind);
    }

    @Test void contactsArePrivateUnlessPublishedByTheServer() {
        for(var kind:List.of("intel","stale","pin","pigeon","loft","enemy","unknown","flag","player"))
            assertNull(MiniMap.sign(mark(kind)),kind);
        assertNull(MiniMap.sign(new Mark(3,4,"Тайная цель",0xffff0000,"unknown",true,true)));
        assertEquals(Sign.FRESH,MiniMap.sign(new Mark(3,4,"Дозор",0,"intel",true,false)));
        assertEquals(Sign.STALE,MiniMap.sign(new Mark(10,10,"Дозор",0,"stale",true,false)));
        assertNull(MiniMap.goal(List.of(mark("pin"),mark("intel"),mark("unknown")),s->true,false));
    }

    @Test void friendlyRoleAndCasualtyComeFromRecipientMarks() {
        assertEquals(Sign.FRIEND,MiniMap.sign(mark("friend")));
        assertEquals(Sign.MEDIC,MiniMap.sign(new Mark(451,410,"Миша",0,"friend",false,true)));
        assertEquals(Sign.SQUAD,MiniMap.sign(mark("squad")));
        assertEquals(Sign.LATE,MiniMap.sign(mark("straggler/8")));
        assertEquals(Sign.CARE,MiniMap.sign(new Mark(4,5,"✚ раненый",0)));
        assertEquals(Sign.WAGON,MiniMap.sign(mark("wagon")));
        assertEquals(Sign.HOSPITAL,MiniMap.sign(new Mark(3,4,"✚ 125",0,"wagon")));
        assertEquals(Sign.HOSPITAL,MiniMap.sign(mark("hospital")));
    }

    @Test void selectedFriendThenHeadquartersThenMissionAndReturnWhenWounded() {
        var friend=mark("friend");
        var priority=mark("priority");
        var mission=mark("mission");
        var home=mark("return");
        var marks=List.of(home,mission,priority,friend);
        assertSame(friend,MiniMap.goal(marks,"Дозор"::equals,false));
        assertSame(priority,MiniMap.goal(marks,"Другой"::equals,false));
        assertSame(mission,MiniMap.goal(List.of(mission,friend),s->false,false));
        assertSame(home,MiniMap.goal(marks,s->true,true));
        assertNull(MiniMap.goal(List.of(friend,priority),s->true,true));
    }

    @Test void onlyTheGoalMayPointOutOfBoundsAndItsBearingStartsAtThePlayer() {
        assertEquals(new MiniMap.Point(48,22),MiniMap.destination(41,41,48,22,82,82));
        assertEquals(new MiniMap.Point(76,38),MiniMap.destination(8,21,408,121,82,82));
        assertEquals(new MiniMap.Point(12,5),MiniMap.destination(12,120,12,-2600,132,132));
        var pins=new ArrayList<>(List.of(new Pin(Sign.FRESH,82,41),new Pin(Sign.STALE,21,-1),
                new Pin(Sign.FRIEND,-100,41),new Pin(Sign.MEDIC,22,82)));
        assertTrue(MiniMap.layout(pins,41,41,82,82).isEmpty());
    }

    @Test void aCrowdedStopLeavesClearSpaceForPlayerAndDifferentKindsOfSignals() {
        for(int size:List.of(82,132)) {
            int p=size/2;
            var pins=new ArrayList<>(List.of(new Pin(Sign.FRIEND,p,p),new Pin(Sign.MEDIC,p,p),
                    new Pin(Sign.GOAL,p,p),new Pin(Sign.FRESH,p,p),new Pin(Sign.STALE,p,p),
                    new Pin(Sign.FRIEND,p+1,p),new Pin(Sign.CARE,0,size-1),new Pin(Sign.SQUAD,p,p),
                    new Pin(Sign.LATE,p,p),new Pin(Sign.HOSPITAL,p,p),new Pin(Sign.WAGON,p,p)));
            var layout=MiniMap.layout(pins,p,p,size,size);
            assertEquals(List.of(Sign.GOAL,Sign.MEDIC,Sign.CARE,Sign.FRESH,Sign.FRIEND,
                            Sign.LATE,Sign.SQUAD,Sign.WAGON,Sign.HOSPITAL),
                    layout.stream().map(a->a.pin().sign()).toList());
            for(var a:layout) {
                assertTrue(a.x()>=5 && a.y()>=5 && a.x()<=size-6 && a.y()<=size-6);
                assertTrue(Math.abs(a.x()-p)>=12 || Math.abs(a.y()-p)>=12);
                for(var b:layout)if(a!=b)assertTrue(Math.abs(a.x()-b.x())>=9 || Math.abs(a.y()-b.y())>=9);
            }
        }
    }

    @Test void everyStencilHasADistinctShapeAndColorWithAVisibleDarkOutline() {
        var colors=new HashSet<Integer>();
        var shapes=new HashSet<List<Integer>>();
        for(var sign:Sign.values()) {
            assertTrue(colors.add(sign.color));
            assertEquals(255,sign.color>>>24);
            var shape=IntStream.range(0,7).map(sign::row).boxed().toList();
            assertTrue(shapes.add(shape));
            assertTrue(shape.stream().allMatch(row->row>=0 && row<=127));
            assertTrue(shape.stream().mapToInt(Integer::bitCount).sum()>=9);
            assertTrue((brightness(sign.color)+.05)/(brightness(0xff101611)+.05)>4.5,sign.name());
        }
        assertNotEquals(0,Sign.FRESH.row(3)&8);
        assertEquals(0,Sign.STALE.row(3)&8);
    }

    private static double brightness(int rgb) {
        return .2126*linear(rgb>>16)+.7152*linear(rgb>>8)+.0722*linear(rgb);
    }
    private static double linear(int channel) {
        double value=(channel&255)/255.;
        return value<.04045?value/12.92:Math.pow((value+.055)/1.055,2.4);
    }
}

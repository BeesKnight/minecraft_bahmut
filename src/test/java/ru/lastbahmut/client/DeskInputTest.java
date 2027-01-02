package ru.lastbahmut.client;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.client.DeskInput.Area;
import ru.lastbahmut.client.DeskInput.Cursor;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.client.DeskInput.Key.*;

class DeskInputTest {
    private final DeskInput input=new DeskInput();
    private int background,chosen=-1;
    private Area action(String label,int y,boolean panel) {
        return new Area(0,y,140,20,label,panel,()->background++);
    }
    private void layers() {
        input.begin();
        assertFalse(input.add(action("leave",0,false),false));
        assertFalse(input.add(action("fire",1,true),false));
        for(int i=0;i<5;i++) {
            int id=i;
            input.add(new Area(10,83+22*i,142,21,"layer "+i,false,()->chosen=id),true);
        }
        input.end(0);
    }

    @Test void openingLayersImmediatelyRemovesHiddenActionsAndWrapsBothWays() {
        input.begin();
        input.add(action("leave",0,false),false);
        input.end(0);
        input.navigate(NEXT,0,50,80,330);
        assertEquals("leave",input.focused().label());
        input.layers(true);
        assertNull(input.focused());
        assertTrue(input.frontFirst().isEmpty());
        layers();
        for(int i=0;i<13;i++) {
            assertEquals(0,input.navigate(NEXT,0,50,80,330));
            layers();
            input.focused().action().run();
            assertEquals(i%5,chosen);
        }
        input.navigate(PREVIOUS,0,50,80,330);
        assertEquals("layer 1",input.focused().label());
        assertEquals(0,background);
        input.layers(false);
        assertNull(input.focused());
        assertTrue(input.frontFirst().isEmpty());
    }

    @Test void liveReplacementInvalidatesSelectionAndHeldEnterCannotConfirmTwice() {
        input.begin();
        input.add(action("fire",10,true),false);
        input.end(0);
        input.navigate(NEXT,0,0,0,230);
        assertTrue(input.press(257));
        assertFalse(input.press(257));
        input.begin();
        assertFalse(input.add(action("leave",10,true),false));
        input.end(0);
        assertNull(input.focused());
        input.release(32);
        assertFalse(input.press(257),"releasing Space must not rearm held Enter");
        input.release(257);
        assertTrue(input.press(257));
        assertEquals(0,background);
    }

    @Test void stableSelectionUsesOnlyTheFreshCallbackAndReceivesTheHighlight() {
        input.begin();
        input.add(action("fire",10,true),false);
        input.end(0);
        input.navigate(PREVIOUS,0,0,0,230);
        input.begin();
        assertTrue(input.add(new Area(0,10,140,20,"fire",true,()->chosen=12),false));
        input.end(0);
        input.focused().action().run();
        assertEquals(0,background);
        assertEquals(12,chosen);
    }

    private static final int TOP=84,BOTTOM=323,ROW=36,MAX=430;
    private void panel(int scroll) {
        input.begin();
        input.add(action("toolbar",15,false),false);
        for(int i=0;i<16;i++) {
            int y=TOP+2+i*41-scroll;
            if(y>=TOP && y+ROW<=BOTTOM)input.add(new Area(360,y,170,ROW,"row "+i,true,()->background++),false);
        }
        input.add(action("leave",350,false),false);
        input.end(scroll);
    }

    @Test void tabAndShiftTabReachEveryFullyRevealedRowBeforePassingThePanel() {
        int scroll=0;
        panel(0);
        input.navigate(NEXT,0,MAX,TOP,BOTTOM);
        for(int i=0;i<16;i++) {
            int updated=input.navigate(NEXT,scroll,MAX,TOP,BOTTOM);
            if(updated!=scroll)assertNull(input.focused());
            scroll=updated;
            panel(scroll);
            assertEquals("row "+i,input.focused().label());
            assertTrue(input.focused().y()>=TOP && input.focused().y()+ROW<=BOTTOM);
        }
        assertEquals(MAX,scroll);
        input.navigate(NEXT,scroll,MAX,TOP,BOTTOM);
        assertEquals("leave",input.focused().label());
        for(int i=15;i>=0;i--) {
            scroll=input.navigate(PREVIOUS,scroll,MAX,TOP,BOTTOM);
            panel(scroll);
            assertEquals("row "+i,input.focused().label());
        }
        assertEquals(0,scroll);
        assertEquals(0,background);
    }

    @Test void pageDownRevealsClippedControlAndPageUpRestoresTheUpperPage() {
        panel(0);
        assertTrue(input.frontFirst().stream().noneMatch(a->a.label().equals("row 5")));
        int offset=input.navigate(PAGE_DOWN,0,MAX,TOP,BOTTOM);
        assertNull(input.focused());
        panel(offset);
        assertEquals("row 5",input.focused().label());
        offset=input.navigate(PAGE_UP,offset,MAX,TOP,BOTTOM);
        assertEquals(0,offset);
        panel(offset);
        assertEquals("row 4",input.focused().label());
        assertEquals(0,background);
    }

    @Test void tableShortcutsTakePriorityOverReboundHeadquartersAndMinimapKeys() {
        // GLFW key codes, kept literal so this JVM test needs no native client.
        for(boolean layers:new boolean[]{false,true}) {
            assertEquals(NEXT,DeskInput.key(258,false,layers,true));
            assertEquals(PREVIOUS,DeskInput.key(258,true,layers,true));
            assertEquals(ACCEPT,DeskInput.key(257,false,layers,true));
            assertEquals(ACCEPT,DeskInput.key(335,false,layers,true));
            assertEquals(BACK,DeskInput.key(256,false,layers,true));
        }
        assertEquals(ROTATE,DeskInput.key('R',false,false,true));
        assertEquals(OTHER,DeskInput.key('R',false,false,false));
        assertEquals(IGNORE,DeskInput.key('R',false,true,true));
        assertEquals(IGNORE,DeskInput.key(261,false,true,false));
        assertEquals(PREVIOUS,DeskInput.key(265,false,true,false));
        assertEquals(NEXT,DeskInput.key(264,false,true,false));
    }

    @Test void pointPreviewCanReachTheCornersWithoutChangingTheCommittedTarget() {
        var old=new Cursor(500,100);
        var point=old.move(1,0,10,1000,5000).move(0,-1,1,1000,5000);
        assertEquals(new Cursor(510,99),point);
        assertEquals(new Cursor(500,100),old);
        assertEquals(new Cursor(999,4999),new Cursor(990,4950).move(1,1,100,1000,5000));
        assertEquals(new Cursor(0,0),new Cursor(4,8).move(-1,-1,10,1000,5000));
    }
}

package ru.lastbahmut.evacuation;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.evacuation.Hamlet.Cargo;
import ru.lastbahmut.evacuation.Hamlet.Phase;
import static org.junit.jupiter.api.Assertions.*;

class HamletTest implements Hamlet.Services {
    private Hamlet wagon=new Hamlet();
    private final List<Cargo> received=new ArrayList<>();
    private int time;
    private boolean hired,empty,blocked,closed,ambush,raid;
    @Override public boolean crew(boolean hire) {
        assertNotEquals(hired,hire);
        if(empty && hire)return false;
        hired=hire;
        return true;
    }
    @Override public boolean deliver(Cargo cargo) {
        if(closed)return false;
        assertFalse(received.contains(cargo));
        received.add(cargo);
        return true;
    }
    @Override public boolean clear(double x,double z,double endX,double endZ) {return !blocked;}
    @Override public boolean exposed(double x,double z) {return ambush || raid && x<451 && z>=419;}
    private Hamlet.View state() {return wagon.view(true);}
    private void run(int ticks) {
        while(ticks-->0) {
            wagon.tick(++time,this,ignored->{});
            wagon.validate();
            assertEquals(hired,wagon.staffed());
        }
    }
    private void reload() {
        var old=state();
        var gson=new Gson();
        wagon=gson.fromJson(gson.toJson(wagon),Hamlet.class);
        wagon.validate();
        assertEquals(old,state());
    }
    private String act(String command) {
        String result=wagon.command(state().version(),command,!command.equals("back"),this);
        wagon.validate();
        return result;
    }

    @Test void sharedSeatsRequireProximityAndAValidVersion() {
        assertTrue(wagon.command(0,"FIRST",false,this).contains("Подойдите"));
        act("FIRST");
        assertTrue(wagon.command(0,"FIRST",true,this).contains("изменился"));
        act("GRAIN");
        assertTrue(act("SECOND").contains("свободных"));
        assertEquals(1,wagon.passengers());
        assertEquals(1,wagon.boxes());
        act("FIRST");
        act("TOOLS");
        assertEquals(2,wagon.boxes());
        act("cancel");
        assertEquals(15,state().waiting());
        assertTrue(act("send").contains("Сначала"));
        assertTrue(act("help").contains("Сначала"));
        act("mark-GRAIN");
        empty=true;
        var before=state();
        assertTrue(act("help").contains("резерва"));
        assertEquals(before,state());
        assertFalse(wagon.staffed());
    }

    @Test void sergeantUsesOneDriverAndPreservesThePlayersChoice() {
        act("TOOLS");
        act("help");
        run(79);
        reload();
        act("manual");
        assertFalse(hired);
        assertEquals(Cargo.TOOLS.bit(),state().aboard());
        act("help");
        act("cancel");
        assertEquals(0,state().aboard());
        act("GRAIN");
        act("mark-FIRST");
        act("help");
        run(80);
        assertEquals(Phase.OUT,state().phase());
        assertEquals(Cargo.FIRST.bit()|Cargo.GRAIN.bit(),state().aboard());
        assertTrue(hired);
        run(1400);
        assertEquals(List.of(Cargo.FIRST,Cargo.GRAIN),received);
        assertEquals(Phase.HOME,state().phase());
        int old=state().version();
        act("back");
        assertTrue(wagon.command(old,"back",false,this).contains("изменился"));
        run(151);
        reload();
        run(900);
        assertEquals(Phase.FARM,state().phase());
        assertTrue(act("FIRST").contains("нет"));
        act("mark-SECOND");
        act("mark-TOOLS");
        act("help");
        run(1600);
        assertEquals(Phase.DONE,state().phase());
        assertEquals(List.of(Cargo.FIRST,Cargo.GRAIN,Cargo.SECOND,Cargo.TOOLS),received);
        assertEquals(15,state().delivered());
        assertTrue(wagon.takeTools());
        reload();
        assertFalse(wagon.takeTools());
    }

    @Test void aManuallyLoadedWagonNeverPicksUpAnUnmarkedPassenger() {
        act("GRAIN");
        assertEquals(4,state().loadingSeconds());
        assertTrue(act("mark-GRAIN").contains("уже"));
        act("help");
        var before=state();
        assertEquals(2,before.version());
        assertEquals(Cargo.GRAIN.bit(),before.aboard());
        assertTrue(hired);
        reload();
        run(79);
        assertEquals(Phase.LOADING,state().phase());
        run(1);
        assertEquals(Phase.OUT,state().phase());
        assertTrue(wagon.command(before.version(),"cancel",true,this).contains("изменился"));
        assertEquals(0,wagon.passengers());
        run(1200);
        assertEquals(List.of(Cargo.GRAIN),received);
        assertEquals(7,state().waiting());
        assertFalse(hired);
    }

    @Test void marksReserveSharedSeatsButNeitherMoveTheLoadNorSendTheWagon() {
        assertTrue(wagon.command(0,"mark-GRAIN",false,this).contains("Подойдите"));
        assertEquals(0,state().version());
        act("mark-GRAIN");
        int seen=state().version();
        act("mark-TOOLS");
        assertTrue(wagon.command(seen,"help",true,this).contains("изменился"));
        assertTrue(act("mark-FIRST").contains("свободных"));
        assertTrue(act("FIRST").contains("свободных"));
        assertTrue(act("GRAIN").contains("Я сам"));
        assertTrue(act("send").contains("Подтвердите"));
        assertEquals(8,state().loadingSeconds());
        run(1200);
        reload();
        assertEquals(Phase.FARM,state().phase());
        assertEquals(0,wagon.boxes());
        assertEquals(15,state().waiting());
        assertEquals(12,state().marked());
        assertFalse(hired);
        act("mark-TOOLS");
        act("help");
        run(79);
        assertEquals(0,state().aboard());
        assertTrue(hired);
        run(1);
        assertEquals(Phase.OUT,state().phase());
        assertEquals(Cargo.GRAIN.bit(),state().aboard());
        assertEquals(0,state().marked());
        run(1300);
        assertEquals(List.of(Cargo.GRAIN),received);
        assertEquals(7,state().waiting());
        assertFalse(hired);
    }

    @Test void takeoverPreservesOnlyCompletedLoadsAndCancelReturnsEverything() {
        act("mark-GRAIN");
        act("manual");
        assertEquals(0,state().chosen());
        assertFalse(hired);
        for(String action:List.of("cancel","manual")) {
            act("mark-TOOLS");
            act("mark-GRAIN");
            act("help");
            assertEquals(Phase.LOADING,state().phase());
            var started=state();
            assertTrue(act("mark-FIRST").contains("остановите"));
            assertTrue(act("help").contains("остановите"));
            assertEquals(started,state());
            run(79);
            reload();
            run(1);
            assertEquals(Cargo.TOOLS.bit(),state().aboard());
            assertEquals(Cargo.GRAIN.bit(),state().marked());
            assertEquals(1,wagon.boxes());
            assertTrue(hired);
            reload();
            assertTrue(wagon.command(state().version(),action,false,this).contains("Подойдите"));
            act(action);
            assertFalse(hired);
            assertEquals(Phase.FARM,state().phase());
            assertEquals(0,state().marked());
            assertEquals(action.equals("manual")?Cargo.TOOLS.bit():0,state().aboard());
        }
        act("GRAIN");
        act("send");
        run(1300);
        assertEquals(List.of(Cargo.TOOLS,Cargo.GRAIN),received);
    }

    @Test void interceptionDuringLoadingReleasesTheOnlyDriverAndClearsAllMarks() {
        act("mark-FIRST");
        act("mark-SECOND");
        act("help");
        run(80);
        ambush=true;
        run(200);
        reload();
        assertEquals(Phase.LOST,state().phase());
        assertEquals(15,state().lost());
        assertEquals(0,state().chosen());
        assertTrue(received.isEmpty());
        assertFalse(hired);
    }

    @Test void corruptMarksCannotReuseSeatsOrSurviveDeparture() {
        act("GRAIN");
        var gson=new Gson();
        var save=gson.toJsonTree(wagon).getAsJsonObject();
        for(int mask:new int[]{8,3,16,-1}) {
            save.addProperty("marked",mask);
            assertThrows(IllegalArgumentException.class,()->gson.fromJson(save,Hamlet.class).validate());
        }
        act("send");
        var moving=gson.toJsonTree(wagon).getAsJsonObject();
        moving.addProperty("marked",Cargo.FIRST.bit());
        assertThrows(IllegalArgumentException.class,()->gson.fromJson(moving,Hamlet.class).validate());
    }

    @Test void waitsForTheRoadAndTheReceivingWarehouse() {
        act("TOOLS");
        act("send");
        blocked=true;
        run(50);
        assertEquals(450,state().x());
        assertTrue(state().status().contains("перекрыт"));
        blocked=false;
        closed=true;
        run(1200);
        reload();
        assertFalse(wagon.takeTools());
        assertTrue(state().status().contains("складе"));
        assertTrue(hired);
        closed=false;
        run(40);
        assertTrue(wagon.takeTools());
        assertFalse(hired);
    }

    @Test void interceptionCanBeRepelledOrCostTheReturnTrip() {
        act("FIRST");
        act("send");
        ambush=true;
        run(180);
        reload();
        assertEquals(Phase.OUT,state().phase());
        ambush=false;
        run(1000);
        assertEquals(Phase.HOME,state().phase());
        act("back");
        ambush=true;
        run(200);
        reload();
        assertEquals(Phase.LOST,state().phase());
        assertEquals(Cargo.FIRST.bit(),state().delivered());
        assertEquals(14,state().lost());
        assertFalse(hired);
        assertEquals(List.of(Cargo.FIRST),received);
    }

    @Test void aRaidOnTheRuinsDoesNotEraseCargoAlreadyOnTheRoad() {
        act("SECOND");
        act("send");
        raid=true;
        run(1000);
        assertEquals(List.of(Cargo.SECOND),received);
        assertEquals(Phase.DONE,state().phase());
        assertEquals(13,state().lost());
    }
}

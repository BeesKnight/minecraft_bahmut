package ru.lastbahmut.engineering;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.engineering.Blueprint.Kind.*;
import static ru.lastbahmut.engineering.Planner.*;
import java.util.List;

class PlannerTest {
    private static final BattleMap MAP=BattleMap.load("blitz");
    private static final Stroke LINE=new Stroke(DITCH,105,153,2,14,0);
    private Quote preview(Stroke s,int stock,List<Plot> sites){
        return Planner.quote(s,MAP,sites,stock,20,b->null);
    }

    @Test void fieldDepotAndBatteryKeepTheirAisleInEveryOrientation() {
        for(int turn=0;turn<4;turn++)for(var kind:List.of(GUN,BUNKER,STORE,FORT)) {
            var p=new Stroke(kind,109,153,turn,1,0).plans().getFirst();
            int d=kind.radius+2,dx=p.forwardX(),dz=p.forwardZ();
            var rear=new Blueprint(TRENCH,p.x()-d*dx,p.z()-d*dz,dx,dz,1);
            var side=new Blueprint(WALL,p.x()+d*dz,p.z()-d*dx,dx,dz);
            var front=new Blueprint(TRENCH,p.x()+d*dx,p.z()+d*dz,dx,dz,1);
            assertFalse(p.intersects(rear));
            assertTrue(blocksAccess(p,rear));
            assertTrue(blocksAccess(rear,p));
            assertEquals(kind==STORE,blocksAccess(p,front));
            assertFalse(blocksAccess(p,side));
            assertFalse(blocksAccess(side,rear));
        }
    }

    @Test void loadingBayIsProtectedBeforeDeliveryAndAfterCompletion() {
        var gun=new Stroke(GUN,109,153,2,1,0);
        var cut=new Stroke(DITCH,107,149,2,4,0);
        var active=new Plot(gun.plans().getFirst(),1,0,20,false);
        var ready=new Plot(cut.plans().getFirst(),2,240,100,true);
        assertEquals(Reason.OCCUPIED,preview(cut,20,List.of(active)).parts().getFirst().reason());
        assertEquals(Reason.OCCUPIED,preview(gun,20,List.of(ready)).parts().getFirst().reason());
    }

    @Test void collapsedCutDoesNotDiscountACrossingAndRoofMustFaceItsParapet() {
        var trench=LINE.plans().getFirst();
        var reverse=new Stroke(ROOF,108,154,0,4,0);
        var ready=new Plot(trench,10,240,100,true);
        assertEquals(Reason.REQUIRES,preview(reverse,20,List.of(ready)).parts().getFirst().reason());
        var ruined=new Plot(trench,10,0,100,true);
        assertEquals(Reason.OCCUPIED,preview(LINE,20,List.of(ruined)).parts().getFirst().reason());
    }

    @Test void permanentWorksRespectTheExactWinterBendsAndLeaveFieldWorksAvailable() {
        var winter=BattleMap.load("long");
        var gun=new Stroke(GUN,540,480,2,1,0);
        assertEquals(Reason.PROTECTED,quote(gun,winter,List.of(),100,20,b->null).parts().getFirst().reason());
        assertFalse(blocksRoute(new Blueprint(DITCH,540,480,0,1,4),winter));
        assertTrue(blocksRoute(new Blueprint(STORE,610,474,0,1),winter));
        assertFalse(blocksRoute(new Blueprint(STORE,600,480,0,1),winter));
        assertTrue(blocksRoute(new Blueprint(FORT,630,3530,0,1),winter));
        assertFalse(blocksRoute(new Blueprint(GUN,540,484,0,1),winter));
    }

    @Test void fieldStakesMustBeStraightRespectHospitalsAndDoNotDuplicateSharedGround() {
        assertEquals(2,field(105,153,105,153,2).blocks());
        assertThrows(IllegalArgumentException.class,()->field(105,153,107,155,2));
        assertThrows(IllegalArgumentException.class,()->field(105,153,169,153,2));
        var first=field(105,153,111,153,0);
        var second=field(118,153,111,153,0);
        var occupied=first.plans().stream().map(p->new Plot(p,10,0,20,false)).toList();
        var joined=preview(second,0,occupied);
        assertEquals(7*40,joined.ticks());
        var hospital=MAP.point("hospital");
        var exit=field(hospital.x(),hospital.z()+10,hospital.x(),hospital.z()+10,2);
        assertEquals(0,preview(exit,0,List.of()).accepted());
    }
    @Test void aMarkedLineRechecksBothEndsAndRejectsAGapBeforeAnyWork() {
        var stake=new Stake(105,153,1200);
        assertTrue(stake.hint(105,153,false,0).contains("2 блока"));
        assertTrue(stake.hint(116,153,true,1).contains("12 м"));
        assertTrue(stake.hint(116,153,true,0).contains("строителя"));
        assertTrue(stake.hint(116,153,false,1).contains("офицер"));
        assertTrue(stake.hint(116,154,true,1).contains("прямая"));
        var line=field(stake.x(),stake.z(),116,153,2);
        for(int blocked:List.of(105,111,116))
            assertFalse(line.accessible((x,z)->x!=blocked));
        assertTrue(line.accessible((x,z)->z==153));
        var gap=quote(line,MAP,List.of(),100,20,b->b.covers(111,153)?"Отрезано":null);
        assertEquals(2,gap.accepted(),"The HQ can still approve individual parts");
        assertEquals("Отрезано",gap.fieldError());
        assertEquals("Отрезано. Линия не принята.",gap.refusal(true));
        assertEquals("",gap.refusal(false));
        var unsupported=quote(line,MAP,List.of(),100,20,b->"Под укрытием нет опоры.");
        assertEquals("Под укрытием нет опоры. Секции не приняты.",unsupported.refusal(false));
        assertEquals("Под укрытием нет опоры. Линия не принята.",unsupported.refusal(true));
        var shared=new Plot(line.plans().get(1),15,0,40,false);
        var connected=preview(line,100,List.of(shared));
        assertEquals(2,connected.accepted());
        assertTrue(connected.fieldError().isEmpty());
        assertEquals(8*40,connected.ticks());
    }

    @Test void quoteIncludesLabourDistanceAndEligibleTrips() {
        var q=preview(LINE,20,List.of());
        var near=q.estimate(3,105,153);
        var far=q.estimate(3,250,51);
        assertEquals(3,near.workers());
        assertEquals(0,near.trips());
        assertEquals(1,far.trips());
        assertTrue(far.seconds()>near.seconds());
    }

    @Test void splitInEveryDirectionDoesNotLeaveGaps() {
        var line=LINE;
        for(int turn=0;turn<4;turn++) {
            var plans=line.plans();
            assertEquals(4,plans.size());
            assertEquals(2,plans.getLast().size());
            int columns=0;
            for(var p:plans) {
                columns+=(p.maxX()-p.minX()+1)*(p.maxZ()-p.minZ()+1);
                for(var q:plans)if(p!=q)assertFalse(p.intersects(q));
                for(var cell:p.cells(240))assertTrue(p.covers(cell.x(),cell.z()));
            }
            assertEquals(28,columns);
            assertTrue(plans.getFirst().covers(line.x(),line.z()));
            line=line.rotate();
        }
        assertEquals(LINE,line);
        assertEquals(LINE,LINE.extend(118,154));
    }
    @Test void crossingPaysOnlyNewGroundEvenAfterRestoringAPlan() {
        var crossing=new Stroke(DITCH,106,151,3,4,0).plans().getFirst();
        var existing=new Plot(crossing,17,240,100,true);
        assertEquals(14,preview(LINE,20,List.of()).basic());
        var result=preview(LINE,20,List.of(new Gson().fromJson(new Gson().toJson(existing),Plot.class)));
        assertEquals(12,result.basic());
        assertEquals(1200,result.ticks());
        var duplicate=preview(LINE,20,LINE.plans().stream().map(p->new Plot(p,10,0,20,false)).toList());
        assertEquals(0,duplicate.accepted());
        assertEquals(0,duplicate.basic());
    }
    @Test void skipObstructionAndFundOnlyAffordableParts() {
        var quote=Planner.quote(LINE,MAP,List.of(),6,0,b->b.x()==111?"Препятствие":null);
        assertEquals(2,quote.accepted());
        assertEquals(6,quote.basic());
        assertEquals(4,quote.missingBasic());
        assertFalse(quote.parts().get(1).allowed());
        assertTrue(quote.parts().get(2).missing());
        assertTrue(quote.parts().get(3).allowed());
        var partial=LINE.toggle(1);
        assertEquals(10,preview(partial,20,List.of()).basic());
        assertEquals(partial,parse(partial.command(3).split(" ")));
        assertEquals(LINE,partial.toggle(1));
    }
    @Test void roofRequiresCompletedTrenchAndReinforcedStock() {
        var roof=new Stroke(ROOF,105,153,2,4,0);
        var trench=LINE.plans().getFirst();
        assertEquals(0,preview(roof,100,List.of()).accepted());
        assertEquals(0,preview(roof,100,List.of(new Plot(trench,10,0,5,false))).accepted());
        var sites=List.of(new Plot(trench,10,240,100,true));
        assertEquals(3,preview(roof,0,sites).steel());
        assertEquals(1,quote(roof,MAP,sites,0,2,b->null).missingSteel());
    }
    @Test void rejectsBadPacketsAndProtectedGround() {
        for(String invalid:List.of("plan ditch -1 1 1 2 0 2","plan fort 109 150 1 12 0 1",
                "plan ditch 1 1 12 4 0 1","plan ditch 1 1 1 12 0 0","plan ditch 1 1 1 65 0 1",
                "plan trench 1 1 1 5 4 1","plan wall 1 1 1 1 0 1 0 x"))
            assertThrows(IllegalArgumentException.class,()->parse(invalid.split(" ")),invalid);
        assertEquals(0,preview(new Stroke(STORE,250,51,0,1,0),100,List.of()).accepted());
        assertEquals(0,preview(new Stroke(TRENCH,250,150,3,8,0),100,List.of()).accepted());
    }
    @Test void largeBunkerDamageDegradesRoofAndLeavesRubble() {
        var p=new Blueprint(FORT,109,153,0,1);
        assertEquals(1000,FORT.maxHealth);
        assertTrue(p.cells(750).stream().anyMatch(c->c.tile()==Blueprint.Material.CRACKED));
        assertTrue(p.cells(500).stream().anyMatch(c->c.y()==67 && c.tile()==Blueprint.Material.EMPTY));
        assertTrue(p.cells(250).stream().anyMatch(c->c.y()==64 && c.z()==158 && c.tile()==Blueprint.Material.EMPTY));
        assertTrue(p.cells(0).stream().anyMatch(c->c.tile()==Blueprint.Material.BAG));
    }
    @Test void legacySavesKeepTheirOriginalFootprint() {
        var old=new Gson().fromJson("{\"kind\":\"TRENCH\",\"x\":40,\"z\":65,\"forwardX\":0,\"forwardZ\":1}",Blueprint.class);
        assertEquals(6,old.cells(100).size());
        assertEquals(4,old.size());
        var bay=new Stroke(TRENCH,38,65,2,4,0).plans().getFirst().cells(100);
        assertEquals(12,bay.size());
        assertEquals(4,bay.stream().filter(c->c.y()==61 && c.tile()==Blueprint.Material.WALK).count());
    }
}

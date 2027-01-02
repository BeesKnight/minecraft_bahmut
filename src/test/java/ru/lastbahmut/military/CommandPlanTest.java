package ru.lastbahmut.military;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.simulation.March;
import static org.junit.jupiter.api.Assertions.*;

class CommandPlanTest {
    private final BattleMap map=BattleMap.load("blitz");
    private Army army=new Army();
    private March march=new March(map);
    private final ArrayList<String> log=new ArrayList<>();
    private long time;
    private Army.Squad team(int n) {return army.form("a",n,250,159,true);}
    private String cmd(String who,String op,int x,int z) {
        return CommandPlan.apply(army,"a",who,op,x,z,map,time,false,s->true);
    }
    private void run(int ticks) {
        for(int i=0;i<ticks;i++) {
            time++;
            army.successors(time,log::add);
            CommandPlan.update(army,time,false,s->true,log::add);
            march.tactics.update(army,time);
            march.move(army,true,false);
            if(time%20==0) CommandPlan.aid(army,time,march);
        }
    }
    private CommandPlan.View view(long id) {return CommandPlan.views(army,"a",time).get(id);}
    private void reload() {
        var gson=new Gson();
        army=gson.fromJson(gson.toJson(army),Army.class);
        army.validate(map.width(),map.length());
        march=new March(map);
        march.tactics.validate(army,time);
    }

    @Test void foreignOrMalformedSelectionAndOverfullQueuesAreAtomic() {
        long a=team(3).id,b=team(3).id,other=army.form("b",4,250,155,true).id;
        for(var selection:List.of(a+","+other,a+","+a,a+",",a+",99","a","-1","0,1"))
            assertFalse(cmd(selection,"assault",250,183).startsWith("Приказ принят"));
        assertEquals("hold",army.squad(a).action);
        assertFalse(CommandPlan.views(army,"a",time).containsKey(other));
        for(int i=0;i<CommandPlan.LIMIT;i++) cmd(""+a,"add_SIGNAL_assault",250,190);
        cmd(b+","+a,"add_SIGNAL_assault",250,185);
        assertEquals(CommandPlan.LIMIT,view(a).queue().size());
        assertTrue(view(b).queue().isEmpty());
        cmd(""+a,"undo",0,0);
        assertEquals(CommandPlan.LIMIT-1,view(a).queue().size());
        cmd(""+a,"clear",0,0);
        assertTrue(view(a).queue().isEmpty());
    }

    @Test void signalAndArtilleryClockSurviveReloadAndLeadershipLoss() {
        long id=team(5).id;
        cmd(""+id,"hold",250,170);
        cmd(""+id,"add_SIGNAL_hold",250,184);
        cmd(""+id,"add_QUIET_assault",250,196);
        run(200);
        assertEquals("Ожидает сигнала",view(id).waiting());
        reload();
        army.kill(army.squad(id).leader,time,log::add);
        cmd(""+id,"signal",0,0);
        run(99);
        assertEquals(170,army.squad(id).z);
        run(1);
        assertEquals(184,army.squad(id).z);
        run(121);
        CommandPlan.burst(army,250,196,6,time);
        reload();
        run(99);
        assertEquals("hold",army.squad(id).action);
        run(6);
        assertEquals("assault",army.squad(id).action);
        assertTrue(view(id).queue().isEmpty());
    }

    @Test void groupBarrierWaitsForLaggingSquadOrReleasesSurvivorsAfterCancellation() {
        long a=team(4).id,b=team(4).id;
        cmd(""+a,"hold",250,161);
        cmd(""+b,"hold",250,192);
        cmd(a+","+b,"add_GROUP_cover",250,203);
        run(100);
        assertEquals(161,army.squad(a).z);
        assertEquals(192,army.squad(b).z);
        run(240);
        assertEquals(203,army.squad(a).z);
        assertEquals(203,army.squad(b).z);
        run(270); // both now at the rendezvous, not merely ordered there
        cmd(""+a,"hold",250,203);
        cmd(""+b,"hold",250,141);
        cmd(a+","+b,"add_GROUP_cover",250,211);
        run(100);
        assertEquals(203,army.squad(a).z);
        cmd(""+b,"clear",0,0);
        run(10);
        assertEquals(211,army.squad(a).z);
    }

    @Test void formationOrdersSurviveLoadAndAllFiveHaveDistinctSlots() {
        long id=team(8).id;
        cmd(""+id,"hold",250,160);
        var patterns=new java.util.HashSet<String>();
        for(var form:CommandPlan.Formation.values()) {
            cmd("0","form_"+form.name(),0,0);
            reload();
            run(1);
            assertEquals(form,view(id).formation());
            var slots=army.fighters().stream().map(f->f.targetX+" / "+f.targetZ).toList();
            assertEquals(8,slots.stream().distinct().count());
            patterns.add(slots.toString());
        }
        assertEquals(5,patterns.size());
    }

    @Test void movementAndRouteOrdersCannotRemoveAGarrisonByDefault() {
        var fort=team(3);
        var moving=team(3);
        cmd(""+fort.id,"hold",250,169);
        cmd(""+fort.id,"add_SIGNAL_cover",270,168);
        for(var order:Army.ORDERS) {
            cmd(""+moving.id,"follow",250,160);
            if (order.equals("shelter")) {
                assertEquals("Нет свободного укрытия",cmd("0",order,200,198));
                assertEquals("follow",moving.action);
                assertEquals("hold",fort.action);
                assertEquals(1,view(fort.id).queue().size());
                continue;
            }
            assertTrue(cmd("0",order,200,198).contains("отрядов 1"));
            assertEquals(order,moving.action);
            assertEquals(169,fort.z);
            assertEquals("hold",fort.action);
            assertEquals(1,view(fort.id).queue().size());
        }
        cmd("0","add_ARRIVAL_assault",200,220);
        assertEquals(1,view(fort.id).queue().size());
        cmd(""+fort.id,"assault",250,203);
        assertEquals("assault",fort.action);
        assertTrue(view(fort.id).queue().isEmpty());
    }

    @Test void groupSignalReleasesOnlyTheMovingSquadEvenAfterReload() {
        long fort=team(3).id,cover=team(3).id,runner=team(3).id;
        cmd(""+fort,"hold",250,159);
        cmd(""+cover,"cover",250,159);
        cmd(""+runner,"follow",250,159);
        cmd(fort+","+cover+","+runner,"add_SIGNAL_assault",250,191);
        run(10);
        reload();
        assertTrue(cmd("0","signal",0,0).contains("отрядов 1"));
        assertFalse(view(fort).released());
        assertFalse(view(cover).released());
        assertTrue(view(runner).released());
        run(5);
        assertEquals("assault",view(runner).action());
        assertEquals("hold",view(fort).action());
        assertEquals("cover",view(cover).action());
        assertEquals(1,view(fort).queue().size());
        assertEquals(1,view(cover).queue().size());
        assertTrue(cmd(""+cover,"signal",0,0).contains("отрядов 1"));
        run(5);
        assertEquals("assault",view(cover).action());
        assertEquals("hold",view(fort).action());
    }

    @Test void commonUndoAndClearNeverEditAGarrisonsSavedRoute() {
        long fort=team(3).id,runner=team(3).id;
        cmd(""+fort,"cover",250,159);
        cmd(""+runner,"follow",250,159);
        for(int i=0;i<3;i++)cmd(fort+","+runner,"add_SIGNAL_assault",250,180+i);
        var saved=view(fort).queue();
        assertEquals(3,saved.size());
        assertTrue(cmd("0","undo",0,0).contains("отрядов 1"));
        assertEquals(2,view(runner).queue().size());
        assertEquals(saved,view(fort).queue());
        assertTrue(cmd("0","clear",0,0).contains("отрядов 1"));
        assertTrue(view(runner).queue().isEmpty());
        assertEquals(saved,view(fort).queue());
        cmd(""+runner,"hold",250,159);
        for(var instruction:List.of("signal","undo","clear"))
            assertTrue(cmd("0",instruction,0,0).contains("Гарнизоны"));
        assertEquals(saved,view(fort).queue());
        cmd(""+fort,"undo",0,0);
        assertEquals(2,view(fort).queue().size());
        cmd(""+fort,"clear",0,0);
        assertTrue(view(fort).queue().isEmpty());
    }

    @Test void mobileChecksTheDisplayedRosterAgainBeforeIssuingAnyOrder() {
        var a=team(4);
        var b=team(4);
        var fresh=team(3);
        for(var s:List.of(a,b,fresh))cmd(""+s.id,"follow",250,160);
        String selection="mobile:"+a.id+","+b.id;
        assertTrue(view(a.id).mobile());
        var wounded=army.fighter(b.members.getLast());
        wounded.health=19;
        assertFalse(view(b.id).mobile());
        assertTrue(cmd(selection,"assault",250,206).contains("изменился"));
        assertEquals("follow",a.action);
        wounded.health=20;
        b.demobilizing=true;
        assertFalse(view(b.id).mobile());
        assertTrue(cmd(selection,"assault",250,206).contains("изменился"));
        b.demobilizing=false;
        assertTrue(cmd(selection,"assault",250,206).contains("отрядов 2"));
        assertEquals("assault",a.action);
        assertEquals("follow",fresh.action);
        cmd(""+b.id,"cover",250,160);
        assertFalse(view(b.id).mobile());
        assertTrue(cmd(selection,"retreat",250,155).contains("изменился"));
        assertEquals("assault",a.action);
        assertEquals("cover",b.action);
    }

    @Test void preparationBlocksEvenAQueuedMoveBeyondTheFirstSector() {
        var a=team(3);
        for(var action:List.of("hold","add_ARRIVAL_hold","add_GROUP_patrol","retreat")) {
            assertEquals("Идёт подготовка",CommandPlan.apply(army,"a",""+a.id,action,250,200,
                    map,time,true,s->true));
        }
        assertTrue(view(a.id).queue().isEmpty());
        assertEquals(159,a.z);
    }

    @Test void aGarrisonReleasesAndReoccupiesThePortWhenArrowsRunOutAndReturn() {
        var squad=team(4);
        var fort=new Blueprint(Blueprint.Kind.BUNKER,250,176,0,1);
        march.navigation().works(List.of(fort));
        cmd(""+squad.id,"hold",250,176);
        run(500);
        var archer=army.fighter(view(squad.id).posts().stream().filter(p->p.role().equals("Бойница"))
                .findFirst().orElseThrow().fighter());
        archer.arrows=0;
        run(1);
        assertNotEquals("Бойница",archer.post.role());
        archer.arrows=12;
        run(1);
        assertEquals("Бойница",archer.post.role());
    }

    @Test void garrisonStaysAfterAllFollowAndReassignsDamagedPositions() {
        long a=team(8).id,b=team(4).id;
        Blueprint fort=new Blueprint(Blueprint.Kind.BUNKER,250,176,0,1);
        march.navigation().works(List.of(fort));
        cmd(""+a,"hold",250,176);
        cmd(""+b,"assault",250,190);
        cmd("0","follow",250,180);
        assertEquals("hold",army.squad(a).action);
        assertEquals("follow",army.squad(b).action);
        run(500);
        var posts=view(a).posts();
        assertEquals(8,posts.size());
        assertEquals(4,posts.stream().filter(p->p.role().equals("Внешний дозор")).count());
        assertTrue(posts.stream().anyMatch(p->p.role().equals("Бойница")));
        assertTrue(posts.stream().anyMatch(p->p.role().equals("Вход")));
        assertTrue(posts.stream().anyMatch(p->p.role().equals("Медик")));
        for(var post:posts) assertTrue(army.fighter(post.fighter()).distance2(post.x()+.5,post.z()+.5)<2,
                "Unreached post "+post);
        assertTrue(CommandPlan.engineeringAt(army,250,176,time));
        var wounded=army.fighter(army.squad(a).leader);
        wounded.health=14;
        run(100);
        assertEquals(18,wounded.health);
        assertEquals(2,view(a).bandages());
        reload();
        march.navigation().works(List.of(fort));
        run(1);
        assertEquals(posts,view(a).posts());
        march.navigation().works(Map.of(fort,100));
        run(1);
        assertNotEquals(posts,view(a).posts());
        march.navigation().works(Map.of(fort,0));
        run(1);
        assertTrue(view(a).posts().isEmpty());
    }

    @Test void temporaryColumnEndsOnExitAndUnfinishedSitesAreNotPosts() {
        long id=team(6).id;
        Blueprint fort=new Blueprint(Blueprint.Kind.FORT,250,176,0,1);
        march.navigation().works(List.of(fort));
        march.navigation().unfinished(java.util.Set.of(fort));
        cmd("0","form_WEDGE",0,0);
        cmd(""+id,"hold",250,176);
        boolean column=false;
        for(int i=0;i<240;i++) {
            run(1);
            column|=view(id).narrow();
            assertTrue(view(id).posts().isEmpty());
        }
        assertTrue(column);
        assertFalse(view(id).narrow());
        assertEquals(CommandPlan.Formation.WEDGE,view(id).formation());
        march.navigation().unfinished(java.util.Set.of());
        run(1);
        assertEquals(6,view(id).posts().size());
    }
}

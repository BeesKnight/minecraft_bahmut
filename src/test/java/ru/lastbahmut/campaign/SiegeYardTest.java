package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.intelligence.Dispatch;
import ru.lastbahmut.intelligence.PostOffice;
import ru.lastbahmut.maps.BattleMap;
import static org.junit.jupiter.api.Assertions.*;

class SiegeYardTest {
    private static final BattleMap MAP=BattleMap.load("long");
    private static final BattleMap.Point YARD=MAP.flags().get(25);
    private static final Campaign.Player ENGINEER=new Campaign.Player("engineer",YARD.x(),YARD.z(),true);
    private static final List<Campaign.Player> CREW=List.of(ENGINEER);

    private static Campaign winter() {
        var c=Campaign.start("long",1,3,452);
        c.roster(List.of("engineer","scout","driver"));
        c.commanders("scout","");
        c.skipPreparation();
        c.tick(CREW,List.of());
        return c;
    }
    private static void run(Campaign c,int n) {
        for(int i=0;i<n;i++) {
            if(i%20==0)for(var f:c.units())
                if(!f.human() && Math.hypot(f.x()-YARD.x(),f.z()-YARD.z())<25)c.killed(f.id());
            c.tick(CREW,List.of());
        }
    }
    private static Campaign inspected() {
        var c=winter();
        run(c,1400);
        assertEquals("human",c.objectives().get(25).owner());
        assertFalse(c.documents("engineer",YARD.x(),YARD.z()).contains("изъята"));
        assertTrue(c.inspect("engineer",YARD.x(),YARD.z()).contains("начат"));
        run(c,300);
        assertTrue(c.spoils().checked(25));
        assertTrue(c.trophies(YARD.x(),YARD.z()).contains("documents"));
        return c;
    }
    private static Dispatch post() {
        var dispatch=new Dispatch();
        dispatch.office().start(new PostOffice.Point(500,64,100));
        return dispatch;
    }
    private static Dispatch.Spot publish(Campaign c,Dispatch mail,String site,String label,int dx) {
        var at=MAP.point(site);
        var spot=mail.record("scout","site:"+site,label,at.x()+dx,at.z(),c.ticks());
        assertEquals(1,mail.dispatch("scout",Set.of(spot.id()),"",c.ticks(),0,false));
        run(c,1);
        assertEquals(1,mail.tick(c.ticks(),true));
        return mail.publish(c.ticks(),Set.of(spot.id())).getFirst();
    }
    private static long watchedUntil(Campaign c) {
        return JsonParser.parseString(c.save()).getAsJsonObject().getAsJsonObject("general")
                .get("passWatchedUntil").getAsLong();
    }
    @Test void stalePassReportsCannotBorrowClearWeatherOrExtendCoverageWhenRepeated() {
        var c=Campaign.start("long",1,2,452);
        c.roster(List.of("engineer","scout"));
        c.commanders("scout","");
        var home=List.of(new Campaign.Player("engineer",500,100,true),new Campaign.Player("scout",500,100,true));
        for(int i=0;i<6400;i++)c.tick(home,List.of());
        assertTrue(c.ready("engineer",true));
        assertTrue(c.ready("scout",true));
        for(int i=0;i<200;i++)c.tick(home,List.of());
        assertEquals(0,c.preparationLeft());
        var mail=post();
        var poor=publish(c,mail,"passWest","Башня перевала",0);
        assertEquals(12,Winter.at(poor.seen()).sight(96));
        c.intelligence(mail,poor);
        assertEquals(poor.seen()+300,watchedUntil(c));
        c=Campaign.load(c.save());
        run(c,320);
        c.intelligence(mail,poor);
        assertTrue(watchedUntil(c)<c.ticks());
        int wait=0;
        while(wait<6000 && Winter.at(c.ticks()+wait).sight(96)<96)wait++;
        run(c,wait);
        var fresh=publish(c,mail,"passEast","Башня перевала",0);
        c.intelligence(mail,fresh);
        assertEquals(fresh.seen()+2400,watchedUntil(c));
        run(c,20);
        c.intelligence(mail,fresh);
        assertEquals(fresh.seen()+2400,watchedUntil(c));
        var falseMap=JsonParser.parseString(c.save()).getAsJsonObject();
        falseMap.getAsJsonObject("general").addProperty("passWatchedUntil",c.ticks()+2401);
        assertThrows(IllegalArgumentException.class,()->Campaign.load(falseMap.toString()));
    }
    @Test void cannotSpoofTheSiteWithAnUnpublishedPrivateOrMisplacedMark() {
        var c=inspected();
        var mail=post();
        var at=MAP.point("gunWest");
        var local=mail.record("scout","site:gunWest","Батарея",at.x(),at.z(),c.ticks());
        c.intelligence(mail,local);
        c.intelligence(at.x(),at.z(),c.ticks());
        c.intelligence(mail,publish(c,mail,"gunWest","Батарея",1));
        c.intelligence(mail,publish(c,mail,"gunEast","Со слов разведчика",0));
        var spot=publish(c,mail,"gunEast","Батарея",0);
        c.intelligence(post(),spot);
        assertFalse(c.trophies(YARD.x(),YARD.z()).contains("позиции разведаны"));
        c.intelligence(mail,spot);
        assertTrue(c.trophies(YARD.x(),YARD.z()).contains("позиции разведаны"));
        c.intelligence(mail,spot);
        assertEquals(1,c.drainEvents().stream().filter(e->e.contains("Позиции осадного двора")).count());
    }
    @Test void anUnsuppliedRaidCanTakeOneRosterWithoutFreeGoodsOrASecondClaim() {
        var c=inspected();
        assertFalse(c.ready("siege"));
        assertFalse(c.documents("outsider",YARD.x(),YARD.z()).contains("изъята"));
        assertFalse(c.documents("driver",YARD.x(),YARD.z()).contains("изъята"));
        assertFalse(c.documents("engineer",YARD.x()+50,YARD.z()).contains("изъята"));
        var stock=c.logistics().available(0);
        var crew=c.enemyGunners();
        assertEquals(2,crew.size());
        assertTrue(c.documents("engineer",YARD.x(),YARD.z()).contains("изъята"));
        assertTrue(c.enemyGunners().isEmpty());
        assertFalse(c.enemyFireMission(1));
        assertEquals(crew.size(),c.units().stream().filter(f->crew.contains(f.id())).count());
        assertEquals(stock,c.logistics().available(0));
        assertTrue(c.spoils().hasCargo(25));
        assertTrue(c.spoils().documentsRead(25));
        c=Campaign.load(c.save());
        run(c,1);
        assertFalse(c.documents("engineer",YARD.x(),YARD.z()).contains("изъята"));
        var invalid=JsonParser.parseString(c.save()).getAsJsonObject();
        invalid.addProperty("crewPaidAt",c.ticks());
        assertThrows(IllegalArgumentException.class,()->Campaign.load(invalid.toString()));
    }
    @Test void crewReturnsOnFootOnlyAfterPayingForTheActualPairAtTheBarracks() {
        var c=inspected();
        var gunners=c.enemyGunners();
        var mail=post();
        var spot=publish(c,mail,"gunWest","Батарея",0);
        c.intelligence(mail,spot);
        assertTrue(c.documents("engineer",YARD.x(),YARD.z()).contains("изъята"));
        long start=c.ticks();
        int shells=c.enemyShells();
        run(c,2399);
        assertTrue(c.enemyGunners().isEmpty());
        assertEquals(0,field(c,"crewPaidAt"));
        long before=stock(c,"weapons"),provisions=stock(c,"provisions");
        var dry=JsonParser.parseString(c.save()).getAsJsonObject();
        dry.getAsJsonObject("traffic").addProperty("weapons",0);
        var stranded=Campaign.load(dry.toString());
        run(stranded,60);
        assertEquals(0,field(stranded,"crewPaidAt"));
        assertTrue(stranded.enemyGunners().isEmpty());
        c=Campaign.load(c.save());
        for(int i=0;i<120 && field(c,"crewPaidAt")==0;i++)run(c,20);
        assertTrue(field(c,"crewPaidAt")>=start+2400,c.units().stream().filter(u->gunners.contains(u.id())).toList().toString());
        assertEquals(before-2,stock(c,"weapons"));
        assertEquals(provisions-2,stock(c,"provisions"));
        long charge=field(c,"crewPaidAt");
        assertTrue(c.enemyGunners().isEmpty());
        c=Campaign.load(c.save());
        for(int i=0;i<180 && c.enemyGunners().isEmpty();i++)run(c,20);
        assertEquals(gunners,c.enemyGunners(),c.units().stream().filter(u->gunners.contains(u.id())).toList().toString());
        var at=c.enemyBattery();
        for(var f:c.units())if(gunners.contains(f.id()))assertTrue(Math.hypot(f.x()-at.x(),f.z()-at.z())<=6);
        assertTrue(c.enemyFireReady());
        assertEquals(charge,field(c,"crewPaidAt"));
        assertFalse(c.documents("engineer",YARD.x(),YARD.z()).contains("изъята"));
        assertTrue(c.enemyShells()>=shells);
        var restored=Campaign.load(c.save());
        assertTrue(restored.enemyFireMission(1));
        assertEquals(c.enemyShells()-1,restored.enemyShells());
    }
    private static final BattleMap.Point WEST=MAP.point("gunWest");
    private static final List<Campaign.Player> AT_GUN=List.of(new Campaign.Player("engineer",WEST.x()+4,WEST.z(),true),
            new Campaign.Player("scout",WEST.x()+5,WEST.z(),true));
    private static void work(Campaign c,int ticks) {
        for(int i=0;i<ticks;i++) {
            c.spoils().gunCrew("engineer"::equals);
            c.tick(AT_GUN,List.of());
        }
    }
    private static long propose(Campaign c) {
        work(c,1);
        assertTrue(c.yardOrder("engineer",WEST.x()+4,WEST.z(),"disable",0).contains("10 с"));
        return c.yard("engineer",WEST.x()+4,WEST.z(),true).offer();
    }
    @Test void personalProposalIsSingleUseAndExpiresWithoutAnyChangeToStock() {
        var c=inspected();
        var id=propose(c);
        assertTrue(id>0);
        assertEquals(0,c.yard("scout",WEST.x()+5,WEST.z(),true).offer());
        assertTrue(c.yardOrder("scout",WEST.x()+5,WEST.z(),"confirm",id).contains("изменён"));
        var copy=Campaign.load(c.save());
        work(copy,1);
        assertTrue(copy.yardOrder("engineer",WEST.x()+4,WEST.z(),"confirm",id).contains("изменён"));
        work(c,200);
        assertTrue(c.yardOrder("engineer",WEST.x()+4,WEST.z(),"confirm",id).contains("изменён"));
        long fresh=propose(c);
        assertTrue(c.yardOrder("engineer",WEST.x()+4,WEST.z(),"cancel",fresh).contains("отменён"));
        assertTrue(c.yardOrder("engineer",WEST.x()+4,WEST.z(),"confirm",fresh).contains("изменён"));
        assertTrue(c.spoils().hasCargo(25));
        assertEquals(0,field(c,"yardLostAt"));
    }
    @Test void takingReservePieceCostsOneMagazineAndStopsOnlyNewIssuesForOneMinute() {
        var c=inspected();
        var id=propose(c);
        assertTrue(c.enemyFireReady());
        assertTrue(c.yardOrder("engineer",WEST.x()+4,WEST.z(),"confirm",id).contains("12 с"));
        work(c,239);
        assertFalse(c.yardGunRemoved());
        int before=c.enemyShells();
        assertTrue(before>0);
        work(c,1);
        assertTrue(c.yardGunRemoved());
        assertFalse(c.spoils().hasCargo(25));
        assertFalse(c.enemyFireMission(1));
        assertEquals(Math.max(0,before-6),c.enemyShells());
        assertEquals(2,c.enemyGunners().size());
        var frozen=JsonParser.parseString(c.save()).getAsJsonObject();
        frozen.addProperty("yardLostAt",0);
        assertThrows(IllegalArgumentException.class,()->Campaign.load(frozen.toString()));
        c=Campaign.load(c.save());
        run(c,1199);
        assertFalse(c.enemyFireMission(1));
        assertFalse(c.documents("engineer",YARD.x(),YARD.z()).contains("изъята"));
        run(c,1);
        int stock=c.enemyShells();
        assertTrue(c.enemyFireMission(1),"stock="+stock);
        assertEquals(stock-1,c.enemyShells());
    }
    private static long field(Campaign c,String key) {
        return JsonParser.parseString(c.save()).getAsJsonObject().get(key).getAsLong();
    }
    private static int stock(Campaign c,String item) {
        return JsonParser.parseString(c.save()).getAsJsonObject().getAsJsonObject("traffic").get(item).getAsInt();
    }
}

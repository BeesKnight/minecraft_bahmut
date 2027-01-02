package ru.lastbahmut.campaign;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.FieldRequests.Need;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.intelligence.Dispatch;
import ru.lastbahmut.intelligence.PostOffice;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.siege.BattleDamage;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.campaign.FieldRequests.Kind.*;

class FieldRequestsTest {
    private static final BattleMap MAP=BattleMap.load("long");
    private static final Gson JSON=new Gson();
    private static Campaign winter() {
        var c=Campaign.start("long",1,3,4107);
        c.roster(List.of("a","b","c"));
        c.commanders("a","");
        assertTrue(c.skipPreparation());
        return c;
    }
    private static void second(Campaign c,int x,int z) {
        var online=List.of(new Campaign.Player("a",x,z,true));
        do c.tick(online,List.of());while(c.ticks()%20!=0 && !c.finished());
    }
    private static Need need(FieldRequests.Kind kind,long source) {
        return new Need(kind,source,500,100,"Событие","Действие","Последствие");
    }
    private static Dispatch mail() {
        var post=new Dispatch();
        post.office().start(new PostOffice.Point(500,64,100));
        post.office().build(new PostOffice.Point(580,64,100));
        return post;
    }
    @Test void eachGroupGetsOnlyOneAndCannotDuplicateTheSameResource() {
        var r=new FieldRequests();
        var a=need(ARROWS,12);
        var b=need(LOFT,2);
        var s=need(SERGEANT,91);
        r.update(1,List.of(b,a),List.of(b,a));
        assertEquals(LOFT,r.view(1,"a",1,null).kind());
        assertEquals(ARROWS,r.view(2,"b",1,null).kind());
        r.update(21,List.of(a,b,s),List.of(b,a,s));
        var casualty=r.view(1,"a",21,null);
        assertEquals(SERGEANT,casualty.kind());
        assertEquals(3,casualty.id());
        assertEquals(2,r.view(2,"b",21,null).id());
        var copy=JSON.fromJson(JSON.toJson(r),FieldRequests.class);
        copy.validate(MAP,21,true);
        assertEquals(casualty,copy.view(1,"a",21,null));
        copy.update(41,List.of(a,b),List.of(a,b));
        assertNull(copy.view(1,"a",41,null));
        copy.merge();
        copy.validate(MAP,41,false);
        assertNull(copy.view(2,"b",41,null));
    }
    @Test void noBackToBackRepeatsAfterTimeoutOrReloadEvenWithAnotherSource() {
        var r=new FieldRequests();
        var cart=need(CART,1);
        r.update(1,List.of(cart),List.of());
        assertEquals(1,r.view(1,"a",1800,null).id());
        r.update(1801,List.of(cart),List.of());
        assertNull(r.view(1,"a",1801,null));
        r=JSON.fromJson(JSON.toJson(r),FieldRequests.class);
        r.update(1901,List.of(need(CART,2)),List.of());
        assertNull(r.view(1,"a",1901,null));
        r.update(1921,List.of(need(LOFT,2)),List.of());
        assertEquals(2,r.view(1,"a",1921,null).id());
        r.update(1941,List.of(need(CART,2)),List.of());
        assertEquals(3,r.view(1,"a",1941,null).id());
    }
    @Test void transferToTheOnlyNearbyGroupKeepsTheOriginalRequestAndItsDeadline() {
        var r=new FieldRequests();
        var cart=need(CART,251);
        r.update(10,List.of(cart),List.of());
        var v=r.view(1,"a",10,null);
        r.update(510,List.of(),List.of(cart));
        assertNull(r.view(1,"a",510,null));
        assertEquals(v,r.view(2,"b",510,null));
        var copy=JSON.fromJson(JSON.toJson(r),FieldRequests.class);
        copy.validate(MAP,510,true);
        copy.update(1810,List.of(),List.of(cart));
        assertNull(copy.view(2,"b",1810,null));
        copy.update(1850,List.of(),List.of(need(CART,252)));
        assertNull(copy.view(2,"b",1850,null));
    }
    @Test void mergingGroupsPreservesTheMostUrgentRequestWithoutRepeatingIt() {
        var r=new FieldRequests();
        var quiet=need(REST,2400);
        var urgent=need(SERGEANT,100);
        r.update(10,List.of(quiet),List.of(urgent));
        var original=r.view(2,"b",10,null);
        r.merge();
        r.validate(MAP,10,false);
        assertEquals(original,r.view(1,"b",10,null));
        r.update(30,List.of(quiet,urgent),List.of());
        assertEquals(original,r.view(1,"b",30,null));
        r.update(50,List.of(quiet,need(SERGEANT,101)),List.of());
        assertNull(r.view(1,"b",50,null));
    }
    @Test void deliberateClosureAndAnAbsentRepairerCannotIssueARequest() {
        var c=winter();
        var mail=mail();
        c.evidence(mail,null,Set.of(),Set.of("a"));
        mail.office().active(2,false);
        second(c,580,100);
        assertNull(c.request("a"));
        mail.office().active(2,true);
        assertEquals(2,mail.office().damage(580,100));
        c.evidence(mail,null,Set.of(),Set.of("b"));
        second(c,580,100);
        assertNull(c.request("a"));
        c.evidence(mail,null,Set.of(),Set.of("a"));
        second(c,580,100);
        var v=c.request("a");
        assertEquals(LOFT,v.kind());
        assertEquals(2,v.source());
        assertNull(c.request("stranger"));
        assertEquals(v,c.request("b"));
        var copy=Campaign.load(c.save());
        var post=JSON.fromJson(JSON.toJson(mail),Dispatch.class);
        assertTrue(post.office().damaged(2));
        copy.evidence(post,null,Set.of(),Set.of("a"));
        second(copy,580,100);
        assertEquals(v,copy.request("a"));
        post.office().active(2,true);
        second(copy,580,100);
        assertNull(copy.request("a"));
        var data=JsonParser.parseString(c.save()).getAsJsonObject();
        data.getAsJsonObject("requests").getAsJsonObject("first").getAsJsonObject("current")
                .addProperty("source",3);
        assertThrows(IllegalArgumentException.class,()->Campaign.load(data.toString()));
    }
    @Test void onlyAPublishedWagonSightingOnTheRecipientsOwnMapCanRevealAnOldPosition() {
        var c=winter();
        var mail=mail();
        c.evidence(mail,null,Set.of(),Set.of());
        var spot=mail.record("a","wagon:81","Обоз",520,121,c.ticks());
        second(c,500,100);
        assertNull(c.request("a"));
        assertEquals(1,mail.dispatch("a",Set.of(spot.id()),"",c.ticks(),0,false));
        second(c,500,100);
        assertEquals(1,mail.tick(c.ticks(),true));
        second(c,500,100);
        assertNull(c.request("a"));
        assertEquals(1,mail.publish(c.ticks()));
        second(c,500,100);
        var v=c.request("a");
        assertEquals(CONVOY,v.kind());
        assertEquals(81,v.source());
        assertEquals(520,v.x());
        assertEquals(121,v.z());
        mail.record("a","wagon:81","Обоз",504,198,c.ticks());
        assertEquals(v,c.request("b"));
        mail.office().bind("b",new PostOffice.Point(580,64,100));
        assertNull(c.request("b"));
        var copy=Campaign.load(c.save());
        assertNull(copy.request("a"));
        copy.evidence(mail,null,Set.of(),Set.of());
        assertEquals(v,copy.request("a"));
        assertNull(copy.request("b"));
    }
    @Test void twoPostsReportingTheSameWagonCannotIssueTwoJobsOrShareAPrivatePosition() {
        var mail=mail();
        var first=mail.record("a","wagon:81","Обоз",520,121,1);
        assertEquals(0,FieldRequests.reportedWagon(first,1));
        mail.dispatch("a",Set.of(first.id()),"",1,0,false);
        mail.tick(2,true);
        var published=mail.publish(2,Set.of(first.id())).getFirst();
        assertEquals(81,FieldRequests.reportedWagon(published,2));
        assertEquals(0,FieldRequests.reportedWagon(published,published.expires()));
        var other=new Dispatch.Spot("b","Обоз",580,100,3,6003,4,91,"wagon:81","");
        var earlier=need(CONVOY,FieldRequests.reportedWagon(published,4));
        var later=need(CONVOY,FieldRequests.reportedWagon(other,4));
        assertEquals(earlier.origin(),later.origin());
        var r=new FieldRequests();
        var report=new Need(CONVOY,earlier.source(),520,121,"Обоз","Осмотреть","Уйдёт");
        r.update(4,List.of(report),List.of(later,need(REST,4400)));
        assertNotNull(r.view(1,"a",4,mail));
        assertEquals(REST,r.view(2,"b",4,mail).kind());
        mail.office().bind("b",new PostOffice.Point(580,64,100));
        assertNull(r.view(1,"b",4,mail));
        var fake=new Dispatch.Spot("b","Обоз",580,100,3,6003,4,92,"wagon:fake","");
        assertEquals(0,FieldRequests.reportedWagon(fake,4));
    }
    @Test void aWoundedVeteranAtHomeIsNotOnRetreatJustBecauseASeparateCartIsMoving() {
        var c=winter();
        c.recruit("a",6);
        long squad=c.squads("a").getFirst();
        long leader=c.units().stream().filter(u->u.squad()==squad && c.isCommander(u.id())).findFirst().orElseThrow().id();
        second(c,500,100);
        int target=c.logistics().create(540,125,100);
        c.withdraw("a",("withdraw move 0 "+target+" 180 1 bridge 1 food").split(" "));
        c.served(leader);
        c.killed(leader);
        c.evidence(null,null,Set.of("a"),Set.of());
        second(c,500,100);
        assertTrue(c.withdrawal().active());
        assertTrue(c.rescue().veteranLeader(leader));
        assertNull(c.request("a"));
    }
    @Test void veteranSergeantOnRetreatNeedsAnAvailableDressingAndRealCasualty() {
        var c=winter();
        c.recruit("a",6);
        long squad=c.squads("a").getFirst();
        long leader=c.units().stream().filter(u->u.squad()==squad && c.isCommander(u.id())).findFirst().orElseThrow().id();
        second(c,500,100);
        c.served(leader);
        c.order("a",squad,"retreat",500,190);
        c.killed(leader);
        assertTrue(c.rescue().veteranLeader(leader));
        second(c,500,100);
        assertNull(c.request("a"));
        c.evidence(null,null,Set.of("a"),Set.of());
        second(c,500,100);
        var v=c.request("a");
        assertEquals(SERGEANT,v.kind());
        assertEquals(leader,v.source());
        var copy=Campaign.load(c.save());
        assertTrue(copy.rescue().veteranLeader(leader));
        assertTrue(copy.rescue().aid(leader,"a",false,copy.ticks()));
        second(copy,500,100);
        assertNull(copy.request("a"));
    }
    private static void disableFirstWagon(Campaign c) {
        var column=c.withdrawal();
        var wagon=column.wagons().getFirst();
        assertTrue(wagon.staging());
        column.impact(wagon.x(),wagon.z(),5,c.ticks(),t->{});
        assertFalse(column.wagons().getFirst().broken());
        for(int i=0;i<60 && column.wagons().getFirst().staging();i++)second(c,500,100);
        wagon=column.wagons().getFirst();
        assertFalse(wagon.staging(),wagon.toString());
        column.impact(wagon.x(),wagon.z(),5,c.ticks(),t->{});
        assertTrue(column.wagons().getFirst().broken());
    }

    @Test void activeEvacuationHasOneOfferAndManualTowCancelsTheCall() {
        var c=winter();
        second(c,500,100);
        int target=c.logistics().create(540,125,100);
        assertTrue(target>0);
        c.withdraw("a",("withdraw move 0 "+target+" 180 1 bridge 1 food").split(" "));
        assertTrue(c.evacuating());
        disableFirstWagon(c);
        var wagon=c.withdrawal().wagons().getFirst();
        second(c,(int)wagon.x(),(int)wagon.z());
        var cause=c.withdrawal().breakdowns(c.logistics()).getFirst();
        var v=c.request("a");
        assertEquals(CART,v.kind());
        assertEquals(cause.incident(),v.source());
        assertTrue(c.council().stream().anyMatch(t->t.contains("эвакуация")));
        var restored=Campaign.load(c.save());
        assertEquals(v,restored.request("a"));
        int crew=restored.reserve();
        restored.withdraw("a","withdraw tow 1".split(" "));
        assertEquals(crew-1,restored.reserve());
        restored=Campaign.load(restored.save());
        var invalid=JsonParser.parseString(restored.save()).getAsJsonObject();
        var cart=invalid.getAsJsonObject("withdrawal").getAsJsonArray("carts").get(0).getAsJsonObject();
        cart.addProperty("help","NONE");
        cart.remove("relief");
        assertThrows(IllegalArgumentException.class,()->Campaign.load(invalid.toString()));
        second(restored,(int)wagon.x(),(int)wagon.z());
        assertNull(restored.request("a"));
        assertTrue(restored.withdrawal().breakdowns(restored.logistics()).isEmpty());
    }
    @Test void aMissingDispatcherPreventsAnImpossibleCallUntilTheDeputyReturns() {
        var c=winter();
        second(c,500,100);
        int target=c.logistics().create(540,125,100);
        c.withdraw("a",("withdraw move 0 "+target+" 180 1 bridge 1 food").split(" "));
        disableFirstWagon(c);
        var wagon=c.withdrawal().wagons().getFirst();
        c.commanders("b","c");
        second(c,(int)wagon.x(),(int)wagon.z());
        assertNull(c.request("a"));
        c.commanders("b","a");
        second(c,(int)wagon.x(),(int)wagon.z());
        assertEquals(CART,c.request("a").kind());
    }
    @Test void aHamletEvacuationAlsoKeepsReservesBackAcrossASave() {
        var c=winter();
        assertTrue(c.hamletCrew(true));
        second(c,500,100);
        assertTrue(c.evacuating());
        assertTrue(c.commandReport().endsWith("операций 0"));
        c=Campaign.load(c.save());
        for(int i=0;i<15;i++)second(c,500,100);
        assertTrue(c.commandReport().endsWith("операций 0"));
        assertTrue(c.hamletCrew(false));
        for(int i=0;i<15;i++)second(c,500,100);
        assertTrue(c.commandReport().endsWith("операций 1"));
    }
    @Test void playerStretchersBlockReserveOnlyWhileTheRosterConfirmsARealCarry() {
        var c=winter();
        var online=List.of(new Campaign.Player("a",500,100,true),new Campaign.Player("b",500,100,false));
        for(int i=1;i<=600;i++) {
            if(i==300) {
                c=Campaign.load(c.save());
                assertFalse(c.evacuating());
            }
            c.stretcher(true);
            c.tick(online,List.of());
        }
        assertTrue(c.evacuating());
        assertTrue(c.commandReport().endsWith("операций 0"));
        assertTrue(c.council().stream().anyMatch(row->row.contains("эвакуация")));
        c.tick(online,List.of());
        assertFalse(c.evacuating());
        c.stretcher(true);
        c.stretcher(false);
        assertFalse(c.evacuating());
        for(int i=0;i<300;i++)c.tick(online,List.of());
        assertTrue(c.commandReport().endsWith("операций 1"));
    }

    @Test void anInitiallyDisputedFlagGrantsItsQuietPeriodWhenItActuallyBecomesSecure() {
        var c=winter();
        var flag=MAP.flags().get(4);
        var allied=List.of(new Campaign.Player("a",flag.x(),flag.z(),true));
        for(int i=0;i<1899;i++) {
            if(i%20==0)for(var f:c.units())if(!f.human() && Math.hypot(f.x()-flag.x(),f.z()-flag.z())<120)c.killed(f.id());
            c.tick(allied,List.of());
        }
        var enemy=c.units().stream().filter(u->!u.human() && u.z()>4000).findFirst().orElseThrow();
        c.tick(allied,List.of(new Campaign.Presence(enemy.id(),flag.x(),flag.z(),20)));
        assertFalse(c.respite());
        assertNotNull(c.defence());
        c.tick(allied,List.of(new Campaign.Presence(enemy.id(),enemy.x(),enemy.z(),20)));
        assertTrue(c.respite());
        assertNull(c.defence());
    }
    @Test void anActualSecuredVillageGrantsOneQuietPeriod() {
        var c=winter();
        var flag=MAP.flags().get(4);
        for(int i=0;i<97;i++) {
            for(var f:c.units())if(!f.human() && Math.hypot(flag.x()-f.x(),flag.z()-f.z())<25)c.killed(f.id());
            second(c,flag.x(),flag.z());
        }
        assertTrue(c.respite());
        var v=c.request("a");
        assertEquals(REST,v.kind());
        assertTrue(v.source()>c.ticks());
        second(c,flag.x(),flag.z());
        assertEquals(v,c.request("a"));
        var enemy=c.units().stream().filter(u->!u.human() && u.z()>4000).findFirst().orElseThrow();
        var rear=MAP.flags().get(1);
        var defenders=List.of(new Campaign.Player("a",flag.x(),flag.z(),true));
        var raid=List.of(new Campaign.Presence(enemy.id(),rear.x(),rear.z(),20));
        for(int i=0;i<20;i++)c.tick(defenders,raid);
        assertTrue(c.respite());
        assertEquals(1,c.defence().index());
        assertNull(c.request("a"));
    }
    @Test void aWesternContactWaitsForThePatrolReportToArrive() {
        var c=winter();
        c.recruit("a",4);
        long squad=c.squads("a").getFirst();
        var ally=c.units().stream().filter(u->u.squad()==squad && c.isCommander(u.id())).findFirst().orElseThrow();
        var enemy=c.units().stream().filter(u->!u.human() && u.z()>4000).findFirst().orElseThrow();
        int x=MAP.flags().get(0).x(),z=MAP.flags().get(0).z();
        var online=List.of(new Campaign.Player("a",x,z,true));
        var units=List.of(new Campaign.Presence(ally.id(),x,z,20),new Campaign.Presence(enemy.id(),x,z+8,20));
        c.tick(online,units);
        assertNull(c.request("a"));
        for(int i=0;i<400 && c.request("a")==null;i++)c.tick(online,units);
        var v=c.request("a");
        assertEquals(PATROL,v.kind(),c.forecast());
        assertTrue(c.forecast().startsWith("Запад"));
        assertTrue(v.source()<c.ticks());
    }
    @Test void lowAmmunitionIsObservedOnAnActualNearbyArcher() {
        var c=winter();
        var archer=c.units().stream().filter(u->u.human() && u.role().equals("archer")).findFirst().orElseThrow();
        for(int i=0;i<19;i++)assertTrue(c.shoot(archer.id()));
        var distant=Campaign.load(c.save());
        second(distant,800,400);
        assertNull(distant.request("a"));
        second(c,500,100);
        var v=c.request("a");
        assertNotNull(v);
        assertEquals(ARROWS,v.kind());
        assertEquals(archer.squad(),v.source());
        assertTrue(c.arrowDelivery(archer.squad()));
        for(int i=0;i<10 && c.arrowDelivery(archer.squad());i++)second(c,500,100);
        assertFalse(c.arrowDelivery(archer.squad()));
        assertNull(c.request("a"));
    }
    @Test void aDryStoreWithNoReliefCannotOfferAnImaginaryArrowConvoy() {
        var c=winter();
        var archer=c.units().stream().filter(u->u.human() && u.role().equals("archer")).findFirst().orElseThrow();
        for(int i=0;i<19;i++)assertTrue(c.shoot(archer.id()));
        var item=ru.lastbahmut.economy.Depot.Item.ARROWS;
        int n=c.logistics().available(0).get(item);
        assertTrue(c.logistics().withdraw(0,java.util.Map.of(item,n)));
        second(c,500,100);
        assertFalse(c.arrowDelivery(archer.squad()));
        assertNull(c.request("a"));
        assertTrue(c.logistics().deposit(0,java.util.Map.of(item,n)));
        second(c,500,100);
        assertEquals(ARROWS,c.request("a").kind());
    }
    @Test void onlyObservedEnemyBreachGetsAnOfferAndRepairsSpendRealStoresOnce() {
        var c=winter();
        var damage=new BattleDamage();
        int x=MAP.spawn(false).x()+7,z=MAP.spawn(false).z()-34;
        var block=BattleDamage.Surface.STONE_BRICKS;
        assertTrue(damage.mark(x,z,true,List.of(new BattleDamage.Cell(x,64,z,block))));
        c.evidence(null,damage,Set.of(),Set.of());
        second(c,500,100);
        assertNull(c.request("a"));
        second(c,x,z);
        assertEquals(BREACH,c.request("a").kind());
        assertTrue(c.showDamage(damage.damage(1),x,z));
        assertNull(c.request("b"));
        c.navigation().works(List.of(new Blueprint(Blueprint.Kind.WALL,x,z-8,0,1)));
        assertFalse(c.showDamage(damage.damage(1),x,z-16));
        c.tick(List.of(new Campaign.Player("a",x,z,true),new Campaign.Player("b",x,z-16,true)),List.of());
        assertEquals(BREACH,c.request("a").kind());
        assertNull(c.request("b"));
        c.navigation().works(List.of());
        assertFalse(c.mendGate(damage,1,false));
        // At opening the defenders themselves march through this passage.
        for(int i=0;i<60;i++)second(c,500,100);
        for(int i=0;i<45;i++) {
            second(c,500,100);
            assertFalse(c.mendGate(damage,1,true));
        }
        var copy=Campaign.load(c.save());
        var restored=JSON.fromJson(JSON.toJson(damage),BattleDamage.class);
        restored.validate(MAP,copy.ticks());
        second(copy,500,100);
        assertTrue(copy.mendGate(restored,1,true));
        assertTrue(restored.damage().isEmpty());
        assertTrue(restored.mark(x,z,true,List.of(new BattleDamage.Cell(x,64,z,block))));
        for(int i=0;i<46;i++) {
            second(copy,500,100);
            assertFalse(copy.mendGate(restored,2,true));
        }
        restored.validate(MAP,copy.ticks());
    }
}

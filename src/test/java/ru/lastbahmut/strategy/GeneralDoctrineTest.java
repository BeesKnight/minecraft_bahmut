package ru.lastbahmut.strategy;

import com.google.gson.Gson;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.EnemyCommand;
import ru.lastbahmut.simulation.March;

import static org.junit.jupiter.api.Assertions.*;

class GeneralDoctrineTest {
    private final BattleMap map = BattleMap.load("blitz");
    private final Front front = new Front(true,map);
    private final Army army = new Army();
    private final Convoys stores = new Convoys(6);
    private final General general = new General(0);
    private final EnemyCommand command;
    private int reserve = 48;

    GeneralDoctrineTest() {
        for (var p : map.flags()) front.addFlag(p.x(),p.z(),p.z()>400 ? Front.MOB : Front.HUMAN);
        front.supply();
        stores.attach(front,true);
        army.form(Army.ENEMY,4,250,540,true);
        command = new EnemyCommand(army);
        general.observers(command);
    }

    private int plan(long time, long seed) {
        int cost = general.plan(army,front,map,Profile.BLITZ,1,6,stores.available(reserve),
                stores.weapons(),time,seed,command,stores,true,true);
        reserve -= cost;
        assertEquals(52,reserve+army.count(false)+army.losses(false));
        return cost;
    }

    @Test void campaignCharacterSurvivesSuccessionAndReload() {
        assertEquals(General.Character.AGGRESSIVE,general.character(0));
        assertEquals(4,plan(0,0));
        assertTrue(plan(300,0)>0);
        long chief = army.fighters().stream().filter(f->command.commands(f.id)).findFirst().orElseThrow().id;
        army.kill(chief,310,msg->{});
        command.lost(chief,310);
        assertEquals(0,plan(600,0));
        command.tick(army,map,front,910);
        assertTrue(command.active());
        var gson = new Gson();
        var restored = gson.fromJson(gson.toJson(general),General.class);
        restored.validate(map,910);
        assertEquals(General.Character.AGGRESSIVE,restored.character(1));
    }

    @Test void cautiousCommanderKeepsReserveAndManeuverSplitsThePaidForce() {
        assertEquals(3,plan(0,1));
        assertEquals(0,plan(600,1));
        assertTrue(plan(900,1)>0);
        plan(1500,1);
        assertEquals(12,48-reserve);
        var flank = new GeneralDoctrineTest();
        flank.plan(0,2);
        assertNotEquals(1,flank.general.lane());
        flank.plan(600,2);
        assertEquals(2,flank.army.squads().stream().filter(Army.Squad::assault).map(s->s.x).distinct().count());
        flank.plan(1800,2);
        assertEquals(1,flank.army.squads().stream().filter(Army.Squad::assault).map(s->s.x).distinct().count());
    }

    @Test void artilleryPreparationRequiresDeliveredEvidenceAndDoesNotSpendRoundsByItself() {
        var post = front.flag(4);
        var patrol = army.form(Army.ENEMY,3,post.x,post.z+4,true);
        reserve -= patrol.members.size();
        patrol.issue("hold",post.x,post.z+4,army.lead(patrol));
        general.observe(army,List.of(new General.Witness("a",post.x,post.z)),map,100,front,msg->{});
        general.observe(army,List.of(),map,1400,front,msg->{});
        assertFalse(general.reports(1400).isEmpty());
        int shells = stores.shells();
        plan(1400,3);
        assertTrue(general.preparation(1999));
        assertFalse(general.preparation(2000));
        assertEquals(shells,stores.shells());
        var blind = new GeneralDoctrineTest();
        blind.plan(900,3);
        assertFalse(blind.general.preparation(900));
    }

    @Test void aLostObserverCannotRefreshAnOldContactAndAnOfficerDeliversEarlier() {
        var chief = army.fighters().stream().filter(f->command.commands(f.id)).findFirst().orElseThrow();
        general.observe(army,List.of(new General.Witness("a",250,530)),map,100,front,msg->{});
        assertTrue(general.reports(199).isEmpty());
        army.kill(chief.id,110,msg->{});
        command.lost(chief.id,110);
        general.conditions(null,true,false);
        general.observe(army,List.of(),map,200,front,msg->{});
        var report = general.reports(200).getFirst();
        assertEquals(Recon.Source.OFFICER,report.source());
        assertEquals(chief.id,report.observer());
        assertEquals(1,report.uncertainty());
        army.successors(210,msg->{});
        general.observe(army,List.of(new General.Witness("b",250,535)),map,300,front,msg->{});
        general.observe(army,List.of(),map,600,front,msg->{});
        assertEquals(List.of(report),general.reports(600));
        assertTrue(general.reports(2500).isEmpty());
    }

    @Test void hiddenOrdersDoNotAlterTheEnemyPlanBeforeAContact() {
        var other = new GeneralDoctrineTest();
        for (var scenario : List.of(this,other)) {
            var group = scenario.army.form("alex",8,250,50,true);
            group.issue(scenario==this ? "assault" : "patrol",80,300,scenario.army.lead(group));
            scenario.general.observe(scenario.army,List.of(),map,100,scenario.front,msg->{});
            assertTrue(scenario.general.reports(100).isEmpty());
            scenario.plan(300,2);
            scenario.plan(900,2);
        }
        assertEquals(general.lane(),other.general.lane());
        assertEquals(reserve,other.reserve);
        assertEquals(stores.enemyReport(),other.stores.enemyReport());
        assertEquals(army.squads().stream().filter(s->!s.human).map(s->List.of(s.x,s.z)).toList(),
                other.army.squads().stream().filter(s->!s.human).map(s->List.of(s.x,s.z)).toList());
    }

    @Test void interceptionExpiresAndAnUnseenRaidDoesNotDivertTheColumn() {
        plan(0,0);
        var rear = front.flag(7);
        general.observe(army,List.of(new General.Witness("a",rear.x,rear.z+18)),map,100,front,msg->{});
        plan(300,0);
        assertTrue(army.squads().stream().filter(Army.Squad::assault).noneMatch(s->s.z==rear.z));
        general.observe(army,List.of(),map,600,front,msg->{});
        plan(600,0);
        assertEquals(1,army.squads().stream().filter(Army.Squad::assault).filter(s->s.z==rear.z).count());
        plan(1500,0);
        assertTrue(army.squads().stream().filter(Army.Squad::assault).noneMatch(s->s.z==rear.z));
    }

    @Test void retreatScreenRejoinsTheForceAfterFifteenSeconds() {
        plan(0,2);
        plan(600,2);
        plan(900,2);
        var groups = army.squads().stream().filter(Army.Squad::assault).toList();
        for (var group : groups) {
            int survivors = group == groups.getFirst() ? 3 : group == groups.getLast() ? 1 : 0;
            for (long id : List.copyOf(group.members).subList(survivors,group.members.size()))
                army.kill(id,1510,msg->{});
        }
        assertEquals(0,plan(1800,2));
        assertEquals("cover",groups.getFirst().action);
        assertTrue(groups.getLast().retreating());
        general.observe(army,List.of(),map,2100,front,msg->{});
        assertTrue(groups.getFirst().retreating());
        assertTrue(general.pauseLeft(1800)>0);
    }

    @Test void supplyCutsAndRecoveryKeepPaidStrengthAcrossAllWinterPartySizes() {
        var winter = BattleMap.load("long");
        var line = new Front(true,winter);
        for (var post : winter.flags()) line.addFlag(post.x(),post.z(),post.z()<1000 ? Front.HUMAN : Front.MOB);
        line.supply();
        for (int players=1; players<=12; players++) {
            for (int difficulty=0; difficulty<=3; difficulty++) {
                for (int seed=0; seed<4; seed++) {
                    var staff = new General(0);
                    var troops = new Army();
                    var supply = new Convoys(players);
                    supply.attach(line,true);
                    var accounts = new Mobilization(Profile.LONG.potential(players,difficulty));
                    accounts.deploy(3,true);
                    troops.form(Army.ENEMY,3,500,4800,true);
                    var headquarters = new EnemyCommand(troops);
                    staff.deployment((x,z)->true);
                    int start = accounts.total();
                    int stock = supply.available(start);
                    assertEquals(0,staff.plan(troops,line,winter,Profile.LONG,difficulty,players,
                            0,supply.weapons(),0,seed,headquarters,supply,true,false));
                    assertEquals(stock,supply.available(start));
                    assertEquals(0,staff.operation());
                    for (int tick=300; tick<=2100; tick+=300) {
                        boolean cut = tick==600 || tick==900;
                        int before = supply.available(accounts.available());
                        int used = staff.plan(troops,line,winter,Profile.LONG,difficulty,players,
                                cut ? 0 : before,supply.weapons(),tick,seed,headquarters,supply,true,!cut);
                        assertTrue(used>=0 && used<=before);
                        if (cut) {
                            assertEquals(0,used);
                            assertEquals(before,supply.available(accounts.available()));
                        }
                        accounts.deploy(used,false);
                        assertEquals(start+3,troops.count(false)+accounts.total());
                        staff.validate(winter,tick);
                    }
                    assertTrue(accounts.total()<start);
                }
            }
        }
    }

    @Test void weatherModeAndHeightConstrainSightBeforeTheReportIsSent() {
        var winter = BattleMap.load("long");
        var field = new March(winter);
        var staff = new General(0);
        var troops = new Army();
        var patrol = troops.form(Army.ENEMY,3,502,4800,true);
        troops.lead(patrol).y = field.navigation().floor(502,4800);
        staff.conditions(field,true,true);
        field.weather(2200,Winter.Mode.BLIZZARD);
        staff.observe(troops,List.of(new General.Scout(500,4780)),winter,2200,true,msg->{});
        staff.observe(troops,List.of(),winter,2600,true,msg->{});
        assertTrue(staff.reports(2600).isEmpty());
        var line = new Front(true,winter);
        for (var post : winter.flags()) line.addFlag(post.x(),post.z(),Front.MOB);
        line.supply();
        staff.observe(troops,List.of(new General.Witness("a",502,troops.lead(patrol).y+24,4800)),winter,2700,line,msg->{});
        staff.observe(troops,List.of(),winter,3100,line,msg->{});
        assertTrue(staff.reports(3100).isEmpty());
        field.weather(6600,Winter.Mode.CLEAR);
        staff.observe(troops,List.of(new General.Scout(500,4780)),winter,6600,true,msg->{});
        staff.observe(troops,List.of(),winter,7100,true,msg->{});
        assertEquals(4780,staff.reports(7100).getFirst().z());
    }

    @Test void theColumnTriesToRetakeARecentlyLostFactoryWithoutInventingASecondWave() {
        plan(0,2);
        assertNotEquals(1,general.lane());
        var foundry = map.point("foundry");
        var post = front.flag(front.slot(foundry.x(),foundry.z()));
        for (int tick=1;tick<=Front.FLAG+Front.PLANT;tick++) {
            front.present(post.x,post.z,true,true);
            front.advance(tick,msg->{});
        }
        assertEquals(Front.HUMAN,post.owner());
        int stock = reserve;
        int cost = plan(1500,2);
        assertEquals(stock-cost,reserve);
        assertEquals(1,general.lane());
        assertTrue(army.squads().stream().filter(Army.Squad::assault)
                .allMatch(s->s.x==post.x && s.z==post.z));
    }

    @Test void aBlockedDepartureNeverSpendsSuppliesOnAnyProfile() {
        general.deployment((x,z)->false);
        String stock = stores.enemyReport();
        assertEquals(0,plan(0,1));
        assertEquals(0,general.operation());
        assertEquals(stock,stores.enemyReport());
        general.deployment((x,z)->true);
        assertTrue(plan(300,1)>0);
    }
}

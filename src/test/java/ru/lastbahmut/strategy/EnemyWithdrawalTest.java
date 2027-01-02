package ru.lastbahmut.strategy;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.economy.EnemyIndustry;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;

import static org.junit.jupiter.api.Assertions.*;

class EnemyWithdrawalTest {
    private final BattleMap map = BattleMap.load("long");
    private final Front front = new Front(true,map);
    private final Army army = new Army();
    private final Convoys traffic = new Convoys(6);
    private final EnemyIndustry industry = new EnemyIndustry();
    private EnemyWithdrawal retreat = new EnemyWithdrawal(map,army,1);

    EnemyWithdrawalTest() {
        for (var point : map.flags()) front.addFlag(point.x(),point.z(),Front.MOB);
        front.supply();
        traffic.attach(front,true);
    }

    private void second(long time,boolean receiving) {
        retreat.second(map,front,army,traffic,industry,time,6,1,receiving);
        retreat.validate(army);
    }

    @Test void cutSupplyLeavesTheGuardOneRetreatOrderAndNoFreeCargo() {
        var forge = map.point("siege");
        var flag = front.flag(front.slot(forge.x(),forge.z()));
        var watch = army.squads().iterator().next();
        long soldier = watch.leader;
        for (int tick=20;tick<=1200;tick+=20) second(tick,true);
        for (int tick=1201;tick<=1700;tick++) {
            front.present(flag.x,flag.z,true,true);
            front.advance(tick,msg->{});
        }
        second(1700,false);
        assertEquals(0,traffic.active());
        assertEquals(map.spawn(false).z()-10,watch.z);
        assertEquals("Вывоз цехов 0 · брошено 1",retreat.report());
        var gson = new Gson();
        retreat = gson.fromJson(gson.toJson(retreat),EnemyWithdrawal.class);
        second(1720,false);
        assertEquals("Вывоз цехов 0 · брошено 1",retreat.report());
        assertEquals(soldier,watch.leader);
        assertEquals(1,army.count(false));
    }
}

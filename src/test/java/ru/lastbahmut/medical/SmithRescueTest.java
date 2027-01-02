package ru.lastbahmut.medical;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import static org.junit.jupiter.api.Assertions.*;

class SmithRescueTest {
    private final BattleMap map=BattleMap.load("long");
    private final Army army=new Army();
    private final Rescue rescue=new Rescue();
    private final Depot depot=new Depot(Profile.LONG,6,1);
    private final ArrayList<String> events=new ArrayList<>();

    private long deliver() {
        var group=army.form(Army.GUARD,1,462,207,false);
        long id=army.lead(group).id;
        army.onLoss(f->rescue.down(f,0,events::add));
        army.kill(id,0,events::add);
        rescue.queueHamlet(id,0,true);
        return id;
    }

    @Test void dyingInTheQueueGrantsNoRepairOrReservist() {
        long id=deliver();
        int reserve=depot.reserve();
        assertTrue(rescue.smithStatus(army).contains("ждёт койку"));
        assertEquals(0,rescue.availableSmith(army.veterans()));
        rescue.tick(MedicalStation.EVACUATION_TICKS,map,true,false,army,depot,events::add);
        assertEquals(1,rescue.lost());
        assertEquals(0,rescue.saved());
        assertFalse(rescue.dischargedSmith(id));
        assertEquals(0,rescue.availableSmith(army.veterans()));
        assertEquals(reserve,depot.reserve());
        assertTrue(rescue.smithStatus(army).contains("погиб"));
        assertTrue(events.getLast().contains("Кузнец Илья"));
        rescue.validate(map,army,MedicalStation.EVACUATION_TICKS);
    }

    @Test void repairAccessFollowsTheSameVeteranThroughARecruitmentAndDismissal() {
        long id=deliver();
        int reserve=depot.reserve();
        rescue.tick(1,map,true,true,army,depot,events::add);
        assertEquals(0,rescue.availableSmith(army.veterans()));
        long now=1+MedicalStation.TREATMENT_TICKS;
        rescue.tick(now,map,true,true,army,depot,events::add);
        assertEquals(id,rescue.availableSmith(army.veterans()));
        assertEquals(reserve+1,depot.reserve());
        var squad=army.form("chief",1,500,100,false);
        assertEquals(id,army.lead(squad).id);
        assertTrue(rescue.smithStatus(army).contains("в отряде №"+squad.id));
        assertEquals(0,rescue.availableSmith(army.veterans()));
        rescue.validate(map,army,now);
        assertEquals(1,army.dismiss(squad));
        assertEquals(id,rescue.availableSmith(army.veterans()));
        rescue.validate(map,army,now);
    }
}

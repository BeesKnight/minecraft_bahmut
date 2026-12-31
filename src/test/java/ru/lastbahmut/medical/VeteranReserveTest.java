package ru.lastbahmut.medical;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;

import static org.junit.jupiter.api.Assertions.*;

class VeteranReserveTest {
    private final Gson gson=new Gson();
    private final BattleMap map=BattleMap.load("blitz");
    private final Depot depot=new Depot(Profile.BLITZ,6,1);
    private Army army=new Army();
    private Rescue rescue=new Rescue();
    private long time;
    private void run(int ticks){
        while(ticks-->0)rescue.tick(++time,map,true,true,army,depot,s->{});
    }
    private void restore(){
        army=gson.fromJson(gson.toJson(army),Army.class);
        rescue=gson.fromJson(gson.toJson(rescue),Rescue.class);
        army.validate(map.width(),map.length());
        rescue.validate(map,army,time);
    }
    private void wound(long id){
        army.onLoss(f->rescue.down(f,time,s->{}));
        army.kill(id,time,s->{});
        run(110);
        rescue.request(id,time,map,true,depot,s->{});
    }

    @Test void matchingBilletRestoresIdExperienceDressingsAndAllowsSecondWound(){
        var s=army.form("chief",8,250,105,true);
        var medic=army.fighter(s.members.get(1));
        assertEquals("medic",medic.duty);
        medic.service=23;
        medic.dressings=1;
        wound(medic.id);
        restore();
        run(2300);
        restore();
        assertTrue(army.veterans().contains(medic.id));
        var small=army.form("chief",3,250,105,true);
        assertFalse(small.members.contains(medic.id));
        var next=army.form("chief",6,250,105,true);
        assertTrue(next.members.contains(medic.id));
        var returned=army.fighter(medic.id);
        assertEquals(23,returned.service);
        assertEquals(1,returned.dressings);
        assertEquals(medic.role,returned.role);
        assertEquals("medic",returned.duty);
        assertTrue(army.veterans().roster().isEmpty());
        assertTrue(returned.id<next.id);
        wound(medic.id);
        restore();
        run(2300);
        assertEquals(2,rescue.saved());
        assertEquals(1,army.veterans().roster().size());
        restore();
    }

    @Test void legacyWoundsKeepAggregateRecoveryAndCorruptIdentitiesAreRejected(){
        var s=army.form("chief",4,250,105,true);
        long id=s.members.getLast();
        wound(id);
        var data=JsonParser.parseString(gson.toJson(rescue)).getAsJsonObject();
        var wound=data.getAsJsonObject("roster").getAsJsonObject(Long.toString(id));
        wound.getAsJsonObject("veteran").addProperty("id",s.leader);
        assertThrows(IllegalArgumentException.class,()->gson.fromJson(data,Rescue.class).validate(map,army,time));
        wound.remove("veteran");
        rescue=gson.fromJson(data,Rescue.class);
        restore();
        run(2300);
        assertEquals(1,rescue.saved());
        assertTrue(army.veterans().roster().isEmpty());
        assertEquals(0,army.losses(true));
    }

    @Test void duplicateIdentityCannotBeRedeemedByTwoUnits(){
        var s=army.form("chief",4,250,105,true);
        var record=VeteranReserve.Record.of(army.fighter(s.leader));
        army.veterans().add(record);
        assertThrows(IllegalStateException.class,()->army.veterans().add(record));
        assertThrows(IllegalArgumentException.class,()->army.validate(map.width(),map.length()));
    }
}

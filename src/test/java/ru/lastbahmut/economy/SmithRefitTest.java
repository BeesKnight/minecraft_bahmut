package ru.lastbahmut.economy;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.medical.MedicalStation;
import static org.junit.jupiter.api.Assertions.*;

class SmithRefitTest {
    private static void run(Campaign c,int ticks) {
        var online=List.of(new Campaign.Player("clerk",500,100,true));
        while(ticks-->0)c.tick(online,List.of());
    }

    private static Campaign wreck(int patient,int wait) {
        var c=Campaign.start("long",1,6,12);
        assertTrue(c.hamletPatient(patient));
        assertFalse(c.hamletPatient(patient));
        run(c,wait);
        var l=c.logistics();
        int job=l.order(Logistics.Mode.ONCE,0,1,Item.ARROWS,128,128,1,Transport.WAGON,0,
                Logistics.Path.AUTO,null,60,"");
        assertTrue(job>0);
        run(c,130);
        long hull=l.trips().stream().filter(t->t.source()==0 && t.target()==1).findFirst().orElseThrow().id();
        l.manage(job,"cancel");
        c.destroyConvoy(hull);
        assertEquals(1,c.wrecks().size());
        return Campaign.load(c.save());
    }

    private static void dispatch(Campaign c,boolean assisted) {
        var wreck=c.wrecks().getFirst();
        int kits=c.logistics().available(0).getOrDefault(Item.REPAIR,0);
        int reserve=c.reserve();
        String status=c.logistics().refit(0,wreck.x(),wreck.z());
        assertTrue(status.contains("выехал"),status);
        assertEquals(assisted,status.contains("Илья"),status);
        assertFalse(c.logistics().refit(0,wreck.x(),wreck.z()).contains("выехал"));
        assertEquals(kits-1,c.logistics().available(0).getOrDefault(Item.REPAIR,0));
        assertEquals(reserve-1,c.reserve());
        assertEquals(0,c.logistics().wagons(0));
    }

    private static int repair(Campaign c,boolean assisted) {
        dispatch(c,assisted);
        run(c,195);
        assertFalse(c.wrecks().isEmpty());
        c=Campaign.load(c.save());
        var trip=c.convoys().stream().filter(t->t.cargo().startsWith("Ремонт")).findFirst().orElseThrow();
        assertEquals(assisted,trip.cargo().contains("Илья"));
        int elapsed=195;
        while(!c.wrecks().isEmpty() && elapsed<1000) {
            run(c,1);
            elapsed++;
        }
        assertTrue(c.wrecks().isEmpty());
        c=Campaign.load(c.save());
        run(c,900);
        assertEquals(1,c.logistics().wagons(0));
        var note=c.drainEvents().stream().filter(s->s.contains("возвращена в строй")).findFirst().orElseThrow();
        assertEquals(assisted,note.contains("Илья"),note);
        assertTrue(note.contains("склад №0"));
        return elapsed;
    }

    @Test void onlyDischargedSmithSpeedsUpThePaidRepairAndCreditSurvivesReload() {
        var ordinary=wreck(1,MedicalStation.TREATMENT_TICKS);
        var smith=wreck(0,MedicalStation.TREATMENT_TICKS);
        assertEquals("",ordinary.hamletSmith());
        assertTrue(smith.hamletSmith().contains("в резерве"),smith.hamletSmith());
        assertEquals(100,repair(ordinary,false)-repair(smith,true));
    }

    @Test void dischargeEnRouteDoesNotRetroactivelyPrepareTheKit() {
        var c=wreck(0,MedicalStation.TREATMENT_TICKS-140);
        assertTrue(c.hamletSmith().contains("лечится"),c.hamletSmith());
        assertTrue(repair(c,false)>=300);
    }

    @Test void recruitmentDisablesNewJobsButDoesNotUndoWorkAtTheDepot() {
        var c=wreck(0,MedicalStation.TREATMENT_TICKS);
        String before=c.save();
        dispatch(c,true);
        assertTrue(c.recruit("clerk",3).contains("сформирован"));
        c=Campaign.load(c.save());
        assertTrue(c.hamletSmith().contains("служит в отряде"),c.hamletSmith());
        run(c,195);
        assertTrue(c.convoys().stream().anyMatch(t->t.cargo().startsWith("Ремонт") && t.cargo().contains("Илья")));

        var recruitedFirst=Campaign.load(before);
        recruitedFirst.recruit("clerk",3);
        assertTrue(recruitedFirst.hamletSmith().contains("служит в отряде"));
        dispatch(recruitedFirst,false);
    }

    @Test void invalidSpecialistOnARepairTripIsRejected() {
        var c=wreck(1,0);
        dispatch(c,false);
        var save=JsonParser.parseString(c.save()).getAsJsonObject();
        var trips=save.getAsJsonObject("traffic").getAsJsonObject("trips");
        var refit=trips.entrySet().stream().map(e->e.getValue().getAsJsonObject())
                .filter(t->t.get("refit").getAsBoolean()).findFirst().orElseThrow();
        refit.addProperty("smith",1);
        assertThrows(IllegalArgumentException.class,()->Campaign.load(save.toString()));
    }
}

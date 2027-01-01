package ru.lastbahmut.platform;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.evacuation.Hamlet;
import static org.junit.jupiter.api.Assertions.*;

class HamletSceneTest {
    private Campaign campaign=Campaign.start("long",1,1,4107);
    private Hamlet wagon=new Hamlet();
    private long time;
    private HamletRoute route(){return new HamletRoute(campaign,(x,z)->0);}
    private void act(String action) {wagon.command(wagon.view(true).version(),action,true,route());}
    private void run(int ticks) {
        var roads=route();
        while(ticks-->0)wagon.tick(++time,roads,ignored->{});
        wagon.validate();
    }
    private void reload() {
        var gson=new Gson();
        campaign=Campaign.load(campaign.save());
        wagon=gson.fromJson(gson.toJson(wagon),Hamlet.class);
        wagon.validate();
    }
    private int grain(){return campaign.logistics().available(0).getOrDefault(Depot.Item.GRAIN,0);}

    @Test void winterTracksReachTheHospitalAndStoreAndAllowAnotherTripAfterReload() {
        int reserve=campaign.reserve(),stock=grain();
        act("GRAIN");act("SECOND");act("send");
        run(330);
        assertEquals(reserve-1,campaign.reserve());
        reload();
        run(1000);
        assertEquals(Hamlet.Phase.HOME,wagon.view(false).phase(),wagon.view(false).toString());
        assertEquals(stock+80,grain());
        assertEquals(1,campaign.rescue().wounded());
        act("back");run(1100);
        assertEquals(Hamlet.Phase.FARM,wagon.view(false).phase(),wagon.view(false).toString());
        act("help");run(1600);
        reload();
        assertEquals(Hamlet.Phase.DONE,wagon.view(false).phase(),wagon.view(false).toString());
        assertEquals(2,campaign.rescue().wounded());
        assertEquals(stock+80,grain());
        assertEquals(reserve,campaign.reserve());
        assertTrue(wagon.takeTools());
        reload();
        assertFalse(wagon.takeTools());
    }
}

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
    private void arrive(Hamlet.Phase expected) {
        var roads = route();
        long due = time + 2400;
        while (time < due && wagon.view(false).phase() != expected) {
            double x = wagon.x(), z = wagon.z();
            wagon.tick(++time, roads, ignored -> {});
            assertTrue(Math.hypot(wagon.x() - x, wagon.z() - z) <= .401);
            assertTrue(wagon.y() > 0);
        }
        wagon.validate();
        assertEquals(expected, wagon.view(false).phase(), wagon.view(false).toString());
    }
    private void reload() {
        var gson=new Gson();
        campaign=Campaign.load(campaign.save());
        wagon=gson.fromJson(gson.toJson(wagon),Hamlet.class);
        wagon.validate();
    }
    private int grain(){return campaign.logistics().available(0).getOrDefault(Depot.Item.GRAIN,0);}

    @Test void showsShortageWhileFreeBedsCannotAcceptTheSmith() {
        assertTrue(campaign.spendMaterial(campaign.materials()));
        act("FIRST");act("send");
        arrive(Hamlet.Phase.HOME);
        reload();
        campaign.tick(java.util.List.of(new Campaign.Player("clerk",500,100,true)),java.util.List.of());
        assertTrue(campaign.hamletSmith().contains(ru.lastbahmut.medical.Rescue.SHORTAGE),campaign.hamletSmith());
        assertEquals(0,campaign.materials());
    }

    @Test void onlyTheDeliveredBlacksmithShowsHospitalAndRepairStatusOnTheCard() {
        act("FIRST");act("send");
        assertTrue(wagon.view(false,"Илья").specialist().isEmpty());
        arrive(Hamlet.Phase.HOME);
        reload();
        var report=wagon.view(false,campaign.hamletSmith());
        assertTrue(report.specialist().contains("ждёт койку"));
        assertFalse(report.status().contains("Илья"));
        var crew=java.util.List.of(new Campaign.Player("clerk",500,100,true));
        for(int i=0;i<1201;i++)campaign.tick(crew,java.util.List.of());
        reload();
        var healed=wagon.view(false,campaign.hamletSmith());
        assertTrue(healed.specialist().contains("10 с вместо 15 с"),healed.specialist());
        assertFalse(wagon.takeTools());
    }

    @Test void winterTracksReachTheHospitalAndStoreAndAllowAnotherTripAfterReload() {
        int reserve=campaign.reserve(),stock=grain();
        act("GRAIN");act("SECOND");act("send");
        run(330);
        assertEquals(reserve-1,campaign.reserve());
        reload();
        arrive(Hamlet.Phase.HOME);
        assertEquals(Hamlet.Phase.HOME,wagon.view(false).phase(),wagon.view(false).toString());
        assertEquals(stock+80,grain());
        assertEquals(1,campaign.rescue().wounded());
        act("back");arrive(Hamlet.Phase.FARM);
        assertEquals(Hamlet.Phase.FARM,wagon.view(false).phase(),wagon.view(false).toString());
        act("mark-FIRST");act("mark-TOOLS");
        run(200);
        assertEquals(reserve,campaign.reserve());
        assertEquals(0,wagon.view(false).aboard());
        act("help");
        run(80);
        reload();
        assertEquals(reserve-1,campaign.reserve());
        assertEquals(Hamlet.Cargo.FIRST.bit(),wagon.view(false).aboard());
        assertEquals(Hamlet.Cargo.TOOLS.bit(),wagon.view(false).marked());
        arrive(Hamlet.Phase.DONE);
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

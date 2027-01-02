package ru.lastbahmut.platform;

import java.util.List;
import java.util.Locale;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.util.FakePlayer;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.economy.FirstDelivery;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.platform.map.ChunkFixture;

/** Exercise the campaign's own first lumber shipment, including the empty trip, loading,
 * the loaded run, the yard and the depot. Each measurement starts from a saved match. */
final class SawmillGame {
    private final GameTestHelper test;
    private final Match match;
    private final ServerLevel level;
    private final FakePlayer player;
    private final String actor;
    private final byte[] initial;

    SawmillGame(GameTestHelper test, Match match, FakePlayer player) {
        this.test = test;
        this.match = match;
        this.level = player.serverLevel();
        this.player = player;
        actor = Match.id(player);
        initial = match.bytes();
    }

    private void restore(byte[] data) {
        match.actors.clear();
        match.restore(data);
        match.s.terrain.bind(level);
        match.s.terrain.reconcile(level);
    }

    private void tick(double x, double z) {
        match.s.works.tick(level,match);
        match.campaign.tick(List.of(new Campaign.Player(actor,x,z,true)),List.of());
    }

    private FirstDelivery.View delivery() {
        return match.campaign.logistics().firstDeliveries(match.campaign::ready).stream()
                .filter(row -> row.type()==Recipe.LUMBER).findFirst().orElseThrow();
    }

    private int timber() {
        return match.campaign.logistics().available(0).getOrDefault(Item.TIMBER,0);
    }

    private Campaign.Convoy wagon(long id) {
        return match.campaign.convoys().stream().filter(c -> c.id()==id).findFirst().orElseThrow();
    }

    private void openVillage() {
        var home = match.map.spawn(true);
        var village = match.map.flags().get(4);
        test.assertTrue(match.campaign.openFront(actor,1),"Village order rejected");
        for (int i=1;i<=(village.z()-home.z())*5;i++) tick(home.x(),home.z()+i/5.0);
        for (int i=0;i<3600 && !match.campaign.ready("sawmill");i++) tick(village.x(),village.z());
        test.assertTrue(match.campaign.ready("sawmill"),"Sawmill inaccessible");
        test.assertTrue(match.campaign.startShift(actor,1),"No lumber shift");
    }

    private void project(Campaign.Convoy wagon) {
        var here = List.<net.minecraft.server.level.ServerPlayer>of(player);
        match.actors.update(level,match,here);
        match.s.transport.project(level,match,here);
    }

    private void measure(String stage) {
        openVillage();
        var village = match.map.flags().get(4);
        int stock = timber();
        long loadedAt = -1, gateAt = -1, trip = 0;
        double distance = 0, crossing = Double.NaN;
        Campaign.Convoy previous = null;
        boolean restored = false, projected = false;
        var gate = match.map.point("fort").offset(0,0,34);
        var store = match.campaign.logistics().store(0);
        var mill = match.map.point("sawmill");
        var profile = Routing.Profile.wagon(.3,.15);
        var route = match.campaign.navigation().routing().route(mill.offset(0,0,9),gate,profile);
        test.assertTrue(route.status()==Routing.Status.READY,"No route to the gate");
        for (int i=0;i<10000;i++) {
            tick(village.x(),village.z());
            var receipt = delivery();
            if (receipt.phase()==FirstDelivery.Phase.RECEIVED) {
                test.assertTrue(restored && projected && gateAt>loadedAt,"Missing travel evidence");
                test.assertTrue(receipt.trip()==trip && receipt.destination()==0 && timber()==stock+80
                        && receipt.freeAfter()==timber(),"Wrong delivery or balance");
                test.assertTrue(match.campaign.convoys().stream().noneMatch(c -> c.id()==receipt.trip()),
                        "Delivered wagon still in transit");
                long unloadedAt = match.time();
                restore(match.bytes());
                for (int j=0;j<20;j++) tick(village.x(),village.z());
                test.assertTrue(timber()==stock+80 && delivery().equals(receipt),"Duplicate delivery");
                System.out.printf(Locale.ROOT,"LB-TIMBER %s trip=%d length=%.2f midX=%.2f gateTicks=%d "
                        +"fullTicks=%d forecastRampGate=%.2f stock=%d->%d depot=%d,%d%n",stage,trip,
                        distance,crossing,gateAt-loadedAt,unloadedAt-loadedAt,route.ticks(),stock,timber(),
                        store.x(),store.z());
                return;
            }
            if (receipt.phase()!=FirstDelivery.Phase.HAUL) continue;
            var cart = wagon(receipt.trip());
            test.assertTrue(cart.boxes()>0 && cart.human(),"Empty or hostile wagon");
            if (previous==null) {
                loadedAt = match.time();
                trip = cart.id();
                System.out.printf(Locale.ROOT,"LB-TIMBER %s load=%.2f,%.2f boxes=%d trip=%d%n",
                        stage,cart.x(),cart.z(),cart.boxes(),trip);
            } else {
                test.assertTrue(cart.id()==trip && cart.boxes()==previous.boxes(),"Manifest changed");
                distance += Math.hypot(cart.x()-previous.x(),cart.z()-previous.z());
                if (previous.z()>460 && cart.z()<=460) crossing = cart.x();
            }
            if (!restored && cart.z()<510) {
                restore(match.bytes());
                test.assertTrue(wagon(trip).equals(cart) && timber()==stock,"Lost or repeated load");
                restored = true;
            }
            if (cart.z()<=gate.z() && gateAt<0) gateAt = match.time();
            if (cart.z()<gate.z()+10 && !projected) {
                project(cart);
                projected = match.actors.mule(cart.id())!=null;
            }
            previous = cart;
        }
        test.fail("Delivery timeout "+stage+" "+delivery());
    }

    void run(String stage) {
        var gate = match.map.point("fort").offset(0,0,34);
        player.setPos(gate.x()+4.5,gate.y(),gate.z()+.5);
        for (int cz=(gate.z()-12)>>4;cz<=(gate.z()+12)>>4;cz++)
            ChunkFixture.paint(level,match.map,gate.x()>>4,cz);
        try {
            measure(stage);
        } finally {
            restore(initial);
        }
    }
}

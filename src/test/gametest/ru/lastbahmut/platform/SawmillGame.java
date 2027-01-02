package ru.lastbahmut.platform;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayer;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.core.TimberRoute;
import ru.lastbahmut.persistence.Checkpoint;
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

    private void checkCargoModel(long trip, CarriageFrame frame) {
        var area = new AABB(frame.x()-1,frame.y()-1,frame.z()-1,frame.x()+1,frame.y()+2,frame.z()+1);
        var seats = level.getEntitiesOfClass(Interaction.class,area,
                e -> e.getPersistentData().getLong("lbRide")==trip);
        test.assertTrue(seats.size()==1,"Missing or duplicate wagon at the gate");
        var parts = level.getEntitiesOfClass(Display.BlockDisplay.class,area,
                e -> e.getTags().contains("lb.carriage") && e.distanceToSqr(frame.x(),frame.y(),frame.z())<.01);
        var blocks = parts.stream().map(part -> part.saveWithoutId(new CompoundTag())
                .getCompound("block_state").getString("Name")).toList();
        test.assertTrue(blocks.contains("minecraft:dark_oak_planks") && blocks.contains("minecraft:barrel"),
                "Missing wagon body or cargo at the gate: "+blocks);
    }

    record Run(double crossing, long movingTicks, double forecast) {}

    private void checkpoint(String phase) {
        var world = level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
        var disk = new Checkpoint(world.resolve("terrain-test").resolve(phase));
        try {
            disk.write(match.time(),match.bytes());
            var saved = disk.read();
            test.assertTrue(saved!=null && saved.sequence()==match.time(),"Missing checkpoint");
            restore(saved.payload());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Intersect the actual depot itinerary with the gate plane, including any earlier delays. */
    private static double gateForecast(Routing.Route route,double z) {
        for(var segment:route.segments()) {
            double from=segment.from().z(), to=segment.to().z();
            if(from>z && to<=z) {
                double fraction=(from-z)/(from-to);
                return segment.endTick()-segment.ticks()+fraction*(segment.ticks()-segment.delay());
            }
        }
        throw new IllegalStateException("The depot route misses the gate");
    }

    private Run measure(String stage) {
        openVillage();
        var village = match.map.flags().get(4);
        int stock = timber();
        long loadedAt = -1, gateAt = -1, trip = 0;
        double distance = 0, crossing = Double.NaN;
        int moving = 0, planning = 0;
        TimberRoute.View prior = null;
        Campaign.Convoy previous = null;
        boolean restored = false, projected = false;
        var gate = match.map.point("fort").offset(0,0,34);
        var store = match.campaign.logistics().store(0);
        var mill = match.map.point("sawmill");
        var profile = TimberRoute.CART;
        var full = match.campaign.navigation().routing().route(mill.offset(0,0,9),match.map.spawn(true),profile);
        test.assertTrue(full.status()==Routing.Status.READY,"No route to the depot");
        double initialGate=gateForecast(full,gate.z()+.5);
        double forecastGate=initialGate, forecastDepot=full.ticks(), forecastLength=full.length();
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
                test.assertTrue(receipt.x()==store.x() && receipt.z()==store.z(),"Wrong unloading position");
                test.assertTrue(prior!=null && prior.remainingTicks()<=1,"Arrival skipped a segment");
                distance += length(prior.position(),TimberRoute.store(match.map));
                moving++;
                checkpoint(stage+"-received");
                for (int j=0;j<20;j++) tick(village.x(),village.z());
                test.assertTrue(timber()==stock+80 && delivery().equals(receipt),"Duplicate delivery");
                System.out.printf(Locale.ROOT,"LB-TIMBER %s trip=%d length=%.2f midX=%.2f gateTicks=%d "
                        +"fullTicks=%d stock=%d->%d depot=%d,%d%n",stage,trip,
                        distance,crossing,gateAt-loadedAt,unloadedAt-loadedAt,stock,timber(),
                        store.x(),store.z());
                test.assertTrue(moving+planning==unloadedAt-loadedAt,"Unclassified delay");
                test.assertTrue(Math.abs(moving-forecastDepot)<=1,"Forecast mismatch "+moving+" / "+forecastDepot);
                test.assertTrue(Math.abs(distance-forecastLength)<2,"Wrong path length "+distance+" / "+forecastLength);
                System.out.printf(Locale.ROOT,"LB-TIMBER %s moving=%d planning=%d forecastDepot=%.3f%n",
                        stage,moving,planning,forecastDepot);
                return new Run(crossing,moving,forecastDepot);
            }
            if (receipt.phase()!=FirstDelivery.Phase.HAUL) continue;
            var cart = wagon(receipt.trip());
            var view = match.campaign.logistics().timberRoute(cart.id());
            test.assertTrue(view!=null && view.position().x()==cart.x() && view.position().z()==cart.z(),
                    "Missing physical cargo position");
            test.assertTrue(cart.boxes()>0 && cart.human(),"Empty or hostile wagon");
            if (previous==null) {
                test.assertTrue(view.position().equals(TimberRoute.loading(match.map)),"Loaded inside the sawmill");
                loadedAt = match.time();
                trip = cart.id();
                System.out.printf(Locale.ROOT,"LB-TIMBER %s load=%.2f,%.2f boxes=%d trip=%d%n",
                        stage,cart.x(),cart.z(),cart.boxes(),trip);
            } else {
                test.assertTrue(cart.id()==trip && cart.boxes()==previous.boxes(),"Manifest changed");
                if (view.status()==Routing.Status.CALCULATING) {
                    test.assertTrue(view.position().equals(prior.position()),"Travel while calculating");
                    planning++;
                } else {
                    test.assertTrue(view.status()==Routing.Status.READY && view.remainingTicks()>0,
                            "Unexpected movement state "+view);
                    // A reload or a change in the live terrain can replace the rest of the route.
                    // Compute the new forecast independently, without warming the wagon's cache.
                    if(prior.status()==Routing.Status.CALCULATING
                            || Math.abs(prior.remainingTicks()-1-view.remainingTicks())>1e-6) {
                        var preview=new Routing(match.campaign.navigation());
                        var rest=preview.search(prior.position(),TimberRoute.store(match.map),0,profile,
                                Routing.Conditions.OPEN).advance(Integer.MAX_VALUE,Long.MAX_VALUE);
                        test.assertTrue(rest.status()==Routing.Status.READY,"No route after replanning");
                        test.assertTrue(Math.abs(rest.ticks()-1-view.remainingTicks())<1e-6,
                                "Inconsistent route after replanning");
                        forecastDepot=moving+rest.ticks();
                        forecastLength=distance+rest.length();
                        if(gateAt<0)forecastGate=moving+gateForecast(rest,gate.z()+.5);
                    }
                    moving++;
                    distance += length(view.position(),prior.position());
                }
                if (previous.z()>460 && cart.z()<=460) crossing = cart.x();
            }
            if (!restored && cart.z()<510 && view.status()==Routing.Status.READY) {
                checkpoint(stage+"-loaded");
                test.assertTrue(view.equals(match.campaign.logistics().timberRoute(trip)),
                        "Lost XYZ, heading or remaining time");
                test.assertTrue(wagon(trip).equals(cart) && timber()==stock,"Lost or repeated load");
                restored = true;
            }
            if (cart.z()<=gate.z()+.5 && gateAt<0) {
                // The arch is nine blocks wide. The wheel track and wheel rim must fit inside.
                double offset = Math.abs(cart.x()-gate.x()-.5);
                test.assertTrue(offset+CarriageFrame.TRACK+.10<=4.5,"Missed gate "+view.position());
                gateAt = match.time();
                long elapsed=gateAt-loadedAt;
                System.out.printf(Locale.ROOT,"LB-TIMBER %s gate=%.3f,%.3f,%.3f elapsed=%d moving=%d planning=%d forecastGate=%.3f initialGate=%.3f%n",
                        stage,cart.x(),view.position().y(),cart.z(),elapsed,moving,planning,forecastGate,initialGate);
                test.assertTrue(elapsed==moving+planning,"Unclassified delay at gate");
                test.assertTrue(Math.abs(moving-forecastGate)<=1,"Gate forecast mismatch "+moving+" / "+forecastGate);
            }
            if (cart.z()<gate.z()+10 && !projected) {
                project(cart);
                var animal = match.actors.mule(cart.id());
                projected = animal!=null;
                if (projected) {
                    var frame = CarriageScene.frame(level,cart.x(),view.position().y(),cart.z(),view.yaw());
                    test.assertTrue(frame!=null,"Missing wheel support");
                    checkCargoModel(trip,frame);
                    var horse = frame.horse();
                    test.assertTrue(animal.distanceToSqr(horse.x(),horse.y(),horse.z())<.2,
                            "Draft animal separated from the wagon");
                }
            }
            previous = cart;
            prior = view;
        }
        throw new IllegalStateException("Delivery timeout "+stage+" "+delivery());
    }

    private static double length(Routing.Position a, Routing.Position b) {
        return Math.hypot(Math.hypot(a.x()-b.x(),a.z()-b.z()),a.y()-b.y());
    }

    Run run(String stage) {
        var gate = match.map.point("fort").offset(0,0,34);
        player.setPos(gate.x()+4.5,gate.y(),gate.z()+.5);
        for (int cz=(gate.z()-12)>>4;cz<=(gate.z()+12)>>4;cz++)
            ChunkFixture.paint(level,match.map,gate.x()>>4,cz);
        // The game tests share a world. A previously stamped chunk can still contain a closed grille.
        for(int dx=-4;dx<=4;dx++)for(int dy=0;dy<4;dy++) {
            var cell=new BlockPos(gate.x()+dx,gate.y()+dy,gate.z());
            var state=level.getBlockState(cell);
            test.assertTrue(state.isAir(),"Blocked fortress opening before "+stage+" at "+cell+": "+state);
        }
        try {
            return measure(stage);
        } finally {
            restore(initial);
        }
    }
}

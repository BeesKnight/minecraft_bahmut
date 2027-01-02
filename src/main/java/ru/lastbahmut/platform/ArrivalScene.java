package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.arrival.scene.ConvoyRoute;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Point;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Pose;
import ru.lastbahmut.arrival.scene.SceneColumn;

/** A disposable server projection. The owner saves Convoy, never Minecraft entity IDs. */
public final class ArrivalScene implements Convoy.World {
    public enum Beat { HARNESS, AMBULANCE, HORSE, GATE, BRAKE, CARGO }
    public record Signal(long departure, int tick, Beat beat, Point source, int radius) {}

    /** Optional spatial accents for 06. Neither music nor a second carriage loop. */
    public interface Soundscape {
        void sound(ServerPlayer listener, Signal signal);
    }

    public interface Front {
        ServerLevel level();
        /** Recreate the same approach on reload. It must already be graded for a 2.4 by 6.2 cart. */
        ConvoyRoute route();
        boolean openGate(long departure);
        /** Atomic, idempotent transfer of the reserved people and crates to 04. */
        boolean accept(Convoy.Delivery delivery);
        void stalled(long departure);
    }

    private static final TicketType<ChunkPos> APPROACH = TicketType.create("lastbahmut_arrival",
            Comparator.comparingLong(ChunkPos::toLong), 80);
    private final Convoy convoy;
    private final Front front;
    private final Runnable saveBeforeCue;
    private final CarriageScene carts = new CarriageScene();
    private final ArrivalSceneDecor decor = new ArrivalSceneDecor();
    private final ArrivalSceneYard unloading = new ArrivalSceneYard();
    private final Map<UUID,ServerPlayer> present = new LinkedHashMap<>();
    private final Map<UUID,ServerPlayer> mounted = new HashMap<>();
    private final Map<UUID,Vec3> waiting = new HashMap<>();
    private boolean projected;

    public ArrivalScene(Convoy convoy, Front front) {
        this(convoy, front, () -> {});
    }

    ArrivalScene(Convoy convoy, Front front, Runnable saveBeforeCue) {
        this.saveBeforeCue = saveBeforeCue;
        this.convoy = convoy;
        this.front = front;
    }

    /** Used by interaction, damage (both directions), projectile and command guards in 06. */
    public boolean protectedPlayer(ServerPlayer p) {
        return !convoy.done() && convoy.contains(p.getUUID());
    }

    public void disconnect(ServerPlayer p) {
        present.remove(p.getUUID(), p);
        waiting.remove(p.getUUID());
        if (mounted.remove(p.getUUID(), p)) carts.release(p);
    }

    public void clear() {
        mounted.values().forEach(carts::release);
        mounted.clear();
        waiting.clear();
        carts.clear();
        decor.clear();
        unloading.clear();
        projected = false;
    }

    public void tick() {
        if (convoy.done()) return;
        present.clear();
        var players = front.level().getServer().getPlayerList();
        for (var id : convoy.seats().keySet()) {
            ServerPlayer p = players.getPlayer(id);
            if (p == null || p.hasDisconnected() || !p.isAlive()) continue;
            present.put(id, p);
            if (!mounted.containsKey(id)) {
                Vec3 anchor = waiting.computeIfAbsent(id, ignored -> p.position());
                if (p.position().distanceToSqr(anchor) > .09) p.teleportTo(anchor.x, anchor.y, anchor.z);
            }
            p.stopUsingItem();
            p.setDeltaMovement(Vec3.ZERO);
            p.fallDistance = 0;
        }
        mounted.entrySet().removeIf(entry -> {
            if (present.get(entry.getKey()) == entry.getValue()) return false;
            carts.release(entry.getValue());
            return true;
        });
        if (present.isEmpty()) {
            if (projected) clear();
            return;
        }
        // Even while stopped, reattach a returning passenger to their original seat.
        if (convoy.waiting() && (!mounted.keySet().containsAll(present.keySet())
                || present.values().stream().anyMatch(p -> !p.isPassenger()))) move(convoy.tick());
        int previous = convoy.tick();
        convoy.advance(present.keySet(), this);
        if (previous != convoy.tick() && convoy.full() && front instanceof Soundscape sound) score(sound);
        // ArrivalCoordinator now deploys each player once, in this same server tick.
        if (convoy.done()) clear();
    }

    private void place(ServerPlayer p, Pose pose, int slot, int tick) {
        p.stopRiding();
        var point = pose.at();
        // Start with a view down the road. Returning passengers keep their camera,
        // including after a chunk wait or a seat repair during the journey.
        boolean boarding = tick == Convoy.BOARD && p.level() != front.level();
        float yaw = boarding ? pose.yaw() : p.getYRot();
        float pitch = boarding ? 0 : p.getXRot();
        // Use the same cushion and pitch as the marker, including the raised rear seats.
        var bench = CarriageScene.bench(front.level(), point.x(),point.y(),point.z(),
                pose.yaw(),CarriageScene.Kind.PASSENGER,slot);
        p.teleportTo(front.level(),bench.x,bench.y-.60,bench.z,yaw,pitch);
        p.setDeltaMovement(Vec3.ZERO);
        p.fallDistance = 0;
    }

    @Override public boolean gateDue(int tick, int wagons) {
        return front.route().gateDue(tick, wagons);
    }

    @Override public boolean openGate(long departure) { return front.openGate(departure); }
    @Override public List<Point> yard() { return front.route().yard(); }
    @Override public boolean accept(Convoy.Delivery delivery) { return front.accept(delivery); }

    @Override public boolean move(int tick) {
        var route = front.route();
        if (tick >= convoy.duration() - 40) {
            for (var p : route.yard()) ready(front.level(), p, 1);
        }
        if (!convoy.full()) return true;
        int n = convoy.wagons().size();
        if (route.length() < ConvoyRoute.SPACING*(n-1)+32) return false;
        double lead = route.lead(tick, n);
        // Request only the next section, never synchronously generate chunks on a server tick.
        ready(front.level(), route.point(lead + 16), 7);
        ready(front.level(), route.point(lead + 30), 7);
        var poses = new ArrayList<Pose>(n);
        boolean prepared = true;
        for (int i = 0; i < n; i++) {
            var pose = route.pose(lead - i * ConvoyRoute.SPACING);
            poses.add(pose);
            prepared &= ready(front.level(), pose.at(), 6);
        }
        if (tick < Convoy.BOARD) return true;
        if (!prepared) return false;
        for (int i = 0; i < n; i++) {
            var pose = poses.get(i);
            if (!clearance(front.level(), pose)) return false;
            for (int j = 0; j < i; j++) {
                Point a = pose.at(), b = poses.get(j).at();
                if (Math.hypot(a.x()-b.x(), a.z()-b.z()) < 6.6) return false;
            }
        }

        projected = true;
        var load = unloading.unload(front.level(),carts,this::key,convoy.wagons(),poses,tick);
        int firstBench = convoy.seats().values().iterator().next().wagon();
        for (int i = 0; i < n; i++) {
            var p = poses.get(i);
            var w = load.get(i);
            var kind = switch (w.kind()) {
                case PEOPLE -> CarriageScene.Kind.PASSENGER;
                case SUPPLIES -> CarriageScene.Kind.FREIGHT;
                case AMBULANCE -> CarriageScene.Kind.MEDICAL;
            };
            int patients = w.kind() == Convoy.Kind.AMBULANCE ? w.riders().size() : 0;
            int guards = w.kind() == Convoy.Kind.PEOPLE ? w.riders().size() : 0;
            int reaction = SceneColumn.reaction(tick,i,firstBench);
            if (w.kind() == Convoy.Kind.PEOPLE)
                carts.crewSeats(key(i),convoy.wagons().get(i).riders().size());
            if (!carts.show(front.level(), key(i), kind, p.at().x(), p.at().y(), p.at().z(),
                    p.yaw(), w.cargo().size(), patients, guards, reaction)) return false;
            carts.manifest(key(i), w);
        }
        for (var entry : present.entrySet()) {
            var p = entry.getValue();
            var seat = convoy.seats().get(entry.getKey());
            var pose = poses.get(seat.wagon());
            var at = pose.at();
            if (p.level() != front.level() || p.distanceToSqr(at.x(), at.y(), at.z()) > 25) {
                place(p, pose, seat.slot(), tick);
                waiting.remove(entry.getKey());
            }
            if (!carts.seat(p, key(seat.wagon()), seat.slot())) return false;
            waiting.remove(entry.getKey());
            mounted.put(entry.getKey(), p);
        }
        decor.frame(front.level(), carts, tick, route, poses, lead);
        return true;
    }

    private String key(int index) { return "arrival-" + convoy.departure() + "-" + index; }

    private void score(Soundscape sound) {
        int tick = convoy.tick();
        int count = convoy.wagons().size();
        var road = front.route();
        Beat beat = switch (tick) {
            case Convoy.BOARD+4 -> Beat.HARNESS;
            case SceneColumn.PASS -> Beat.AMBULANCE;
            case Convoy.BLAST+3 -> Beat.HORSE;
            case Convoy.STOP -> Beat.BRAKE;
            case SceneColumn.SET_DOWN -> Beat.CARGO;
            default -> tick > Convoy.ORDER && tick <= Convoy.GATE && road.gateDue(tick,count)
                    && (tick == Convoy.ORDER+1 || !road.gateDue(tick-1,count)) ? Beat.GATE : null;
        };
        if (beat == null) return;
        int radius = switch (beat) {
            case HARNESS, HORSE -> 10;
            case AMBULANCE -> 46;
            case GATE, CARGO -> 48;
            case BRAKE -> 8;
        };
        saveBeforeCue.run();
        for (var entry : present.entrySet()) {
            var p = entry.getValue();
            if (p.hasDisconnected() || p.isFakePlayer() || p.level()!=front.level()) continue;
            int wagon = convoy.seats().get(entry.getKey()).wagon();
            var pose = road.pose(road.lead(tick,count)-wagon*ConvoyRoute.SPACING);
            Point source = switch (beat) {
                case AMBULANCE -> decor.ambulance();
                case CARGO -> unloading.landing();
                case GATE -> road.point(road.gateDistance(count));
                case HARNESS, HORSE -> pose.offset(0,CarriageFrame.HORSE);
                case BRAKE -> pose.at();
            };
            if (source != null && p.distanceToSqr(source.x(),source.y(),source.z()) <= radius*radius)
                sound.sound(p,new Signal(convoy.departure(), tick, beat, source, radius));
        }
    }

    static boolean ready(ServerLevel level, Point p, int radius) {
        var source = level.getChunkSource();
        int x = (int)Math.floor(p.x()), z = (int)Math.floor(p.z());
        boolean loaded = true;
        for (int cx = (x-radius)>>4; cx <= (x+radius)>>4; cx++) {
            for (int cz = (z-radius)>>4; cz <= (z+radius)>>4; cz++) {
                // Renew even loaded chunks while the party is still in the station.
                // The same key refreshes the ticket. Sections left behind expire after 80 ticks.
                var chunk = new ChunkPos(cx, cz);
                source.addRegionTicket(APPROACH, chunk, 1, chunk);
                if (source.getChunkNow(cx, cz) == null) loaded = false;
            }
        }
        return loaded;
    }

    /** Search only near the supplied deck, not from the sky. A missing floor is never a spawn. */
    static double support(ServerLevel level, Point at, double tolerance) {
        int low = (int)Math.floor(at.y() - tolerance - .001);
        for (int y = (int)Math.floor(at.y() + tolerance); y >= low; y--) {
            var pos = BlockPos.containing(at.x(), y, at.z());
            if (!level.getWorldBorder().isWithinBounds(pos) || !level.getFluidState(pos).isEmpty()) return Double.NaN;
            var shape = level.getBlockState(pos).getCollisionShape(level, pos);
            if (shape.isEmpty()) continue;
            double top = y + shape.max(Direction.Axis.Y);
            if (Math.abs(top - at.y()) > tolerance || !level.getFluidState(pos.above()).isEmpty()) return Double.NaN;
            return top;
        }
        return Double.NaN;
    }

    static boolean clearance(ServerLevel level, Pose pose) {
        // Survey both ruts on the same deck. A half-slab rise is negotiable, a
        // full step, excessive crossfall or a hole under the bench is not.
        double previous = Double.NaN;
        for (double offset = -1.9; offset <= 4.31; offset += .775) {
            double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
            for (double side = -.8; side <= .8; side += .8) {
                var p = pose.offset(side, offset);
                double y = support(level, p, Math.min(1, .55 + Math.abs(offset)*.22));
                if (!Double.isFinite(y)) return false;
                low = Math.min(low, y);
                high = Math.max(high, y);
                var box = new AABB(p.x()-.4, y+.501, p.z()-.4, p.x()+.4, y+3.4, p.z()+.4);
                if (level.getBlockCollisions(null, box).iterator().hasNext()) return false;
            }
            double centre = (low+high)*.5;
            if (high-low > .5 || Math.abs(previous-centre) > .5) return false;
            previous = centre;
        }
        return true;
    }

    @Override public boolean safe(Point p) {
        var level = front.level();
        if (!ready(level, p, 1) || !Double.isFinite(support(level, p, .015))) return false;
        var feet = BlockPos.containing(p.x(), p.y(), p.z());
        var below = feet.below();
        var floor = level.getBlockState(below);
        var spot = level.getBlockState(feet);
        if (!floor.isFaceSturdy(level, below, Direction.UP) || floor.is(Blocks.MAGMA_BLOCK)
                || floor.is(Blocks.CAMPFIRE) || floor.is(Blocks.SOUL_CAMPFIRE)
                || spot.is(Blocks.FIRE) || spot.is(Blocks.SOUL_FIRE)) return false;
        var box = new AABB(p.x()-.35,p.y()+.01,p.z()-.35,p.x()+.35,p.y()+2,p.z()+.35);
        return level.noCollision(box) && !level.containsAnyLiquid(box);
    }

    @Override public void beforeCue(Convoy.Cue cue) {
        if (cue != Convoy.Cue.WAIT) saveBeforeCue.run();
    }

    @Override public void cue(Convoy.Cue cue, Set<UUID> recipients) {
        var listeners = recipients.stream().map(present::get).filter(java.util.Objects::nonNull).toList();
        switch (cue) {
            case WAIT, BLOCKED -> {
                var hint = Component.translatable(cue == Convoy.Cue.WAIT
                        ? "lastbahmut.02.scene.wait" : "lastbahmut.02.scene.blocked");
                listeners.forEach(player -> player.displayClientMessage(hint, true));
                if (cue == Convoy.Cue.BLOCKED) front.stalled(convoy.departure());
            }
            case RADIO -> listeners.forEach(FrontAudio::intro);
            case CANNON, BURST, THUNDER -> {
                var route = front.route();
                int n = convoy.wagons().size();
                int firstBench = convoy.seats().values().iterator().next().wagon();
                boolean burst = cue != Convoy.Cue.CANNON;
                double lead = route.lead(burst ? Convoy.BLAST : convoy.tick(), n);
                var focus = route.pose(lead - firstBench * ConvoyRoute.SPACING);
                var at = burst ? focus.offset(-7, 3) : focus.offset(convoy.tick() == 373 ? -43 : 48, 34);
                var level = front.level();
                double y = at.y() + (burst ? .4 : 7);
                // Distant gun flashes lie outside the default 32-block particle range.
                if (cue != Convoy.Cue.THUNDER) listeners.forEach(player -> level.sendParticles(
                        player, ParticleTypes.FLASH, true, at.x(), y, at.z(), 1, 0, 0, 0, 0));
                if (cue == Convoy.Cue.BURST) {
                    level.sendParticles(ParticleTypes.EXPLOSION, at.x(), y, at.z(), 4, .45, .35, .45, .04);
                    level.sendParticles(ParticleTypes.SNOWFLAKE, at.x(), y+1, at.z(), 145, .8, 1, .8, .26);
                    level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, at.x(), y, at.z(), 16, .6, .3, .6, .05);
                }
                // The close report follows the flash even inside the first audio distance band.
                if (cue != Convoy.Cue.BURST) FrontAudio.artillery(level, at.x(), y, at.z(), burst ? 10 : 0);
            }
        }
    }
}

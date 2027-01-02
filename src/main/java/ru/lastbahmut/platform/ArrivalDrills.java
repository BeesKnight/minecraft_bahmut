package ru.lastbahmut.platform;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.arrival.drill.DrillRound;
import ru.lastbahmut.arrival.drill.DrillRound.Lane;
import ru.lastbahmut.arrival.drill.DrillRound.Point;
import ru.lastbahmut.arrival.drill.DrillRound.Result;
import ru.lastbahmut.arrival.drill.DrillYard;
import ru.lastbahmut.arrival.station.StationPlan;

/** One instance per server, always driven by station time. No Match, economy, NPC or combat writes. */
public final class ArrivalDrills {
    private final DrillYard yard = new DrillYard();
    private final Map<Lane,Attempt> attempts = new EnumMap<>(Lane.class);

    private static final class Attempt {
        final DrillYard.Lease lease;
        final DrillRound round;
        final StationPlan.Point stand;
        final ArrivalDrillProps props;
        long lastInput;
        int linger;

        Attempt(DrillYard.Lease lease, ServerPlayer player) {
            this.lease = lease;
            round = lease.round();
            stand = StationPlan.drill(round.lane().id());
            props = new ArrivalDrillProps(player.serverLevel(), round.lane());
            lastInput = player.level().getGameTime();
        }

        Point local(Vec3 position) {
            return new Point(stand.x() + .5 - position.x, position.y - stand.y(), position.z - stand.z() - .5);
        }

        boolean facingDummy(ServerPlayer player) {
            double chest = round.lane() == Lane.BANDAGE ? .72 : 1.24;
            var centre = new Vec3(stand.x() - 3.5, stand.y() + chest, stand.z() + .5);
            var toward = centre.subtract(player.getEyePosition());
            return toward.lengthSqr() <= 10 && toward.normalize().dot(player.getLookAngle()) > .94
                    && props.visibleTo(player);
        }
    }

    private static void hint(ServerPlayer player, String key, Object... args) {
        if (!player.isFakePlayer()) player.displayClientMessage(Component.translatable("lastbahmut.02.drill." + key, args), true);
    }

    private Attempt attempt(ServerPlayer player) {
        var current = yard.current(player.getUUID());
        return current == null ? null : attempts.get(current.round().lane());
    }

    public boolean start(ServerPlayer player, String id, String kit) {
        if (!ArrivalKits.ready(player) || id == null || !StationPlan.DRILLS.contains(id)
                || !ArrivalStation.near(player, StationPlan.Kind.DRILL, id)) return false;
        if (kit == null || !Board.KITS.contains(kit)) {
            hint(player, "kit");
            return false;
        }
        var lane = Lane.byId(id);
        var previous = attempt(player);
        // A held sneak-use repeats every few ticks. It must never start a replacement round.
        if (player.isShiftKeyDown()) {
            if (previous != null && previous.round.lane() == lane) {
                cancel(player);
                hint(player, "cancel");
            } else hint(player, "cancel.hint");
            return true;
        }
        var stand = StationPlan.drill(id);
        var feet = new Point(stand.x() + .5 - player.getX(), player.getY() - stand.y(), player.getZ() - stand.z() - .5);
        if (!feet.inside()) {
            hint(player, "range");
            return false;
        }
        if (previous != null) {
            if (previous.lastInput == player.level().getGameTime()) return false;
            if (previous.round.lane() == lane && previous.round.result() == Result.ACTIVE) {
                hint(player, "cancel.hint");
                return true;
            }
            cancel(player);
        }
        var lease = yard.start(player.getUUID(), kit, lane);
        if (lease == null) {
            hint(player, "busy");
            return false;
        }
        var attempt = new Attempt(lease, player);
        attempts.put(lane, attempt);
        if (!attempt.props.intact()) {
            leave(player);
            hint(player, "cancel");
            return false;
        }
        ArrivalKits.issue(player, lease);
        hint(player, id + ".hint");
        return true;
    }

    public void cancel(ServerPlayer player) {
        var a = attempt(player);
        if (a == null) return;
        leave(player);
        if (a.linger == 0 && !ArrivalKits.fit(player, a.lease.kit())) ArrivalKits.clear(player);
    }

    /** Closing a connection or leaving the dimension must not trigger another issue. */
    void leave(ServerPlayer player) {
        var a = attempt(player);
        if (a == null || !yard.release(a.lease)) return;
        attempts.remove(a.round.lane());
        a.props.clear();
    }

    public void tick(ServerPlayer player) {
        var a = attempt(player);
        if (a == null) return;
        if (!ArrivalKits.ready(player) || !a.local(player.position()).inside() || !a.props.intact()) {
            cancel(player);
            hint(player, "cancel");
            return;
        }
        if (a.linger > 0) {
            a.props.settle(a.round.lane(), a.linger);
            if (++a.linger > 24) cancel(player);
            return;
        }
        var round = a.round;
        int wraps = round.wraps();
        boolean wasCounter = round.counter(), between = round.betweenFlags();
        boolean inPosition = switch (round.lane()) {
            case MELEE -> player.isBlocking() && issued(player, player.getUseItem()) && a.facingDummy(player);
            case BANDAGE -> wraps > 0 && usingTool(player, a) && a.facingDummy(player);
            default -> false;
        };
        Point shot = round.tick(inPosition);
        a.props.tick(round, shot);
        if (round.result() == Result.ACTIVE) {
            if (round.wraps() != wraps) {
                if (round.wraps() == 0) hint(player, "bandage.break");
                else hint(player, "bandage.wrap", round.wraps());
            } else if (round.lane() == Lane.HOLD && !between && round.betweenFlags()) {
                hint(player, "hold.now");
            } else if (round.lane() == Lane.MELEE && !round.counter() && round.age() % 40 == 27) {
                hint(player, "melee.guard");
            } else if (!wasCounter && round.counter()) {
                hint(player, "melee.counter");
            } else if (round.age() % 40 == 0 && round.wraps() == 0 && !round.inFlight() && !round.counter()) {
                if (!usingTool(player, a)) hint(player, "tool");
                else if (round.lane() != Lane.HOLD || !round.betweenFlags()) hint(player, round.lane().id() + ".hint");
            }
            return;
        }
        if (a.round.result() == Result.HIT) a.props.success(a.round.lane());
        hint(player, switch (a.round.result()) {
            case HIT -> "hit";
            case MISS -> round.advice().name().toLowerCase(Locale.ROOT);
            default -> "cancel";
        });
        ArrivalKits.fit(player, a.lease.kit());
        // Keep the result visible for a moment. A fresh click can replace it immediately.
        a.linger = 1;
    }

    boolean practicing(ServerPlayer player, Lane lane) {
        var a = attempt(player);
        return a != null && a.round.lane() == lane && a.round.result() == Result.ACTIVE
                && ArrivalKits.ready(player) && a.local(player.position()).inside();
    }

    boolean issued(ServerPlayer player, ItemStack stack) {
        var a = attempt(player);
        return a != null && ArrivalKits.issuedTo(player, stack, a.lease);
    }

    private static boolean usingTool(ServerPlayer player, Attempt a) {
        return player.getMainHandItem().is(ArrivalKits.tool(a.round.lane()))
                && ArrivalKits.issuedTo(player, player.getMainHandItem(), a.lease);
    }

    private Attempt input(ServerPlayer player) {
        var a = attempt(player);
        if (a == null || !practicing(player, a.round.lane())
                || a.lastInput == player.level().getGameTime() || !usingTool(player, a)) return null;
        a.lastInput = player.level().getGameTime();
        return a;
    }

    void release(ServerPlayer player, int charge) {
        if (!practicing(player, Lane.BOW)) return;
        var a = input(player);
        if (a != null) shoot(player, a, charge);
    }

    private static void shoot(ServerPlayer player, Attempt a, int charge) {
        var aim = player.getLookAngle();
        if (!a.round.inFlight() && !a.round.shoot(a.local(player.getEyePosition()), new Point(-aim.x, aim.y, aim.z), charge))
            hint(player, "range");
    }

    void strike(ServerPlayer player, Entity target) {
        if (!practicing(player, Lane.MELEE) || !player.canInteractWithEntity(target, 0)
                || !player.hasLineOfSight(target)) return;
        var a = input(player);
        if (a != null && a.props.target(target)) a.round.strike();
    }

    /** Vanilla use is an intention only. Recompute target from the authoritative eye position. */
    public void use(ServerPlayer player) {
        var a = input(player);
        if (a == null) return;
        switch (a.round.lane()) {
            case GRENADE, CANNON -> shoot(player, a, 0);
            case HOLD -> a.round.hold();
            case BANDAGE -> {
                if (!a.facingDummy(player)) hint(player, "bandage.hint");
                else if (a.round.bandage()) hint(player, "bandage.wrap", 1);
            }
            case TRENCH -> {
                if (!(player.pick(player.blockInteractionRange(), 1, false) instanceof BlockHitResult hit)
                        || hit.getType() != HitResult.Type.BLOCK) return;
                var pos = hit.getBlockPos();
                int side = pos.getZ() - a.stand.z();
                if (pos.getX() == a.stand.x() - 3 && pos.getY() == a.stand.y() - 1
                        && player.canInteractWithBlock(pos, 0) && a.round.dig(side)) {
                    a.props.dig(side);
                    hint(player, "trench.progress", a.round.sections());
                }
            }
            default -> { }
        }
    }
}

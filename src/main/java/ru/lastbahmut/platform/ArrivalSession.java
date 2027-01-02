package ru.lastbahmut.platform;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.arrival.ArrivalView.Option;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.scene.ConvoyRoute;
import ru.lastbahmut.arrival.session.Reinforcements;
import ru.lastbahmut.arrival.session.Reinforcements.Group;
import ru.lastbahmut.arrival.session.Reinforcements.Offer;
import ru.lastbahmut.arrival.session.Reinforcements.Terms;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.transport.TripText;

import java.util.List;
import java.util.UUID;

/** Owned by one coordinator and saved in its checkpoint. No world or player references survive a tick. */
final class ArrivalSession {
    private static final String OPT_OUT = "lastbahmut_stay_home";
    private static final String PREFIX = "lastbahmut.02.session.";
    private final Reinforcements roll = new Reinforcements();

    Contract late(UUID id, String name, Contract main) { return roll.late(id, name, main); }
    Contract existing(UUID id) { return roll.existing(id); }
    boolean removeLate(UUID id) { return roll.removeLate(id); }
    boolean deployed(UUID id) { return roll.deployed(id); }
    void reset() { roll.reset(); }

    boolean optedOut(ServerPlayer player) { return player.getPersistentData().getBoolean(OPT_OUT); }
    void resumeAuto(ServerPlayer player) { player.getPersistentData().remove(OPT_OUT); }

    /** A respawn during transit must not turn an empty wagon seat into a field checkpoint. */
    static void clonePlayer(ServerPlayer oldPlayer, ServerPlayer replacement) {
        if (!oldPlayer.getUUID().equals(replacement.getUUID())) return;
        var source = oldPlayer.getPersistentData();
        var target = replacement.getPersistentData();
        Participants.copySessionTags(oldPlayer, replacement);
        if (source.getBoolean(OPT_OUT)) target.putBoolean(OPT_OUT, true);
    }

    boolean station(ServerPlayer p, int slot) {
        if (optedOut(p) || p.isSleeping() || !p.isAlive() || p.isPassenger() && !Participants.enrolled(p))
            return false;
        ServerLevel station = p.serverLevel().getServer().getLevel(ArrivalStation.STATION);
        if (station == null) return false;
        ArrivalStation.ensure(station);
        BlockPos at = null;
        for (int i = 0; i < Contract.CAPACITY; i++) {
            BlockPos candidate = ArrivalStation.spawn(Math.floorMod(slot + i, Contract.CAPACITY));
            if (station.players().stream().noneMatch(other -> other != p
                    && other.distanceToSqr(candidate.getX()+.5, candidate.getY(), candidate.getZ()+.5) < 1)) {
                at = candidate;
                break;
            }
        }
        if (at == null) return false;
        boolean fresh = !Participants.enrolled(p);
        Participants.preserve(p);
        Participants.scene(p, false);
        Participants.clearLoadout(p);
        p.setGameMode(GameType.ADVENTURE);
        p.teleportTo(station, at.getX()+.5, at.getY(), at.getZ()+.5, ArrivalStation.YAW, 0);
        if (p.serverLevel() != station) {
            if (fresh) Participants.leave(p);
            return false;
        }
        Participants.resetVitals(p);
        p.inventoryMenu.broadcastChanges();
        return true;
    }

    boolean home(ServerPlayer p) {
        Participants.leave(p);
        if (Participants.enrolled(p)) return false;
        roll.removeLate(p.getUUID());
        p.getPersistentData().putBoolean(OPT_OUT, true);
        return true;
    }

    /** First deployment consumes the already reserved starter kit. It never hires another soldier. */
    boolean deploy(ServerLevel front, ServerPlayer p, Match m, ConvoyRoute.Point pos) {
        if (!m.active() || pos == null) return false;
        var member = m.s.team.get(Match.id(p));
        if (member == null || roll.deployed(p.getUUID()) || member.needsRestore || member.pausedKit != null
                || member.down > 0 || member.respawn > 0 || !p.isAlive() || optedOut(p)) return false;
        // The match journal may be newer than the player's last successful vanilla save.
        Participants.preserve(p);
        // Keep the exact, already reserved sub-block position on snow and other partial blocks.
        if (Double.isFinite(ArrivalScene.support(front, pos, .015)) && clear(front, p, pos.x(), pos.y(), pos.z())
                && front.players().stream().noneMatch(other -> other != p
                && other.distanceToSqr(pos.x(), pos.y(), pos.z()) < .36)) {
            if (p.serverLevel() != front || p.distanceToSqr(pos.x(), pos.y(), pos.z()) > .001)
                p.teleportTo(front, pos.x(), pos.y(), pos.z(), p.getYRot(), p.getXRot());
        } else {
            var anchor = BlockPos.containing(pos.x(), pos.y(), pos.z());
            var landing = footing(front, p, new Point(anchor.getX(), anchor.getY(), anchor.getZ()));
            if (landing == null) landing = rear(front, p, m);
            if (landing == null) return false;
            p.teleportTo(front, landing.x()+.5, landing.y(), landing.z()+.5, p.getYRot(), p.getXRot());
        }
        if (p.serverLevel() != front) return false;
        Participants.scene(p, false);
        p.setGameMode(GameType.ADVENTURE);
        Participants.resetVitals(p);
        Participants.equip(p, member.kit);
        Participants.capture(p, member);
        roll.complete(p.getUUID());
        return true;
    }

    /** A restored member already owns a life, kit, wounds, orders and command rights. A voluntary
     * withdrawal uses the stashed kit. A reconnect uses the exact campaign checkpoint. */
    boolean restore(ServerLevel front, ServerPlayer p, Match m) {
        if (!m.active() || optedOut(p) || !p.isAlive() || p.isSleeping()
                || p.isPassenger() && !Participants.enrolled(p)) return false;
        String id = Match.id(p);
        var member = m.s.team.get(id);
        boolean returning = member == null;
        if (returning) {
            member = m.s.departed.get(id);
            if (member == null || member.pausedKit == null || m.s.team.size() >= Contract.CAPACITY) return false;
        } else if (!roll.deployed(p.getUUID()) && member.field == null) return false;
        var saved = member.field;
        boolean riding = !returning && m.s.transport.aboard(p);
        if (!returning && saved == null && (member.needsRestore || !Participants.enrolled(p)
                || p.serverLevel() != front)) return false;
        Point fallback = null;
        if (returning || riding || saved != null && !supported(front, p, saved)) {
            if (!returning && !riding) {
                var old = BlockPos.containing(saved.x(), saved.y(), saved.z());
                fallback = footing(front, p, new Point(old.getX(), old.getY(), old.getZ()));
            }
            if (fallback == null) fallback = rear(front, p, m);
            if (fallback == null) return false;
        }
        boolean fresh = !Participants.enrolled(p);
        Participants.preserve(p);
        if (returning) {
            p.teleportTo(front, fallback.x()+.5, fallback.y(), fallback.z()+.5, 0, 0);
            if (p.serverLevel() != front) {
                if (fresh) Participants.leave(p);
                return false;
            }
            p.setGameMode(member.down > 0 || member.respawn > 0 ? GameType.SPECTATOR : GameType.ADVENTURE);
            Participants.unstash(p, member);
            m.s.departed.remove(id);
            m.s.team.put(id, member);
            roster(m, id);
        } else if (saved != null) {
            if (fallback != null) saved = new Participants.FieldState(saved.items(), saved.selected(),
                    saved.health(), saved.food(), fallback.x()+.5, fallback.y(), fallback.z()+.5,
                    saved.yaw(), saved.pitch());
            if (p.serverLevel() != front) p.teleportTo(front, saved.x(), saved.y(), saved.z(), saved.yaw(), saved.pitch());
            if (p.serverLevel() != front) {
                if (fresh) Participants.leave(p);
                return false;
            }
            member.field = saved;
            member.needsRestore = true;
            if (!Participants.reconcile(front, p, member)) return false;
        }
        Participants.scene(p, false);
        if (riding && !m.s.transport.restore(front, p, m)) return false;
        TruceLine.check(front, m, p);
        if (m.s.paused) MatchServer.holdPosition(m, p);
        Participants.capture(p, member);
        roll.complete(p.getUUID());
        return true;
    }

    private static void roster(Match m, String id) {
        if (m.campaign == null) return;
        if (m.campaign.solo() != null && (m.s.team.size() > 1 || !m.campaign.solo().owns(id)))
            m.campaign.solo(null);
        m.campaign.roster(m.s.team.keySet());
        m.campaign.reconnected(id);
    }

    List<Option> options(ServerLevel front, ServerPlayer p, Match m) {
        return offers(front, p, m).stream().map(Offer::option).toList();
    }

    private List<Offer> offers(ServerLevel front, ServerPlayer p, Match m) {
        if (!m.active() || m.s.stalled || m.map == null || m.campaign == null && m.mill == null)
            return Reinforcements.blocked("waiting");
        var id = p.getUUID();
        var contract = roll.existing(id);
        if (contract == null || m.s.team.containsKey(id.toString()) || m.s.departed.containsKey(id.toString())
                || roll.deployed(id) || !ArrivalKits.ready(p)) return Reinforcements.blocked("invalid");
        if (m.s.paused) return Reinforcements.blocked("paused");
        var view = contract.view(id);
        var self = view.member(id).orElseThrow();
        if (self.kit().isEmpty())
            return List.of(new Offer(new Option("", Contract.Result.NEED_KIT.key(), 0, 0, false), null));
        var c = m.campaign;
        int free = Contract.CAPACITY - m.s.team.size();
        int reserve = c == null ? free : c.reserve();
        boolean ranged = "sniper".equals(self.kit()) || "archer".equals(self.kit());
        boolean stocked = c == null || c.kits() > 0 && (!ranged || c.arrows() >= 64);
        var terms = new Terms(id, view.operation(), free, reserve, self.kit(), stocked);
        // Request only the small destination areas. A reader left at the desk should never
        // cause synchronous terrain generation for each refresh of the front line.
        class Survey implements java.util.function.UnaryOperator<Point> {
            boolean loading;
            public Point apply(Point at) {
                if (!ArrivalScene.ready(front, new ConvoyRoute.Point(at.x()+.5, at.y(), at.z()+.5), 4)) {
                    loading = true;
                    return null;
                }
                return ground(front, p, m, at);
            }
        }
        var survey = new Survey();
        var result = Reinforcements.routes(terms, m.map, c, group(front, m), m.s.transport.terrain(), survey);
        return survey.loading && result.getFirst().landing() == null ? Reinforcements.blocked("calculating") : result;
    }

    private static Group group(ServerLevel front, Match m) {
        Group first = null;
        for (var player : front.players()) {
            String id = Match.id(player);
            var member = m.s.team.get(id);
            if (member == null || member.down > 0 || member.respawn > 0 || member.needsRestore
                    || !player.isAlive() || player.isPassenger() || player.isSpectator() || !player.onGround()) continue;
            // Bind to a rendezvous instead of invalidating the offer with each sub-block movement.
            var group = new Group(player.getUUID(), new Point(Math.floorDiv(player.getBlockX(), 4)*4+2,
                    player.getBlockY(), Math.floorDiv(player.getBlockZ(), 4)*4+2));
            if (id.equals(m.s.leader)) return group;
            if (first == null) first = group;
        }
        return first;
    }

    String check(ServerLevel front, ServerPlayer p, Match m, String optionId) {
        var list = offers(front, p, m);
        if (list.getFirst().landing() == null) return list.getFirst().option().key();
        return Reinforcements.select(list, optionId) == null ? PREFIX + "changed" : "";
    }

    /** Server thread, after a fresh signature. The coordinator checkpoints the contract, roster and
     * campaign in one mutation. No second path through Orders.join or Participants.enter. */
    String admit(ServerLevel front, ServerPlayer p, Match m, String optionId) {
        var list = offers(front, p, m);
        if (list.getFirst().landing() == null) return list.getFirst().option().key();
        var offer = Reinforcements.select(list, optionId);
        if (offer == null) return PREFIX + "changed";
        var id = p.getUUID();
        var self = roll.existing(id).view(id).member(id).orElseThrow();
        if (!self.signed()) return PREFIX + "invalid";
        Point point = offer.landing();
        var origin = p.serverLevel();
        var previous = p.position();
        ArrivalKits.clear(p);
        p.teleportTo(front, point.x()+.5, point.y(), point.z()+.5, p.getYRot(), p.getXRot());
        if (p.serverLevel() != front) {
            ArrivalKits.fit(p, self.kit());
            return PREFIX + "unsafe";
        }
        if (m.campaign != null && !m.campaign.admitReinforcement()) {
            p.teleportTo(origin, previous.x, previous.y, previous.z, p.getYRot(), p.getXRot());
            ArrivalKits.fit(p, self.kit());
            return PREFIX + "empty";
        }
        var member = new Match.Member(self.name());
        member.number = ++m.s.nextMember;
        member.kit = self.kit();
        m.s.team.put(id.toString(), member);
        roster(m, id.toString());
        Participants.scene(p, false);
        Participants.resetVitals(p);
        Participants.equip(p, member.kit);
        if (m.campaign != null) Classes.reissue(p, m, member);
        Participants.capture(p, member);
        roll.complete(id);
        return "";
    }

    /** Read the new member's own wing only after the roster has assigned it. */
    static void brief(ServerPlayer player, Campaign campaign) {
        var brief = campaign.arrivalBrief(Match.id(player));
        if (brief == null) return;
        var target = brief.target();
        var opening = campaign.openingBattle();
        boolean yard = opening != null && opening.active();
        Component objective;
        if (yard) objective = Component.translatable("lastbahmut.04.solo.yard");
        else if (target.index() < 0) objective = Component.translatable(PREFIX + "sergeant");
        else {
            var language = TripText.forLanguage(player.clientInformation().language());
            objective = Component.literal(language.destination(target.index()));
        }
        player.sendSystemMessage(Component.translatable(PREFIX + "brief",
                brief.wing(), objective, target.x(), target.z()));
        if (brief.vacancies().isEmpty()) return;
        String phase = yard ? "yard" : campaign.preparationLeft() > 0 ? "preparation" :
                campaign.friendlyAt(target.x(), target.z()) ? "defence" : "assault";
        var duties = Component.empty();
        for (int vacancy : brief.vacancies()) {
            if (!duties.getSiblings().isEmpty()) duties.append(" · ");
            duties.append(Component.translatable("lastbahmut.04.duty." + phase + "." + vacancy));
        }
        player.sendSystemMessage(Component.translatable(PREFIX + "vacancies", duties));
    }

    private static boolean supported(ServerLevel level, ServerPlayer p, Participants.FieldState saved) {
        double x = saved.x(), y = saved.y(), z = saved.z();
        if (!clear(level, p, x, y, z)) return false;
        // A logout half-way through an ordinary jump still has a floor. A collapsed bridge may not.
        return level.getBlockCollisions(p, new AABB(x-.3, y-2, z-.3, x+.3, y+.01, z+.3))
                .iterator().hasNext();
    }

    private static boolean clear(ServerLevel level, ServerPlayer p, double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return false;
        var pos = BlockPos.containing(x, y, z);
        if (!level.getWorldBorder().isWithinBounds(pos) || level.isOutsideBuildHeight(pos)) return false;
        var box = new AABB(x-.3, y, z-.3, x+.3, y+1.8, z+.3);
        return level.noCollision(p, box) && !level.containsAnyLiquid(box);
    }

    private static Point rear(ServerLevel front, ServerPlayer player, Match m) {
        var base = m.campaign == null ? m.map.spawn(true) : m.campaign.reinforcementPoint();
        var landing = ground(front, player, m, base);
        return landing != null || base.equals(m.map.spawn(true)) ? landing :
                ground(front, player, m, m.map.spawn(true));
    }

    /** Relay returns the sector's XZ. Its nominal height can differ from the actual street. */
    private static Point ground(ServerLevel front, ServerPlayer player, Match m, Point at) {
        int x = at.x(), z = at.z();
        if (x < 0 || x >= m.map.width() || z < 0 || z >= m.map.length()) return null;
        int y = m.map.feet(x, z);
        if (m.campaign != null) {
            int floor = m.campaign.navigation().floor(x+.5, y, z+.5);
            if (floor != 0) y = floor;
        }
        return footing(front, player, new Point(x, y, z));
    }

    /** Bound the search to one landing area. Never use a heightmap that can select a rooftop. */
    private static Point footing(ServerLevel level, ServerPlayer p, Point anchor) {
        for (int r = 0; r <= 3; r++) for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
            for (int dy : new int[]{0, -1, 1}) {
                Point spot = anchor.offset(dx, dy, dz);
                var feet = new BlockPos(spot.x(), spot.y(), spot.z());
                var below = feet.below();
                var block = level.getBlockState(below);
                if (!block.isFaceSturdy(level, below, Direction.UP) || block.is(Blocks.MAGMA_BLOCK)
                        || block.is(Blocks.CAMPFIRE) || block.is(Blocks.SOUL_CAMPFIRE)
                        || !level.getFluidState(below).isEmpty() || level.getBlockState(feet).is(Blocks.FIRE)
                        || level.getBlockState(feet).is(Blocks.SOUL_FIRE)) continue;
                if (clear(level, p, spot.x()+.5, spot.y(), spot.z()+.5)
                        && level.players().stream().noneMatch(other -> other != p
                        && other.distanceToSqr(spot.x()+.5, spot.y(), spot.z()+.5) < 1)) return spot;
            }
        }
        return null;
    }
}

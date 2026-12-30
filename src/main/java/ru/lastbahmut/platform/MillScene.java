package ru.lastbahmut.platform;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.evacuation.MillSession;
import ru.lastbahmut.evacuation.MillRunLog;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.MedicalStation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Server-side projection of the two stretcher teams and the optional assault on the freight yard. */
final class MillScene {
    private static final BattleMap MAP = BattleMap.load("mill");
    private static final BattleMap.Point YARD = MAP.point("yard");
    private static final BattleMap.Point WARD = MAP.point("ward");
    private static final BattleMap.Point HOSPITAL = MAP.point("hospital");
    private static final int GATE_Z = YARD.z() + 10;
    private static final long GUARDS = 30001;
    private static final long RAIDERS = 30101;
    private static final int GUARD_COUNT = 6;
    private static final int RAIDER_COUNT = 10;
    private static final int AI_PERIOD = 5;

    /** Only campaign facts belong in saved data. Minecraft entities are rebuilt on demand. */
    static final class State {
        MillRunLog timings = new MillRunLog();
        Map<Long, Fighter> roster = new LinkedHashMap<>();
        List<String> log = new ArrayList<>();
        int contestedTicks;
        int clearTicks;
        boolean occupied;
        boolean repelled;
        boolean announced;
        boolean lastCover = true;
        boolean lastRadio = true;

        void observeGate(MillSession session, boolean attackers, boolean defenders) {
            long now = session.view().tick();
            if (!occupied) {
                contestedTicks = attackers && !defenders ? contestedTicks + AI_PERIOD : 0;
                if (contestedTicks >= 40 && session.closeEntry()) {
                    occupied = true;
                    contestedTicks = 0;
                    note(now, "Прорыв у въезда. Обоз переходит на объезд.");
                }
            } else {
                clearTicks = !attackers && defenders ? clearTicks + AI_PERIOD : 0;
                if (clearTicks >= 100 && session.reopenEntry()) {
                    occupied = false;
                    clearTicks = 0;
                    note(now, "Въезд отбит. Выданные маршруты остаются в силе.");
                }
            }
        }

        void note(long tick, String text) {
            if (log.size() >= 12) log.removeFirst();
            log.add(tick / 20 + " с · " + text);
        }
    }

    private static final class Fighter {
        double x, y, z;
        float health = 20;
        boolean dead;

        Fighter(double x, double z) {
            this.x = x;
            this.y = YARD.y();
            this.z = z;
        }

        void observe(Mob mob) {
            x = mob.getX();
            y = mob.getY();
            z = mob.getZ();
            health = mob.getHealth();
            if (health <= 0) dead = true;
        }
    }

    private final State state;
    private final Map<Long, Mob> units = new LinkedHashMap<>();
    private final List<Arrow> projectiles = new ArrayList<>();
    private final Map<String, Entity> medical = new HashMap<>();
    private final Set<String> visible = new HashSet<>();
    private long clock;
    private boolean radio = true;

    MillScene(State state) {
        this.state = state;
    }

    String event() {
        return state.log.isEmpty() ? "" : state.log.getLast();
    }

    List<String> report(MillSession session) { return state.timings.report(session); }
    List<String> journal() { return state.timings.entries(); }

    void killed(long id) {
        Fighter fighter = state.roster.get(id);
        if (fighter == null || fighter.dead) return;
        fighter.dead = true;
        fighter.health = 0;
        if (radio) state.note(clock, isGuard(id) ? "Прикрытие потеряло бойца." : "Боец противника выбыл.");
    }

    void clear() {
        state.timings.pause();
        observeUnits();
        units.values().forEach(Entity::discard);
        units.clear();
        projectiles.forEach(Entity::discard);
        projectiles.clear();
        medical.values().forEach(Entity::discard);
        medical.clear();
    }

    void freeze() {
        state.timings.pause();
        for (Mob mob : units.values()) {
            mob.getNavigation().stop();
            mob.setNoAi(true);
            mob.setDeltaMovement(Vec3.ZERO);
        }
    }

    private void observeUnits() {
        units.forEach((id, actor) -> {
            Fighter fighter = state.roster.get(id);
            if (!fighter.dead && !actor.isRemoved()) fighter.observe(actor);
        });
    }

    void update(ServerLevel level, MillSession session, boolean combat) {
        var view = session.view();
        clock = view.tick();
        radio = view.radio();
        observeUnits();
        if (state.lastRadio != radio) {
            state.lastRadio = radio;
            state.note(clock, radio ? "Связь с прикрытием восстановлена." : "Сержанты исполняют последний приказ.");
        }
        if (state.lastCover != view.cover()) {
            state.lastCover = view.cover();
            if (radio) state.note(clock, state.lastCover ? "Отряды возвращаются на рубеж." : "Прикрытие уходит к западной дороге.");
        }
        if (clock % 2 == 0) stretchers(level, session, view);
        if (clock % AI_PERIOD == 0) {
            projectiles.removeIf(Entity::isRemoved);
            if (state.roster.isEmpty()) muster(combat);
            deploy(level, view, combat);
            if (combat) checkRoad(level, session);
            for (var entry : units.entrySet()) {
                if (!entry.getValue().isAlive()) continue;
                act(level, view, entry.getKey(), entry.getValue(), combat);
            }
        }
        state.timings.observe(session, System.nanoTime());
    }

    private static boolean isGuard(long id) { return id < RAIDERS; }

    private static boolean near(ServerLevel level, double x, double z) {
        if (!level.isPositionEntityTicking(BlockPos.containing(x, YARD.y(), z))) return false;
        for (ServerPlayer viewer : level.players()) {
            double dx = viewer.getX() - x, dz = viewer.getZ() - z;
            if (dx * dx + dz * dz < 88 * 88) return true;
        }
        return false;
    }

    private void muster(boolean combat) {
        var bunker = MAP.point("bunker");
        for (int i = 0; i < GUARD_COUNT; i++) {
            // One squad uses the bunker's west firing slits. The other holds the road itself.
            Fighter fighter = i < 3 ? new Fighter(bunker.x() - 4.5, bunker.z() + .5 + (i - 1) * 1.5)
                    : new Fighter(YARD.x() + .5 + (i - 4) * 2, GATE_Z + 2.5);
            state.roster.put(GUARDS + i, fighter);
        }
        if (combat) {
            var camp = MAP.point("camp");
            for (int i = 0; i < RAIDER_COUNT; i++)
                state.roster.put(RAIDERS + i, new Fighter(YARD.x() - 3.5 + (i % 5) * 2,
                        camp.z() + .5 + (i / 5) * 4));
        }
    }

    private void deploy(ServerLevel level, MillSession.View view, boolean combat) {
        for (var entry : state.roster.entrySet()) {
            long id = entry.getKey();
            var fighter = entry.getValue();
            boolean guard = isGuard(id);
            if (!guard && !combat) continue;
            Mob actor = units.get(id);
            if (fighter.dead || !near(level, fighter.x, fighter.z)) {
                if (actor != null) actor.discard();
                units.remove(id);
                continue;
            }
            if (actor != null && !actor.isRemoved()) continue;
            Mob fresh = spawn(level, id, fighter, view.mobs());
            if (fresh != null) units.put(id, fresh);
        }
    }

    private static boolean shoots(long id) { return id == GUARDS || id == GUARDS + 1 || id == RAIDERS + 4; }

    private Mob spawn(ServerLevel level, long id, Fighter fighter, boolean evacuatingMobs) {
        boolean guard = isGuard(id);
        boolean undead = guard == evacuatingMobs;
        Mob actor = undead ? EntityType.HUSK.create(level) : EntityType.VINDICATOR.create(level);
        if (actor == null) return null;
        actor.addTag(Actors.ACTOR);
        actor.addTag(guard ? Actors.ALLY : Actors.ENEMY);
        actor.getPersistentData().putLong("lbUnit", id);
        actor.setPersistenceRequired();
        actor.setCanPickUpLoot(false);
        actor.goalSelector.removeAllGoals(g -> true);
        actor.targetSelector.removeAllGoals(g -> true);
        actor.goalSelector.addGoal(0, new FloatGoal(actor));
        actor.setHealth(fighter.health);
        actor.setItemSlot(EquipmentSlot.HEAD, new ItemStack(guard ? Items.IRON_HELMET : Items.CHAINMAIL_HELMET));
        actor.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(shoots(id) ? Items.BOW : guard ? Items.IRON_AXE : Items.STONE_SWORD));
        actor.setCustomName(Component.literal(guard ? id < GUARDS + 3 ? "§bА · Бункер" : "§bБ · Заслон" : "§cРейд")
                .withStyle(s->s.withInsertion(guard ? "lb.uniform.guard" : "lb.uniform.line")));
        actor.setCustomNameVisible(guard);
        actor.moveTo(fighter.x, fighter.y, fighter.z, guard ? 0 : 180, 0);
        if (!level.noCollision(actor)) {
            boolean free = false;
            for (int r = 1; r <= 2 && !free; r++) {
                for (int dx = -r; dx <= r && !free; dx++) for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    if (!level.isPositionEntityTicking(BlockPos.containing(fighter.x + dx, fighter.y, fighter.z + dz))) continue;
                    actor.moveTo(fighter.x + dx, fighter.y, fighter.z + dz);
                    if (level.noCollision(actor)) { free = true; break; }
                }
            }
            if (!free) return null;
        }
        return level.addFreshEntity(actor) ? actor : null;
    }

    private static boolean viable(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && !player.isCreative();
    }

    private void act(ServerLevel level, MillSession.View view, long id, Mob actor, boolean combat) {
        actor.setNoAi(false);
        boolean guard = isGuard(id);
        boolean retreating = guard ? !view.cover() : state.repelled;
        boolean shooter = shoots(id);
        LivingEntity target = null;
        double range = shooter ? 23 : guard ? 10 : 9;
        double best = range * range;
        if (combat && !retreating) {
            for (var entry : units.entrySet()) {
                var other = entry.getValue();
                if (isGuard(entry.getKey()) == guard || !other.isAlive()) continue;
                double d = actor.distanceToSqr(other);
                if (d < best && actor.hasLineOfSight(other)) { best = d; target = other; }
            }
            if (!guard) for (ServerPlayer player : level.players()) {
                double d = actor.distanceToSqr(player);
                if (viable(player) && d < best && actor.hasLineOfSight(player)) { best = d; target = player; }
            }
        }
        actor.setAggressive(target != null);
        if (target != null && (best < 5 || shooter)) {
            actor.getNavigation().stop();
            actor.getLookControl().setLookAt(target, 45, 45);
            if ((clock / AI_PERIOD + id) % (shooter ? 8 : 4) != 0) return;
            actor.swing(InteractionHand.MAIN_HAND);
            if (!shooter || best < 4) {
                target.hurt(level.damageSources().mobAttack(actor), guard ? 4 : 3);
            } else {
                Arrow arrow = new Arrow(level, actor, new ItemStack(Items.ARROW), actor.getMainHandItem());
                arrow.pickup = AbstractArrow.Pickup.DISALLOWED;
                arrow.addTag(Actors.ACTOR);
                arrow.shoot(target.getX() - actor.getX(), target.getEyeY() - arrow.getY() + Math.sqrt(best) * .12,
                        target.getZ() - actor.getZ(), 1.6f, 3f);
                if (level.addFreshEntity(arrow)) projectiles.add(arrow);
            }
            return;
        }
        if (!actor.getNavigation().isDone() && (clock / AI_PERIOD + id) % 4 != 0) return;
        if (target != null) {
            actor.getNavigation().moveTo(target, 1.06);
            return;
        }
        if (guard) {
            if (retreating) {
                walk(level, actor, YARD.x() - 28 - (id - GUARDS) * 2, YARD.z() + .5);
            } else if (id < GUARDS + 3) {
                var bunker = MAP.point("bunker");
                walk(level, actor, bunker.x() - 4.5, bunker.z() + .5 + (id - GUARDS - 1) * 1.5);
            } else walk(level, actor, YARD.x() + .5 + (id - GUARDS - 4) * 2, GATE_Z + 2.5);
        } else {
            var camp = MAP.point("camp");
            int wave = (int) (id - RAIDERS);
            if (retreating || clock < (wave < 5 ? 3 : 11) * 20L) {
                walk(level, actor, YARD.x() - 3.5 + (wave % 5) * 2, camp.z() + .5 + (wave / 5) * 4);
            } else walk(level, actor, YARD.x() - 1.5 + wave % 5, GATE_Z + .5 + wave / 5);
        }
    }

    private static void walk(ServerLevel level, Mob actor, double x, double z) {
        double dx = x - actor.getX(), dz = z - actor.getZ();
        double distance = Math.hypot(dx, dz);
        if (distance < 1.2) {
            actor.getNavigation().stop();
            return;
        }
        double step = Math.min(1, 13 / distance);
        double tx = actor.getX() + dx * step, tz = actor.getZ() + dz * step;
        if (level.isPositionEntityTicking(BlockPos.containing(tx, YARD.y(), tz)))
            actor.getNavigation().moveTo(tx, YARD.y(), tz, 1.0);
    }

    private static boolean atGate(Entity entity) {
        return entity.distanceToSqr(YARD.x() + .5, YARD.y(), GATE_Z + .5) <= 25;
    }

    private void checkRoad(ServerLevel level, MillSession session) {
        if (!near(level, YARD.x(), GATE_Z)) return;
        if (clock >= 60 && !state.announced && radio) {
            state.announced = true;
            state.note(clock, "Рейд со стороны лагеря. Удерживайте въезд на мост.");
        }
        long losses = state.roster.entrySet().stream().filter(e -> !isGuard(e.getKey()) && e.getValue().dead).count();
        if (losses >= 6 && !state.repelled) {
            state.repelled = true;
            if (radio) state.note(clock, "Рейд отходит к лагерю.");
        }
        boolean attackers = false;
        boolean defenders = level.players().stream().anyMatch(p -> viable(p) && atGate(p));
        for (var entry : units.entrySet()) {
            if (!entry.getValue().isAlive() || !atGate(entry.getValue())) continue;
            if (isGuard(entry.getKey())) defenders = true;
            else attackers = true;
        }
        state.observeGate(session, attackers, defenders);
    }

    private record Spot(double x, double z) {
        Spot blend(Spot other, double amount) {
            double t = Math.clamp(amount, 0, 1);
            return new Spot(x + (other.x - x) * t, z + (other.z - z) * t);
        }
    }

    private static Spot ground(int side, int number) {
        return new Spot(YARD.x() + .5 + side * 6, YARD.z() - 3.5 + number * 3);
    }

    private static Spot bed(int side, int number) {
        return new Spot(HOSPITAL.x() + .5 + side * 5.5, HOSPITAL.z() - 3.5 + number * 4);
    }

    private static Spot unloadingPath(int side, int number, double progress) {
        Spot start = new Spot(WARD.x() + .5 + side * 2.0, WARD.z() + .5);
        Spot door = new Spot(HOSPITAL.x() + .5 + side * .45, HOSPITAL.z() - 9);
        Spot end = bed(side, number);
        Spot aisle = new Spot(door.x(), end.z());
        if (progress < .54) return start.blend(door, progress / .54);
        if (progress < .82) return door.blend(aisle, (progress - .54) / .28);
        return aisle.blend(end, (progress - .82) / .18);
    }

    private void stretchers(ServerLevel level, MillSession session, MillSession.View view) {
        visible.clear();
        boolean yardVisible = near(level, YARD.x(), YARD.z());
        boolean hospitalVisible = near(level, WARD.x(), WARD.z());
        if (yardVisible || hospitalVisible) {
            for (var patient : session.patients()) {
                String id = patient.id();
                String wagon = id.substring(0, 1);
                int number = id.charAt(1) - '0';
                int side = wagon.equals("A") ? -1 : 1;
                var handling = session.handling(wagon);
                if (handling != null && id.equals(handling.patient())) {
                    if (handling.unloading() && hospitalVisible) {
                        var pos = unloadingPath(side, number, handling.progress());
                        stretcher(level, view, id, pos, .83);
                        crew(level, view, "ward" + wagon, pos, handling.progress() < .54 ? 90 : 0,
                                handling.progress() >= .54 && handling.progress() < .82);
                    } else if (!handling.unloading() && yardVisible) {
                        var start = ground(side, number);
                        var pad = new Spot(YARD.x() + .5 + side * 2.0, YARD.z() + .5);
                        var fraction = Math.clamp((handling.progress() - .28) / .72, 0, 1);
                        var pos = start.blend(pad, fraction);
                        double lift = Math.min(1, fraction * 10) * .75;
                        stretcher(level, view, id, pos, .08 + lift);
                        var bearers = handling.progress() < .28 ? pad.blend(start, handling.progress() / .28) : pos;
                        crew(level, view, "yard" + wagon, bearers, 90 * (handling.progress() < .28 ? -side : side), false);
                    }
                } else if (patient.state() == MedicalStation.State.STABLE && yardVisible) {
                    stretcher(level, view, id, ground(side, number), .08);
                } else if (patient.state() == MedicalStation.State.TREATMENT && hospitalVisible) {
                    var pos = bed(side, number);
                    patient(level, view, id, pos, .72);
                    if (clock - patient.admittedAt() < 2)
                        level.sendParticles(ParticleTypes.HEART, pos.x(), HOSPITAL.y() + 1.6, pos.z(), 3, .25, .1, .2, .01);
                }
            }
        }
        medical.entrySet().removeIf(entry -> {
            if (visible.contains(entry.getKey()) && entry.getValue().isAlive()) return false;
            entry.getValue().discard();
            return true;
        });
    }

    private void stretcher(ServerLevel level, MillSession.View view, String id, Spot spot, double height) {
        double y = YARD.y() + height;
        var board = prop(level, "bed" + id, spot, y, EntityType.BLOCK_DISPLAY, false);
        if (board != null) board.moveTo(spot.x - 1.03, y, spot.z - .43);
        patient(level, view, id, spot, height + .33);
    }

    private void patient(ServerLevel level, MillSession.View view, String id, Spot spot, double height) {
        double y = YARD.y() + height;
        var patient = prop(level, "patient" + id, spot, y, view.mobs() ? EntityType.HUSK : EntityType.VILLAGER, false);
        if (patient != null) {
            patient.setPose(Pose.SLEEPING);
            patient.moveTo(spot.x + .86, y, spot.z, 0, 0);
            patient.setYBodyRot(0);
            patient.setYHeadRot(0);
        }
    }

    private void crew(ServerLevel level, MillSession.View view, String key, Spot spot, float yaw, boolean aisle) {
        for (int s : new int[]{-1, 1}) {
            var pos = new Spot(spot.x + (aisle ? 0 : s * 1.18), spot.z + (aisle ? s * .9 : 0));
            var porter = prop(level, key + s, pos, YARD.y(), view.mobs() ? EntityType.HUSK : EntityType.VILLAGER, true);
            if (porter != null) {
                porter.moveTo(pos.x, YARD.y(), pos.z, yaw, 0);
                porter.setYHeadRot(yaw);
                porter.setYBodyRot(yaw);
            }
        }
    }

    private Entity prop(ServerLevel level, String key, Spot spot, double y, EntityType<?> type, boolean medic) {
        if (!level.isPositionEntityTicking(BlockPos.containing(spot.x, y, spot.z))) return null;
        visible.add(key);
        Entity previous = medical.get(key);
        if (previous != null && previous.isAlive()) return previous;
        Entity actor = type.create(level);
        if (actor == null) return null;
        if (actor instanceof Mob mob) {
            mob.setPersistenceRequired();
            mob.setNoAi(true);
            mob.setSilent(true);
            mob.setCanPickUpLoot(false);
            if (medic) {
                if (mob instanceof Villager villager)
                    villager.setVillagerData(villager.getVillagerData().setProfession(VillagerProfession.LIBRARIAN));
                mob.setCustomName(Component.literal("§a✚ Санитар"));
                mob.setCustomNameVisible(true);
                mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.WHITE_WOOL));
            }
        } else {
            var tag = actor.saveWithoutId(new CompoundTag());
            tag.put("block_state", NbtUtils.writeBlockState(Blocks.WHITE_WOOL.defaultBlockState()));
            tag.putInt("teleport_duration", 2);
            var matrix = new ListTag();
            for (float v : new float[]{2.06f,0,0,0, 0,.13f,0,0, 0,0,.86f,0, 0,0,0,1}) matrix.add(FloatTag.valueOf(v));
            tag.put("transformation", matrix);
            actor.load(tag);
        }
        actor.addTag(Actors.ACTOR);
        actor.addTag(Actors.ALLY);
        actor.noPhysics = true;
        actor.setNoGravity(true);
        actor.setInvulnerable(true);
        actor.moveTo(spot.x, y, spot.z);
        if (!level.addFreshEntity(actor)) return null;
        medical.put(key, actor);
        return actor;
    }
}

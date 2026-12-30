package ru.lastbahmut.platform;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.evacuation.MillSession;
import java.util.*;

/** World actors are replaceable views. Re-entering a chunk must not replay old damage or spawn a second squad. */
final class Actors {
    static final String ACTOR = "lb.actor", ALLY = "lb.ally", ENEMY = "lb.enemy";
    private final Map<Long, Mob> soldiers = new HashMap<>();
    private final Map<String, Entity> props = new HashMap<>();
    private final Map<String, Integer> flags = new HashMap<>();

    List<Campaign.Presence> presence() {
        List<Campaign.Presence> result = new ArrayList<>();
        soldiers.forEach((id, mob) -> {
            if (mob.isAlive()) result.add(new Campaign.Presence(id, mob.getX(), mob.getZ(), mob.getHealth()));
        });
        return result;
    }

    void clear() {
        soldiers.values().forEach(Entity::discard);
        soldiers.clear();
        props.values().forEach(Entity::discard);
        props.clear();
    }
    void freeze() {
        soldiers.values().forEach(m -> { m.getNavigation().stop(); m.setNoAi(true); });
    }
    private static boolean near(List<ServerPlayer> players, double x, double z, int range) {
        for (var p : players) if (Math.pow(p.getX()-x, 2) + Math.pow(p.getZ()-z, 2) < range*range) return true;
        return false;
    }

    void update(ServerLevel level, Match m, List<ServerPlayer> players) {
        long now = m.time();
        if (m.mill != null) {
            if (now % 2 == 0) wagons(level, m.mill.view(), players);
            return;
        }
        if (now % 10 != 0) return;
        shipments(level,m.campaign,players);
        var units = m.campaign.units();
        Set<Long> live = new HashSet<>();
        for (Campaign.Unit u : units) {
            var old = soldiers.get(u.id());
            if (!near(players,u.x(),u.z(), old == null ? 90 : 108) ||
                !level.hasChunkAt(BlockPos.containing(u.x(),64,u.z()))) continue;
            live.add(u.id());
            if (old == null || !old.isAlive()) {
                var spawned = soldier(level,u);
                if (spawned != null) soldiers.put(u.id(),spawned);
            }
        }
        soldiers.entrySet().removeIf(entry -> {
            if (live.contains(entry.getKey()) && entry.getValue().isAlive()) return false;
            entry.getValue().discard();
            return true;
        });
        for (Campaign.Unit unit : units) {
            var mob = soldiers.get(unit.id());
            if (mob != null) act(level, mob, unit, players, now, m.campaign);
        }
        for (var obj : m.campaign.objectives()) {
            int side = obj.owner().equals("human") ? 1 : obj.owner().equals("mob") ? 2 : 0;
            if (obj.magnet()) {
                if (obj.disabled() && flags.putIfAbsent(obj.id(), -1) == null) {
                    var p = m.map.point(obj.id());
                    level.setBlockAndUpdate(new BlockPos(p.x(),p.y(),p.z()),Blocks.CRYING_OBSIDIAN.defaultBlockState());
                }
            } else if (!Objects.equals(flags.put(obj.id(),side),side))
                ru.lastbahmut.platform.map.MapBuilder.setFlag(level, m.map.point(obj.id()), side);
        }
    }

    private Mob soldier(ServerLevel level, Campaign.Unit u) {
        Mob mob = u.human() ? EntityType.VINDICATOR.create(level) :
                u.role().equals("archer") ? EntityType.SKELETON.create(level) : EntityType.ZOMBIE.create(level);
        if (mob == null) return null;
        mob.addTag(ACTOR);
        mob.addTag(u.human() ? ALLY : ENEMY);
        mob.getPersistentData().putLong("lbUnit",u.id());
        mob.setPersistenceRequired();
        mob.setCanPickUpLoot(false);
        mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(u.human() ? Items.IRON_HELMET : Items.CHAINMAIL_HELMET));
        mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(switch (u.role()) {
            case "archer" -> Items.BOW;
            case "heavy" -> Items.IRON_AXE;
            default -> Items.STONE_SWORD;
        }));
        if (u.role().equals("heavy")) mob.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.IRON_CHESTPLATE));
        mob.goalSelector.removeAllGoals(g -> true);
        mob.targetSelector.removeAllGoals(g -> true);
        mob.goalSelector.addGoal(0, new FloatGoal(mob));
        mob.setCustomName(Component.literal((u.human() ? "§b" : "§c") + "◆ " + u.squad()));
        mob.setCustomNameVisible(u.human());
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
        mob.setHealth((float)u.health());
        mob.moveTo(u.x(),64,u.z(), u.human() ? 0 : 180, 0);
        if (!level.noCollision(mob)) {
            boolean found = false;
            for (int dy : new int[]{1,-1,-2,2}) {
                mob.moveTo(u.x(),64+dy,u.z());
                if (level.noCollision(mob)) { found = true; break; }
            }
            if (!found) return null;
        }
        return level.addFreshEntity(mob) ? mob : null;
    }
    private void act(ServerLevel level, Mob mob, Campaign.Unit u, List<ServerPlayer> players, long tick, Campaign c) {
        mob.setNoAi(false);
        LivingEntity target = null;
        double best = 24 * 24;
        if (c.preparationLeft()==0 && !u.human()) for (ServerPlayer p : players) {
            double dist = mob.distanceToSqr(p);
            if (!p.isSpectator() && p.isAlive() && dist < best && mob.hasLineOfSight(p)) {
                target = p;
                best = dist;
            }
        }
        if (c.preparationLeft()==0) for (var other : soldiers.values()) {
            if (!other.isAlive() || other.getTags().contains(ALLY) == u.human()) continue;
            double dist = mob.distanceToSqr(other);
            if (dist < best && mob.hasLineOfSight(other)) { best = dist; target = other; }
        }
        boolean archer = u.role().equals("archer") && c.armed(u.id());
        if (target != null && (best < 5 || archer)) {
            mob.getNavigation().stop();
            mob.getLookControl().setLookAt(target, 45, 45);
            if ((tick / 10 + u.id()) % (archer ? 4 : 2) != 0) return;
            mob.swing(InteractionHand.MAIN_HAND);
            if (!archer) {
                target.hurt(level.damageSources().mobAttack(mob), u.role().equals("heavy") ? 5 : 3);
            } else {
                if (!c.shoot(u.id())) return;
                Arrow arrow = new Arrow(level, mob, new ItemStack(Items.ARROW), mob.getMainHandItem());
                arrow.pickup = AbstractArrow.Pickup.DISALLOWED;
                arrow.shoot(target.getX()-mob.getX(), target.getEyeY()-arrow.getY()+Math.sqrt(best)*0.12,
                        target.getZ()-mob.getZ(),1.6f,3.0f);
                level.addFreshEntity(arrow);
            }
        } else if (target != null) mob.getNavigation().moveTo(target, 1.05);
        else if (mob.getNavigation().isDone() || (tick/10+u.id())%4 == 0) {
            double dx = u.targetX()-mob.getX(), dz = u.targetZ()-mob.getZ();
            double len = Math.hypot(dx,dz);
            if (len < 1.2) mob.getNavigation().stop();
            else mob.getNavigation().moveTo(mob.getX()+dx*Math.min(1,14/len),64,
                    mob.getZ()+dz*Math.min(1,14/len),0.94);
        }
    }

    private void shipments(ServerLevel level, Campaign campaign, List<ServerPlayer> players) {
        Set<String> seen = new HashSet<>();
        for (var convoy : campaign.convoys()) {
            double x=convoy.x(), z=convoy.z();
            if (!near(players,x,z,96) || !level.hasChunkAt(BlockPos.containing(x,64,z))) continue;
            String key="cargo-"+convoy.id();
            seen.add(key);
            Entity pack=props.get(key);
            if (pack==null || !pack.isAlive()) {
                var mule=EntityType.MULE.create(level);
                if (mule==null) continue;
                mule.addTag(ACTOR);
                mule.addTag(convoy.human()?ALLY:ENEMY);
                mule.getPersistentData().putLong("lbConvoy",convoy.id());
                mule.setNoAi(true);
                mule.setPersistenceRequired();
                mule.setChest(true);
                mule.setCustomNameVisible(true);
                mule.setCustomName(Component.literal((convoy.human()?"§b":"§c")+"Обоз · "+convoy.boxes()+" ящ."));
                mule.moveTo(x,64,z);
                if (!level.addFreshEntity(mule)) continue;
                pack=mule;
                props.put(key,pack);
            }
            pack.moveTo(x,64,z);
        }
        props.entrySet().removeIf(entry -> {
            if (seen.contains(entry.getKey())) return false;
            entry.getValue().discard();
            return true;
        });
    }

    private void wagons(ServerLevel level, MillSession.View view, List<ServerPlayer> players) {
        Set<String> seen = new HashSet<>();
        for (var w : view.wagons()) {
            if (!near(players,w.x(),w.z(),100) || !level.hasChunkAt(BlockPos.containing(w.x(),64,w.z()))) continue;
            double offset = w.id().equals("A") ? -1.35 : 1.35;
            boolean horizontal = w.detour() && w.x() > 44 && w.x() < 224;
            double x = w.x()+0.5+(horizontal ? 0 : offset), z = w.z()+0.5+(horizontal ? offset : 0);
            double dx = !horizontal ? 0 : w.z() < 200 ? -1 : 1;
            double dz = horizontal ? 0 : w.state().equals("RETURNING") ? -1 : 1;
            for (int i = -1; i <= 1; i++) {
                String key = w.id()+i;
                seen.add(key);
                Entity e = props.get(key);
                if (e == null || !e.isAlive()) {
                    if (i == 1) {
                        var horse = EntityType.HORSE.create(level);
                        if (horse == null) continue;
                        horse.setNoAi(true);
                        horse.setPersistenceRequired();
                        e = horse;
                    } else {
                        var display = EntityType.BLOCK_DISPLAY.create(level);
                        if (display == null) continue;
                        CompoundTag tag = display.saveWithoutId(new CompoundTag());
                        tag.put("block_state",NbtUtils.writeBlockState((i == -1 ? Blocks.BARREL : Blocks.SPRUCE_PLANKS).defaultBlockState()));
                        tag.putInt("teleport_duration",2);
                        display.load(tag);
                        e = display;
                    }
                    e.setInvulnerable(true);
                    e.setNoGravity(true);
                    e.addTag(ACTOR);
                    e.moveTo(x,64,z);
                    if (level.addFreshEntity(e)) props.put(key,e);
                }
                if (i == 1) {
                    e.moveTo(x+dx*1.35,64,z+dz*1.35,(float)Math.toDegrees(Math.atan2(-dx,dz)),0);
                    e.setCustomNameVisible(true);
                    e.setCustomName(Component.literal("§6"+w.id()+"  §f"+w.patients()+" ран.  "+w.boxes()+" ящ."+(w.gun() ? "  ⚒" : "")));
                } else e.moveTo(x-0.5+dx*i,64.22,z-0.5+dz*i);
            }
        }
        props.entrySet().removeIf(entry -> {
            if (seen.contains(entry.getKey())) return false;
            entry.getValue().discard();
            return true;
        });
    }
}

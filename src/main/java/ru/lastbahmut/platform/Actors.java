package ru.lastbahmut.platform;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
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
import net.minecraft.world.entity.raid.Raider;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.simulation.Navigation;
import java.util.*;

/** World actors are replaceable views. Re-entering a chunk must not replay old damage or spawn a second squad. */
final class Actors {
    static final String ACTOR = "lb.actor", ALLY = "lb.ally", ENEMY = "lb.enemy";
    static final String GENERAL = "lb.general", OFFICER = "lb.officer";
    private final Map<Long, Mob> soldiers = new HashMap<>();
    // Membership and orders are refreshed twice a second. Spread expensive LOS and path
    // searches over that same interval, leaving attack cooldowns on the campaign clock.
    private static final int THINK_PERIOD = 10;
    private final List<List<Campaign.Unit>> turns = new ArrayList<>(THINK_PERIOD);

    Actors() {
        for (int i=0;i<THINK_PERIOD;i++) turns.add(new ArrayList<>());
    }

    private final Map<String, Entity> props = new HashMap<>();
    private final Map<String, Integer> flags = new HashMap<>();
    private final WagonModels carts = new WagonModels();
    private ServerLevel activeLevel;
    private final Navigation.Probe survey=this::column;

    /** Sample only loaded cells on the next step. A missing chunk uses the deterministic map plan. */
    private int column(int x,int z) {
        var level=activeLevel;
        if (level==null) return -1;
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if (chunk==null) return -1;
        int mask=0;
        var pos=new BlockPos.MutableBlockPos();
        for (int i=0;i<6;i++) {
            pos.set(x,61+i,z);
            var state=chunk.getBlockState(pos);
            if (state.isAir() || state.is(BlockTags.CLIMBABLE)) continue;
            var shape=state.getCollisionShape(level,pos);
            if (shape.isEmpty() || shape.max(Direction.Axis.Y)<=.125) continue;
            mask|=1<<i;
            if (i<3 && shape.max(Direction.Axis.Y)>=.5) mask|=1<<(i+6);
        }
        return mask;
    }

    boolean canSee(long from,long to) {
        var a=soldiers.get(from);
        var b=soldiers.get(to);
        return a==null || b==null || a.hasLineOfSight(b);
    }

    boolean canSeePlayer(long from,String id) {
        var a=soldiers.get(from);
        if (a==null) return true;
        var p=a.level().getPlayerByUUID(UUID.fromString(id));
        return p!=null && !p.isSpectator() && p.isAlive() && a.hasLineOfSight(p);
    }

    List<Campaign.Presence> presence() {
        List<Campaign.Presence> result = new ArrayList<>();
        soldiers.forEach((id, mob) -> {
            if (mob.isAlive()) result.add(new Campaign.Presence(id, mob.getX(), mob.getZ(), mob.getHealth()));
        });
        return result;
    }

    void clear() {
        activeLevel=null;
        carts.clear();
        soldiers.values().forEach(Entity::discard);
        soldiers.clear();
        turns.forEach(List::clear);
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
    private static boolean loaded(ServerLevel level,double x,double z) {
        return level.getChunkSource().getChunkNow((int)Math.floor(x/16),(int)Math.floor(z/16)) != null;
    }

    void update(ServerLevel level, Match m, List<ServerPlayer> players) {
        long now = m.time();
        if (m.mill != null) {
            if (now % 2 == 0) carts.update(level, m.mill.view(), players);
            return;
        }
        int phase=(int)(now % THINK_PERIOD);
        if (phase==0) refresh(level,m,players);
        for (var unit : turns.get(phase)) {
            var mob=soldiers.get(unit.id());
            if (mob!=null && mob.isAlive()) act(level,mob,unit,players,now,m.campaign);
        }
    }

    private void refresh(ServerLevel level, Match m, List<ServerPlayer> players) {
        turns.forEach(List::clear);
        activeLevel=level;
        m.campaign.navigation().probe(survey);
        shipments(level,m.campaign,players);
        var units = m.campaign.units();
        Set<Long> live = new HashSet<>();
        for (Campaign.Unit u : units) {
            var old = soldiers.get(u.id());
            if (!near(players,u.x(),u.z(), old == null ? 90 : 108) || !loaded(level,u.x(),u.z())) continue;
            live.add(u.id());
            if (old == null || !old.isAlive()) {
                var spawned = soldier(level,u,m.campaign.navigation());
                if (spawned != null) soldiers.put(u.id(),spawned);
            }
            Mob actor = soldiers.get(u.id());
            if (actor == null) continue;
            rank(actor,u,m.campaign);
            if (m.campaign.healed(u.id())) actor.setHealth((float)u.health());
        }
        soldiers.entrySet().removeIf(entry -> {
            if (live.contains(entry.getKey()) && entry.getValue().isAlive()) return false;
            entry.getValue().discard();
            return true;
        });
        for (Campaign.Unit unit : units) {
            if (soldiers.containsKey(unit.id())) turns.get(Math.floorMod(unit.id(),THINK_PERIOD)).add(unit);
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

    private static void rank(Mob mob,Campaign.Unit u,Campaign campaign) {
        if (u.human()) return;
        if (campaign.isGeneral(u.id()) && !mob.getTags().contains(GENERAL)) {
            mob.removeTag(OFFICER);
            mob.addTag(GENERAL);
            mob.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.GOLDEN_HELMET));
            mob.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.GOLDEN_CHESTPLATE));
            mob.setCustomName(Component.literal("§6★ Генерал • " + u.squad())
                    .withStyle(s->s.withInsertion("lb.uniform.general")));
        } else if (campaign.isOfficer(u.id()) && !mob.getTags().contains(OFFICER)) {
            mob.addTag(OFFICER);
            mob.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.IRON_HELMET));
            mob.setCustomName(Component.literal("§c✦ Офицер • " + u.squad())
                    .withStyle(s->s.withInsertion("lb.uniform.officer")));
        }
    }

    private Mob soldier(ServerLevel level, Campaign.Unit u, Navigation nav) {
        if (!nav.canProject(u.role(),u.x(),u.z())) return null;
        Mob mob = u.human() ? EntityType.VINDICATOR.create(level) : switch (u.role()) {
            case "archer" -> EntityType.SKELETON.create(level);
            case "pillager", "gunner" -> EntityType.PILLAGER.create(level);
            case "heavy", "vindicator" -> EntityType.VINDICATOR.create(level);
            case "spider" -> EntityType.SPIDER.create(level);
            case "sapper" -> EntityType.CREEPER.create(level);
            case "witch" -> EntityType.WITCH.create(level);
            case "ravager" -> EntityType.RAVAGER.create(level);
            default -> EntityType.ZOMBIE.create(level);
        };
        if (mob == null) return null;
        if (mob instanceof Raider raider) raider.setCanJoinRaid(false);
        mob.addTag(ACTOR);
        mob.addTag(u.human() ? ALLY : ENEMY);
        mob.getPersistentData().putLong("lbUnit",u.id());
        mob.setPersistenceRequired();
        mob.setCanPickUpLoot(false);
        mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(u.human() ? Items.IRON_HELMET : Items.CHAINMAIL_HELMET));
        mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(switch (u.role()) {
            case "archer" -> Items.BOW;
            case "pillager" -> Items.CROSSBOW;
            case "heavy", "vindicator" -> Items.IRON_AXE;
            case "gunner" -> Items.SPYGLASS;
            case "witch" -> Items.POTION;
            case "sapper","spider","ravager" -> Items.AIR;
            default -> Items.STONE_SWORD;
        }));
        if (u.role().equals("heavy")) {
            mob.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.IRON_CHESTPLATE));
            mob.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.SHIELD));
        }
        for (var slot : EquipmentSlot.values()) mob.setDropChance(slot,0f);
        mob.goalSelector.removeAllGoals(g -> true);
        mob.targetSelector.removeAllGoals(g -> true);
        mob.goalSelector.addGoal(0, new FloatGoal(mob));
        var title=Component.literal((u.human() ? "§b" : "§c") + "◆ " + u.squad());
        title.withStyle(s->s.withInsertion(u.human() ? "lb.uniform.guard" : "lb.uniform.line"));
        mob.setCustomName(title);
        mob.setCustomNameVisible(u.human());
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
        mob.setHealth((float)u.health());
        double y=nav.floor(u.x(),u.z());
        var at=BlockPos.containing(u.x(),y,u.z());
        var carpet=level.getBlockState(at).getCollisionShape(level,at);
        if (!carpet.isEmpty() && carpet.max(Direction.Axis.Y)<=.125) y+=carpet.max(Direction.Axis.Y);
        mob.moveTo(u.x(),y,u.z(), u.human() ? 0 : 180, 0);
        // A temporary collision must not cause a second spawn under the floor or above a roof.
        if (!level.noCollision(mob)) return null;
        return level.addFreshEntity(mob) ? mob : null;
    }
    private void act(ServerLevel level, Mob mob, Campaign.Unit u, List<ServerPlayer> players, long tick, Campaign c) {
        mob.setNoAi(false);
        LivingEntity target = null;
        double best = 24 * 24;
        boolean hold = c.holdPosition(u.id());
        double speed = c.movement(mob.getX(),mob.getZ());
        if (c.preparationLeft()==0 && !u.human()) for (ServerPlayer p : players) {
            double dist = mob.distanceToSqr(p);
            if (!p.isSpectator() && p.isAlive() && dist < best
                    && c.visible(mob.getX(),mob.getZ(),p.getX(),p.getZ()) && mob.hasLineOfSight(p)) {
                target = p;
                best = dist;
            }
        }
        if (c.preparationLeft()==0) for (var other : soldiers.values()) {
            if (!other.isAlive() || other.getTags().contains(ALLY) == u.human()) continue;
            double dist = mob.distanceToSqr(other);
            if (dist < best && c.visible(mob.getX(),mob.getZ(),other.getX(),other.getZ())
                    && mob.hasLineOfSight(other)) { best = dist; target = other; }
        }
        boolean archer = c.armed(u.id());
        boolean ravager = u.role().equals("ravager");
        if (c.withdrawing(u.id())) target = null;
        // Draw weapons while striking or shooting. Idle illagers can keep their cheap folded pose.
        boolean attacking=target!=null && (best < (ravager ? 10 : 5) || archer);
        if (mob instanceof net.minecraft.world.entity.monster.Vindicator) mob.setAggressive(attacking);
        if (attacking) {
            if (archer && !hold && best < 7*7 && best > 1) {
                double back = 4/Math.sqrt(best);
                mob.getNavigation().moveTo(mob.getX()+(mob.getX()-target.getX())*back,mob.getY(),
                        mob.getZ()+(mob.getZ()-target.getZ())*back,speed);
            } else mob.getNavigation().stop();
            mob.getLookControl().setLookAt(target, 45, 45);
            if ((tick / THINK_PERIOD + u.id()) % (archer ? 4 : 2) != 0) return;
            mob.swing(InteractionHand.MAIN_HAND);
            if (!archer) {
                target.hurt(level.damageSources().mobAttack(mob),switch(u.role()) {
                    case "ravager" -> 7;
                    case "heavy", "vindicator" -> 5;
                    case "gunner", "witch", "sapper" -> 2;
                    default -> 3;
                });
                if (ravager) target.knockback(.75,mob.getX()-target.getX(),mob.getZ()-target.getZ());
            } else {
                if (!c.shoot(u.id())) return;
                Arrow arrow = new Arrow(level, mob, new ItemStack(Items.ARROW), mob.getMainHandItem());
                arrow.addTag(ACTOR);
                arrow.pickup = AbstractArrow.Pickup.DISALLOWED;
                arrow.shoot(target.getX()-mob.getX(), target.getEyeY()-arrow.getY()+Math.sqrt(best)*0.12,
                        target.getZ()-mob.getZ(),1.6f,3.0f);
                level.addFreshEntity(arrow);
            }
        } else if (target != null && !hold && !u.role().equals("sapper"))
            mob.getNavigation().moveTo(target,1.05*speed);
        else {
            var next=c.navigation().waypoint(u.id(),u.role(),mob.getX(),mob.getZ(),u.targetX(),u.targetZ());
            if (next.y()==0 || Math.hypot(next.x()-mob.getX(),next.z()-mob.getZ())<.35) {
                mob.getNavigation().stop();
                return;
            }
            if (mob.getNavigation().isDone() || (tick/THINK_PERIOD+u.id())%2 == 0)
                mob.getNavigation().moveTo(next.x(),next.y(),next.z(),.94*speed);
        }
    }

    /** Displays have no inventory. The signed-off manifest in Convoys owns every remaining item. */
    private void fragment(ServerLevel level,Set<String> seen,Campaign.Wreck w,int part,Block block,
                          double dx,double dy,double dz,double width,double height,double depth,double angle) {
        String key="wreck-"+w.id()+"-"+part;
        seen.add(key);
        Entity entity=props.get(key);
        if (entity==null || !entity.isAlive()) {
            var display=EntityType.BLOCK_DISPLAY.create(level);
            if (display==null) return;
            CompoundTag tag=display.saveWithoutId(new CompoundTag());
            tag.put("block_state",NbtUtils.writeBlockState(block.defaultBlockState()));
            double cos=Math.cos(angle),sin=Math.sin(angle);
            ListTag matrix=new ListTag();
            for (double v:new double[]{
                    cos*width,-sin*height,0,dx-(cos*width-sin*height)/2,
                    sin*width,cos*height,0,dy-(sin*width+cos*height)/2,
                    0,0,depth,dz-depth/2,0,0,0,1}) matrix.add(FloatTag.valueOf((float)v));
            tag.put("transformation",matrix);
            display.load(tag);
            display.addTag(ACTOR);
            display.addTag("lb.wreck");
            display.setInvulnerable(true);
            display.moveTo(w.x(),64,w.z());
            if (part==0) {
                display.setCustomName(Component.literal("§6Обломки №"+w.id()+" • /lb salvage"));
                display.setCustomNameVisible(true);
            }
            if (!level.addFreshEntity(display)) return;
            props.put(key,display);
        } else entity.moveTo(w.x(),64,w.z());
    }

    private void shipments(ServerLevel level, Campaign campaign, List<ServerPlayer> players) {
        Set<String> seen = new HashSet<>();
        for (var wreck : campaign.wrecks()) {
            if (!near(players,wreck.x(),wreck.z(),64) || !loaded(level,wreck.x(),wreck.z())) continue;
            fragment(level,seen,wreck,0,Blocks.BARREL,.15,.65,0,.8,.82,.8,-.35);
            fragment(level,seen,wreck,1,Blocks.DARK_OAK_PLANKS,0,.22,.12,1.9,.18,1.1,-.13);
            fragment(level,seen,wreck,2,Blocks.SPRUCE_TRAPDOOR,-.6,.38,-.55,.88,.86,.92,1.12);
            fragment(level,seen,wreck,3,Blocks.STRIPPED_SPRUCE_LOG,-.54,.12,-.9,.24,.18,1.4,.15);
        }
        for (var convoy : campaign.convoys()) {
            double x=convoy.x(), z=convoy.z();
            if (!near(players,x,z,96) || !loaded(level,x,z)) continue;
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

}

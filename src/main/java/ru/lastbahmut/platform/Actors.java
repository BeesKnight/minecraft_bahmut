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
import ru.lastbahmut.simulation.Engagement;
import ru.lastbahmut.simulation.Projection;
import java.util.*;

/** World actors are replaceable views. Re-entering a chunk must not replay old damage or spawn a second squad. */
final class Actors {
    static final String ACTOR = "lb.actor", ALLY = "lb.ally", ENEMY = "lb.enemy";
    static final String GENERAL = "lb.general", OFFICER = "lb.officer";
    final Skirmish fight=new Skirmish();
    private final Map<Long, Mob> soldiers = new HashMap<>();
    private final Map<Long,Projection> bands=new HashMap<>();
    private record Corner(double x,double y,double z,double speed,long until) {}
    private static final double CORNER_EPSILON=.01;
    private final Map<Long,Corner> corners=new HashMap<>();
    private final Map<Long,List<Mob>> nearby=new HashMap<>();
    private static long bucket(int x,int z) { return ((long)x<<32) | (z&0xffff_ffffL); }
    String projectionReport() {
        int full=0,local=0;
        var ids=new HashSet<Long>();
        for(var e:soldiers.entrySet()) {
            if(!e.getValue().isAlive()) continue;
            ids.add(e.getValue().getPersistentData().getLong("lbUnit"));
            if(bands.get(e.getKey()).band()==Projection.Band.FULL) full++;
            else local++;
        }
        return "Сущностей бойцов "+ids.size()+" · ближний бой "+full+" · упрощённый "+local
                +" · повторов "+(full+local-ids.size());
    }
    // Membership and orders are refreshed twice a second. Spread expensive LOS and path
    // searches over that same interval, leaving attack cooldowns on the campaign clock.
    private static final int THINK_PERIOD = 10;
    private final List<List<Long>> turns = new ArrayList<>(THINK_PERIOD);

    Actors() {
        for (int i=0;i<THINK_PERIOD;i++) turns.add(new ArrayList<>());
    }

    private final Map<String, Entity> props = new HashMap<>();
    private final Map<Long, Mob> staff = new HashMap<>();
    private final Map<String, Integer> flags = new HashMap<>();
    private final WagonModels carts = new WagonModels();
    private ServerLevel activeLevel;
    private Campaign activeCampaign;
    private final Navigation.Probe3D survey=this::block;

    /** Sample only loaded cells on the next step. A missing chunk uses the deterministic map plan. */
    private int block(int x,int y,int z) {
        var level=activeLevel;
        if (level==null) return -1;
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if (chunk==null) return -1;
        var pos=new BlockPos(x,y,z);
        var state=chunk.getBlockState(pos);
        if (state.is(BlockTags.CLIMBABLE)) return 3;
        if (state.isAir()) return 0;
        var shape=state.getCollisionShape(level,pos);
        if (shape.isEmpty() || shape.max(Direction.Axis.Y)<=.125) return 0;
        return shape.max(Direction.Axis.Y)>=.5 ? 2 : 1;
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

    boolean inChamber(ServerLevel level,Campaign campaign,ru.lastbahmut.front.Front.Point point,
                      double x,double z,String player,long fighter) {
        Entity entity=player==null?soldiers.get(fighter):level.getPlayerByUUID(UUID.fromString(player));
        var grid=campaign.navigation();
        int floor=grid.map().point(point.id).y();
        var room=ru.lastbahmut.maps.MagnetRoom.of(point.id);
        if(entity==null) {
            if(player!=null)return false;
            // The lodestone occupies the last cell, so stop the virtual ray at its edge.
            double dx=point.x+.5-x,dz=point.z+.5-z;
            double scale=Math.max(0,1-1.1/Math.max(.01,Math.hypot(dx,dz)));
            double y=campaign.fighterY(fighter);
            return room.canCapture(x-point.x,y-floor,z-point.z,
                    grid.visible(x,y+1.6,z,x+dx*scale,floor+.5,z+dz*scale));
        }
        return room.canCapture(entity.getX()-point.x,entity.getY()-floor,entity.getZ()-point.z,
                clearToMagnet(level,point,entity,floor));
    }

    static boolean inChamber(ServerLevel level,ru.lastbahmut.front.Front.Point point,Entity entity) {
        return ru.lastbahmut.front.Front.room(entity.getY(),clearToMagnet(level,point,entity,64));
    }

    private static boolean clearToMagnet(ServerLevel level,ru.lastbahmut.front.Front.Point point,Entity entity,int floor) {
        if(!entity.isAlive() || entity.isSpectator() || entity.level()!=level)return false;
        var block=new BlockPos(point.x,floor,point.z);
        if(!level.getBlockState(block).is(Blocks.LODESTONE))return false;
        var hit=level.clip(new net.minecraft.world.level.ClipContext(entity.getEyePosition(),
                net.minecraft.world.phys.Vec3.atCenterOf(block),net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE,entity));
        return hit.getBlockPos().equals(block);
    }

    boolean canTreat(long id,ServerPlayer casualty) {
        var medic=soldiers.get(id);
        return medic!=null && medic.isAlive() && medic.distanceToSqr(casualty)<=16
                && medic.hasLineOfSight(casualty);
    }

    Entity mule(long id){return props.get("cargo-"+id);}

    double suspend(long id) {
        var mob=soldiers.remove(id);
        if(mob==null)return -1;
        bands.remove(id);
        corners.remove(id);
        fight.discard(mob);
        double health=mob.getHealth();
        mob.discard();
        return health;
    }

    List<Campaign.Presence> presence() {
        List<Campaign.Presence> result = new ArrayList<>();
        soldiers.entrySet().removeIf(entry->{
            Mob mob=entry.getValue();
            var band=bands.get(entry.getKey());
            var profile=activeCampaign==null ? null : activeCampaign.serviceRecord(entry.getKey());
            boolean current=profile!=null && band!=null && band.belongsTo(profile.squad())
                    && profile.state()==ru.lastbahmut.military.ServiceRecord.State.SERVING;
            if (current && mob.isAlive()) {
                var pose=band.observe(activeCampaign.navigation(),profile.role(),mob.getX(),mob.getY(),mob.getZ());
                result.add(new Campaign.Presence(entry.getKey(),pose.x(),pose.y(),pose.z(),mob.getHealth()));
            }
            if (!current || activeLevel==null || !mob.isAlive() || !activeLevel.isPositionEntityTicking(mob.blockPosition())) {
                bands.remove(entry.getKey());
                corners.remove(entry.getKey());
                fight.discard(mob);
                mob.discard();
                return true;
            }
            return false;
        });
        return result;
    }

    void clear() {
        activeLevel=null;
        activeCampaign=null;
        carts.clear();
        soldiers.values().forEach(Entity::discard);
        soldiers.clear();
        corners.clear();
        bands.clear();
        nearby.clear();
        fight.clear();
        turns.forEach(List::clear);
        props.values().forEach(Entity::discard);
        props.clear();
        staff.values().forEach(Entity::discard);
        staff.clear();
    }
    void freeze() {
        corners.clear();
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
        personnel(level,m.campaign,players);
        if (phase==0) refresh(level,m,players);
        for (long id : turns.get(phase)) {
            var mob=soldiers.get(id);
            if (mob!=null && mob.isAlive() && bands.get(id).think(id,now)) {
                var unit=m.campaign.unit(id);
                if (unit==null || !bands.get(id).belongsTo(unit.squad())) continue;
                corners.remove(id);
                act(level,mob,unit,players,now,m.campaign);
            }
        }
        // Vanilla pathfinding treats a nearby block centre as already reached.
        // Walk the last fraction of a turn using normal entity physics and collision.
        if(!corners.isEmpty())corners.entrySet().removeIf(entry->{
            var mob=soldiers.get(entry.getKey());
            var next=entry.getValue();
            if(mob==null || !mob.isAlive() || now>=next.until()
                    || mob.distanceToSqr(next.x(),next.y(),next.z())<CORNER_EPSILON*CORNER_EPSILON)return true;
            mob.getMoveControl().setWantedPosition(next.x(),next.y(),next.z(),next.speed());
            return false;
        });
    }

    private void refresh(ServerLevel level, Match m, List<ServerPlayer> players) {
        turns.forEach(List::clear);
        activeLevel=level;
        activeCampaign=m.campaign;
        if(m.time()%100==0)fight.prune(level);
        m.campaign.navigation().probe3d(survey);
        shipments(level,m.campaign,players);
        var units = m.campaign.units();
        Set<Long> live = new HashSet<>();
        for (Campaign.Unit u : units) {
            if(m.s.transport.embarked(u.id()))continue;
            var old = soldiers.get(u.id());
            double distance=Double.POSITIVE_INFINITY;
            for(var player:players) {
                distance=Math.min(distance,player.distanceToSqr(u.x(),u.y(),u.z()));
            }
            if (old==null && distance>Projection.FAR*Projection.FAR) continue;
            boolean active=loaded(level,u.x(),u.z())
                    && level.isPositionEntityTicking(BlockPos.containing(u.x(),u.y(),u.z()));
            var band=bands.computeIfAbsent(u.id(),id->new Projection());
            if (band.sample(distance,active,m.time())==Projection.Band.MODEL) continue;
            if (old!=null && !band.belongsTo(u.squad())) {
                fight.discard(old);
                old.discard();
                soldiers.remove(u.id());
                corners.remove(u.id());
                old=null;
            }
            live.add(u.id());
            if (old == null || !old.isAlive()) {
                var spawned = soldier(level,u,m.campaign.navigation());
                if (spawned != null) {
                    if (old != null) fight.discard(old);
                    soldiers.put(u.id(),spawned);
                    band.attach(u.squad(),u.x(),u.y(),u.z());
                    fight.bind(spawned,m.campaign.engagement(u.id()));
                }
            }
            Mob actor = soldiers.get(u.id());
            if (actor == null) continue;
            rank(actor,u,m.campaign);
            if (m.campaign.healed(u.id())) actor.setHealth((float)u.health());
        }
        soldiers.entrySet().removeIf(entry -> {
            if (live.contains(entry.getKey()) && entry.getValue().isAlive()) return false;
            fight.discard(entry.getValue());
            entry.getValue().discard();
            return true;
        });
        bands.keySet().retainAll(soldiers.keySet());
        // Build once per refresh. A 32-block cell exceeds the longest sight range and leaves a
        // movement margin between scans. Unloaded entries are discarded immediately by presence().
        nearby.clear();
        for(var actor:soldiers.values()) nearby.computeIfAbsent(bucket(actor.getBlockX()>>5,actor.getBlockZ()>>5),
                k->new ArrayList<>()).add(actor);
        for (Campaign.Unit unit : units) {
            if (soldiers.containsKey(unit.id())) turns.get(Math.floorMod(unit.id(),THINK_PERIOD)).add(unit.id());
        }
        for (var obj : m.campaign.objectives()) {
            // Simulation owns distant objectives. Project their latest colour when a player
            // actually loads the area instead of synchronously generating thirty outposts.
            if(!loaded(level,obj.x(),obj.z())) {
                flags.remove(obj.id());
                continue;
            }
            int side = obj.owner().equals("human") ? 1 : obj.owner().equals("mob") ? 2 : 0;
            if (obj.magnet()) {
                if (obj.disabled() && flags.putIfAbsent(obj.id(), -1) == null) {
                    var p = m.map.point(obj.id());
                    Battlefield.write(level,new BlockPos(p.x(),p.y(),p.z()),Blocks.CRYING_OBSIDIAN.defaultBlockState(),3);
                }
            } else if (!Objects.equals(flags.put(obj.id(),side),side))
                ru.lastbahmut.platform.map.MapBuilder.setFlag(level, m.map.point(obj.id()), side);
        }
    }

    private static void rank(Mob mob,Campaign.Unit u,Campaign campaign) {
        if (u.human()) {
            var profile=campaign.serviceRecord(u.id());
            String marker="lb.uniform.guard:"+u.id()+(profile.sergeant()?":sergeant":":regular");
            String name=campaign.squadName(u.squad());
            char emblem="◆●▲■✦✚".charAt(campaign.squadEmblem(u.squad()));
            var label=Component.literal("§b"+emblem+" "+profile.name()+" · "+(name.isEmpty()?u.squad():name))
                    .withStyle(s->s.withInsertion(marker));
            if (!label.equals(mob.getCustomName())) mob.setCustomName(label);
            return;
        }
        if (campaign.isGeneral(u.id()) && !mob.getTags().contains(GENERAL)) {
            mob.removeTag(OFFICER);
            mob.addTag(GENERAL);
            mob.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.GOLDEN_HELMET));
            mob.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.GOLDEN_CHESTPLATE));
            mob.setCustomName(Component.translatable("lastbahmut.04.actors.general",u.squad())
                    .withStyle(s->s.withColor(0xFFAA00).withInsertion("lb.uniform.general:"+u.id()+":sergeant")));
        } else if (campaign.isOfficer(u.id()) && !mob.getTags().contains(OFFICER)) {
            mob.addTag(OFFICER);
            mob.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.IRON_HELMET));
            mob.setCustomName(Component.translatable("lastbahmut.04.actors.officer",u.squad())
                    .withStyle(s->s.withColor(0xFF5555).withInsertion("lb.uniform.officer:"+u.id()+":sergeant")));
        }
    }

    private Mob soldier(ServerLevel level, Campaign.Unit u, Navigation nav) {
        if (!nav.canProject(u.role(),u.x(),u.y(),u.z())) return null;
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
        var title=Component.literal((u.human() ? "§b" : "§c") + "◆ " + u.squad())
                .withStyle(s->s.withInsertion("lb.uniform.line:"+u.id()+":regular"));
        mob.setCustomName(title);
        mob.setCustomNameVisible(u.human());
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
        mob.setHealth((float)u.health());
        double y=u.y();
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
        var duel=fight.of(mob);
        boolean shelter=c.sheltering(u.id());
        boolean archer=c.armed(u.id());
        boolean post=c.holdPosition(u.id());
        boolean heavy=u.role().equals("heavy");
        double speed=c.movement(mob.getX(),mob.getZ());
        double toPost=mob.distanceToSqr(u.targetX(),u.targetY()==0?mob.getY():u.targetY(),u.targetZ());
        if (c.atPost(u.id()) && toPost<9 && occupied(players,u)) {
            lower(mob,duel);
            mob.getNavigation().stop();
            return;
        }
        if(c.medicTarget(u.id())!=null || shelter || c.withdrawing(u.id()) || c.preparationLeft()>0
                || c.atPost(u.id()) && toPost>2.25) {
            lower(mob,duel);
            advance(mob,u,c,speed);
            return;
        }
        LivingEntity target=null;
        double reach=Engagement.reachSquared(u.role());
        double chase=c.pursuit(u.id());
        boolean bound=c.anchored(u.id());
        double range=archer?c.sightRange(24):heavy?c.sightRange(18):Math.min(c.sightRange(32),Math.max(3.2,chase));
        double best=range*range,score=best;
        if(!u.human())for(ServerPlayer player:players) {
            if(player.isSpectator() || !player.isAlive() || TransportService.mounted(player))continue;
            double d=mob.distanceToSqr(player);
            if(d>=range*range || (!archer && !heavy && d>=reach && bound && outside(u,player,chase)))continue;
            // Keep a drawn bow on the same target. Close threats still outrank a distant runner.
            double threat=d*(duel.aimingAt(Skirmish.identity(player))?.24:player.isSprinting()?.56:.8);
            if(threat<score && visible(c,mob,player)) { score=threat;best=d;target=player; }
        }
        int cx=mob.getBlockX()>>5,cz=mob.getBlockZ()>>5;
        for(int z=cz-1;z<=cz+1;z++)for(int x=cx-1;x<=cx+1;x++) {
            var section=nearby.get(bucket(x,z));
            if(section==null) continue;
            for(var other:section) {
                if(!other.isAlive() || other.getTags().contains(ALLY)==u.human())continue;
                double d=mob.distanceToSqr(other);
                if(d>=range*range || (!archer && !heavy && d>=reach && bound && outside(u,other,chase)))continue;
                double threat=duel.aimingAt(Skirmish.identity(other))?d*.24:d;
                if(threat<score && visible(c,mob,other)) { score=threat;best=d;target=other; }
            }
        }
        if(target==null) {
            lower(mob,duel);
            advance(mob,u,c,speed);
            return;
        }
        bands.get(u.id()).fighting(tick);
        if(archer || best<chase*chase)c.contact(u.squad());
        mob.getLookControl().setLookAt(target,55,45);
        if(mob instanceof net.minecraft.world.entity.monster.Vindicator)mob.setAggressive(true);
        if(archer) {
            ranged(level,mob,u,tick,c,target,best,speed,post,duel);
            return;
        }
        duel.lower();
        boolean strike=best<reach && duel.strike(tick,u.id());
        // Front-facing guards alternate real blocking with attack windows, never both in the same tick.
        boolean brace=heavy && !strike && duel.brace(tick,u.id());
        if(brace && !mob.isUsingItem())mob.startUsingItem(InteractionHand.OFF_HAND);
        if(!brace && mob.isUsingItem())mob.stopUsingItem();
        if(best<reach) {
            mob.getNavigation().stop();
            if(!strike)return;
            c.served(u.id());
            mob.swing(InteractionHand.MAIN_HAND);
            target.hurt(level.damageSources().mobAttack(mob),Engagement.melee(u.role()));
            if(u.role().equals("ravager"))target.knockback(.75,mob.getX()-target.getX(),mob.getZ()-target.getZ());
        } else if(best<chase*chase && (!bound || !outside(u,target,chase))) {
            // Outside men turn around a player's guard instead of waiting behind the first sword.
            if(target instanceof ServerPlayer player && best<64 && !heavy && u.id()%3!=0 && !post) {
                double offset=u.id()%3==1?1.8:-1.8;
                double x=player.getX()+offset*Math.cos(Math.toRadians(player.getYRot()));
                double z=player.getZ()+offset*Math.sin(Math.toRadians(player.getYRot()));
                if(c.navigation().canProject(u.role(),x,Math.rint(player.getY()),z)
                        && mob.getNavigation().moveTo(x,player.getY(),z,speed))return;
            }
            mob.getNavigation().moveTo(target,(brace?.81:1.05)*speed);
        } else advance(mob,u,c,speed);
    }

    private static boolean outside(Campaign.Unit u,LivingEntity target,double radius) {
        double x=u.targetX()-target.getX(),z=u.targetZ()-target.getZ();
        return x*x+z*z>radius*radius;
    }

    private static boolean occupied(List<ServerPlayer> players,Campaign.Unit u) {
        for(var player:players) {
            if(!player.isAlive() || player.isSpectator()) continue;
            double y=u.targetY()==0 ? u.y() : u.targetY();
            if(player.distanceToSqr(u.targetX(),y,u.targetZ())<1.44) return true;
        }
        return false;
    }

    private static boolean visible(Campaign c,Mob mob,LivingEntity target) {
        return c.visible(mob.getX(),mob.getEyeY(),mob.getZ(),target.getX(),target.getEyeY(),target.getZ())
                && mob.hasLineOfSight(target);
    }

    private static void lower(Mob mob,Engagement state) {
        state.lower();
        if(mob.isUsingItem())mob.stopUsingItem();
        if(mob.isAggressive())mob.setAggressive(false);
    }

    private void ranged(ServerLevel level,Mob mob,Campaign.Unit u,long tick,Campaign c,LivingEntity target,
                        double best,double speed,boolean post,Engagement state) {
        if(!state.aimingAt(Skirmish.identity(target)))lower(mob,state);
        if(!post && best<49 && best>1) {
            double back=4/Math.sqrt(best);
            mob.getNavigation().moveTo(mob.getX()+(mob.getX()-target.getX())*back,mob.getY(),
                    mob.getZ()+(mob.getZ()-target.getZ())*back,speed);
        } else mob.getNavigation().stop();
        var draw=state.draw(tick,Skirmish.identity(target),target.getX(),target.getZ());
        if(draw==Engagement.Draw.WAIT)return;
        if(draw==Engagement.Draw.AIM) {
            mob.setAggressive(true);
            mob.startUsingItem(InteractionHand.MAIN_HAND);
            if(target instanceof ServerPlayer p)fight.warn(p,tick,"§eПод прицелом  ·  щит или укрытие");
            return;
        }
        double d=Math.sqrt(best);
        mob.stopUsingItem();
        if(!c.shoot(u.id()))return;
        c.served(u.id());
        mob.swing(InteractionHand.MAIN_HAND);
        Arrow arrow=new Arrow(level,mob,new ItemStack(Items.ARROW),mob.getMainHandItem());
        arrow.addTag(ACTOR);
        arrow.pickup=AbstractArrow.Pickup.DISALLOWED;
        arrow.shoot(target.getX()-mob.getX()+state.leadX(target.getX(),d),
                target.getEyeY()-arrow.getY()+d*.12,
                target.getZ()-mob.getZ()+state.leadZ(target.getZ(),d),1.6f,2.4f);
        level.addFreshEntity(arrow);
        level.playSound(null,mob.blockPosition(),net.minecraft.sounds.SoundEvents.ARROW_SHOOT,
                net.minecraft.sounds.SoundSource.HOSTILE,.5f,.9f+(u.id()%7)*.035f);
    }

    private void advance(Mob mob,Campaign.Unit u,Campaign c,double speed) {
        if(c.solo()!=null)speed*=Math.min(1.42,c.solo().pace(u.squad(),mob.getX(),mob.getZ()));
        double dx=u.targetX()-mob.getX(),dz=u.targetZ()-mob.getZ();
        if(dx*dx+dz*dz<.64 && (u.targetY()==0 || Math.abs(u.targetY()-mob.getY())<.5)
                && c.navigation().canProject(u.role(),mob.getX(),Math.rint(mob.getY()),mob.getZ())) {
            mob.getNavigation().stop();
            return;
        }
        var next=c.navigation().waypoint(u.id(),u.role(),mob.getX(),mob.getY(),mob.getZ(),
                u.targetX(),u.targetY(),u.targetZ());
        double remaining=Math.hypot(next.x()-mob.getX(),next.z()-mob.getZ());
        if(next.y()==0 || remaining<CORNER_EPSILON && Math.abs(next.y()-mob.getY())<.5) {
            mob.getNavigation().stop();
            return;
        }
        if(!next.arrived() && remaining<=1.5 && Math.abs(next.y()-mob.getY())<.5) {
            mob.getNavigation().stop();
            corners.put(u.id(),new Corner(next.x(),next.y(),next.z(),Math.min(.85,speed),c.ticks()+THINK_PERIOD));
            return;
        }
        if(mob.getNavigation().isDone() || (c.ticks()/THINK_PERIOD+u.id())%2==0 || c.sheltering(u.id()))
            mob.getNavigation().moveTo(next.x(),next.y(),next.z(),.94*speed);
    }

    /** Displays have no inventory. The signed-off manifest in Convoys owns every remaining item. */
    private void fragment(ServerLevel level,Set<String> seen,Campaign.Wreck w,double y,int part,Block block,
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
            display.moveTo(w.x(),y,w.z());
            if (part==0) {
                display.setCustomName(Component.translatable("lastbahmut.04.actors.wreck",w.id())
                        .withStyle(s->s.withColor(0xFFAA00)));
                display.setCustomNameVisible(true);
            }
            if (!level.addFreshEntity(display)) return;
            props.put(key,display);
        } else entity.moveTo(w.x(),y,w.z());
    }

    private void personnel(ServerLevel level, Campaign campaign, List<ServerPlayer> players) {
        Set<Long> seen = new HashSet<>();
        var trips=campaign.driverTrips();
        for (var person : campaign.settlement().staff()) {
            if (!person.active() || person.duty().equals("driver") && trips.getOrDefault(person.id(),-1L)!=0
                    || !near(players,person.x(),person.z(),64) || !loaded(level,person.x(),person.z())
                    || !campaign.navigation().canProject("worker",person.x(),person.y(),person.z())) continue;
            if (person.duty().equals("smith")) {
                var record=campaign.serviceRecord(person.id());
                if (record==null || record.state()!=ru.lastbahmut.military.ServiceRecord.State.RESERVE) continue;
            }
            seen.add(person.id());
            Mob worker=staff.get(person.id());
            if (worker == null || !worker.isAlive()) {
                var actor=EntityType.VINDICATOR.create(level);
                if (actor == null) continue;
                actor.addTag(ACTOR);
                actor.addTag("lb.staff");
                actor.getPersistentData().putLong("lbStaff",person.id());
                actor.setNoAi(true);
                actor.setNoGravity(true);
                actor.setInvulnerable(true);
                actor.setSilent(true);
                actor.setCustomNameVisible(true);
                actor.moveTo(person.x(),person.y(),person.z());
                if (!level.addFreshEntity(actor)) continue;
                staff.put(person.id(),actor);
                worker=actor;
            }
            double dx=person.x()-worker.getX(), dz=person.z()-worker.getZ();
            if (dx!=0 || dz!=0) worker.setYRot((float)Math.toDegrees(Math.atan2(-dx,dz)));
            worker.moveTo(person.x(),person.y(),person.z());
            boolean unloading=person.activity()==ru.lastbahmut.campaign.settlement.Settlement.Activity.UNLOADING;
            var tool=unloading ? Items.BARREL : switch (person.duty()) {
                case "builder" -> Items.IRON_PICKAXE;
                case "worker", "smith" -> Items.IRON_AXE;
                default -> Items.AIR;
            };
            if (!worker.getMainHandItem().is(tool)) worker.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(tool));
            if ((unloading || person.activity()==ru.lastbahmut.campaign.settlement.Settlement.Activity.WORK)
                    && (campaign.ticks()+person.id())%20==0) worker.swing(InteractionHand.MAIN_HAND);
            var title=Component.translatable("lastbahmut.04.settlement."+person.duty())
                    .append(" · ").append(Component.translatable("lastbahmut.04.settlement."
                            +person.activity().name().toLowerCase(Locale.ROOT)));
            if (!title.equals(worker.getCustomName())) worker.setCustomName(title);
        }
        staff.entrySet().removeIf(entry -> {
            if (seen.contains(entry.getKey())) return false;
            entry.getValue().discard();
            return true;
        });
    }

    private void shipments(ServerLevel level, Campaign campaign, List<ServerPlayer> players) {
        Set<String> seen = new HashSet<>();
        for (var wreck : campaign.wrecks()) {
            if (!near(players,wreck.x(),wreck.z(),64) || !loaded(level,wreck.x(),wreck.z())) continue;
            double y=campaign.navigation().floor(wreck.x(),wreck.z());
            if (y==0) continue;
            fragment(level,seen,wreck,y,0,Blocks.BARREL,.15,.65,0,.8,.82,.8,-.35);
            fragment(level,seen,wreck,y,1,Blocks.DARK_OAK_PLANKS,0,.22,.12,1.9,.18,1.1,-.13);
            fragment(level,seen,wreck,y,2,Blocks.SPRUCE_TRAPDOOR,-.6,.38,-.55,.88,.86,.92,1.12);
            fragment(level,seen,wreck,y,3,Blocks.STRIPPED_SPRUCE_LOG,-.54,.12,-.9,.24,.18,1.4,.15);
        }
        for (var convoy : campaign.convoys()) {
            double x=convoy.x(), z=convoy.z();
            if (!near(players,x,z,96) || !loaded(level,x,z)) continue;
            var route=campaign.logistics().timberRoute(convoy.id());
            double y=route!=null?route.position().y():campaign.navigation().floor(x,z);
            if(y<=0)continue;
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
                mule.moveTo(x,y,z);
                if (!level.addFreshEntity(mule)) continue;
                pack=mule;
                props.put(key,pack);
            }
            pack.moveTo(x,y,z);
            var title=Component.translatable("lastbahmut.04.actors.cargo",convoy.boxes())
                    .withStyle(s->s.withColor(convoy.human()?0x55FFFF:0xFF5555));
            if (!title.equals(pack.getCustomName())) pack.setCustomName(title);
            if(route!=null) {
                pack.setYRot(route.yaw());
                pack.setYHeadRot(route.yaw());
            }
        }
        props.entrySet().removeIf(entry -> {
            if (seen.contains(entry.getKey())) return false;
            entry.getValue().discard();
            return true;
        });
    }

}

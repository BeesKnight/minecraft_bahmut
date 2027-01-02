package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.medical.Rescue.Leg;
import ru.lastbahmut.medical.Rescue.Phase;

/** Rebuildable projections only. The campaign owns casualties, assignments and timers. */
final class CampaignRescue {
    private final Map<String,Entity> actors = new HashMap<>();
    private final WagonModels carts = new WagonModels();
    private final WagonModels column = new WagonModels();
    private final Set<String> seen = new HashSet<>();

    static List<String> report(Campaign campaign) {
        var rescue = campaign.rescue();
        var result = new ArrayList<String>();
        result.add("Ранены " + rescue.wounded() + " • спасены " + rescue.saved() + " • погибли " + rescue.lost());
        for (var t : rescue.wagons()) result.add("Обоз " + t.id() + " • " + stage(t)
                + " • " + t.aboard() + "/3, ждут " + t.reserved());
        if(campaign.withdrawal().active())result.addAll(campaign.withdrawal().report(campaign.ticks()));
        for (var p : rescue.patients()) {
            String where = p.cart() != 0 && !Rescue.withdrawalCart(p.cart()) ? " • обоз " + p.cart() : " • " + (int)p.x() + " " + (int)p.z();
            result.add(label(rescue,p,campaign.ticks()) + where);
        }
        return result;
    }

    static void marks(Campaign campaign, List<Board.Mark> marks) {
        var field=campaign.rescue().field();
        if(field!=null){
            boolean open=campaign.rescue().fieldOpen(campaign.logistics());
            marks.add(new Board.Mark(field.x(),field.z(),"Лазарет №"+field.store()+
                    (open?" · свободно "+campaign.rescue().freeFieldBeds(campaign.ticks())+"/2":" · закрыт"),
                    open?0xff81edd5:0xff908b7f,"care"));
        }
        for(var w:campaign.withdrawal().wagons()) {
            if(w.staging())continue;
            marks.add(new Board.Mark((int)w.x(),(int)w.z(),(w.relief()?"Помощь":"Отход")+" №"+w.id()%100+
                    " • "+w.phase(),w.broken()?0xffff776e:0xffffc66a,"wagon",false,false,w.labelKey(),w.labelArgs()));
        }
        for (var t : campaign.rescue().wagons())
            marks.add(new Board.Mark((int)t.x(),(int)t.z(),"✚ " + t.id() + " • " + stage(t),0xff66e5af,"wagon"));
        for (var p : campaign.rescue().patients()) {
            if (marks.size() >= 180) break;
            if (p.phase() == Phase.RIDING || p.phase() == Phase.IN_BED) continue;
            marks.add(new Board.Mark((int)p.x(),(int)p.z(),label(campaign.rescue(),p,campaign.ticks()),
                    p.phase() == Phase.BLEEDING ? 0xffff776e : 0xff81edd5,"care"));
        }
    }

    private static String stage(Rescue.Wagon wagon) {
        if(wagon.leg()!=Leg.LOAD) {
            if(wagon.routeStatus()==ru.lastbahmut.maps.routing.Routing.Status.NO_PATH)return "путь закрыт";
            if(wagon.routeStatus()==ru.lastbahmut.maps.routing.Routing.Status.CALCULATING)return "расчёт пути";
        }
        return TripBriefing.stage(wagon.leg());
    }

    private static String label(Rescue rescue,Rescue.Patient p,long tick) {
        var care=rescue.careStatus(p.id(),tick);
        String what = switch (p.phase()) {
            case BLEEDING -> care.approaching()?"медик №"+care.helper()+" идёт":
                    care.helper()!=0 || care.volunteer()!=null?"перевязка "+Board.time(care.remaining()+19):"бинт";
            case STABLE -> "стабилен";
            case CARRIED -> "носилки";
            case RIDING -> "в пути";
            case QUEUED -> (care.field()?"лазарет":"госпиталь")+" • очередь №"+care.queuePosition();
            case IN_BED -> p.bed()>=6?"лазарет "+(p.bed()-5):"койка " + (p.bed()+1);
        };
        return "№" + p.id() + " • " + what + " " + Board.time(p.deadline()-tick+19)
                + (Rescue.withdrawalCart(p.cart())?" • отход №"+(p.cart()-100):"");
    }

    void clear() {
        carts.clear();
        column.clear();
        actors.values().forEach(Entity::discard);
        actors.clear();
        seen.clear();
    }

    void update(ServerLevel level, Campaign campaign, List<ServerPlayer> players) {
        if ((campaign.ticks() & 1) != 0) return;
        var rescue = campaign.rescue();
        var wagons = rescue.wagons();
        carts.ambulances(level,wagons,players);
        column.withdrawal(level,campaign.withdrawal().wagons(),players);
        seen.clear();
        for (var t : wagons) {
            if (t.leg() == Leg.OUT || t.leg() == Leg.RETURN || !near(players,t.teamX(),t.teamY(),t.teamZ())) continue;
            for (int direction : new int[]{-1,1}) {
                boolean aisle = t.leg() == Leg.UNLOAD;
                double x = t.teamX()+(aisle ? 0 : direction*1.25);
                double z = t.teamZ()+(aisle ? direction : 0);
                long id=t.crew().isEmpty()?0:t.crew().get(direction<0?1:2);
                var member=campaign.serviceRecord(id);
                if(member!=null)actor(level,"team"+id,x,t.teamY(),z,"§a✚ "+member.name(),true);
            }
        }
        for (var p : rescue.patients()) {
            if (p.phase() == Phase.RIDING && wagons.stream().noneMatch(w -> w.unloading() == p.id())) continue;
            if (!near(players,p.x(),p.y(),p.z())) continue;
            double x = p.x(), z = p.z();
            double y = p.y() + switch (p.phase()) {
                case CARRIED, RIDING -> .82;
                case IN_BED -> .58;
                default -> .08;
            };
            if (p.phase() != Phase.IN_BED) actor(level,"pad"+p.id(),x,y,z,null,false);
            if (Rescue.withdrawalCart(p.cart()) && p.phase()==Phase.CARRIED)
                for(int sign:new int[]{-1,1})
                    actor(level,"column-"+p.id()+"/"+sign,x+sign*1.25,p.y(),z,"§a✚ Носилки",true);
            String color = p.phase() == Phase.BLEEDING ? "§c" : "§a";
            actor(level,"patient"+p.id(),x+.86,y+.31,z,color+"✚ "+label(rescue,p,campaign.ticks()),false);
        }
        actors.entrySet().removeIf(entry -> {
            if (seen.contains(entry.getKey()) && entry.getValue().isAlive()) return false;
            entry.getValue().discard();
            return true;
        });
    }

    private static boolean near(List<ServerPlayer> players, double x,double y,double z) {
        for (var p : players) if (p.distanceToSqr(x,y,z) <= 80*80) return true;
        return false;
    }

    private void actor(ServerLevel level, String key, double x, double y, double z, String label, boolean porter) {
        if (!level.isPositionEntityTicking(BlockPos.containing(x,y,z)) || !seen.add(key)) return;
        Entity entity = actors.get(key);
        boolean spawn = entity == null || !entity.isAlive();
        if (spawn) {
            entity = label == null ? WagonModels.stretcher(level) : EntityType.VILLAGER.create(level);
            if (entity == null) return;
            entity.addTag(Actors.ACTOR);
            entity.setInvulnerable(true);
            entity.setNoGravity(true);
            entity.noPhysics = true;
            if (entity instanceof Villager mob) {
                mob.setNoAi(true);
                mob.setPersistenceRequired();
                mob.setSilent(true);
                mob.setCanPickUpLoot(false);
                mob.setCustomNameVisible(true);
                if (porter) mob.setVillagerData(mob.getVillagerData().setProfession(VillagerProfession.LIBRARIAN));
            }
        }
        if (label != null && (entity.getCustomName() == null || !label.equals(entity.getCustomName().getString())))
            entity.setCustomName(Component.literal(label));
        if (!porter && label != null) entity.setPose(Pose.SLEEPING);
        entity.moveTo(x,y,z,0,0);
        if (spawn && level.addFreshEntity(entity)) actors.put(key,entity);
    }
}

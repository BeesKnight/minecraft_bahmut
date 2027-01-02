package ru.lastbahmut.platform;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.medical.FieldCare;
import ru.lastbahmut.solo.Solo;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.economy.ProductionPlan;

final class SoloFront {
    private SoloFront() {}
    private static Solo mode(ServerPlayer player,Match m) {
        if(m.campaign==null || !m.active() || m.campaign.finished() || m.s.team.size()!=1)return null;
        var s=m.campaign.solo();
        return s!=null && s.owns(Match.id(player)) && m.s.team.containsKey(Match.id(player))?s:null;
    }

    static String command(ServerPlayer player,Match m,String[] args) {
        var mode=mode(player,m);
        if(mode==null || m.campaign.paused())return "Доступно в одиночной кампании";
        if(args.length!=2)return "/lb solo next · другая задача. /lb solo escort · собрать охранение";
        return switch(args[1]) {
            case "next" -> mode.skip(m.time());
            case "escort" -> mode.call(m.campaign);
            default -> "Выберите next или escort";
        };
    }

    static boolean aid(Match m,ServerPlayer casualty,Medics.Injury wound) {
        if(mode(casualty,m)==null)return false;
        return m.campaign.soloAid(wound.x,wound.z,id->m.actors.canTreat(id,casualty));
    }

    static String industry(Campaign c) {
        var l=c.logistics();
        var tools=l.progress(Recipe.WORKSHOP);
        if(tools.rear()>0 && c.materials()>0)return "Кузница · выпущено в тыл "+tools.rear()*Recipe.WORKSHOP.quantity+
                " · остаток "+c.materials();
        var stock=l.available(0);
        var type=tools.reserved()?Recipe.WORKSHOP:stock.getOrDefault(Item.TIMBER,0)<40?Recipe.LUMBER:
                stock.getOrDefault(Item.STONE,0)<20?Recipe.QUARRY:Recipe.WORKSHOP;
        var job=l.progress(type);
        String title=switch(type){case LUMBER->"Древесина";case QUARRY->"Камень";default->"Стройматериалы";};
        if(job.trip()!=0)return title+" · обоз №"+job.trip()+(job.loaded()?" везёт груз":" за грузом");
        if(job.waiting()>0)return title+" · ждёт вывоза "+job.waiting();
        if(job.workers()>0 && job.reserved())return title+" · до выпуска "+ProductionPlan.time(job.left());
        var step=ProductionPlan.inspect(c,type);
        if(!step.open() && !c.friendlyAt(step.x(),step.z()))return switch(type) {
            case LUMBER -> "Для стройки нужна древесина из деревни";
            case QUARRY -> "Для стройки нужен камень с востока";
            default -> "Нет доступа к кузнице";
        };
        return title+" · "+(step.lock().isEmpty()?"можно назначить смену":step.lock());
    }

    static void marks(ServerPlayer player,Match m,List<Board.Mark> marks,ru.lastbahmut.campaign.Campaign.FirstShift shift) {
        var mode=mode(player,m);
        if(mode==null)return;
        var member=m.s.team.get(Match.id(player));
        if(member.down>0 || member.respawn>0) {
            var care=member.injury==null?null:member.injury.care;
            String aid=Medics.status(m,member);
            String key="";
            List<String> args=List.of();
            if(member.down>0 && care!=null && care.phase()==FieldCare.Phase.BLEEDING && care.helper()==null) {
                if(member.fieldRevived) {
                    key="repeat";
                    aid="Повторный подъём после госпиталя";
                } else if(mode.work()>0) {
                    key="nearby";
                    int seconds=Math.ceilDiv(Solo.TREATMENT-mode.work(),20);
                    aid="Медик рядом · "+seconds+" с";
                    args=List.of(Integer.toString(seconds));
                } else {
                    key=mode.medic()?"approaching":"absent";
                    aid=mode.medic()?"Медик идёт к вам":"Нет медика рядом";
                }
            }
            marks.add(new Board.Mark(player.getBlockX(),player.getBlockZ(),aid,0xffdae7c8,"soloStatus",false,false,
                    key.isEmpty()?"":"lastbahmut.06.medic."+key,args));
            return;
        }
        if(shift!=null && m.time()-shift.captured()<1200 && Math.hypot(player.getX()-shift.x(),player.getZ()-shift.z())<=20) {
            String hint=shift.waitSeconds()>0?"Закрепление · "+shift.waitSeconds()+" с":"B → Штаб · первая смена";
            marks.add(new Board.Mark(shift.x(),shift.z(),shift.name()+"   "+hint,0xffdae7c8,"soloStatus"));
            return;
        }
        var goal=mode.order();
        if(goal==null) {
            String wait=mode.waiting(m.time());
            if(wait.isEmpty() && m.campaign.preparationLeft()>0)wait=m.s.profile.equals("long")
                    ?"B → Штаб · выбрать рубеж и начать бой":"До начала боя можно укрепить рубеж";
            if(!wait.isEmpty())marks.add(new Board.Mark(player.getBlockX(),player.getBlockZ(),wait,0xffdae7c8,"soloStatus"));
            return;
        }
        marks.add(new Board.Mark(goal.x(),goal.z(),goal.caption(),0xffffc96b,"mission",false,false,goal.key(),goal.args()));
        marks.add(new Board.Mark(goal.x(),goal.z(),goal.status(),0xffdae7c8,"soloStatus"));
    }

    static Point post(ServerLevel level,Match m,ServerPlayer player,Medics.Injury wound) {
        var pos=choose(level,m,player,wound,false);
        if(m.campaign!=null && !pos.equals(m.campaign.reinforcementPoint()))
            player.sendSystemMessage(Component.literal("Сбор у передового знамени · "+pos.x()+" / "+pos.z()));
        return pos;
    }

    static Point preview(ServerLevel level,Match m,ServerPlayer player,Medics.Injury wound) {
        return choose(level,m,player,wound,true);
    }

    private static Point choose(ServerLevel level,Match m,ServerPlayer player,Medics.Injury wound,boolean preview) {
        if(m.campaign==null)return m.map.spawn(true);
        if(wound==null || wound.returnHome)return m.campaign.reinforcementPoint();
        var plan=m.campaign.operation(Match.id(player));
        int lane=plan==null || plan.target()==null?-1:ru.lastbahmut.maps.Grid.lane(plan.target().x(),m.map.width());
        return m.campaign.reinforcementPost(wound.x,wound.z,lane,candidate->safe(level,player,m,candidate,preview));
    }

    private static boolean safe(ServerLevel level,ServerPlayer player,Match m,Point at,boolean preview) {
        var feet=new BlockPos(at.x(),at.y(),at.z());
        var nav=m.campaign.navigation();
        if(!level.getWorldBorder().isWithinBounds(feet) || !nav.free(at.x()+.5,at.z()+.5)
                || nav.floor(at.x()+.5,at.z()+.5)!=at.y())return false;
        if(preview)for(int dx=-2;dx<=2;dx+=4)for(int dz=-2;dz<=2;dz+=4)
            if(!level.hasChunkAt(feet.offset(dx,0,dz)))return true;
        var floor=level.getBlockState(feet.below());
        if(!floor.isFaceSturdy(level,feet.below(),Direction.UP) || floor.is(Blocks.MAGMA_BLOCK)
                || floor.is(Blocks.CAMPFIRE) || floor.is(Blocks.SOUL_CAMPFIRE)
                || !level.isEmptyBlock(feet) || !level.isEmptyBlock(feet.above()))return false;
        var box=new AABB(at.x()+.15,at.y(),at.z()+.15,at.x()+.85,at.y()+1.9,at.z()+.85);
        return level.noCollision(player,box) && level.getEntitiesOfClass(LivingEntity.class,box.inflate(1),
                e->e!=player && e.isAlive() && !e.isSpectator()).isEmpty();
    }
}

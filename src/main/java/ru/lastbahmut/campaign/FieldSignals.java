package ru.lastbahmut.campaign;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.campaign.FieldRequests.Need;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.intelligence.Dispatch;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.strategy.General;

import static ru.lastbahmut.campaign.FieldRequests.Kind.*;

/** A one-second snapshot. Enemy information comes only from received patrols and addressed public reports. */
record FieldSignals(Campaign c,BattleMap map,Army army,Front front,Dispatch mail,BattleDamage damage,
                    Set<String> bandages,Set<String> repairers,General general) {
    private static boolean near(Player p,double x,double z,double distance) {
        return Math.hypot(p.x()-x,p.z()-z)<=distance;
    }
    List<Need> near(List<Player> online,OperationPlan plan,int group) {
        var team=online.stream().filter(p->p.active() && plan.member(p.id()) && plan.number(p.id())==group &&
                p.x()>=0 && p.x()<map.width() && p.z()>=0 && p.z()<map.length()).toList();
        if(team.isEmpty())return List.of();
        var result=new ArrayList<Need>();
        if(c.reserve()>0)for(var cart:c.withdrawal().breakdowns(c.logistics())) {
            if(!c.friendlyAt(cart.x(),cart.z()) || team.stream().noneMatch(p->near(p,cart.x(),cart.z(),128)))continue;
            var destination=c.logistics().store(cart.store());
            if(!front.flag(front.slot(destination.x(),destination.z())).ready(c.ticks()))continue;
            boolean post=front.flags().stream().anyMatch(f->f.owner()==Front.HUMAN && f.ready(c.ticks())
                    && Math.hypot(f.x-cart.x(),f.z-cart.z())<140);
            if(!post && Math.hypot(destination.x()-cart.x(),destination.z()-cart.z())>128)continue;
            result.add(new Need(CART,cart.incident(),cart.x(),cart.z(),"Обездвижена повозка №"+cart.wagon(),
                    cart.kit()?"Запросите у штаба мастера с комплектом или буксир со склада №"+cart.store():
                            "Попросите штаб выслать буксир со склада №"+cart.store()+". Нужен один человек.",
                    "Через минуту тыл попробует выслать буксир по открытой дороге. На буксире скорость ниже вдвое."));
        }
        if(c.rescue().wounded()>0)for(var w:c.rescue().patients()) {
            if(!c.rescue().veteranLeader(w.id()))continue;
            var unit=army.squad(w.squad());
            if(unit==null || !unit.retreating() && !c.withdrawal().active())continue;
            boolean bleeding=w.phase()==Rescue.Phase.BLEEDING;
            boolean possible=bleeding?bandages!=null && team.stream().anyMatch(p->bandages.contains(p.id())
                    && !c.rescue().busy(p.id()) && near(p,w.x(),w.z(),Math.min(48,(w.deadline()-c.ticks()-100)/5.0))):
                    c.reserve()>=3 && c.rescue().wagons().size()<2 && team.stream().anyMatch(p->near(p,w.x(),w.z(),80));
            if(possible)result.add(new Need(SERGEANT,w.id(),(int)w.x(),(int)w.z(),"Ранен сержант №"+w.id(),
                    bleeding?"Перевяжите сержанта или помогите другим раненым у дороги.":
                            "Вызовите санитарную повозку для сержанта или спасите других раненых.",
                    "Командование перейдёт к заместителю. Срок помощи остаётся прежним."));
        }
        if(damage!=null)for(var d:damage.damage())if(d.gate() && Math.abs(d.z()-map.spawn(false).z())<=38
                && team.stream().anyMatch(p->c.showDamage(d,p.x(),p.z())))
            result.add(new Need(BREACH,d.id(),d.x(),d.z(),"Пролом у цитадели",
                    "Займите проход или прикройте медиков.",
                    "Если есть настил, караул может заделать свободный проход за 45 с."));
        if(mail!=null)reports(team,result);
        for(var s:army.squads())if(s.human && s.pinned()) {
            for(long id:s.members) {
                var f=army.fighter(id);
                if(!f.archer() || f.arrows>=6 || team.stream().noneMatch(p->near(p,f.x,f.z,96)))continue;
                result.add(new Need(ARROWS,s.id,(int)f.x,(int)f.z,"Отряд №"+s.id+" · у лучника "+f.arrows+" стрел",
                        "Смените лучника у бойницы или прикройте подвоз.",
                        "Когда стрелы кончатся, лучник отойдёт от бойницы. Для подвоза нужны стрелы и возница."));
                break;
            }
        }
        for(var seen:general.friendly().reports(c.ticks())) {
            if(seen.count()<=0 || Grid.lane(seen.x(),map.width())!=0)continue;
            if(team.stream().anyMatch(p->near(p,seen.x(),seen.z(),200)))
                result.add(new Need(PATROL,seen.seen()+1,seen.x(),seen.z(),"Запад · донесение дозора",
                        "Проверьте подходы и устройте засаду или продвигайтесь по центру.",
                        "Противник продолжит свой манёвр. Донесение может устареть."));
        }
        long rest=general.pauseLeft(c.ticks());
        if(rest>=60L*Profile.SECOND && !c.evacuating())for(var p:team) {
            var f=front.flag(front.slot((int)p.x(),(int)p.z()));
            if(f.owner()!=Front.HUMAN || !f.ready(c.ticks()) || !c.roadSafe(p.x(),p.z()) || !near(p,f.x,f.z,128))continue;
            result.add(new Need(REST,c.ticks()+rest,f.x,f.z,"Передышка у знамени",
                    "Подберите трофеи, подготовьте новый рубеж или предложите перерыв.",
                    "До конца передышки новых крупных волн не будет. Стычки возможны."));
            break;
        }
        return result;
    }

    private void reports(List<Player> team,List<Need> result) {
        var post=mail.office();
        for(var loft:post.lofts()) {
            var at=loft.at();
            if(post.damaged(loft.id()) && repairers!=null
                    && army.fighters().stream().noneMatch(f->!f.human && f.distance2(at.x(),at.z())<=36)
                    && team.stream().anyMatch(p->repairers.contains(p.id()) && near(p,at.x(),at.z(),96)))
                result.add(new Need(LOFT,loft.id(),(int)at.x(),(int)at.z(),"Потеряна голубятня №"+loft.id(),
                        "Подойдите к штабу и восстановите голубятню в разделе разведки.",
                        "Почта ищет другой адрес. После истечения срока остаётся лишь примерное место."));
        }
        for(var p:team)for(var spot:mail.published(post.address(p.id()),c.ticks())) {
            if(!spot.target().startsWith("wagon:") || spot.expires()<=c.ticks() || !near(p,spot.x(),spot.z(),128))continue;
            result.add(new Need(CONVOY,spot.id(),spot.x(),spot.z(),"Замечен вражеский обоз",
                    "Перехватите груз или удержите рубеж. На карте последнее донесение.",
                    "Если обоз доберётся до места, враг получит его груз."));
        }
    }
}

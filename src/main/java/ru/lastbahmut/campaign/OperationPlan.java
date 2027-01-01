package ru.lastbahmut.campaign;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.solo.Solo;
import ru.lastbahmut.solo.WinterGoals;

/** Shared winter operation. Membership is independent of the original budget and of the solo escort. */
final class OperationPlan {
    private static final int DELAY=10*Profile.SECOND;
    private final Set<String> members=new LinkedHashSet<>();
    private final Set<String> ready=new LinkedHashSet<>();
    private final List<String> owners=new ArrayList<>(List.of("","",""));
    private long startAt;
    private int index=4;
    private long escort;
    private String report="";
    private WinterGoals.Route handover;

    boolean member(String id) { return members.contains(id); }
    void roster(Collection<String> team) {
        if(team.size()>12 || team.stream().anyMatch(id->!Campaign.validPlayer(id)))
            throw new IllegalArgumentException("Неверный состав операции");
        if(members.size()==team.size() && members.containsAll(team))return;
        members.clear();
        members.addAll(team);
        owners.replaceAll(id->members.contains(id)?id:"");
        cancel();
    }

    boolean duty(String id,int task) {
        if(!member(id) || task<0 || task>owners.size())return false;
        if(task>0 && !owners.get(task-1).isEmpty())return false;
        int previous=owners.indexOf(id);
        if(previous<0 && task==0)return false;
        if(previous>=0)owners.set(previous,"");
        if(task>0)owners.set(task-1,id);
        return true;
    }

    /** A changed objective or roster requires fresh consent, even for the same three roles. */
    void cancel() {
        ready.clear();
        startAt=0;
    }
    boolean ready(String id,boolean yes,long now,long deadline) {
        if(!member(id) || now>=deadline)return false;
        if(!yes) {
            if(!ready.remove(id))return false;
            startAt=0;
        } else {
            if(now+DELAY>=deadline || !ready.add(id))return false;
            if(ready.size()==members.size())startAt=now+DELAY;
        }
        return true;
    }
    int countdown(long now) {
        return (int)Math.max(0,Math.ceilDiv(startAt-now,Profile.SECOND));
    }
    boolean due(long now) { return startAt!=0 && now>=startAt; }

    void propose(int target) {
        if(index!=target || handover!=null)cancel();
        index=target;
        handover=null;
        report="";
    }
    void inherit(Solo solo,Front front) {
        escort=solo.escort();
        report=solo.lastMessage();
        var goal=solo.order();
        if(goal==null)return;
        for(int i=0;i<front.flags().size();i++) {
            var f=front.flag(i);
            if(f.x==goal.x() && f.z==goal.z()) {
                index=i;
                return;
            }
        }
        // A medic, convoy escort or siege mission may be in progress away from any flag.
        handover=new WinterGoals.Route(-1,goal.x(),goal.z(),goal.caption(),"задача сержанта");
    }
    long escort(Army army) {
        var squad=army.squad(escort);
        return squad!=null && !squad.demobilizing?escort:0;
    }

    private String summary(Front front,long now,boolean preparation) {
        var f=front.flag(index);
        String state;
        if(preparation)state="Сбор у ворот · подготовьте отряд и припасы";
        else if(handover!=null)state="Продолжите задачу сержанта";
        else if(f.disputed())state="Бой за знамя · вытесните врага из круга";
        else if(f.owner()!=Front.HUMAN)
            state=front.connects(index)?WinterGoals.approach(index):"Восстановите дорогу к рубежу";
        else if(!f.supplied())state="Рубеж отрезан · верните снабжение";
        else if(!f.ready(now))state="Закрепитесь у знамени";
        else state=WinterGoals.secured(index,front.bridgeOpen());
        if(!front.bridgeOpen())state="Мост разрушен · путь через брод. "+state;
        return report.isEmpty()?state:state+" · "+report;
    }
    Campaign.Operation view(String id,Front front,long now,boolean preparation,Army army,long currentEscort) {
        var f=front.flag(index);
        var route=handover!=null?handover:
                new WinterGoals.Route(index,f.x,f.z,WinterGoals.name(index),WinterGoals.benefit(index));
        boolean held=f.owner()==Front.HUMAN;
        var tasks=preparation?List.of("Собрать отряд","Подготовить обоз","Укрепить ворота"):
                List.of(held?"Охранять знамя":"Занять знамя",held?"Прикрывать подвоз":"Доставить отряд","Укрепить рубеж");
        return new Campaign.Operation(route,summary(front,now,preparation),tasks,List.copyOf(owners),owners.indexOf(id)+1,
                ready.contains(id),ready.size(),members.size(),countdown(now),currentEscort!=0?currentEscort:escort(army));
    }
    void validate(BattleMap map,Army army,long now,long deadline) {
        var unique=new HashSet<String>();
        if(index<0 || index>=map.flags().size() || members.size()>12 ||
                members.stream().anyMatch(id->!Campaign.validPlayer(id)) || !members.containsAll(ready)
                || owners.size()!=3 || owners.stream().anyMatch(id->id==null ||
                !id.isEmpty() && (!members.contains(id) || !unique.add(id)))
                || startAt!=0 && (startAt<=now || startAt>now+DELAY || startAt>=deadline)
                || (startAt!=0)!=(!ready.isEmpty() && ready.size()==members.size())
                || !ready.isEmpty() && deadline<=now || report==null || report.length()>256
                || handover!=null && (handover.index()!=-1 || handover.x()<0 || handover.x()>=map.width()
                || handover.z()<0 || handover.z()>=map.length() || handover.title()==null
                || handover.title().length()>128 || handover.benefit()==null || handover.benefit().length()>128))
            throw new IllegalArgumentException("Повреждён план операции");
        var guard=army.squad(escort);
        if(escort!=0 && (guard==null?!army.wasIssued(escort):!guard.human || guard.guard()))
            throw new IllegalArgumentException("Неверное охранение");
    }
}

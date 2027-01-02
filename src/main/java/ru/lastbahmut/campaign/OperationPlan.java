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
    private static final class Wing {
        int index;
        final List<String> owners=new ArrayList<>(List.of("","",""));
        Wing(int index) {this.index=index;}
        boolean duty(String id,int task) {
            if(task<0 || task>owners.size() || task>0 && !owners.get(task-1).isEmpty())return false;
            int previous=owners.indexOf(id);
            if(previous<0 && task==0)return false;
            if(previous>=0)owners.set(previous,"");
            if(task>0)owners.set(task-1,id);
            return true;
        }
    }
    private final Wing first=new Wing(4);
    private final Wing second=new Wing(3);
    private final Set<String> right=new LinkedHashSet<>();
    private int priority=1;
    private final transient Set<String> inactive=new HashSet<>();
    private long startAt;
    private long escort;
    private String report="";
    private WinterGoals.Route handover;

    boolean member(String id) { return members.contains(id); }
    boolean split() {return members.size()>=7;}
    private Wing group(String id) {return split() && right.contains(id)?second:first;}
    int number(String id) {return group(id)==first?1:2;}
    int lane(String id) {return group(id).index%3;}
    int supplyLane() {return !split()?-1:(priority==1?first:second).index%3;}
    int watchPost() {
        return !split() && members.size()>=3 && handover==null && first.owners.getFirst().isEmpty()?first.index:-1;
    }

    void roster(Collection<String> team,Front front) {
        if(team.size()>12 || team.stream().anyMatch(id->!Campaign.validPlayer(id))
                || team.size()!=new HashSet<>(team).size())
            throw new IllegalArgumentException("Неверный состав операции");
        if(members.size()==team.size() && members.containsAll(team))return;
        boolean wasSplit=split();
        var newcomers=new ArrayList<>(team);
        newcomers.removeAll(members);
        members.clear();
        members.addAll(team);
        inactive.retainAll(members);
        right.retainAll(members);
        if(split()) {
            if(!wasSplit) {
                // Keep existing volunteers on the original operation when the seventh player joins.
                right.removeAll(first.owners);
                for(var id:new ArrayList<>(members).reversed()) {
                    if(right.size()>=members.size()/2)break;
                    if(!first.owners.contains(id))right.add(id);
                }
                if(handover==null && (first.index==second.index || front.flag(second.index).owner()==Front.HUMAN))
                    second.index=WinterGoals.choices(front).stream().mapToInt(WinterGoals.Route::index)
                        .filter(i->i!=first.index).findFirst().orElse(first.index%3==0?4:3);
            } else {
                int left=members.size()-right.size()-newcomers.size();
                for(var id:newcomers) {
                    if(right.size()<left)right.add(id);
                    else left++;
                }
            }
            if(right.isEmpty())right.add(new ArrayList<>(members).getLast());
            if(right.size()==members.size())right.remove(members.iterator().next());
        } else {
            // At six the priority route becomes the common one. Keep the spare route for a return.
            if(wasSplit && priority==2) {
                int old=first.index;
                first.index=second.index;
                second.index=old;
                handover=null;
                report="";
                var left=new LinkedHashSet<>(members);
                left.removeAll(right);
                right.clear();
                right.addAll(left);
                for(int i=0;i<first.owners.size();i++)first.owners.set(i,second.owners.get(i));
            }
            priority=1;
        }
        first.owners.replaceAll(id->members.contains(id) && group(id)==first?id:"");
        second.owners.replaceAll(id->members.contains(id) && group(id)==second?id:"");
        cancel();
    }

    void attendance(List<Campaign.Player> online) {
        if(!split())return;
        inactive.clear();
        inactive.addAll(members);
        for(var player:online)if(player.active())inactive.remove(player.id());
    }
    void absent(String id) {inactive.add(id);}
    boolean senior(String id,String chief,String deputy) {
        if(!member(id) || inactive.contains(id))return false;
        var wing=group(id);
        if(members.contains(chief) && group(chief)==wing && !inactive.contains(chief))return id.equals(chief);
        if(members.contains(deputy) && group(deputy)==wing && !inactive.contains(deputy))return id.equals(deputy);
        for(var who:members)if(group(who)==wing && !inactive.contains(who))return id.equals(who);
        return false;
    }
    boolean switchGroup(String id,int to) {
        if(!split() || !member(id) || inactive.contains(id) || to<1 || to>2 || number(id)==to)return false;
        if(to==1?right.size()==1:members.size()-right.size()==1)return false;
        group(id).duty(id,0);
        if(to==2)right.add(id);
        else right.remove(id);
        cancel();
        return true;
    }
    boolean prioritize(int to) {
        if(!split() || to<1 || to>2 || to==priority)return false;
        priority=to;
        return true;
    }
    boolean assigned(String id) {return member(id) && group(id).owners.contains(id);}
    boolean duty(String id,int task) {return member(id) && group(id).duty(id,task);}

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

    void propose(String id,int target) {
        var wing=group(id);
        if(wing.index!=target || wing==first && handover!=null)cancel();
        wing.index=target;
        if(wing==first) {
            handover=null;
            report="";
        }
    }
    private WinterGoals.Route route(Wing wing,Front front) {
        if(wing==first && handover!=null)return handover;
        var f=front.flag(wing.index);
        return new WinterGoals.Route(wing.index,f.x,f.z,WinterGoals.name(wing.index),WinterGoals.benefit(wing.index));
    }
    Campaign.Wing wing(String id,Front front,boolean hq,int reserve,String shortage) {
        return new Campaign.Wing(number(id),priority,members.size()-right.size(),right.size(),
                route(group(id)==first?second:first,front),hq,reserve,shortage);
    }
    void inherit(Solo solo,Front front) {
        escort=solo.escort();
        report=solo.lastMessage();
        var goal=solo.order();
        if(goal==null)return;
        for(int i=0;i<front.flags().size();i++) {
            var f=front.flag(i);
            if(f.x==goal.x() && f.z==goal.z()) {
                first.index=i;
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

    private String summary(Wing wing,Front front,long now,boolean preparation) {
        int index=wing.index;
        var f=front.flag(index);
        String state;
        if(preparation)state="Сбор у ворот · подготовьте отряд и припасы";
        else if(wing==first && handover!=null)state="Продолжите задачу сержанта";
        else if(f.disputed())state="Бой за знамя · вытесните врага из круга";
        else if(f.owner()!=Front.HUMAN)
            state=front.connects(index)?WinterGoals.approach(index):"Восстановите дорогу к рубежу";
        else if(!f.supplied())state="Рубеж отрезан · верните снабжение";
        else if(!f.ready(now))state="Закрепитесь у знамени";
        else state=WinterGoals.secured(index,front.bridgeOpen());
        if(!front.bridgeOpen())state="Мост разрушен · путь через брод. "+state;
        return report.isEmpty() || wing!=first?state:state+" · "+report;
    }
    Campaign.Operation view(String id,Front front,long now,boolean preparation,Army army,long currentEscort,PostWatch watch) {
        var wing=group(id);
        var f=front.flag(wing.index);
        var route=route(wing,front);
        var owners=wing.owners;
        boolean held=f.owner()==Front.HUMAN;
        var tasks=preparation?List.of("Собрать отряд","Подготовить обоз","Укрепить ворота"):
                List.of(held?"Охранять знамя":"Занять знамя",held?"Прикрывать подвоз":"Доставить отряд","Укрепить рубеж");
        String text=summary(wing,front,now,preparation);
        if(!preparation && held && watchPost()>=3)
            text+=" · "+(watch==null?"У ворот нет свободного караула":watch.status(army));
        return new Campaign.Operation(route,text,tasks,List.copyOf(owners),owners.indexOf(id)+1,
                ready.contains(id),ready.size(),members.size(),countdown(now),currentEscort!=0?currentEscort:escort(army));
    }
    void validate(BattleMap map,Army army,long now,long deadline) {
        var unique=new HashSet<String>();
        for(var wing:List.of(first,second))if(wing.index<0 || wing.index>=map.flags().size() ||
                wing.owners.size()!=3 || wing.owners.stream().anyMatch(id->id==null ||
                !id.isEmpty() && (!members.contains(id) || group(id)!=wing || !unique.add(id))))
            throw new IllegalArgumentException("Неверные задачи группы");
        if(members.size()>12 || priority<1 || priority>(split()?2:1) || !members.containsAll(right)
                || split() && (right.isEmpty() || right.size()==members.size())
                || members.stream().anyMatch(id->!Campaign.validPlayer(id)) || !members.containsAll(ready)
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

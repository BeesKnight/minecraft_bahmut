package ru.lastbahmut.solo;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.military.Army;

/** Events follow the actual map. No reads of unseen enemy units or generation of quest-only entities. */
final class Objectives {
    private static final long DEFER=2L*ru.lastbahmut.campaign.Profile.MINUTE;
    private enum Duty {
        MUSTER("Соберите охранение у казармы"), FORGE("Запустите смену в кузнице"),
        ESCORT("Ведите обоз"), RESCUE("Перевяжите раненого · H"),
        DEFEND("Отбейте знамя"), PUSH("Удержите круг у знамени"), CROSS("Перейдите реку"),
        ASSAULT("Отключите магнетит"), YARD("Удержите внешний двор");
        final String text;
        Duty(String text) { this.text=text; }
    }
    record Target(Duty task,long id,int x,int z) {
        String key() { return task.name()+"-"+id; }
        double distance(Player p) { return Math.hypot(p.x()-x,p.z()-z); }
    }

    private Target target;
    private Set<String> paid=new HashSet<>();
    private Map<String,Long> deferred=new LinkedHashMap<>();
    // Load saves that only remembered the last postponed objective.
    private String skipped;
    private int step;
    private long started,ignoreUntil,lastPresent=-1;
    private double distance;
    private boolean nearby,chosen,winter;
    void winter(boolean active){winter=active;}

    Target current() { return target; }
    boolean defendingYard() { return target != null && target.task == Duty.YARD; }
    int completed() { return paid.size(); }
    private String pushKey() {
        if (!winter) return "push";
        return switch ((int)target.id) {
            case 3, 4, 5, 7, 8, 9, 10, 13, 14, 16, 19, 22, 23, 25, 28, 29 -> "winter." + target.id;
            default -> switch ((int)target.id % 3) {
                case 0 -> "winter.west";
                case 1 -> "winter.center";
                default -> "winter.east";
            };
        };
    }

    String key() {
        String suffix = switch (target.task) {
            case PUSH -> pushKey();
            case ASSAULT -> "assault." + ru.lastbahmut.maps.MagnetRoom.of("mob" + target.id % 3)
                    .name().toLowerCase(java.util.Locale.ROOT);
            default -> target.task.name().toLowerCase(java.util.Locale.ROOT);
        };
        return "lastbahmut.04.solo." + suffix;
    }

    List<String> args() {
        return switch (target.task) {
            case MUSTER, DEFEND -> List.of(Integer.toString(step / 2));
            case ESCORT -> List.of(Integer.toString((int)distance));
            case ASSAULT -> List.of(Integer.toString(step));
            case PUSH -> switch (pushKey()) {
                case "push", "winter.west", "winter.center", "winter.east" ->
                        List.of(Long.toString(1 + target.id / 3), Integer.toString(step));
                default -> List.of(Integer.toString(step));
            };
            default -> List.of();
        };
    }

    String caption() {
        if(target==null)return "";
        var text=target.task.text;
        if(target.task==Duty.ASSAULT)text+=" "+ru.lastbahmut.maps.MagnetRoom.of("mob"+target.id%3).title;
        if(target.task==Duty.PUSH) {
            if(winter)
                text=WinterGoals.name((int)target.id)+" · захватить рубеж";
            else text+=" · сектор "+(1+target.id/3);
        }
        return text+switch(target.task) {
            case ESCORT -> "  "+(int)distance+"/32 м";
            case PUSH,ASSAULT -> step>0?"  "+step+"%":"";
            case DEFEND -> "  "+(step/2)+"/10 с";
            case MUSTER -> "  "+(step/2)+"/4 с";
            default -> "";
        };
    }

    private boolean available(Target t,long now) {
        return (t.task==Duty.PUSH || !paid.contains(t.key())) && deferred.getOrDefault(t.key(),0L)<=now;
    }
    private void defer(long now) {
        deferred.put(target.key(),now+DEFER);
        target=null;
    }

    long waitingSeconds(long now) {
        long next=deferred.values().stream().mapToLong(Long::longValue).filter(t->t>now).min().orElse(0);
        return next==0?0:Math.ceilDiv(next-now,20);
    }

    String skip(long now) {
        if(target==null) {
            long seconds=waitingSeconds(now);
            return seconds==0?"Ожидайте следующую задачу":"Задачи отложены · "+seconds+" с";
        }
        defer(now);
        return "Задача отложена на две минуты.";
    }

    Front.Point cover(Front front,Player p) {
        if(target==null || target.distance(p)>17)return null;
        return target.task==Duty.PUSH || target.task==Duty.DEFEND ? front.flag((int)target.id) : null;
    }

    private static Target flag(Duty task,int index,Front.Point point) {
        return new Target(task,index,point.x,point.z);
    }
    void openFront(int index,Front.Point point,long tick,Consumer<String> log) {
        begin(flag(Duty.PUSH,index,point),tick,log);
        deferred.remove(target.key());
        chosen=true;
    }
    private static Target site(Duty task,BattleMap.Point at) {
        return new Target(task,0,at.x(),at.z());
    }
    private void begin(Target order,long now,Consumer<String> log) {
        if(order==null || target!=null && target.key().equals(order.key()))return;
        target=order;started=now;lastPresent=-1;
        nearby=false;chosen=false;step=0;distance=0;
        log.accept("Задача · "+caption()+"   "+order.x+" / "+order.z);
    }

    private Target alert(Campaign c,Front front,Player p,long now) {
        Target best=null;
        double range=320;
        int i=0;
        for(var f:front.flags()) {
            var point=flag(Duty.DEFEND,i++,f);
            if(f.owner()!=Front.HUMAN || !f.contested() || !available(point,now))continue;
            double d=point.distance(p);
            if(d<range) { range=d;best=point; }
        }
        if(best!=null)return best;
        for(var v:c.rescue().patients()) {
            if(v.phase()!=Rescue.Phase.BLEEDING || v.cart()!=0 || v.deadline()<=now+120)continue;
            var aid=new Target(Duty.RESCUE,v.id(),(int)v.x(),(int)v.z());
            if(aid.distance(p)<=40 && available(aid,now) && c.visible(p.x(),p.z(),v.x(),v.z()))return aid;
        }
        if(target!=null && target.distance(p)<70)return null;
        for(var t:c.convoys())if(t.human() && t.boxes()>0) {
            var trip=new Target(Duty.ESCORT,t.id(),(int)t.x(),(int)t.z());
            if(trip.distance(p)<=24 && available(trip,now))return trip;
        }
        return null;
    }

    private Target select(Campaign c,BattleMap map,Front front,Player p,Army.Squad team,long now) {
        if(c.preparationLeft()>0) {
            if(map.id().equals("long"))return null;
            var muster=site(Duty.MUSTER,map.point("barracks"));
            if(team!=null && team.action.equals("follow") && available(muster,now))return muster;
            var forge=site(Duty.FORGE,map.point("workshop"));
            if(available(forge,now))return forge;
            return null;
        }
        Target best=null;
        double score=Double.POSITIVE_INFINITY;
        // First unoccupied position in each lane. Do not send the player on a tour of the rear.
        for(int lane=0;lane<3;lane++) {
            for(int i=lane;i<map.sectors()*3;i+=3) {
                var flag=front.flag(i);
                if(flag.owner()==Front.HUMAN)continue;
                Target post=flag(Duty.PUSH,i,flag);
                if(!available(post,now) || !front.connects(i))break;
                double travel=post.distance(p);
                // Link the first local industry to its next input when the neighbouring fronts are equally close.
                if(winter && (i==4 || i==5 && front.flag(4).owner()==Front.HUMAN))travel-=32;
                if(travel<score) { best=post;score=travel; }
                break;
            }
        }
        var magnets=front.magnets();
        for(int i=0;i<magnets.size();i++) {
            var m=magnets.get(i);
            if(m.owner()!=Front.MOB || m.disabled())continue;
            if(winter && p.z()<m.z-670 && front.flag(27+i%3).owner()!=Front.HUMAN)continue;
            Target attack=flag(Duty.ASSAULT,i,m);
            if(!available(attack,now))continue;
            double d=attack.distance(p);
            if(d<score) { best=attack;score=d; }
        }
        var river=map.point("bridge");
        if(best!=null && best.z>river.z() && p.z()<river.z()-map.riverRadius() &&
                river.z()-p.z()<350) {
            int x=front.bridgeOpen()?river.x():map.point("westA").x();
            var crossing=new Target(Duty.CROSS,0,x,river.z()+map.riverRadius()+7);
            if(available(crossing,now))return crossing;
        }
        return best;
    }

    private transient Solo.Hint notice;
    private void finish(Campaign c,Consumer<String> log) {
        String label=target.task.text;
        boolean first=paid.size()<96 && paid.add(target.key());
        boolean gift=first && paid.size()<=24 && c.logistics().open(0)
                && c.logistics().deposit(0,Map.of(Item.FOOD,4,Item.ARROWS,12));
        log.accept("Выполнено · "+label+(gift?" · в тыл доставлены 4 пайка и 12 стрел":""));
        notice=gift ? Solo.Hint.of("Выполнено · +4 пайка и 12 стрел в тылу","reward")
                : Solo.Hint.of("Задача выполнена","complete");
        target=null;
    }

    private void check(Campaign c,Army army,BattleMap map,Front front,Player p,Army.Squad team,long now,
                       Consumer<String> log) {
        double d=target.distance(p);
        if(d<=12 && (target.task!=Duty.ASSAULT ||
                front.inRoom(front.magnets().get((int)target.id),p.x(),p.z(),p.id(),0)))lastPresent=now;
        if(!chosen && now-started>12000 && d>64) { defer(now);return; }
        switch(target.task) {
            case MUSTER -> {
                if(team==null || !team.action.equals("follow")) {target=null;return;}
                step=d<=12 && army.lead(team).distance2(target.x,target.z)<=16*16?step+1:0;
                if(step>=8)finish(c,log);
            }
            case FORGE -> {
                if(d<=14 && c.logistics().shifts(c::ready).stream().anyMatch(shift->
                        shift.workers()>0 && c.logistics().location(shift.recipe()).equals("workshop")))finish(c,log);
            }
            case CROSS -> {
                var bridge=map.point("bridge");
                int x=front.bridgeOpen()?bridge.x():map.point("westA").x();
                if(x!=target.x)target=null;
                else if(p.z()>bridge.z()+map.riverRadius() && d<=16)finish(c,log);
            }
            case YARD -> {
                var opening = c.openingBattle();
                if (opening == null || !opening.active()) target = null;
            }
            case DEFEND -> {
                var flag=front.flag((int)target.id);
                if(flag.owner()!=Front.HUMAN || d>320)target=null;
                else if(now-started>2400 && d>24)defer(now);
                else {
                    step=!flag.contested() && d<=12?step+1:0;
                    if(step>=20)finish(c,log);
                }
            }
            case PUSH,ASSAULT -> {
                boolean flag=target.task==Duty.PUSH;
                var point=flag?front.flag((int)target.id):front.magnets().get((int)target.id);
                if(flag && point.owner()!=Front.HUMAN && !front.connects((int)target.id)) {
                    target=null;
                    return;
                }
                step=point.progress()*100/point.required();
                if(flag?point.owner()==Front.HUMAN:point.disabled()) {
                    if(lastPresent>=0 && now-lastPresent<=100)finish(c,log);
                    else target=null;
                }
            }
            case RESCUE -> {
                var casualty=c.rescue().patients().stream().filter(t->t.id()==target.id).findFirst().orElse(null);
                if(casualty==null || d>80 || casualty.cart()!=0)target=null;
                else if(casualty.phase()!=Rescue.Phase.BLEEDING) {
                    if(d<=6)finish(c,log);else target=null;
                }
            }
            case ESCORT -> {
                var cart=c.convoys().stream().filter(t->t.human() && t.id()==target.id).findFirst().orElse(null);
                if(cart==null || d>48) {target=null;return;}
                if(now-started>1800) {defer(now);return;}
                var updated=new Target(Duty.ESCORT,cart.id(),(int)cart.x(),(int)cart.z());
                if(nearby && updated.distance(p)<=16)
                    distance+=Math.min(5,Math.hypot(target.x-updated.x,target.z-updated.z));
                target=updated;nearby=target.distance(p)<=16;
                if(distance>=32)finish(c,log);
            }
        }
    }

    Solo.Hint tick(Campaign c,Army army,BattleMap map,Front front,Player p,Army.Squad team,Consumer<String> log) {
        notice=null;
        long now=c.ticks();
        if(!deferred.isEmpty())deferred.values().removeIf(until->until<=now);
        if(target!=null && c.preparationLeft()==0 && switch(target.task) {
            case MUSTER,FORGE->true;
            default->false;
        })target=null;
        if(target!=null)check(c,army,map,front,p,team,now,log);
        var yard = WinterGoals.opening(c.openingBattle(), front);
        if (yard != null) {
            var defend = new Target(Duty.YARD, yard.index(), yard.x(), yard.z());
            if (target == null && available(defend, now)) begin(defend, now, log);
            return notice;
        }
        if(now%40==1 && c.preparationLeft()==0 && (target==null || !chosen && (target.task==Duty.PUSH || target.task==Duty.CROSS)))
            begin(alert(c,front,p,now),now,log);
        if(target==null)begin(select(c,map,front,p,team,now),now,log);
        return notice;
    }

    void validate(BattleMap map,long now) {
        if(started<0 || started>now || ignoreUntil<0 || ignoreUntil>now+DEFER || lastPresent< -1 || lastPresent>now
                || step<0 || step>100 || !(distance>=0 && distance<=38) || paid==null || paid.size()>96
                || deferred==null || deferred.size()>256 || deferred.entrySet().stream().anyMatch(e->
                    e.getKey()==null || e.getKey().length()>48 || e.getValue()==null || e.getValue()<0 || e.getValue()>now+DEFER)
                || paid.stream().anyMatch(k->k==null || k.length()>48) || skipped!=null && skipped.length()>48)
            throw new IllegalArgumentException("Повреждён журнал задач");
        if(skipped!=null && ignoreUntil>now && deferred.isEmpty())deferred.put(skipped,ignoreUntil);
        skipped=null;
        ignoreUntil=0;
        if(target==null)return;
        if(target.task==null || target.id<0 || target.x<0 || target.z<0 || target.x>=map.width() || target.z>=map.length()
                || switch(target.task) {
                    case DEFEND,PUSH,YARD -> target.id>=map.flags().size();
                    case ASSAULT -> target.id>=6;
                    case RESCUE,ESCORT -> target.id==0;
                    default -> target.id!=0;
                })throw new IllegalArgumentException("Повреждена цель задачи");
    }
}

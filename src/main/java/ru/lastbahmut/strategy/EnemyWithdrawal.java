package ru.lastbahmut.strategy;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.economy.EnemyIndustry;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;

/** Winter workshops accumulate three minutes of production. A threatened shop can ship the finished
 * units early. The guard walks back under its own ID and a destroyed cart is never credited twice. */
public final class EnemyWithdrawal {
    private static final List<String> SITES=List.of("siege","necropolis","foundry","camp");
    private static final int CYCLE=180;
    private static final class Plant {
        int work;
        long guard;
        General.DepotOrder order;
    }
    private final Map<String,Plant> sites=new LinkedHashMap<>();
    private int evacuated,abandoned;

    /** Detach only soldiers already charged to the starting garrison. */
    public EnemyWithdrawal(BattleMap map,Army army,int guards) {
        var yard=map.spawn(false);
        for(var site:SITES) {
            var plant=new Plant();
            sites.put(site,plant);
            if(guards<=0)continue;
            var team=army.form(Army.ENEMY,List.of("infantry"),yard.x(),yard.z());
            plant.guard=team.id;
            watch(army,team,map.point(site));
            guards--;
        }
    }

    private static void watch(Army army,Army.Squad guard,BattleMap.Point at) {
        guard.issue("cover",at.x(),at.z()-10,army.lead(guard));
    }

    private static void withdraw(BattleMap map, Army army, Army.Squad guard) {
        if (guard == null) return;
        var yard = map.spawn(false);
        if (!guard.action.equals("cover") || guard.x != yard.x() || guard.z != yard.z()-10)
            watch(army,guard,yard);
    }

    private static int quantity(String site,int players,int difficulty) {
        int full=switch(site) {
            case "siege" -> 6+difficulty*2;
            case "camp" -> 10+difficulty*2;
            default -> 12+difficulty*4;
        };
        return Math.max(1,Profile.scale(full,players));
    }

    public void second(BattleMap map,Front front,Army army,Convoys traffic,EnemyIndustry industry,
                       long now,int players,int difficulty,boolean receiving) {
        for(var site:SITES) {
            var plant=sites.get(site);
            var at=map.point(site);
            var flag=front.flag(front.slot(at.x(),at.z()));
            var guard=army.squad(plant.guard);
            if(flag.owner()!=Front.MOB) {
                if (plant.order != General.DepotOrder.EVACUATE && plant.order != General.DepotOrder.ABANDON) {
                    if (plant.work > 0 || guard != null) abandoned++;
                    plant.order = General.DepotOrder.ABANDON;
                    withdraw(map,army,guard);
                }
                plant.work=0;
                continue;
            }
            int batch=quantity(site,players,difficulty);
            if(flag.contested() || flag.disputed()) {
                if(plant.order==General.DepotOrder.EVACUATE || plant.order==General.DepotOrder.ABANDON)continue;
                int goods=plant.work*batch/CYCLE;
                var decision=General.depotOrder(guard!=null,flag.progress(),receiving && flag.supplied(),goods>0);
                if(plant.order==decision)continue;
                plant.order=decision;
                if(decision==General.DepotOrder.DEFEND) {
                    guard.issue("cover",flag.x,flag.z,army.lead(guard));
                    continue;
                }
                withdraw(map,army,guard);
                if(decision==General.DepotOrder.EVACUATE) {
                    if(goods>0)traffic.dispatchEnemy(map,site,goods,true);
                    evacuated++;
                } else abandoned++;
                plant.work=0;
                continue;
            }
            if(!flag.ready(now) || !industry.running(site))continue;
            if(plant.order!=null) {
                if(guard!=null)watch(army,guard,at);
                plant.order=null;
            }
            if(plant.work<CYCLE)plant.work++;
            if(receiving && plant.work==CYCLE) {
                traffic.dispatchEnemy(map,site,batch,false);
                plant.work=0;
            }
        }
    }

    public String report() { return "Вывоз цехов "+evacuated+" · брошено "+abandoned; }

    public void validate(Army army) {
        if(sites.size()!=SITES.size() || !sites.keySet().containsAll(SITES) || evacuated<0 || abandoned<0)
            throw new IllegalArgumentException("Неверный план отхода цехов");
        var guards=new HashSet<Long>();
        for(var plant:sites.values()) {
            var group=army.squad(plant.guard);
            if(plant.work<0 || plant.work>CYCLE || plant.work!=0 && (plant.order==General.DepotOrder.EVACUATE
                    || plant.order==General.DepotOrder.ABANDON) || plant.guard!=0 && (!guards.add(plant.guard)
                    || (group==null?!army.wasIssued(plant.guard):group.human || group.members.size()!=1)))
                throw new IllegalArgumentException("Неверный остаток цеха или караул");
        }
    }
}

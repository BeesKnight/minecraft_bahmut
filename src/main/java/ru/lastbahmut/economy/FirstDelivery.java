package ru.lastbahmut.economy;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.maps.BattleMap;

/** The opening shift is shared by the company. Its receipt follows one physical payload,
 * even when a later shift changes workshops or arrives at another store first. */
public final class FirstDelivery {
    public enum Phase { PRODUCTION, WAITING, PICKUP, HAUL, RECEIVED, LOST }
    public enum Motion { NONE, CALCULATING, NO_PATH, READY, ARRIVED }
    public record View(String site,Recipe type,Phase phase,int x,int z,long trip,int destination,
                       int seconds,int freeAfter,String status,Motion motion) {
        public View(String site,Recipe type,Phase phase,int x,int z,long trip,int destination,
                    int seconds,int freeAfter,String status) {
            this(site,type,phase,x,z,trip,destination,seconds,freeAfter,status,Motion.NONE);
        }
    }
    private record Load(String site,long trip,Phase phase,int x,int z,int destination,int freeAfter) {}
    private final Map<Recipe,Load> shipments=new EnumMap<>(Recipe.class);
    private static final List<Recipe> LINE=List.of(Recipe.LUMBER,Recipe.FARM);

    private static boolean opening(Recipe type,String site) {
        return type==Recipe.LUMBER && "sawmill".equals(site)
                || type==Recipe.FARM && ("farm".equals(site) || "farmEast".equals(site));
    }

    // A cart sent to the plant is still empty. Losing it must not write off the waiting batch.
    void loaded(Depot depot,Recipe type,long trip) {
        String site=depot.location(type);
        if(opening(type,site) && depot.progress(type).made()==1)
            shipments.putIfAbsent(type,new Load(site,trip,Phase.HAUL,0,0,-1,0));
    }
    void finish(Recipe type,long trip,int x,int z,int destination,int freeAfter) {
        var load=shipments.get(type);
        if(load!=null && load.trip==trip && load.phase==Phase.HAUL)
            shipments.put(type,new Load(load.site,trip,destination<0?Phase.LOST:Phase.RECEIVED,x,z,destination,freeAfter));
    }

    List<View> view(Depot depot,BattleMap map,Predicate<String> ready) {
        if(!map.id().equals("long"))return List.of();
        var result=new ArrayList<View>(2);
        for(var type:LINE) {
            var load=shipments.get(type);
            if(load!=null && load.phase!=Phase.HAUL) {
                result.add(new View(load.site,type,load.phase,load.x,load.z,load.trip,load.destination,0,load.freeAfter,""));
                continue;
            }
            String site=load==null?depot.location(type):load.site;
            if(!opening(type,site))continue;
            var p=depot.progress(type);
            if(load==null && (p.made()>1 || p.made()==1 && p.waiting()==0
                    || p.made()==0 && p.workers()==0 && !p.reserved()))continue;
            var cart=depot.network.traffic().collection(type,load==null?0:load.trip);
            if(cart!=null) {
                var timber=depot.network.traffic().timber(cart.id());
                String status=timber!=null && timber.status()==ru.lastbahmut.maps.routing.Routing.Status.NO_PATH
                        ?"Путь перекрыт":cart.eta()<0?"Прокладывает путь":cart.loaded() && cart.eta()==0?"Ждёт приёмки на складе":
                        !cart.loaded() && !ready.test(site)?"Погрузка под угрозой · нет доступа":"";
                result.add(new View(site,type,cart.loaded()?Phase.HAUL:Phase.PICKUP,cart.x(),cart.z(),cart.id(),
                        cart.destination(),cart.eta(),0,status,timber==null?Motion.NONE:Motion.valueOf(timber.status().name())));
            } else {
                var point=map.point(site);
                result.add(new View(site,type,p.waiting()>0?Phase.WAITING:Phase.PRODUCTION,point.x(),point.z(),
                        0,p.destination(),p.left(),0,depot.status(type,ready)));
            }
        }
        return List.copyOf(result);
    }

    void validate(Depot depot,BattleMap map,long next,java.util.function.BiPredicate<Recipe,Long> inTransit) {
        var used=new java.util.HashSet<Long>();
        for(var entry:shipments.entrySet()) {
            var type=entry.getKey();
            var load=entry.getValue();
            if(!map.id().equals("long") || load==null || !opening(type,load.site)
                    || load.trip<=0 || load.trip>=next || !used.add(load.trip)
                    || load.x<0 || load.x>=map.width() || load.z<0 || load.z>=map.length()
                    || load.phase==null || depot.progress(type).made()<1
                    || !(switch(load.phase) {
                        case HAUL -> load.destination==-1 && load.freeAfter==0 && inTransit.test(type,load.trip);
                        case RECEIVED -> load.destination>=0 && depot.network.store(load.destination)!=null && load.freeAfter>=0
                                && (load.destination!=0 || depot.progress(type).rear()>0);
                        case LOST -> load.destination==-1 && load.freeAfter==0 && depot.progress(type).lost()>0;
                        default -> false;
                    }))throw new IllegalArgumentException("Повреждена ведомость первой поставки");
        }
    }
}

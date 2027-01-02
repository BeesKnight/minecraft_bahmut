package ru.lastbahmut.economy;

import java.util.List;
import java.util.Map;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.Workstations;

/** A single order for the rear. Never replaces an existing shift or redirects cargo. */
public final class ProductionPlan {
    public static final List<Recipe> CHAIN=List.of(Recipe.LUMBER,Recipe.QUARRY,Recipe.WORKSHOP);
    public record Step(Recipe recipe,String site,int x,int z,int flagX,int flagZ,String access,String lock) {
        public boolean open() { return access.isEmpty(); }
        public String title() { return Workstations.title(site); }
    }
    /** First unmet input, including a delivery already on its way. */
    public record Shortage(Item goal,Recipe next,String site,int missing,int made,String lock) {
        public String id(){return "supply_"+goal+"_"+next+"_"+made;}
        public String source(){return Workstations.title(site);}
        public String hint(){return source()+" → "+(lock.isEmpty()?"назначить "+next.team:lock);}
    }

    private ProductionPlan() {}

    public record Restriction(String text,String key,List<String> args) {
        public static final Restriction OPEN=new Restriction("","",List.of());
        public static Restriction of(String key,String text,long... values) {
            return new Restriction(text,"lastbahmut.04.rear.access."+key,
                    java.util.Arrays.stream(values).mapToObj(Long::toString).toList());
        }
    }

    public static String access(Campaign c,String site) {
        return restriction(c,site).text();
    }

    static Restriction restriction(Campaign c,String site) {
        var inspection=c.plantRestriction(site);
        if(!inspection.text().isEmpty())return inspection;
        if(c.ready(site))return Restriction.OPEN;
        var l=c.logistics();
        var at=l.map().point(site);
        var flag=l.sector(site);
        if(flag.owner()!=Front.HUMAN) {
            if(c.preparationLeft()>0)return Restriction.of("preparation","До начала боя "+time(c.preparationLeft()),c.preparationLeft());
            return flag.owner()==Front.MOB ? Restriction.of("enemy","Отбейте знамя противника")
                    : Restriction.of("neutral","Захватите нейтральное знамя");
        }
        if(flag.contested() || flag.disputed())return Restriction.of("contested","Отразите атаку на знамя");
        if(!flag.supplied())return Restriction.of("supply","Восстановите дорогу к тылу");
        if(c.withdrawal().closed(at.x(),at.z()))return Restriction.of("withdraw","Идёт эвакуация");
        if(flag.capturedAt()>0 && flag.capturedAt()+600>c.ticks()) {
            long seconds=Math.ceilDiv(flag.capturedAt()+600-c.ticks(),20);
            return Restriction.of("secure","Закрепление · "+seconds+" с",seconds);
        }
        return Restriction.of("closed","Предприятие закрыто");
    }

    public static String time(int seconds) {
        if (seconds<0) return "—";
        return seconds/60+":"+(seconds%60<10?"0":"")+seconds%60;
    }

    static String missing(Recipe recipe,Depot depot) {
        for(var e:recipe.inputs().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            int need=e.getValue()+depot.protectedStock(e.getKey())-depot.get(e.getKey());
            if(need>0)return "Не хватает · "+Logistics.name(e.getKey())+" × "+need;
        }
        return "";
    }

    static String lock(Campaign c,Recipe recipe,String site,String access) {
        var l=c.logistics();
        var d=l.progress(recipe);
        if(c.paused() || c.finished())return "Заказы приостановлены";
        if(!access.isEmpty())return access;
        if(d.workers()>0)return "Смена уже назначена";
        if(d.trip()!=0)return "Обоз №"+d.trip()+" уже в пути";
        if(d.waiting()>0)return l.depot().readyDrivers()==0?"Нужен возница из резерва":"Партия ждёт вывоза";
        if(d.reserved() && (d.destination()!=0 || !l.location(recipe).equals(site)))return "Завершите начатую партию";
        if(!l.open(0))return "Тыловой склад закрыт";
        if(!l.supplied(0))return "Тыловой склад отрезан";
        if(!l.room(0,recipe.product,recipe.quantity,d.reserved()))return "Освободите место в тылу";
        if(!l.depot().canProduce(recipe))return "Месторождение истощено";
        int free=l.depot().availableWorkers();
        if(free<recipe.team)return "Нужны рабочие · резерв "+free+" / "+recipe.team;
        return d.reserved()?"":missing(recipe,l.depot());
    }

    public static Step inspect(Campaign c,Recipe recipe) {
        if(!CHAIN.contains(recipe))throw new IllegalArgumentException("Чужая производственная цепочка");
        var l=c.logistics();
        String site=l.location(recipe);
        var at=l.map().point(site);
        var flag=l.sector(site);
        String access=access(c,site);
        return new Step(recipe,site,at.x(),at.z(),flag.x,flag.z,access,lock(c,recipe,site,access));
    }

    public static String start(Campaign c,boolean manager,Recipe recipe,int expectedMade) {
        if(!manager || !CHAIN.contains(recipe))return "Нет доступа к смене";
        return start(c,recipe,expectedMade);
    }

    public static Shortage shortage(Campaign c,Item goal) {
        var l=c.logistics();
        if(l.depot().get(goal)>0)return null;
        Item item=goal;
        int missing=1;
        for(int depth=0;depth<Recipe.values().length;depth++) {
            Recipe next=null;
            for(var r:Recipe.values())if(r.product==item){next=r;break;}
            if(next==null)return null;
            String site=l.location(next);
            var d=l.progress(next);
            String reason=access(c,site);
            if(l.incoming(0,item)>=missing)reason="В пути на склад №0";
            else if(d.trip()!=0)reason="Обоз №"+d.trip()+" → склад №"+d.destination();
            else if(d.waiting()==0 && !d.reserved() && reason.isEmpty()) {
                var input=next.inputs().entrySet().stream().sorted(Map.Entry.comparingByKey())
                        .filter(e->e.getValue()>l.depot().get(e.getKey())).findFirst().orElse(null);
                if(input!=null) {
                    item=input.getKey();
                    missing=input.getValue()-l.depot().get(item);
                    continue;
                }
            }
            if(reason.isEmpty())reason=lock(c,next,site,"");
            if(reason.equals("Смена уже назначена"))
                reason="Работают "+d.workers()+" · склад №"+d.destination();
            return new Shortage(goal,next,site,missing,d.made(),reason);
        }
        throw new IllegalStateException("Цикл производства");
    }

    public static String startSupplier(Campaign c,boolean manager,String id) {
        if(!manager)return "Нет доступа к смене";
        String[] parts=id.split("_");
        if(parts.length!=4)return "Проверьте заявку";
        var shortage=shortage(c,Item.valueOf(parts[1]));
        if(shortage==null || !id.equals(shortage.id()))return "Потребность изменилась";
        if(!shortage.lock().isEmpty())return shortage.lock();
        return start(c,shortage.next(),shortage.made());
    }

    private static String start(Campaign c,Recipe recipe,int expectedMade) {
        var l=c.logistics();
        var d=l.progress(recipe);
        if(d.made()!=expectedMade)return "Завершён новый выпуск. Обновите ведомость";
        String site=l.location(recipe);
        String reason=lock(c,recipe,site,access(c,site));
        if(!reason.isEmpty())return reason;
        if(!l.productionAt(site,recipe,recipe.team,0,1,3))return "Смена недоступна";
        return Workstations.title(site)+" · "+recipe.team+" чел. · "+Logistics.name(recipe.product)+" × "+recipe.quantity+
                " → тыл №0 · "+time(l.progress(recipe).left());
    }
}

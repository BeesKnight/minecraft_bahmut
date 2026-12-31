package ru.lastbahmut.economy;

import java.util.List;
import java.util.Map;
import ru.lastbahmut.campaign.Campaign;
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

    private ProductionPlan() {}

    public static String access(Campaign c,String site) {
        if(c.ready(site))return "";
        var l=c.logistics();
        var at=l.map().point(site);
        var flag=l.sector(site);
        if(flag.owner()!=Front.HUMAN) {
            if(c.preparationLeft()>0)return "До начала боя "+time(c.preparationLeft());
            return flag.owner()==Front.MOB?"Отбейте знамя противника":"Захватите нейтральное знамя";
        }
        if(flag.contested())return "Отразите атаку на знамя";
        if(!flag.supplied())return "Восстановите дорогу к тылу";
        if(c.withdrawal().closed(at.x(),at.z()))return "Идёт эвакуация";
        if(flag.capturedAt()>0 && flag.capturedAt()+600>c.ticks())
            return "Закрепление · "+Math.ceilDiv(flag.capturedAt()+600-c.ticks(),20)+" с";
        return "Предприятие закрыто";
    }

    public static String time(int seconds) {
        return seconds/60+":"+(seconds%60<10?"0":"")+seconds%60;
    }

    static String missing(Recipe recipe,Depot depot) {
        for(var e:recipe.inputs().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            int need=e.getValue()-depot.get(e.getKey());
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
        if(d.waiting()>0)return c.reserve()==0?"Нужен возница из резерва":"Партия ждёт вывоза";
        if(d.reserved() && (d.destination()!=0 || !l.location(recipe).equals(site)))return "Завершите начатую партию";
        if(!l.open(0))return "Тыловой склад закрыт";
        if(!l.room(0,recipe.product,recipe.quantity,d.reserved()))return "Освободите место в тылу";
        if(!l.depot().canProduce(recipe))return "Месторождение истощено";
        if(c.reserve()<recipe.team)return "Нужны рабочие · резерв "+c.reserve()+" / "+recipe.team;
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
        var l=c.logistics();
        var d=l.progress(recipe);
        if(d.made()!=expectedMade)return "Завершён новый выпуск. Обновите ведомость";
        var step=inspect(c,recipe);
        if(!step.lock().isEmpty())return step.lock();
        if(!l.productionAt(step.site(),recipe,recipe.team,0,1,3))return "Смена недоступна";
        return step.title()+" · "+recipe.team+" чел. · "+Logistics.name(recipe.product)+" × "+recipe.quantity+
                " → тыл №0 · "+time(l.progress(recipe).left());
    }
}

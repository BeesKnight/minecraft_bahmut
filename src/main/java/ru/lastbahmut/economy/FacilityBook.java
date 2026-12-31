package ru.lastbahmut.economy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import ru.lastbahmut.api.Facility;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.Workstations;

/** Rendering and execution share this recipe filter, including buildings captured during the campaign. */
public final class FacilityBook {
    private FacilityBook() {}
    public static String title(Item type) {
        String text=Logistics.name(type);
        return text.substring(0,1).toUpperCase(Locale.ROOT)+text.substring(1);
    }
    public static List<Facility.Entry> book(Campaign c,BattleMap map,String site,boolean manages) {
        var l=c.logistics();
        var rows=new ArrayList<Facility.Entry>();
        var available=l.available(0);
        for(var shift:l.shifts(c::ready)) {
            var r=shift.recipe();
            if(!Logistics.produces(map,site,r))continue;
            String source=l.location(r);
            boolean local=source.equals(site);
            var lines=new ArrayList<String>();
            lines.add("Партия  +"+r.quantity+"   ·   Свободно в тылу  "+available.getOrDefault(r.product,0));
            for(var cost:r.inputs().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList())
                lines.add(title(cost.getKey())+"   "+available.getOrDefault(cost.getKey(),0)+" в наличии / "+cost.getValue()+" нужно");
            if(r.inputs().isEmpty())lines.add("Сырьё не требуется");
            lines.add("Готово партий  "+shift.completed()+"   ·   К вывозу  "+shift.waiting());
            lines.add(local?"Смена  ·  "+shift.status():"Сейчас  ·  "+Workstations.title(source));
            var batch=new Facility.Batch(shift.workers(),r.team,shift.recipient(),shift.limit(),shift.priority(),shift.progress());
            rows.add(new Facility.Entry(r.name(),title(r.product),shift.workers()+"/"+r.team,
                    local?"Назначить смену":"Перевести смену сюда",
                    manages?"":"Нужны полномочия интенданта",lines,batch));
        }
        return rows;
    }
    public static String order(Campaign c,BattleMap map,String site,boolean manages,String name,
                               int workers,int dest,int count,int priority) {
        if(!manages || c.paused() || c.finished() || !map.points().containsKey(site) || !c.ready(site))
            return "Нет доступа к производству";
        var l=c.logistics();
        var recipe=Depot.Recipe.valueOf(name);
        if(!Logistics.produces(map,site,recipe))return "На месте нет такого производства";
        if(!l.productionAt(site,recipe,workers,dest,count,priority))
            return "Проверьте резерв, склад и незавершённую партию";
        return title(recipe.product)+" · рабочих "+workers+"/"+recipe.team+" · склад №"+dest;
    }
}

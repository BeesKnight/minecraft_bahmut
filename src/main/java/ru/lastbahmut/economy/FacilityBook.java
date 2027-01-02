package ru.lastbahmut.economy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import ru.lastbahmut.api.Facility;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.Workstations;

/** Rendering and execution share this recipe filter, including buildings captured during the campaign. */
public final class FacilityBook {
    private FacilityBook() {}
    public static String title(Item type) {
        String text=Logistics.name(type);
        return text.substring(0,1).toUpperCase(Locale.ROOT)+text.substring(1);
    }

    private static String ingredient(Item item,int need,int stock,boolean paid) {
        String source=switch(item) {
            case TIMBER -> "лесопилка"; case STONE -> "карьер"; case ORE -> "рудник";
            case COAL -> "угольная шахта"; case FLOUR -> "мельница"; case CLOTH,GRAIN -> "ферма";
            case MATERIAL,IRON,CHARGE -> "кузница";
            default -> "склад №0";
        };
        return title(item)+(paid?" · списано "+need:" · "+stock+" / "+need)+(paid || stock>=need?"":" ← "+source);
    }

    private static String output(Depot.Shift shift) {
        var d=shift.detail();
        if(d.trip()!=0)return "Обоз №"+d.trip()+(d.loaded()?" → склад №"+d.destination():" за грузом")+
                (d.eta()==0?(d.loaded()?" · разгрузка":d.reserved()?" · ждёт помол":" · погрузка"):" · ~"+ProductionPlan.time(d.eta()));
        if(d.waiting()>0)return "К вывозу "+d.waiting()+" → склад №"+d.destination();
        if(d.lost()>0)return "Доставлено в тыл "+d.rear()+" парт. · потери "+d.lost();
        if(d.rear()>0)return "В тыл доставлено "+(long)d.rear()*shift.recipe().quantity+" · после приёмки "+d.lastStock();
        return "Выпущено партий "+d.made()+" · получатель №"+d.destination();
    }

    public static Facility.Entry shortage(ProductionPlan.Shortage shortage,boolean manages) {
        var r=shortage.next();
        return new Facility.Entry(shortage.id(),"Нехватка · "+title(shortage.goal()),"",
                "Назначить "+r.team+" чел. · одна партия в тыл",
                manages?shortage.lock():"Нужны полномочия интенданта",List.of(
                title(shortage.goal())+" · тыловой запас исчерпан",
                "Сначала нужны · "+Logistics.name(r.product)+" × "+shortage.missing(),
                shortage.source(),shortage.lock().isEmpty()?"Нет рабочих · требуется "+r.team:shortage.lock(),
                "Заказ · "+Logistics.name(r.product)+" × "+r.quantity+" → тыл №0"),null);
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
            var detail=shift.detail();
            var lines=new ArrayList<String>();
            lines.add("Партия +"+r.quantity+"   ·   В тылу свободно "+available.getOrDefault(r.product,0));
            for(var cost:r.inputs().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList())
                lines.add(ingredient(cost.getKey(),cost.getValue(),available.getOrDefault(cost.getKey(),0),detail.reserved()));
            if(r.inputs().isEmpty())lines.add("Сырьё не требуется");
            lines.add(output(shift));
            String state=shift.status();
            if(!local)state="Смена в другом здании · "+Workstations.title(source);
            else if(detail.workers()==0 && detail.trip()>0)state="Смена закончена · груз в пути";
            else if(detail.workers()==0 && detail.waiting()==0 && !detail.reserved()) {
                String shortage=ProductionPlan.missing(r,l.depot());
                if(!shortage.isEmpty())state=shortage;
            } else if(state.startsWith("в работе"))state+=" · ещё "+ProductionPlan.time(detail.left());
            var shortage=ProductionPlan.shortage(c,r.product);
            lines.add(shortage==null?"Смена · "+state:shortage.hint());
            String lock=!manages?"Нужны полномочия интенданта":
                    !local && (detail.reserved() || detail.waiting()>0)?"Закончите партию в другом цехе":"";
            var batch=new Facility.Batch(shift.workers(),r.team,shift.recipient(),shift.limit(),shift.priority(),
                    shift.progress(),detail.seconds());
            rows.add(new Facility.Entry(r.name(),title(r.product),shift.workers()+"/"+r.team,
                    local?"Назначить смену":"Перевести смену сюда",
                    lock,lines,batch));
            if(r==Recipe.MILL && map.id().equals("long"))rows.add(millCart(c,manages));
            if(shortage!=null && (r==Recipe.WORKSHOP || shortage.next()!=r))rows.add(shortage(shortage,manages));
        }
        rows.sort(java.util.Comparator.comparingInt(e->e.id().equals(Recipe.WORKSHOP.name())?0:
                e.id().startsWith("supply_MATERIAL_")?1:2));
        return rows;
    }

    private static Facility.Entry millCart(Campaign c,boolean manages) {
        var l=c.logistics();
        var d=l.progress(Recipe.MILL);
        var access=ProductionPlan.access(c,"mill");
        String lock=!manages?"Нужны полномочия интенданта":
                c.paused() || c.finished()?"Приказы приостановлены":
                !access.isEmpty()?access:
                d.trip()>0?"Обоз №"+d.trip()+" уже назначен":
                d.waiting()==0 && (!d.reserved() || d.workers()==0)?"Сначала запустите помол":
                !l.supplied(0)?"Тыловой склад недоступен":
                !l.open(d.destination())?"Склад закрыт":!l.supplied(d.destination())?"Склад отрезан":
                l.depot().readyDrivers()==0?"Нужен возница из резерва":"";
        String status=d.trip()>0?"Обоз №"+d.trip()+" · "+(d.loaded()?"везёт муку":d.eta()==0?"ждёт помол":"идёт за мукой"):
                d.waiting()>0?"У мельницы "+d.waiting()+" ед. муки":
                d.reserved() && d.workers()>0?"До конца помола "+ProductionPlan.time(d.left()):"Помол не идёт";
        return new Facility.Entry(l.traffic().millOrder(d.made(),d.destination()),"Вывоз муки","1 чел.",
                "Подать повозку из тыла",lock,List.of(
                status+" → склад №"+d.destination(),
                "Возница поедет заранее и дождётся муки.",
                "При потере мельницы врагу достанется",
                "вся готовая мука до погрузки.",
                "В тыл доставлено "+(long)d.rear()*Recipe.MILL.quantity+" · потери "+d.lost()+" парт.",
                "Пекарня · 80 муки + 8 угля → 80 пайков"),null);
    }

    public static String dispatchMill(Campaign c,String site,boolean manages,String id) {
        if(!"mill".equals(site) || !c.logistics().map().id().equals("long"))return "Нужна мельница";
        var choice=millCart(c,manages);
        if(!choice.id().equals(id))return "Партия или рейс изменились";
        if(!choice.lock().isEmpty())return choice.lock();
        long trip=c.logistics().traffic().millCart();
        return trip==0?"Проверьте смену и резерв":"Обоз №"+trip+" выехал за мукой · прикройте дорогу";
    }

    public static String order(Campaign c,BattleMap map,String site,boolean manages,String name,
                               int workers,int dest,int count,int priority) {
        if(!manages || c.paused() || c.finished() || !map.points().containsKey(site) || !c.ready(site))
            return "Нет доступа к производству";
        var l=c.logistics();
        var recipe=Recipe.valueOf(name);
        if(!Logistics.produces(map,site,recipe))return "На месте нет такого производства";
        if(workers-l.progress(recipe).workers()>l.depot().availableWorkers())return "Не хватает людей в резерве";
        if(workers>0 && !l.open(dest))return "Склад закрыт";
        if(workers>0 && !l.supplied(dest))return "Склад отрезан";
        if(!l.productionAt(site,recipe,workers,dest,count,priority))
            return "Проверьте резерв, склад и незавершённую партию";
        var detail=l.progress(recipe);
        var need=detail.reserved()?"":ProductionPlan.missing(recipe,l.depot());
        return title(recipe.product)+" · рабочих "+workers+"/"+recipe.team+" · склад №"+dest+
                (workers==0?" · пауза":need.isEmpty()?"":" · "+need);
    }
}

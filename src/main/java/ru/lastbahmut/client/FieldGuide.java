package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.TransportView.Option;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.solo.WinterGoals;
import static ru.lastbahmut.client.CommandPanel.*;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;

/** Personal orders at the field table. Previewing a route never commits the choice. */
final class FieldGuide {
    private final CommandPanel p;
    private int selected=-1;
    private Option trip;
    FieldGuide(CommandPanel panel){p=panel;}

    private void route(WinterGoals.Route option) {
        var player=Minecraft.getInstance().player;
        long metres=Math.round(Math.hypot(player.getX()-option.x(),player.getZ()-option.z()));
        boolean active=option.index()==selected;
        p.tile(0,1,option.title()+" · "+option.benefit()+"   "+metres+" м",active?ACTIVE:DEFAULT,()->{
            selected=option.index();
            p.focus(option.x(),option.z());
        });
    }

    void previewFront() {
        p.key("Первый рубеж");
        for(int i=3;i<6;i++) {
            var at=p.screen.map.chart.map.point("flag"+i);
            route(new WinterGoals.Route(i,at.x(),at.z(),WinterGoals.name(i),WinterGoals.benefit(i)));
        }
        p.wrap("После начала боя удерживайте круг у знамени 65 с.",SOFT);
    }

    private void firstDelivery(ru.lastbahmut.economy.FirstDelivery.View batch) {
        String name=switch(batch.site()) {
            case "sawmill" -> "Деревня";
            case "farmEast" -> "Восточная ферма";
            default -> "Западная ферма";
        };
        String cargo=Logistics.name(batch.type().product)+" × "+batch.type().quantity;
        String trip="Обоз №"+batch.trip();
        String stock="склад №"+batch.destination();
        boolean loss=batch.phase()==ru.lastbahmut.economy.FirstDelivery.Phase.LOST;
        p.key("Первая партия · "+name);
        p.tile(0,1,cargo+" · "+batch.x()+" / "+batch.z(),loss?DANGER:ACTIVE,()->p.focus(batch.x(),batch.z()));
        String eta=ru.lastbahmut.economy.ProductionPlan.time(batch.seconds());
        String status=switch(batch.phase()) {
            case PRODUCTION -> batch.status()+(batch.seconds()>0?" · работы "+eta:"");
            case WAITING -> "Готово · "+batch.status();
            case PICKUP -> trip+" за грузом · "+eta;
            case HAUL -> trip+" → "+stock+" · "+eta;
            case RECEIVED -> trip+" → "+stock+" · принято +"+batch.type().quantity+
                    " · свободно после приёмки "+batch.freeAfter();
            case LOST -> trip+" потерян с грузом · осмотрите место перехвата";
        };
        p.wrap(status,loss?RED:PAPER);
        if(batch.trip()!=0 && !batch.status().isEmpty())p.wrap(batch.status(),GOLD);
    }

    private void shared(Board.Operation plan,boolean preparing) {
        var target=plan.target();
        var wing=plan.wing();
        p.key(wing==null?"Общая операция":"Группа "+wing.number()+(plan.commander()?" · вы старший":" · задача"));
        p.tile(0,1,target.title()+" · "+target.benefit(),ACTIVE,()->p.focus(target.x(),target.z()));
        p.wrap(plan.summary(),PAPER);
        if(preparing) {
            String status=plan.countdown()>0?"Выход через "+plan.countdown()+" с":"Готовы "+plan.readyCount()+"/"+plan.total();
            p.tile(0,1,status+(plan.ready()?" · Отменить":" · Я готов"),plan.ready()?DANGER:PRIMARY,
                    ()->p.send(plan.ready()?"muster no":"muster yes"));
        }
        for(int i=0;i<plan.duties().size();i++) {
            int task=i+1;
            String owner=plan.owners().get(i);
            boolean mine=plan.duty()==task;
            p.tile(0,1,plan.duties().get(i)+" · "+(mine?"Отпустить":owner.isEmpty()?"Беру":owner),
                    mine?ACTIVE:owner.isEmpty()?DEFAULT:LOCKED,()->p.send("duty "+(mine?0:task)));
            var cart=board.field().hamlet();
            if(i==1 && cart!=null && HamletGuide.standby(false,preparing,plan.total(),plan.owners())) {
                switch(cart.phase()) {
                    case LOADING -> p.wrap(cart.status(),SEA);
                    case FARM -> {
                        if(cart.marked()!=0)p.wrap("Сержант ждёт подтверждения",GOLD);
                        else if(cart.aboard()==0)p.wrap("Сержант ждёт ваш выбор у повозки",SOFT);
                    }
                    default -> {}
                }
            }
        }
        if(plan.duty()>0) {
            p.cmd(0,2,"Нужна помощь","signal help");
            p.cmd(1,2,"Готово",Board.done(target.index(),plan.duty(),plan.duties()));
        }
        if(wing==null) {
            p.wrap(plan.duty()==0?"Можно действовать свободно.":"Чтобы сменить дело, выберите свободное.",SOFT);
            return;
        }
        int other=3-wing.number();
        p.line("Группа 1 · "+wing.firstCount()+" чел.","Группа 2 · "+wing.secondCount()+" чел.",SEA);
        var route=wing.other();
        p.tile(0,1,"Группа "+other+" · "+route.title()+" · "+route.benefit(),DEFAULT,()->p.focus(route.x(),route.z()));
        p.wrap("Общий резерв "+wing.reserve()+" · при равной срочности первым снабжают фланг группы "+wing.priority()+".",PAPER);
        if(wing.headquarters()) {
            int next=3-wing.priority();
            p.cmd(0,1,"Отдать приоритет группе "+next,"wingpriority "+next);
            if(!wing.shortage().isBlank()) {
                p.wrap(wing.shortage(),RED);
                p.tile(0,1,"Проверить заявки",DEFAULT,()->p.logistics(1));
            }
        }
        p.wrap("Сменить дело или группу можно у казармы, в своём дворе или на безопасном посту. Переход освободит дело и снимет готовность.",SOFT);
        p.cmd(0,1,"Перейти в группу "+other,"wing "+other);
    }

    void headquarters() {
        var field=board.field();
        var shift=field.firstShift();
        var choices=field.directions();
        boolean preparing=field.workshop().preparation();
        var plan=field.operation();
        var wagon=field.hamlet();
        if(wagon!=null && wagon.near())HamletPanel.draw(p,wagon);
        if(!field.solo())shared(plan,preparing);
        var alarm=plan.defence();
        var request=plan.request();
        if(alarm!=null)p.tile(0,1,alarm.benefit()+" · "+alarm.title(),DANGER,()->p.focus(alarm.x(),alarm.z()));
        if(request!=null) {
            p.key("Рядом · просьба №"+request.id());
            p.tile(0,1,request.title(),ACTIVE,()->p.focus(request.x(),request.z()));
            p.wrap(request.action(),PAPER);
            p.wrap(request.ignored(),SOFT);
            switch(request.kind()) {
                case CART -> p.tile(0,1,"Помощь обозу",DEFAULT,()->Minecraft.getInstance().setScreen(new WithdrawalScreen(p.screen)));
                case LOFT,CONVOY,PATROL -> p.tile(0,1,"Разведка",DEFAULT,()->p.screen.select(3));
                case SERGEANT -> {
                    p.wrap("Санитарная повозка · 3 человека из резерва",GOLD);
                    p.primary("За сержантом №"+request.source(),"rescue "+request.source());
                    p.tile(0,1,"Медицина",DEFAULT,()->p.screen.select(4));
                }
                case ARROWS -> p.tile(0,1,"Снабжение",DEFAULT,()->p.logistics(1));
                default -> {}
            }
        }
        if(wagon!=null && !wagon.near())HamletPanel.draw(p,wagon);
        if(preparing) {
            p.wrap("До сигнала открыт первый сектор. Граница на Z 500.",SOFT);
            p.key("Первый удар");
            p.wrap("Запад · тихий обход. Деревня · лес для стройки. Восток · дозор на пути к карьеру.",PAPER);
            for(var r:choices)route(r);
            var choice=choices.stream().filter(r->r.index()==selected).findFirst().orElse(null);
            if(choice!=null && field.canOpenFront())
                p.tile(0,1,(field.solo()?"Начать бой · ":"Предложить · ")+choice.title(),PRIMARY,()->{
                    p.send("advance "+(choice.index()-3));
                    selected=-1;
                });
            else if(plan.commander())p.wrap(field.solo()?"Выберите рубеж, чтобы начать досрочно.":
                    "Смена цели отменит готовность команды.",GOLD);
            if(!field.solo())p.wrap("Общий старт через 10 с после согласия всех. Можно дождаться конца подготовки.",SOFT);
        } else {
            if(shift!=null) {
                p.key(shift.name());
                var recipe=shift.recipe();
                p.wrap(Logistics.name(recipe.product)+" × "+recipe.quantity+" в тыл · "+Board.time(shift.seconds()*20L)+" + доставка",PAPER);
                if(shift.blocked().isEmpty())
                    p.primary("Заказать партию · "+recipe.team+" чел.","firstshift "+shift.lane());
                else p.tile(0,1,shift.blocked(),LOCKED,null);
            }
            for(var batch:field.deliveries())firstDelivery(batch);
            var ride=field.transport();
            if(ride.available()) {
                if(ride.aboard())p.wrap(ride.title()+" · "+ride.status(),SEA);
                else {
                    var target=board.marks().stream().filter(m->m.kind().equals("mission")).findFirst().orElse(null);
                    if(target!=null)p.tile(0,1,target.label(),ACTIVE,()->p.focus(target.x(),target.z()));
                }
                p.tile(0,1,ride.aboard()?"В пути · управление":"Выбрать повозку   ›",PRIMARY,()->p.screen.select(8));
            }
        }
        p.key("Снабжение стройки");
        p.wrap(field.industry(),PAPER);
        p.tile(0,1,"Наладить выпуск стройматериалов",DEFAULT,()->p.logistics(LogisticsScreen.MATERIALS));
        if(!preparing && plan.commander()) {
            p.key("Изменить цель");
            for(var r:choices)route(r);
            var choice=choices.stream().filter(r->r.index()==selected).findFirst().orElse(null);
            if(choice!=null)p.tile(0,1,"Новая цель · "+choice.title(),PRIMARY,()->{
                p.send("objective "+choice.index());
                selected=-1;
                p.screen.scroll=0;
            });
            if(field.solo())p.cmd(0,1,"Отложить текущую на 2 мин","solo next");
        }
        if(!field.solo()) {
            for(var ally:board.marks())if(ally.kind().equals("friend")) {
                boolean tracking=SoloHud.tracking(ally.label());
                p.tile(0,1,(tracking?"Снять маршрут · ":"К товарищу · ")+ally.label(),tracking?ACTIVE:DEFAULT,()->{
                    SoloHud.track(tracking?"":ally.label());
                    if(!tracking)p.focus(ally.x(),ally.z());
                });
            }
            return;
        }
        p.key("Охранение");
        var ranks=field.recruitment();
        if(ranks.escort()>0) {
            if(board.squads().contains(ranks.escort()))
                p.cmd(0,1,"№"+ranks.escort()+" · за мной","solo escort");
            else p.wrap("Охранение передано другому командиру.",SOFT);
        } else {
            String reason=ranks.reason(6);
            if(reason.isEmpty())p.cmd(0,1,"Набрать охранение · 6 чел.","solo escort");
            else p.wrap(reason,GOLD);
        }
        p.tile(0,2,"Отряды",DEFAULT,()->p.screen.select(0));
        p.tile(1,2,"Бригада",DEFAULT,()->{p.page=1;p.screen.select(1);});
    }

    Option preview() {
        for(var o:board.field().transport().options())if(o.sameTrip(trip))return o;
        return null;
    }

    private void showRoute(Option ride) {
        trip=ride;
        var map=p.screen.map;
        double width=Math.abs(ride.destinationX()-ride.x())+120;
        double depth=Math.abs(ride.destinationZ()-ride.z())+120;
        map.lens.near((ride.x()+ride.destinationX())*.5,(ride.z()+ride.destinationZ())*.5,
                Math.max(width,depth*map.w/map.h));
    }

    void road() {
        var view=board.field().transport();
        if(!view.available()) {
            p.wrap("Перевозка сейчас недоступна.",GOLD);
            return;
        }
        p.key(view.aboard()?"В пути":"Повозки и попутки");
        if(view.aboard())p.wrap(view.title(),GOLD);
        else if(board.field().solo())p.line("Охранение в повозке",Integer.toString(view.guards()),SEA);
        p.wrap(view.status(),PAPER);
        if(view.aboard()) {
            p.line("Осталось "+view.remaining()+" м","Охрана "+view.guards(),SEA);
            if(view.seconds()>0)p.label("До прибытия ≈ "+Board.time(view.seconds()*20L),SOFT);
        }
        for(var option:view.options()) {
            if(view.aboard()) {
                p.tile(0,1,option.title(),option.enabled()?PRIMARY:LOCKED,()->p.send(option.action()));
                p.wrap(option.detail(),SOFT);
                continue;
            }
            boolean active=option.sameTrip(trip);
            p.tile(0,1,option.title(),active?ACTIVE:DEFAULT,()->showRoute(option));
            p.wrap(option.detail(),active?PAPER:SOFT);
            if(active) {
                p.line("От "+option.x()+" / "+option.z(),"До "+option.destinationX()+" / "+option.destinationZ(),GOLD);
                if(option.enabled())p.primary(option.action().startsWith("ride board ")?"Подсесть":"В путь",option.booking());
            }
        }
        if(!view.aboard() && preview()==null) {
            p.wrap(trip==null?"Выберите рейс для просмотра пути.":"Рейс изменился. Выберите его заново.",GOLD);
            trip=null;
        }
        p.tile(0,1,"Вернуться в штаб",DEFAULT,()->p.screen.select(7));
    }
}

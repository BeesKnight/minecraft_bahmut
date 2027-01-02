package ru.lastbahmut.client;

import java.util.StringJoiner;
import ru.lastbahmut.evacuation.Hamlet;
import ru.lastbahmut.evacuation.Hamlet.Cargo;
import ru.lastbahmut.evacuation.Hamlet.Phase;
import static ru.lastbahmut.client.CommandPanel.*;
import static ru.lastbahmut.client.Ink.*;

/** The buttons refer to the displayed arrangement, shared with every other player. */
final class HamletPanel {
    static void report(CommandPanel panel) {
        panel.key("Донесение · пост у ворот");
        panel.wrap("Дозоры вероятны у деревни и на восточном пути. Разведайте западный обход. Время и точные позиции неизвестны.",PAPER);
        panel.wrap("От хутора к ферме ведёт "+ru.lastbahmut.maps.FarmTrail.NAME+". До сигнала остановитесь у границы.",SOFT);
    }

    private static String list(int mask) {
        var labels=new StringJoiner(", ");
        for(var item:Cargo.values())if(item.in(mask))labels.add(item.label);
        return labels.toString();
    }

    private static void route(CommandPanel panel,Hamlet.View cart) {
        var board=FrontClient.board;
        var path=SoloHud.route(board);
        boolean toCart=path!=null && path.choice()==HamletGuide.Choice.CART;
        boolean toFarm=path!=null && path.choice()==HamletGuide.Choice.TRAIL;
        boolean canWalk=cart.phase()==Phase.FARM && !cart.near();
        if(canWalk && board.field().workshop().preparation()) {
            var ride=board.field().transport();
            var cab=HamletGuide.carriage(ride);
            if(cab!=null) {
                panel.tile(0,1,"Повозка до поворота",cab.enabled()?PRIMARY:LOCKED,()->panel.send(cab.action()));
                panel.wrap(cab.detail(),SOFT);
                if(!cab.enabled())panel.wrap(ride.status(),GOLD);
            }
        }
        if(canWalk)panel.tile(0,2,toCart?"Снять путь":"К хутору",toCart?ACTIVE:DEFAULT,()->{
            SoloHud.route(toCart?HamletGuide.Choice.OFF:HamletGuide.Choice.CART);
            if(!toCart)panel.focus(450,419);
        });
        panel.tile(canWalk?1:0,canWalk?2:1,toFarm?"Снять тропу":ru.lastbahmut.maps.FarmTrail.NAME,
                toFarm?ACTIVE:DEFAULT,()->{
            SoloHud.route(toFarm?HamletGuide.Choice.OFF:HamletGuide.Choice.TRAIL);
            if(!toFarm)panel.focus(380,496);
        });
        if(toFarm)panel.wrap(board.field().workshop().preparation()?"Выход на ферму после сигнала. Тропа отмечена до границы.":
                "Короткий путь к ферме от хутора. Идите по синим столбам.",SOFT);
    }

    static void draw(CommandPanel panel,Hamlet.View v) {
        String prefix="hamlet "+v.version()+" ";
        if(v.phase()==Phase.FARM && !v.near() && v.version()==0) {
            panel.tile(0,1,"Последний обоз · к руинам",DEFAULT,()->panel.focus(v.x(),v.z()));
            panel.wrap("За южными воротами идите прямо до Z 419, затем 50 м на запад. Ранены кузнец Илья и Борис. Ещё есть инструменты и зерно. За раз заберите два груза.",SOFT);
            route(panel,v);
            return;
        }
        panel.key("Последний обоз");
        if(v.phase()==Phase.DONE || v.phase()==Phase.LOST)panel.label(v.status(),GOLD);
        else panel.tile(0,1,v.status(),ACTIVE,()->panel.focus(v.x(),v.z()));
        if(v.phase()==Phase.FARM && v.near()) {
            panel.wrap("По 2 места на груз. Нажмите ещё раз, чтобы снять.",SOFT);
            for(var item:Cargo.values())if(item.in(v.waiting()|v.aboard())) {
                boolean aboard=item.in(v.aboard());
                panel.tile(0,1,(aboard?"Снять · ":"Взять · ")+item.label,
                        aboard?ACTIVE:Integer.bitCount(v.aboard())==2?LOCKED:DEFAULT,
                        ()->panel.send(prefix+item.name()));
            }
            panel.tile(0,2,"Отправить",v.aboard()!=0?PRIMARY:LOCKED,()->panel.send(prefix+"send"));
            panel.tile(1,2,"Отменить",v.aboard()!=0?DEFAULT:LOCKED,()->panel.send(prefix+"cancel"));
            if(Integer.bitCount(v.aboard())<2 && v.waiting()!=0) {
                panel.primary("Сержант · догрузить и отправить",prefix+"help");
                panel.wrap("Сначала раненые. По 4 с на груз.",SOFT);
            }
            if(Cargo.FIRST.in(v.waiting()|v.aboard()))
                panel.wrap("Вылеченный Илья в резерве сократит ремонт повозок с 15 до 10 с.",SEA);
            panel.wrap("Возница займёт 1 человека. Раненые едут в госпиталь, зерно на склад. Инструменты вдвое ускорят первый инженерный ремонт.",PAPER);
        } else {
            if(v.aboard()!=0)panel.wrap("На повозке · "+list(v.aboard()),PAPER);
            if(v.waiting()!=0)panel.wrap("У руин · "+list(v.waiting()),SOFT);
            if(v.phase()==Phase.LOADING && v.near()) {
                panel.cmd(0,2,"Я сам",prefix+"manual");
                panel.cmd(1,2,"Отменить",prefix+"cancel");
            }
            if(v.phase()==Phase.HOME)panel.primary("Повторный рейс · 1 чел.",prefix+"back");
            if(v.phase()==Phase.FARM && !v.near())panel.wrap("Чтобы грузить, подойдите к повозке.",SOFT);
        }
        if(v.delivered()!=0)panel.wrap("Доставлено · "+list(v.delivered()),SEA);
        if(!v.specialist().isEmpty())panel.wrap(v.specialist(),PAPER);
        if(Cargo.TOOLS.in(v.delivered()))panel.wrap(v.toolsUsed()?"Инструменты использованы.":"Первый инженерный ремонт вдвое быстрее.",SEA);
        if(v.lost()!=0)panel.wrap("Утрачено · "+list(v.lost()),GOLD);
        route(panel,v);
    }
}

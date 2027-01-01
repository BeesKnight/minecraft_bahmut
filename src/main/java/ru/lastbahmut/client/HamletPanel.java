package ru.lastbahmut.client;

import java.util.StringJoiner;
import ru.lastbahmut.evacuation.Hamlet;
import ru.lastbahmut.evacuation.Hamlet.Cargo;
import ru.lastbahmut.evacuation.Hamlet.Phase;
import static ru.lastbahmut.client.CommandPanel.*;
import static ru.lastbahmut.client.Ink.*;

/** The buttons refer to the displayed arrangement, shared with every other player. */
final class HamletPanel {
    private static String list(int mask) {
        var labels=new StringJoiner(", ");
        for(var item:Cargo.values())if(item.in(mask))labels.add(item.label);
        return labels.toString();
    }

    static void draw(CommandPanel panel,Hamlet.View v) {
        String prefix="hamlet "+v.version()+" ";
        if(v.phase()==Phase.FARM && !v.near() && v.version()==0) {
            panel.tile(0,1,"Последний обоз · к руинам",DEFAULT,()->panel.focus(v.x(),v.z()));
            panel.wrap("На хуторе ждут двое раненых, инструменты и зерно. За раз заберите два груза.",SOFT);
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
            panel.wrap("Возница займёт 1 человека. В госпитале лечат раненых, зерно идёт на склад. Инструменты вдвое ускорят первый ремонт.",PAPER);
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
        if(Cargo.TOOLS.in(v.delivered()))panel.wrap(v.toolsUsed()?"Инструменты использованы.":"Первый ремонт вдвое быстрее.",SEA);
        if(v.lost()!=0)panel.wrap("Утрачено · "+list(v.lost()),GOLD);
    }
}

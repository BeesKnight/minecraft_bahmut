package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import ru.lastbahmut.api.Board;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;

final class CampaignMenu {
    static void supply(CommandPanel p) {
        p.key("Управление тылом");
        p.tile(0,2,"Склады и рейсы",CommandPanel.PRIMARY,
                ()->Minecraft.getInstance().setScreen(new LogisticsScreen(p.screen)));
        p.tile(1,2,"Отход базы",CommandPanel.DEFAULT,
                ()->Minecraft.getInstance().setScreen(new WithdrawalScreen(p.screen)));
        p.key("Арсенал");
        p.wrap(board.arsenal(),SOFT);
        if(board.canExchange()) {
            for(int i=0;i<Board.KITS.size();i++) {
                String kit=Board.KITS.get(i);
                p.tile(i%3,3,Board.ROLES.get(i),board.kit().equals(kit)?CommandPanel.ACTIVE:CommandPanel.DEFAULT,
                        ()->p.send("kit "+kit));
            }
        } else {
            var at=p.screen.map.chart.map.point("barracks");
            p.wrap("Смена класса в казарме · "+at.x()+" / "+at.z(),SOFT);
        }
        p.wrap(switch(board.kit()) {
            case "sniper" -> "Держите лук натянутым 1,75 с · урон стрелы +35%.";
            case "archer" -> "Арбалет с быстрой перезарядкой II.";
            case "knight" -> "Щит теряет вдвое меньше прочности.";
            case "viking" -> "Ниже 35% здоровья · +35% к ближнему урону на 5 с. Перерыв 30 с.";
            case "sapper" -> "ПКМ зарядом по вражеским воротам или бункеру.";
            case "engineer" -> "Осматривайте трофеи, стройте и восстанавливайте укрепления.";
            case "officer" -> "Под командованием до пяти отрядов.";
            case "medic" -> "H · быстрая перевязка, затем подъём бойца.";
            default -> "Наблюдайте в трубу и отправляйте донесения.";
        },GOLD);
        p.key("Трофеи у флага");
        p.cmd(0,2,"Осмотреть","inspect");p.cmd(1,2,"Вывезти","salvage");
        p.cmd(0,1,"Передать путевые листы","documents");
        if(board.kit().equals("officer"))p.cmd(0,1,"Отметить ящик для списания","condemn");
        if(board.kit().equals("engineer")) {
            p.cmd(0,1,"Списать · удерживать ПКМ","discard");
            p.cmd(0,1,"Занять вражескую батарею","claim");
        }
    }

    static void radio(CommandPanel p) {
        if(board.profile().equals("mill"))return;
        p.key("Станция");
        p.wrap(board.station(),SOFT);
        p.cmd(0,3,"Приём","station listen");
        p.cmd(1,3,"Передача","station talk");
        p.cmd(2,3,"Выкл.","station off");
    }

    static void results(CommandPanel p) {
        p.wrap("Возврат в лобби через минуту после финала.",SOFT);
        if(board.leader())p.primary("Вернуться в лобби","replay campaign");
    }
}

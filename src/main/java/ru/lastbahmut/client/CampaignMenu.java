package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import ru.lastbahmut.api.Board;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;

final class CampaignMenu {
    static String role(String kit) {
        return switch(kit) {
            case "sniper" -> "Натяните лук на 1,75 с, чтобы нанести на 35% больше урона. Снимите стрелка с крыши. Без снайпера подавите его огнём отряда.";
            case "archer" -> "Быстрая перезарядка II. Из переулка прикройте перегрузку обоза. Вместо арбалета подойдёт отряд лучников.";
            case "knight" -> "Щит изнашивается вдвое медленнее. Закройте носильщиков на мосту. Без рыцаря поставьте отряд в стену щитов.";
            case "viking" -> "При здоровье ниже 35% ближний урон растёт на 35% на 5 с. Перерыв 30 с. Пробейте проход топором или отправьте отряд в штурм.";
            case "sapper" -> FrontClient.useKey()+" с зарядом по воротам или бункеру. Откройте боковой вход. Без сапёра используйте осадное орудие.";
            case "engineer" -> "Отремонтируйте мост или осмотрите трофеи у флага. Если инженера нет, направьте обоз через брод.";
            case "officer" -> "Командуйте пятью отрядами. Оставьте резерв до сигнала. В других классах разделите отряды между друзьями.";
            case "medic" -> FrontClient.AID.getTranslatedKeyMessage().getString()+
                    " · Перевяжите раненого, затем поднимите его за 1 мёд. Без медика любой может перевязать и взять носилки.";
            case "scout" -> "Осмотрите переправу в трубу. "+FrontClient.SPOT.getTranslatedKeyMessage().getString()
                    +" · отправить свежую метку. Без разведчика передайте товарищам словесную отметку.";
            default -> "Выберите класс для первой операции.";
        };
    }

    static boolean yard(CommandPanel p) {
        var yard=board.field().yard();
        if(yard!=null) {
            p.key("Осадный двор");
            p.wrap(yard.detail(),GOLD);
            if(yard.offer()>0) {
                p.wrap(yard.hauling()?"1 возница · 20 с погрузки. 50 материалов только на складе.":
                        "12 с у орудия. Выйдете за 8 блоков — работа прервётся. Груз будет потерян.",SOFT);
                p.wrap("Ведомость и обычный ящик станут недоступны.",GOLD);
                p.cmd(0,1,"Отмена","yard cancel "+yard.offer());
                p.tile(0,1,yard.hauling()?"Подтвердить вывоз":"Обезвредить без груза",CommandPanel.DANGER,
                        ()->p.send("yard confirm "+yard.offer()));
                return true;
            }
            if(yard.haul())p.cmd(0,1,"Вывезти орудие · 1 возница…","yard haul");
            if(yard.disable())p.cmd(0,1,"Обезвредить · 12 с…","yard disable");
        }
        if(yard!=null && yard.papers())
            p.cmd(0,1,"Изъять ведомость у знамени","documents");
        return false;
    }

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
        p.wrap(role(board.kit()),GOLD);
        if(!board.kit().equals("engineer") && board.profile().equals("long")) {
            p.key("Дежурная бригада");
            p.wrap("1 человек из резерва. Будьте рядом. Мост · 60 с и 8 материалов. Воронка · 30 с и 1 материал.",SOFT);
            p.cmd(0,2,"Мост","repair");
            p.cmd(1,2,"Воронка","fire clear");
        }
        p.key("Трофеи у флага");
        p.wrap(board.field().trophy(),GOLD);
        p.cmd(0,2,"Осмотреть","inspect");p.cmd(1,2,"Вывезти ящик","salvage");
        if(board.field().yard()==null)p.cmd(0,1,"Передать путевые листы","documents");
        if(board.kit().equals("officer"))p.cmd(0,1,"Отметить ящик для списания","condemn");
        if(board.kit().equals("engineer")) {
            p.cmd(0,1,"Списать · удерживать "+FrontClient.useKey(),"discard");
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

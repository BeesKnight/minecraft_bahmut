package ru.lastbahmut.solo;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.front.Front;

/** The HQ and the automatic guide both offer objectives bordering supplied ground. */
public final class WinterGoals {
    private WinterGoals() {}
    public record Route(int index,int x,int z,String title,String benefit) {}

    public static String name(int index) {
        return switch(index) {
            case 3 -> "Западная ферма";
            case 4 -> "Деревня";
            case 5 -> "Восточная ферма";
            case 7 -> "Мельница";
            case 8 -> "Карьер";
            case 9 -> "Угольная шахта";
            case 10 -> "Большая лесопилка";
            case 13 -> "Арсенал";
            case 14 -> "Рудник";
            case 16 -> "Предмостье";
            case 19 -> "Город";
            case 23 -> "Перевал";
            case 25 -> "Осадный двор";
            default -> switch(index%3) { case 0->"Запад";case 1->"Центр";default->"Восток"; }+" · сектор "+(index/3+1);
        };
    }

    public static String benefit(int index) {
        return switch(index) {
            case 3,5 -> "зерно";
            case 4,10 -> "древесина";
            case 7 -> "мука";
            case 8 -> "камень";
            case 9 -> "уголь";
            case 13 -> "лазарет";
            case 14,23 -> "руда";
            case 16 -> "переправа";
            case 19 -> "госпиталь";
            case 25 -> "батареи";
            default -> index<3?"свой тыл":"снабжение";
        };
    }

    public static List<Route> choices(Front front) {
        var choices=new ArrayList<Route>(3);
        for(int lane=0;lane<3;lane++) {
            for(int i=lane;i<30;i+=3) {
                var f=front.flag(i);
                if(f.owner()==Front.HUMAN)continue;
                if(front.connects(i))choices.add(new Route(i,f.x,f.z,name(i),benefit(i)));
                break;
            }
        }
        return choices;
    }
}

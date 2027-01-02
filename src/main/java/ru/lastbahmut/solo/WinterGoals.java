package ru.lastbahmut.solo;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.campaign.opening.OpeningBattle;
import ru.lastbahmut.front.Front;

/** The HQ and the automatic guide both offer objectives bordering supplied ground. */
public final class WinterGoals {
    private WinterGoals() {}
    public record Route(int index,int x,int z,String title,String benefit) {}

    /** The initial defence takes precedence over a planned advance until the fighting ends. */
    public static Route opening(OpeningBattle.View battle, Front front) {
        if (battle == null || !battle.active()) return null;
        var flags = front.flags();
        for (int i=0; i<flags.size(); i++) {
            var flag = flags.get(i);
            if (flag.x == battle.x() && flag.z == battle.z())
                return new Route(i, flag.x, flag.z, "Внешний двор", "оборона крепости");
        }
        throw new IllegalStateException("Нет знамени внешнего двора");
    }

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
            case 22 -> "Сигнальные башни";
            case 23 -> "Перевал";
            case 25 -> "Осадный двор";
            case 28 -> "Цитадель";
            case 29 -> "Некрополь";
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
            case 22 -> "наблюдение";
            case 25 -> "батареи";
            case 28 -> "литейный двор";
            case 29 -> "перевязки";
            default -> index<3?"свой тыл":"снабжение";
        };
    }

    public static String approach(int index) {
        return switch(index) {
            case 3,5 -> "Обойдите дозор через поля и займите ферму";
            case 4 -> "Отбейте деревенскую дорогу к лесопилке";
            case 7 -> "Возьмите мельницу для переработки зерна";
            case 8 -> "Откройте карьер для добычи камня";
            case 9 -> "Возьмите шахту для подвоза угля кузнецам";
            case 10 -> "Обойдите цех лесопилки или рискните повредить его обстрелом";
            case 13 -> "Удержите арсенал и подход к лазарету";
            case 14,23 -> "Откройте путь к руде для кузницы";
            case 16 -> "Закрепитесь на дальнем берегу моста";
            case 19 -> "Пробейтесь к городскому госпиталю";
            case 22 -> "Займите высоту для разведки перевала";
            case 25 -> "Остановите выпуск вражеских снарядов";
            case 28 -> "Отрежьте снабжение батареи у цитадели";
            case 29 -> "Остановите эвакуацию врага в некрополь";
            default -> "Займите знамя, чтобы связать фланг с тылом";
        };
    }

    /** Recommend a real, local use of the newly supplied sector, without creating a quest reward. */
    public static String secured(int index,boolean bridge) {
        return switch(index) {
            case 0,1,2 -> "Проверьте запас и соберите отряд у казармы";
            case 3,5 -> "Назначьте смену на ферме и прикройте вывоз зерна";
            case 4 -> "Закажите древесину на лесопилке для кузницы";
            case 7 -> "Запустите помол и подайте повозку заранее через «Вывоз муки»";
            case 8 -> "Закажите камень для стройки и встретьте обоз";
            case 9 -> "Шахта открыта · наладьте подвоз угля в тыл";
            case 10 -> "Защитите большую лесопилку и дорогу к тылу";
            case 13 -> "Укрепите подступы к лазарету и кузнице";
            case 14,23 -> "Переведите добычу руды на этот рудник";
            case 16 -> bridge?"Прикройте переправу и подвоз":"Восстановите мост или ведите обоз вброд";
            case 19 -> "Откройте городской склад и проверьте койки";
            case 22 -> "Осмотрите перевал с сигнальных башен";
            case 25 -> "Осмотрите знамя и запустите осадную мастерскую";
            case 28 -> "Осмотрите знамя и переведите смену в литейный двор";
            case 29 -> "Осмотрите знамя и откройте перевязочную";
            default -> "Осмотрите захваченное знамя и вывезите трофеи";
        };
    }

    public static List<Route> choices(Front front) {
        var choices=new ArrayList<Route>(3);
        int count = front.flags().size();
        for(int lane=0;lane<3;lane++) {
            for(int i=lane;i<count;i+=3) {
                var f=front.flag(i);
                if(f.owner()==Front.HUMAN)continue;
                if(front.connects(i))choices.add(new Route(i,f.x,f.z,name(i),benefit(i)));
                break;
            }
        }
        return choices;
    }
}

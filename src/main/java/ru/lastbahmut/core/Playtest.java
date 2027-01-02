package ru.lastbahmut.core;

import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/** Opt-in measurements. Only closed vocabularies and match-local numbers can reach the logger. */
public final class Playtest {
    public static final boolean ENABLED=Boolean.getBoolean("lastbahmut.playtest");
    private static final Set<String> MODES=Set.of("mill","blitz","normal","long");
    private static final Set<String> ROLES=Set.of("reserve","viking","knight","archer","scout","engineer","sapper","sniper","medic","officer");
    private static final Set<String> ACTIONS=Set.of("join","leave","kit","ready","start","advance","muster","objective",
            "duty","wing","wingpriority","hamlet","pause","recruit","disband","command","order","queue","delegate",
            "ride","aid","carry","giveup","rescue","signal","reportmark","dispatch","publish","clerk","support",
            "firstshift","sawmill","relief","repair","works","build","plan","facility","interact","request","route","store","withdraw","fire");
    private static final Set<String> TARGETS=Set.of("front","squad","board","return","home","leave","bandage","revive",
            "card","work","arrows","lift","join","drop","request","confirm","go","help","hold","back","done","follow","assault","retreat","patrol",
            "cover","cancel","send","mark","clear","yes","no","on","off","unmark","dig","manual","mark-FIRST","mark-GRAIN","mark-TOOLS","mark-SECOND","FIRST","SECOND","GRAIN","TOOLS");
    public enum Activity { FIELD, MENU, PLANNING, RIDE, AID, INACTIVE }
    private Playtest() {}
    public record Participant(int number,String role,String profile) {
        public Participant {
            if(!ROLES.contains(role))role="unknown";
            if(!MODES.contains(profile))profile="unknown";
        }
        private String prefix(long tick) {return "LB-PLAY tick="+tick+" participant="+number+" role="+role+" mode="+profile;}
    }
    public static Activity activity(boolean active,boolean casualty,boolean aboard,boolean screen,boolean planning) {
        if(!active)return Activity.INACTIVE;
        if(casualty)return Activity.AID;
        if(aboard)return Activity.RIDE;
        if(screen)return planning?Activity.PLANNING:Activity.MENU;
        return Activity.FIELD;
    }

    /** Intervals are disjoint. A paused or unfocused window never counts as combat time. */
    public static final class Clock {
        private Participant actor;
        private Activity state=Activity.INACTIVE;
        private long since,firstTick;
        private final Consumer<String> output;
        public Clock(Consumer<String> output){this.output=output;}
        public void sample(Participant who,Activity next,long tick,long nowMs) {
            if(next==state && java.util.Objects.equals(who,actor) && nowMs-since<30000 && tick>=firstTick)return;
            close(nowMs);
            state=next;
            since=nowMs;
            firstTick=tick;
            actor=who;
        }
        public void close(long nowMs) {
            if(actor!=null && state!=Activity.INACTIVE && nowMs>since)
                output.accept(actor.prefix(firstTick)+" event=interval target="+state+" answer=client reason=- ms="+(nowMs-since));
            actor=null;
            state=Activity.INACTIVE;
        }
    }

    private static boolean starts(String value,String... options) {
        for(var prefix:options)if(value.startsWith(prefix))return true;
        return false;
    }

    // Only classify known outcomes. An unfamiliar server answer is not evidence of success.
    private static String outcome(String action,String reply) {
        if(action.equals("works") && reply.matches("Начало [0-9]+ / [0-9]+ · .*"))return "accepted reason=-";
        if(action.equals("facility") && reply.matches(".+ · рабочих [0-9]+/[0-9]+ · склад №[0-9]+( · .*)?"))
            return "accepted reason=-";
        if(starts(reply,"План уже изменён","Кампания сменилась","Запрос с таким номером",
                "Обоз изменился","Метка изменилась","Рейс изменился","Адресат изменился","Рубеж изменился"))return "denied reason=stale";
        if(starts(reply,"Не удалось выполнить","Укажите","Неверн"))return "denied reason=arguments";
        if(starts(reply,"Приказ принят","Приказ получен","Этап добавлен","В пути","Вы вышли","Вы готовы",
                "Готовность","Добро пожаловать","Выбран класс","Операция началась","Перевязка","Полевой подъём",
                "Дело принято","Свободные действия","Перерыв ·","Кампания продолжается","Голубь отправлен",
                "У руин · занято ","Выбрано мест · ","Сержант крепит груз · ","Сержант грузит · ","Едем в госпиталь","Едем на склад","За оставшимся грузом",
                "Цель отмечена","Рубеж предложен","Подготовка завершена","Первая партия заказана",
                "Начало окопа снято","Укрытие готово · ","Вывоз №","Общий отход №","Строители в бригаде","Начат ремонт большой лесопилки","Освобождён один человек","Заявка на минуту","Принято секций","Передано ·","Группа изменена","Группа снабжается","Огневая задача"))return "accepted reason=-";
        var s=reply.toLowerCase(Locale.ROOT);
        if(s.contains("полномочи") || s.contains("доступен команд") || s.contains("ведущ") || s.contains("нет прав"))
            return "denied reason=authority";
        if(starts(s,"подойдите","слишком далеко","нужен раненый","обойдите"))return "denied reason=range";
        if(starts(s,"нет ","не хватает","нужен ","нужна ","нужны ","проверьте доступ"))return "denied reason=resources";
        if(s.contains("занят") || s.contains("недоступ") || starts(s,"уже ","дождитесь","операция не идёт","сначала "))
            return "denied reason=unavailable";
        return "reply reason=unclassified";
    }
    public static String action(Participant actor,long tick,String command,String reply,boolean repeated,long durationMs) {
        String[] parts=command.strip().split("\\s+",4);
        if(!ACTIONS.contains(parts[0]))return "";
        String target="-";
        if(parts.length>1) {
            if(TARGETS.contains(parts[1]))target=parts[1];
            else if(parts[1].matches("[0-9]{1,9}"))target=parts[1];
        }
        if(parts.length>2 && TARGETS.contains(parts[2]))target+="/"+parts[2];
        String result=repeated?"replayed reason=duplicate":outcome(parts[0],reply);
        return actor.prefix(tick)+" event="+parts[0]+" target="+target+" answer="+result+" ms="+Math.max(0,durationMs);
    }
    public static void log(String line) {
        if(ENABLED && !line.isEmpty())org.slf4j.LoggerFactory.getLogger("lastbahmut.playtest").info("{}",line);
    }
}

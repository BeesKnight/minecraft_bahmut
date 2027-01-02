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
            "firstshift","sawmill","relief","repair","works","build","plan","facility","interact","request","route","store","withdraw","fire","yard");
    private static final Set<String> TARGETS=Set.of("front","squad","board","return","home","leave","bandage","revive",
            "card","work","arrows","lift","join","drop","request","confirm","go","help","hold","back","done","follow","assault","retreat","patrol",
            "cover","cancel","send","mark","clear","signal","undo","yes","no","on","off","unmark","dig","manual","mark-FIRST","mark-GRAIN","mark-TOOLS","mark-SECOND","FIRST","SECOND","GRAIN","TOOLS");
    private static final Set<String> WORKS=Set.of("mark","unmark","dig","load","cancel","join","crew","priority");
    private static final Set<String> MOVES=Set.of("move","base","draft","confirm","dismiss","reopen","rush","cancel","priority","route","send","tow","repair","transfer");
    private static final Set<String> SUPPLY=Set.of("refit","once","regular","lead","pause","resume","recall",
            "redirect","auto","bridge","ford","urgent","cancel","add","issue","production","create","batch","policy");
    public enum Activity { FIELD, MENU, PLANNING, RIDE, AID, INACTIVE }
    public enum Refusal { UNAVAILABLE, STALE, ARGUMENTS }
    private Playtest() {}
    public record Participant(int number,String role,String profile) {
        public Participant {
            if(!ROLES.contains(role))role="unknown";
            if(!MODES.contains(profile))profile="unknown";
        }
        String prefix(long tick) {return "LB-PLAY tick="+tick+" participant="+number+" role="+role+" mode="+profile;}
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
        if(action.equals("withdraw")) {
            if(reply.contains("Подтвердите /lb withdraw confirm "))return "preview reason=confirmation";
            if(reply.startsWith("Расчёт отменён."))return "accepted reason=-";
            if(reply.startsWith("План №") && reply.contains("сохранён"))return "accepted reason=-";
            if(starts(reply,"Срок расчёта истёк","Нет вашего расчёта","Груз, люди, путь или место приёма изменились"))
                return "denied reason=stale";
        }
        if(action.equals("yard")) {
            if(reply.startsWith("Выбор орудия · "))return "preview reason=confirmation";
            if(starts(reply,"Выбор орудия отменён.","Обезвреживание · оставайтесь","Обоз №"))return "accepted reason=-";
        }
        if(action.equals("fire") && reply.startsWith("Отменена огневая задача №")
                || action.equals("repair") && reply.startsWith("Пополнение батареи №"))return "accepted reason=-";
        if(action.equals("withdraw") && reply.matches("Попутка №[0-9]+ заберёт до [0-9]+ ящ[.] у №[0-9]+"))
            return "accepted reason=-";
        if(action.equals("facility") && reply.matches("Обоз №[0-9]+ выехал за мукой · прикройте дорогу"))
            return "accepted reason=-";
        if(starts(reply,"Встреча недоступна.","Партия или рейс изменились","Действие больше недоступно"))
            return "denied reason=stale";
        if(action.equals("dispatch") && reply.startsWith("Передано лично · штаб №"))return "accepted reason=-";
        if(action.equals("rescue") && reply.startsWith("Санитарная повозка "))return "accepted reason=-";
        if(action.equals("disband") && (reply.matches("Отряд №[0-9]+ идёт к казарме и распустится по прибытии")
                || reply.matches("В резерв вернулись [0-9]+")))return "accepted reason=-";
        if(action.equals("command")) {
            if(starts(reply,"Сигнал принят • отрядов ","Очередь обновлена • отрядов "))return "accepted reason=-";
            if(starts(reply,"Гарнизоны остаются на позициях","Сигнала никто не ждёт","Очередь уже пуста"))
                return "denied reason=unavailable";
        }
        if(action.equals("recruit") && reply.matches("Отряд №[0-9]+ сформирован, бойцов [0-9]+"))return "accepted reason=-";
        if(action.equals("giveup") && reply.startsWith("На подтверждение есть 10 с."))return "preview reason=confirmation";
        if(starts(reply,"Цель или действие изменились","Запросите отказ заново"))return "denied reason=stale";
        if(starts(reply,"Запрос передан в штаб.","Пополнение в крепости.","Пополнение у безопасного знамени",
                "Перенос прекращён.","Отказ отменён.","Вы отказались от эвакуации.")
                || action.equals("carry") && (reply.contains(" • Тащите в одиночку.") || reply.contains(" • Взяли носилки вдвоём.")))
            return "accepted reason=-";
        if(action.equals("works") && reply.matches("Начало [0-9]+ / [0-9]+ · .*"))return "accepted reason=-";
        if((action.equals("store") || action.equals("facility"))
                && reply.matches(".+ · [0-9]+ чел[.] · .+ × [0-9]+ → тыл №0 · [0-9]+:[0-9]{2}"))return "accepted reason=-";
        if(starts(reply,"Смена назначена · склад №","Нормы снабжения · ","Приказ передан экипажу.",
                "Заявка обновлена.","Вы в бригаде на работе №") || reply.matches("Заявка №[0-9]+ (принята[.]|· ведите обоз, .*)"))
            return "accepted reason=-";
        if(action.equals("facility") && reply.matches(".+ · рабочих [0-9]+/[0-9]+ · склад №[0-9]+( · .*)?"))
            return "accepted reason=-";
        if(starts(reply,"План уже изменён","Кампания сменилась","Запрос с таким номером",
                "Завершён новый выпуск","Потребность изменилась","Обоз изменился","Метка изменилась","Рейс изменился","Адресат изменился","Рубеж изменился"))return "denied reason=stale";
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
    private static boolean number(String text) {
        return !text.isEmpty() && text.length()<=9 && text.chars().allMatch(c->c>='0' && c<='9');
    }
    private static String option(String value,Enum<?>[] options) {
        for(var e:options)if(e.name().equalsIgnoreCase(value))return e.name();
        return "-";
    }
    // Parse targets by command grammar. In particular a station token is private even if all digits.
    private static String target(String[] p) {
        if(p.length<2)return "-";
        String arg=p[1],next=p.length>2?p[2]:"";
        String id=number(next)?"/"+next:"";
        switch(p[0]) {
            case "facility": return next.matches("millcart_[0-9]+_[0-9]+_[0-9]+")?"millcart":
                    option(next,ru.lastbahmut.economy.Depot.Recipe.values());
            case "kit": return ROLES.contains(arg)?arg:"-";
            case "plan","build": return option(arg,ru.lastbahmut.engineering.Blueprint.Kind.values());
            case "works": return WORKS.contains(arg)?arg+(arg.equals("mark") || arg.equals("unmark")?"":id):"-";
            case "yard": return Set.of("haul","disable","confirm","cancel").contains(arg)?arg:"-";
            case "fire":
                if(arg.equals("cancel"))return "cancel"+id;
                if(arg.equals("clear") || arg.equals("status"))return arg;
                return number(arg) && !id.isEmpty()?arg+id:"-";
            case "repair": return arg.equals("gun")?"gun"+id:"-";
            case "withdraw":
                if(arg.equals("confirm") || arg.equals("dismiss"))return arg;
                if(!MOVES.contains(arg))return "-";
                if((arg.equals("move") || arg.equals("base") || arg.equals("draft") || arg.equals("transfer")) && !id.isEmpty() && p.length>3 && number(p[3]))
                    return arg+id+"/"+p[3];
                return arg+id;
            case "route","request","store":
                if(!SUPPLY.contains(arg))return "-";
                if(arg.equals("policy"))return "policy/"+option(next,ru.lastbahmut.economy.Freight.Policy.values());
                if(arg.equals("production") || arg.equals("batch"))
                    return arg+"/"+option(next,ru.lastbahmut.economy.Depot.Recipe.values());
                if(arg.equals("once") || arg.equals("regular") || arg.equals("add") || arg.equals("lead"))
                    return p.length>3 && number(p[3])?arg+"/"+p[3]:arg;
                return arg+id;
            case "dispatch": return arg.equals("hand")?"hand"+id:number(arg)?arg:"-";
            case "reportmark": return number(arg)?arg+id:"-";
            case "signal": return TARGETS.contains(arg)?arg:"-";
            case "delegate","revoke": return number(arg)?arg:"-";
            case "command","order","queue":
                if(arg.matches("mobile:[0-9]{1,9}(,[0-9]{1,9}){0,11}"))arg="mobile";
                else if(!number(arg) && !arg.equals("all"))return "-";
                if(next.matches("add_(ARRIVAL|SIGNAL|GROUP|QUIET)_(hold|patrol|follow|retreat|cover|assault)"))
                    return arg+"/"+next;
                return TARGETS.contains(next)?arg+"/"+next:arg;
            default:
                String value=TARGETS.contains(arg) || number(arg)?arg:"-";
                return TARGETS.contains(next)?value+"/"+next:value;
        }
    }

    /** Local observation. This never sends a packet or implies server acceptance. */
    public static String wheel(Participant actor,long tick,long selected,boolean submitted,long elapsed) {
        String target=selected<0?"-":selected==0?"mobile":Long.toString(selected);
        return actor.prefix(tick)+" event=wheel target="+target+" answer=client reason="+
                (submitted?"submitted":"cancelled")+" ms="+Math.max(0,elapsed);
    }
    public static String action(Participant actor,long tick,String command,String reply,boolean repeated,long durationMs) {
        return action(actor,tick,command,reply,repeated,durationMs,null);
    }

    /** A translated network refusal must not be classified by the text shown to the player. */
    public static String action(Participant actor,long tick,String command,String reply,boolean repeated,long durationMs,Refusal refusal) {
        String[] parts=command.strip().split("\\s+",5);
        if(!ACTIONS.contains(parts[0]))return "";
        String target=target(parts);
        String result=repeated?"replayed reason=duplicate":
                refusal!=null?"denied reason="+refusal.name().toLowerCase(Locale.ROOT):outcome(parts[0],reply);
        return actor.prefix(tick)+" event="+parts[0]+" target="+target+" answer="+result+" ms="+Math.max(0,durationMs);
    }
    public static void log(String line) {
        if(ENABLED && !line.isEmpty())org.slf4j.LoggerFactory.getLogger("lastbahmut.playtest").info("{}",line);
    }
}

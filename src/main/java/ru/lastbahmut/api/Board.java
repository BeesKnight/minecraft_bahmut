package ru.lastbahmut.api;

import java.util.List;
import ru.lastbahmut.campaign.TeamSignals;

/** Only facts the recipient can see. No positions from the hostile roster. */
public record Board(String phase, String profile, String variant, int difficulty, long revision,
                    boolean leader, boolean member, boolean ready, String kit, int players, int readyCount,
                    long ticks, String headline, String detail, String advice, List<String> rows,
                    int width, int length, List<Mark> marks, List<Long> squads, String radio, boolean paused,
                    List<String> ledger, List<String> journal, List<String> jobs, Briefing field, String logistics, String withdrawal, String campaignId, String station, String arsenal, boolean canExchange, Desk desk,
                    boolean broadcasting,List<Event> events,java.util.Map<java.util.UUID,Long> visibleSquads,
                    List<FieldExchange.Offer> offers,java.util.Map<java.util.UUID,java.util.UUID> boardingOffers,
                    java.util.Map<Long,SquadOrder> squadOrders,
                    ru.lastbahmut.campaign.Campaign.Outcome outcome,
                    WorkOffer workOffer,List<WorkOffer.Kind> workKinds,Rear rear,
                    List<TeamSignals.View> signals, TeamSignals.Options signalOptions) {
    public Board {
        signals = signals == null ? List.of() : List.copyOf(signals);
    }
    public record Rear(ru.lastbahmut.economy.RearPlanner.Mode mode,
                       List<ru.lastbahmut.economy.RearPlanner.Quote> quotes,boolean canManage,
                       List<ru.lastbahmut.economy.RearPlanner.Battery> batteries,List<Long> archers) {
        public Rear {
            quotes=List.copyOf(quotes);
            batteries=List.copyOf(batteries);
            archers=List.copyOf(archers);
        }
    }
    public record SquadOrder(String name,int emblem,ru.lastbahmut.military.CommandPlan.Status status) {}
    public java.util.Map<Long,Long> squadRevisions() {
        var revisions=new java.util.HashMap<Long,Long>();
        squadOrders.forEach((id,order)->revisions.put(id,order.status().revision()));
        return java.util.Map.copyOf(revisions);
    }
    public enum Kind { SUPPLY_ARRIVED, OFFENSIVE_STARTED, REPORT_SENT, PLAN_ACCEPTED, ORDER_ACCEPTED, BLOCKED, ARRIVED }
    public record Event(long id,long tick,Kind kind,String key,List<String> args) {
        public Event { args=List.copyOf(args); }
    }
    public record Desk(boolean here, boolean command, boolean manager, int x, int z, long until, int troops, int wounded,
                       int deliveries, int reserve, int food, int material, int shells, int mail, int orders) {
        public static final Desk NONE=new Desk(false,false,false,0,0,0,0,0,0,0,0,0,0,0,0);
    }
    public Mark returnPoint() {
        for(var mark:marks)if(mark.kind.equals("return"))return mark;
        return null;
    }
    public record Mark(int x, int z, String label, int color, String kind, boolean published, boolean medic,
                       String labelKey,List<String> labelArgs) {
        public Mark { labelArgs=List.copyOf(labelArgs); }
        public Mark(int x,int z,String label,int color,String kind,boolean published,boolean medic) {
            this(x,z,label,color,kind,published,medic,"",List.of());
        }
        public Mark(int x,int z,String label,int color,String kind) {
            this(x,z,label,color,kind,false,false);
        }
        public static final int ALLY=0xff63c5ef;
        public boolean friendlyFlag() {return kind.equals("flag") && color==ALLY;}
        public Mark(int x, int z, String label, int color) {
            this(x,z,label,color,label.startsWith("✚")?"care":"point");
        }
    }
    public record Load(String id,String stage,int wounded,int boxes,boolean gun,int eta,boolean detour) {
        public int used() { return wounded*2+boxes+(gun?8:0); }
    }
    public record Arrow(long id,int x,int z,int toX,int toZ,String task) {}
    public record Storage(int id,int basic,int steel,int x,int z) {}
    public record Letter(long id,String title,String comment,int action) {}
    /** A report remains language-neutral until the client paints the action. */
    public record Report(String targetKey,int x,int z,int available) {}
    public record Post(String status,boolean atDesk,List<Integer> addresses,List<Letter> entries,
                       long latest,int destination,Report report,boolean clerk,boolean canManage,
                       List<ru.lastbahmut.intelligence.Dispatch.Call> contacts,List<ru.lastbahmut.intelligence.Dispatch.Call> requests,int handDesk) {
        public static final Post EMPTY=new Post("",false,List.of(),List.of(),0,0,null,false,false,List.of(),List.of(),0);
    }
    public record Gun(int id,ru.lastbahmut.engineering.Blueprint plan,int ammo,long ready,boolean staffed,
                      boolean canFire,long mission,int remaining,boolean canCancel,int supply,int refill) {}
    public record Workshop(List<ru.lastbahmut.engineering.Planner.Plot> plots, List<Storage> stores,
                           int crew, int reserve, int control, boolean canPlan, boolean preparation,List<String> battery,
                           List<Gun> guns,FieldActions nearby,ru.lastbahmut.engineering.Planner.Stake stake,List<Integer> allies,
                           List<ru.lastbahmut.siege.FireSafety.Fix> evidence) {
        public static final Workshop EMPTY=new Workshop(List.of(),List.of(new Storage(0,0,0,0,0)),0,0,0,false,false,List.of(),List.of(),FieldActions.NONE,null,List.of(),List.of());
    }
    public record Briefing(boolean broken, boolean closed, int limit, List<Load> wagons, String forecast,
                           Post mail,List<String> rescue,java.util.Map<Long,List<String>> squads,
                           List<Arrow> arrows,List<String> roster,String leader,String deputy,Workshop workshop,
                           java.util.Map<Long,ru.lastbahmut.military.CommandPlan.View> commands,
                           ru.lastbahmut.campaign.Campaign.Recruitment recruitment,boolean canOpenFront,
                           ru.lastbahmut.campaign.Campaign.FirstShift firstShift,List<ru.lastbahmut.economy.FirstDelivery.View> deliveries,
                           boolean solo,List<ru.lastbahmut.solo.WinterGoals.Route> directions,
                           ru.lastbahmut.campaign.Campaign.Capture capture,TransportView transport,
                           String industry,ru.lastbahmut.medical.Triage.Prompt care,Operation operation,
                           ru.lastbahmut.evacuation.Hamlet.View hamlet,boolean respite,List<String> briefing,int number,
                           boolean casualty,String recommendation,boolean stalled,List<Relief> relief,
                           ru.lastbahmut.campaign.Campaign.MillRepair millRepair,boolean canManage,
                           List<String> council,String trophy,ru.lastbahmut.campaign.Campaign.Yard yard) {}
    public record Relief(String source,int workers,String command) {}
    public record Operation(ru.lastbahmut.solo.WinterGoals.Route target,String summary,List<String> duties,
                            List<String> owners,int duty,boolean ready,int readyCount,int total,int countdown,
                            boolean commander,ru.lastbahmut.solo.WinterGoals.Route defence,
                            ru.lastbahmut.campaign.Campaign.Wing wing,
                            ru.lastbahmut.campaign.FieldRequests.View request) {}
    public static String done(int target,int duty,List<String> tasks) {
        return "signal done "+target+" "+duty+" "+tasks.get(duty-1);
    }
    public static final List<String> KITS = List.of("viking","knight","sniper","archer","engineer","medic","scout","sapper","officer");
    public static final List<String> ROLES = List.of("Викинг","Рыцарь","Снайпер","Арбалетчик","Инженер","Медик","Разведчик","Сапёр","Офицер");
    public static final List<String> DIFFICULTIES = List.of("Новобранец","Ветеран","Кошмар","Последний рубеж");
    public static String title(String id) {
        return switch (id) {
            case "mill" -> "Мельница";
            case "blitz" -> "Блиц";
            case "normal" -> "Обычная";
            case "long" -> "Зимний фронт";
            default -> "Последний Бахмут";
        };
    }
    public static String time(long ticks) {
        long seconds = Math.max(0, ticks / 20);
        return (seconds / 60) + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
    }
}

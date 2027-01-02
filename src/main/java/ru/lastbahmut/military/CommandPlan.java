package ru.lastbahmut.military;

import ru.lastbahmut.maps.Grid;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;
import ru.lastbahmut.simulation.March;
import ru.lastbahmut.simulation.Navigation;

/** Orders belong to the squad, including when the sergeant is dead or the player disconnects. */
public final class CommandPlan {
    public static final int LIMIT=8;
    private static final int QUIET=100;
    public enum Formation {
        COLUMN("Колонна"), LINE("Линия"), WEDGE("Клин"), SHIELD("Стена щитов"), LOOSE("Рассыпной");
        public final String label;
        Formation(String label) { this.label=label; }
    }
    public enum Gate {
        ARRIVAL("По прибытии"), SIGNAL("По сигналу"), GROUP("Сбор группы"), QUIET("После огня");
        public final String label;
        Gate(String label) { this.label=label; }
    }
    public record Stage(long batch,String action,int x,int z,Gate gate) {}
    public record Post(long fighter,String role,int x,int z) {}
    public enum Progress { ACCEPTED, ADVANCING, BLOCKED, COMPLETE }
    public record Status(long squad,long revision,Progress progress,String reasonKey,
                         double x,double y,double z,int arrived,int total) {}
    private record Cover(int x,int y,int z) {}
    private final Map<Long,Cover> cover = new LinkedHashMap<>();

    void clearCover() { cover.clear(); }
    void releaseCover(long id) { cover.remove(id); }
    void takeCover(Fighter f) {
        var spot = cover.get(f.id);
        if (spot == null) return;
        f.targetX = spot.x + .5;
        f.targetY = spot.y;
        f.targetZ = spot.z + .5;
    }

    private static boolean sheltered(Navigation nav,Cover spot) {
        double x = spot.x + .5, z = spot.z + .5;
        if (!nav.canProject("infantry", x, spot.y, z)) return false;
        for (int[] direction : SIDES) {
            double u = x + direction[0], v = z + direction[1];
            if (!nav.visible(x, spot.y + 1, z, u, spot.y + 1, v)) return true;
        }
        return false;
    }
    private static final int[][] SIDES = {{1,0},{-1,0},{0,1},{0,-1}};

    /** Reserve distinct cells on the selected layer before changing any order in the batch. */
    private static Map<Long,Cover> positions(Army army,List<Squad> selected,Navigation nav,int x,int z,
                                             java.util.Collection<Cover> reserved) {
        if (nav == null) return Map.of();
        int y = (int)nav.floor(x+.5,z+.5);
        if (y == 0) return Map.of();
        var occupied = new java.util.HashSet<>(reserved);
        for (Squad s : army.squads()) if (!selected.contains(s)) {
            if (s.plan != null) occupied.addAll(s.plan.cover.values());
            for (long id : s.members) {
                var f = army.fighter(id);
                if (f.post != null) occupied.add(new Cover(f.post.x,f.postY,f.post.z));
            }
        }
        var candidates = new ArrayList<Cover>();
        for (int dz=-6; dz<=6; dz++) for (int dx=-6; dx<=6; dx++) {
            var cell = new Cover(x+dx,y,z+dz);
            if (!occupied.contains(cell) && sheltered(nav,cell)) candidates.add(cell);
        }
        candidates.sort(java.util.Comparator.comparingDouble(p -> Math.hypot(p.x-x,p.z-z)));
        var result = new LinkedHashMap<Long,Cover>();
        for (var s : selected) for (long id : s.members) {
            if (result.size() == candidates.size()) return Map.of();
            result.put(id,candidates.get(result.size()));
        }
        return result;
    }

    public static Status status(Army army,Squad squad,Navigation nav,long time) {
        int present = 0;
        Fighter blocked = null;
        String reason = "";
        var plan = squad.plan;
        for (long id : squad.members) {
            var f = army.fighter(id);
            if (plan != null && plan.assigned && !army.passenger(id) && !f.waitingForRear
                    && (f.local || !f.engagement.standing(time))
                    && (squad.pinned() || f.distance2(squad.x,squad.z)<22*22)
                    && f.distance2(f.targetX,f.targetZ) <= 2.25
                    && (f.targetY == 0 || Math.abs(f.targetY-f.y) < 1)
                    && f.shelterUntil <= time && army.medicTarget(id) == null) present++;
            if (blocked != null || army.passenger(id) || army.medicTarget(id)!=null) continue;
            var spot = plan == null ? null : plan.cover.get(id);
            if (spot != null && !sheltered(nav, spot)) reason = "lastbahmut.04.order.shelter";
            else reason = nav.haltKey(f);
            if (!reason.isEmpty()) blocked = f;
        }
        int total = squad.members.size();
        if (squad.leader == 0) {
            blocked = army.lead(squad);
            reason = "lastbahmut.04.order.leader";
        }
        Progress progress = blocked != null ? Progress.BLOCKED : plan == null || !plan.assigned
                ? Progress.ACCEPTED : present == total ? Progress.COMPLETE : Progress.ADVANCING;
        double x = blocked == null ? squad.x : blocked.x;
        double z = blocked == null ? squad.z : blocked.z;
        double y = blocked == null ? nav.floor(x,z) : blocked.y;
        if (blocked == null && plan != null && plan.waitingForCover) {
            var destination = plan.queue.getFirst();
            progress = Progress.BLOCKED;
            reason = "lastbahmut.04.order.shelter";
            x = destination.x;
            z = destination.z;
            y = nav.floor(x,z);
        }
        return new Status(squad.id,squad.revision(),progress,reason,x,y,z,present,total);
    }
    public record View(Formation formation,boolean narrow,int radius,List<Stage> queue,
                       String waiting,boolean released,List<Post> posts,int bandages,boolean engineer,
                       String owner,String controller,boolean delegated,boolean temporary,boolean demobilizing,
                       boolean mobile,String action,int present,int initial) {}

    public Formation formation=Formation.LINE;
    public int radius=4;
    private boolean customRadius;
    void defaultRadius(String action) {
        if(!customRadius) radius=action.equals("cover")?7:4;
    }
    public boolean narrow;
    private List<Stage> queue=new ArrayList<>();
    private boolean released;
    private boolean waitingForCover;
    private long reached=-1,quietUntil;
    public boolean assigned;
    public transient int columnUntil;

    void replace() {
        queue.clear();
        reset();
    }
    private void reset() {
        reached=-1;
        released=false;
        waitingForCover=false;
        narrow=false;
        columnUntil=0;
        assigned=false;
    }

    private static boolean playable(Squad s,String player) {
        return s!=null && s.human && !s.guard() && s.controller().equals(player);
    }

    // The squad moves as one unit. Do not send its wounded members into a quick group order.
    private static boolean mobile(Army army,Squad squad) {
        if(squad.pinned() || squad.demobilizing || squad.leader==0)return false;
        for(long id:squad.members)if(army.fighter(id).health<20 || army.passenger(id)
                || army.medicTarget(id)!=null)return false;
        return true;
    }

    /** Validate the entire selection before editing it. Empty, mixed-owner and duplicate lists fail atomically. */
    public static String apply(Army army,String player,String selection,String op,int x,int z,
                               BattleMap map,long time,boolean preparation,Predicate<Squad> assaultAllowed) {
        return apply(army,player,selection,op,x,z,map,time,preparation,assaultAllowed,null);
    }
    public static String apply(Army army,String player,String selection,String op,int x,int z,
                               BattleMap map,long time,boolean preparation,Predicate<Squad> assaultAllowed,Navigation nav) {
        if (selection==null || selection.length()>128 || op==null || op.length()>32
                || player==null || player.isBlank() || player.startsWith("@")) return "Нет доступных отрядов";
        if (x<0 || z<0 || x>=map.width() || z>=map.length()) return "Цель за пределами карты";
        List<Squad> selected=new ArrayList<>();
        boolean all=selection.equals("0"), quick=selection.startsWith("mobile:");
        if (all) {
            for (Squad s : army.squads()) if (playable(s,player) && !s.demobilizing) selected.add(s);
        } else {
            // Validate the exact list shown in the wheel, never expand it to a new recruit.
            if(quick)selection=selection.substring("mobile:".length());
            for(String token : selection.split(",",-1)) {
                Squad s;
                try { s=army.squad(Long.parseLong(token)); }
                catch(NumberFormatException e) { return "Неверный номер отряда"; }
                if (!playable(s,player) || selected.contains(s) || selected.size()>=5)
                    return "Нет доступных отрядов";
                if(quick && !mobile(army,s))return "Состав мобильной группы изменился. Выберите отряды заново.";
                selected.add(s);
            }
        }
        if (selected.isEmpty()) return "Нет доступных отрядов";
        if (op.startsWith("form_")) {
            Formation form;
            try { form=Formation.valueOf(op.substring(5)); }
            catch(IllegalArgumentException ex) { return "Неизвестный строй"; }
            for (Squad s:selected) {
                s.plan().formation=form;
                s.changed();
            }
            return form.label+" • отрядов "+selected.size();
        }
        if (op.equals("tight") || op.equals("normal") || op.equals("wide")) {
            int radius=op.equals("tight")?2:op.equals("normal")?4:7;
            for (Squad s:selected) {
                CommandPlan p=s.plan();
                p.customRadius=true;
                p.radius=radius;
                s.changed();
            }
            return "Предел преследования • "+radius+" бл.";
        }
        // A signal can leave the bunker just as surely as a new movement order.
        // Changing or releasing a garrison's route requires its explicit ID.
        if (all) selected.removeIf(Squad::pinned);
        if (op.equals("signal") || op.equals("clear") || op.equals("undo")) {
            if (selected.isEmpty()) return "Гарнизоны остаются на позициях";
            int changed=0;
            for (Squad s:selected) {
                var p=s.plan;
                if (p==null || p.queue.isEmpty()) continue;
                if (op.equals("signal")) {
                    if (p.queue.getFirst().gate!=Gate.SIGNAL || p.released) continue;
                    p.released=true;
                } else {
                    if (op.equals("undo")) p.queue.removeLast();
                    else p.queue.clear();
                    if (p.queue.isEmpty()) {
                        p.reached=-1;
                        p.released=false;
                        p.waitingForCover=false;
                    }
                }
                s.changed();
                changed++;
            }
            if (op.equals("signal")) return changed==0?"Сигнала никто не ждёт":"Сигнал принят • отрядов "+changed;
            return changed==0?"Очередь уже пуста":"Очередь обновлена • отрядов "+changed;
        }
        boolean append=op.startsWith("add_");
        String action=op;
        Gate gate=Gate.ARRIVAL;
        if (append) {
            String[] parts=op.split("_",-1);
            if (parts.length!=3) return "Неизвестный этап";
            try { gate=Gate.valueOf(parts[1]); }
            catch (IllegalArgumentException ex) { return "Неизвестное условие"; }
            action=parts[2];
        }
        if (!Army.ORDERS.contains(action)) return "Неизвестный приказ";
        if (preparation && (action.equals("assault") || z>=Grid.depth(map.length()))) return "Идёт подготовка";
        if (selected.isEmpty()) return "Гарнизоны остаются на позициях";
        for (Squad s:selected) {
            if (s.leader==0) return "Ждём нового сержанта отряда №"+s.id;
            if (s.members.stream().anyMatch(army::passenger)) return "Отряд №"+s.id+" в пути на повозке";
            if (append && s.demobilizing) return "Сначала отмените роспуск отряда №"+s.id;
            if (append && s.plan!=null && s.plan.queue.size()>=LIMIT) return "У отряда №"+s.id+" уже "+LIMIT+" этапов";
            if (!append && action.equals("assault") && !assaultAllowed.test(s)) return "Отряд №"+s.id+" ещё собирается после отхода";
        }
        var locations = action.equals("shelter") ? positions(army,selected,nav,x,z,List.of()) : Map.<Long,Cover>of();
        if (action.equals("shelter") && locations.isEmpty()) return "Нет свободного укрытия";
        if (action.equals("gather") && nav != null && nav.nearestFree(x,z) == null)
            return "Нет места для сбора";
        long batch=append?army.stage():0;
        for (Squad s:selected) {
            CommandPlan p=s.plan();
            if (append) {
                p.queue.add(new Stage(batch,action,x,z,gate));
                s.changed();
            } else {
                s.issue(action,x,z,army.lead(s));
                for (long id : s.members) if (locations.containsKey(id)) p.cover.put(id, locations.get(id));
            }
        }
        return (append?"Этап добавлен":"Приказ принят")+" • отрядов "+selected.size();
    }

    public String pauseReason(long time) {
        return reached<0?"":waiting(time);
    }

    private String waiting(long time) {
        if(queue.isEmpty()) return "";
        if(reached<0) return "В пути к текущей цели";
        return switch(queue.getFirst().gate) {
            case ARRIVAL -> "Готов к переходу";
            case SIGNAL -> released?"Сигнал принят":"Ожидает сигнала";
            case GROUP -> "Ждёт всю группу";
            case QUIET -> "До выхода "+Math.max(0,Math.ceilDiv(quietUntil-time,20))+" с тишины";
        };
    }

    public static Map<Long,View> views(Army army,String player,long time) {
        return views(army,player,time,false,id->"",false);
    }

    public static Map<Long,View> views(Army army,String player,long time,boolean chief,
                                       java.util.function.Function<String,String> name) {
        return views(army,player,time,chief,name,true);
    }

    private static Map<Long,View> views(Army army,String player,long time,boolean chief,
                                       java.util.function.Function<String,String> name,boolean contacts) {
        Map<Long,View> result=new LinkedHashMap<>();
        for (Squad s:army.squads()) if(s.human && !s.guard() && (chief || playable(s,player)
                || contacts && (s.owner.equals(player) || s.principal().equals(player)))) {
            var p=s.plan==null?new CommandPlan():s.plan;
            boolean controlled=playable(s,player);
            List<Post> posts=new ArrayList<>();
            int bandages=0;
            boolean engineer=false;
            if(controlled) for (long id:s.members) {
                Fighter f=army.fighter(id);
                if (f.post!=null && s.pinned()) posts.add(f.post);
                bandages+=f.dressings;
                engineer|="engineer".equals(f.duty);
            }
            result.put(s.id,new View(p.formation,p.narrow,p.radius,controlled?List.copyOf(p.queue):List.of(),
                    controlled?p.waiting(time):"",controlled && p.released,List.copyOf(posts),bandages,engineer,
                    name.apply(s.owner),name.apply(s.controller()),s.delegate!=null,s.standIn!=null,s.demobilizing,
                    controlled && mobile(army,s),controlled?s.action:"",controlled?s.members.size():0,controlled?s.initial:0));
        }
        return result;
    }

    private static boolean arrived(Army army,Squad squad,boolean everyone,long time) {
        if (squad.leader==0) return false;
        int count=0;
        for(long id:squad.members) {
            var f=army.fighter(id);
            double distance=f.distance2(squad.x,squad.z);
            // A long column can have its rear well outside the capture circle. Compare to the assigned
            // slot as well, but never trust a stale waypoint from another order on the first tick.
            if (army.passenger(id)) return false;
            if (f.waitingForRear || army.medicTarget(id)!=null || !f.local && f.engagement.standing(time)) {
                if (everyone || id==squad.leader) return false;
                continue;
            }
            if (squad.action.equals("gather") || squad.action.equals("shelter")) {
                if (!squad.plan.assigned || f.distance2(f.targetX,f.targetZ)>2.25
                        || f.targetY!=0 && Math.abs(f.targetY-f.y)>=1) return false;
                count++;
            } else if (distance<=16 || (distance<22*22 && f.distance2(f.targetX,f.targetZ)<=2.25
                    && f.shelterUntil<=time && squad.plan.assigned && !squad.plan.narrow)) count++;
            else if (everyone || id==squad.leader) return false;
        }
        return count*3>=squad.members.size()*2;
    }

    private boolean ready(Army army,Squad s,long time,boolean prep,int boundary,Predicate<Squad> assaultAllowed) {
        if (queue.isEmpty() || s.leader==0 || s.members.stream().anyMatch(army::passenger)) return false;
        Stage first=queue.getFirst();
        if (reached<0 && arrived(army,s,first.gate==Gate.GROUP,time)) {
            reached=time;
            if (first.gate==Gate.QUIET) quietUntil=Math.max(quietUntil,time+QUIET);
        }
        if (reached<0 || prep && (first.action.equals("assault") || first.z>=boundary)
                || first.action.equals("assault") && !assaultAllowed.test(s)) return false;
        return switch(first.gate) {
            case ARRIVAL -> true;
            case SIGNAL -> released;
            case GROUP -> arrived(army,s,true,time);
            case QUIET -> time>=quietUntil;
        };
    }

    /** A group barrier belongs to its exact batch. Cancelled or destroyed detachments stop blocking it.
     * Resolve readiness before mutating any squad so simultaneous departures do not depend on map order. */
    public static void update(Army army,long time,boolean preparation,Predicate<Squad> assaultAllowed,
                              Consumer<String> message) {
        update(army,time,preparation,400,assaultAllowed,message);
    }
    public static void update(Army army,long time,boolean preparation,int boundary,Predicate<Squad> assaultAllowed,
                              Consumer<String> message) {
        update(army,time,preparation,boundary,assaultAllowed,message,null);
    }
    public static void update(Army army,long time,boolean preparation,int boundary,Predicate<Squad> assaultAllowed,
                              Consumer<String> message,Navigation nav) {
        if(time%5!=0) return;
        List<Squad> active=null;
        for (Squad s:army.squads()) if (s.plan!=null && !s.plan.queue.isEmpty()) {
            if (active==null) active=new ArrayList<>();
            active.add(s);
        }
        if (active==null) return;
        var ready=new ArrayList<Squad>();
        for (Squad s:active) if(s.plan.ready(army,s,time,preparation,boundary,assaultAllowed)) ready.add(s);
        var depart=new ArrayList<Squad>();
        outer: for(Squad s:ready) {
            Stage first=s.plan.queue.getFirst();
            if (first.gate==Gate.GROUP) for(Squad other:active) {
                for (Stage stage:other.plan.queue) if(stage.batch==first.batch
                        && (other.plan.queue.getFirst()!=stage || !ready.contains(other))) continue outer;
            }
            depart.add(s);
        }
        var reservations = new LinkedHashMap<Long,Map<Long,Cover>>();
        var reserved = new java.util.HashSet<Cover>();
        for (Squad s : depart) {
            Stage stage = s.plan.queue.getFirst();
            if (!stage.action.equals("shelter") || reservations.containsKey(stage.batch)) continue;
            List<Squad> batch = depart.stream().filter(other -> other.plan.queue.getFirst().batch == stage.batch).toList();
            var cells = positions(army,batch,nav,stage.x,stage.z,reserved);
            reservations.put(stage.batch,cells);
            reserved.addAll(cells.values());
        }
        for (Squad s:depart) {
            CommandPlan p=s.plan;
            Stage next = p.queue.getFirst();
            Map<Long,Cover> locations = reservations.getOrDefault(next.batch,Map.of());
            if (next.action.equals("shelter") && locations.isEmpty()) {
                p.waitingForCover = true;
                continue;
            }
            Stage step=p.queue.removeFirst();
            p.reset();
            s.advance(step.action,step.x,step.z,army.lead(s));
            for (long id : s.members) if (locations.containsKey(id)) p.cover.put(id,locations.get(id));
            message.accept("Отряд №"+s.id+" • новый этап "+step.x+", "+step.z);
        }
    }

    /** A nearby impact includes the rally point, approach and destination. Remote shelling cannot delay it. */
    public static void burst(Army army,double x,double z,double radius,long time) {
        for(Squad s:army.squads()) {
            CommandPlan p=s.plan;
            if(p==null || p.queue.isEmpty()) continue;
            Stage next=p.queue.getFirst();
            double margin=radius+10;
            if (Math.hypot(s.x-x,s.z-z)<=margin || Math.hypot(next.x-x,next.z-z)<=margin
                    || army.lead(s).distance2(x,z)<=margin*margin) p.quietUntil=time+QUIET;
        }
    }

    public static void aid(Army army,long time,March march) {
        if (time%100!=0) return;
        for (Fighter medic:army.fighters()) {
            if (medic.dressings==0 || !stationed(medic,time) || army.medicTarget(medic.id)!=null
                    || army.passenger(medic.id)) continue;
            Fighter patient=null;
            for (long id:army.squad(medic.squad).members) {
                Fighter f=army.fighter(id);
                if (f.health>17 || f.healedAt==time || f.distance2(medic.x,medic.z)>25 || army.passenger(id)
                        || Math.abs(f.y-medic.y)>1 || !march.visible(medic.x,medic.z,f.x,f.z)) continue;
                if (patient==null || f.health<patient.health) patient=f;
            }
            if (patient!=null) {
                medic.dressings--;
                patient.health=Math.min(20,patient.health+4);
                patient.healedAt=time;
            }
        }
    }

    public static boolean engineeringAt(Army army,int x,int z,long time) {
        for (Fighter f:army.fighters()) if ("engineer".equals(f.duty) && !army.passenger(f.id) && stationed(f,time)
                && f.post.role.equals("Ремонт") && f.dutyX==x && f.dutyZ==z) return true;
        return false;
    }

    private static boolean stationed(Fighter f,long time) {
        return f.human && f.post!=null && f.shelterUntil<=time && (f.y==0 || Math.abs(f.y-f.postY)<1)
                && f.distance2(f.post.x+.5,f.post.z+.5)<=2.25;
    }

    void validate(Squad s,int width,int length,long nextStage) {
        if (!playable(s,s.controller()) || formation==null || radius!=2 && radius!=4 && radius!=7
                || queue==null || queue.size()>LIMIT || reached< -1 || quietUntil<0
                || queue.isEmpty() && reached!=-1 || released && (queue.isEmpty() || queue.getFirst().gate!=Gate.SIGNAL)
                || waitingForCover && (queue.isEmpty() || !queue.getFirst().action.equals("shelter")))
            throw new IllegalArgumentException("Повреждён план отряда");
        if (!cover.isEmpty() && !s.action.equals("shelter") || s.action.equals("shelter")
                && (!cover.keySet().containsAll(s.members) || cover.size()!=s.members.size()))
            throw new IllegalArgumentException("Укрытие без приказа");
        for (var spot : cover.values()) if (spot == null || spot.x<0 || spot.x>=width || spot.z<0 || spot.z>=length
                || spot.y < -64 || spot.y >= 320)
            throw new IllegalArgumentException("Повреждено укрытие");
        long last=0;
        for (var stage:queue) {
            if (stage==null || !Army.ORDERS.contains(stage.action) || stage.gate==null || stage.x<0 || stage.x>=width
                    || stage.z<0 || stage.z>=length || stage.batch<=last || stage.batch>nextStage)
                throw new IllegalArgumentException("Повреждён этап приказа");
            last=stage.batch;
        }
    }

    public void validateTime(long time) {
        if(reached>time || quietUntil>time+QUIET) throw new IllegalArgumentException("Повреждён срок ожидания");
    }
}

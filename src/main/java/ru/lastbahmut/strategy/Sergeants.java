package ru.lastbahmut.strategy;

import ru.lastbahmut.maps.Grid;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;
import ru.lastbahmut.military.EnemyCommand;
import ru.lastbahmut.simulation.March;

/** Decisions made in the field. Headquarters receives delayed observations, never this scan. */
final class Sergeants {
    static final class State {
        String doctrine = "balanced";
        long silence = -1, request = -1, gathered = -1, coverUntil;
        boolean recovering, trapped;
        int rallyX, rallyZ, operation;
        void validate(BattleMap map, long now) {
            if (!General.isDoctrine(doctrine) || silence < -1 || silence > now || request < -1
                    || request > now+2400 || gathered < -1 || gathered > now || coverUntil < 0
                    || coverUntil > now+300 || rallyX < 0 || rallyX >= map.width()
                    || rallyZ < 0 || rallyZ >= map.length() || (trapped && !recovering) || operation < 0)
                throw new IllegalArgumentException("Повреждён приказ сержанта");
        }
    }

    private final Map<Long,State> orders = new LinkedHashMap<>();
    private transient BiPredicate<Long,Long> seeUnit;
    private transient BiPredicate<Long,String> seePlayer;
    private transient March terrain;
    private transient EnemyCommand observers;
    private transient boolean relay = true, command = true;

    void observers(EnemyCommand observers) { this.observers = observers; }

    void conditions(March terrain, boolean relay, boolean command) {
        this.terrain = terrain;
        this.relay = relay;
        this.command = command;
    }

    void sight(BiPredicate<Long,Long> npc, BiPredicate<Long,String> player) {
        seeUnit = npc;
        seePlayer = player;
    }

    private boolean visible(Fighter observer,double x,double y,double z,int radius) {
        if (observer.distance2(x,z) > radius*radius) return false;
        if (terrain == null) return true;
        var navigation = terrain.navigation();
        double from = observer.y == 0 ? navigation.floor(observer.x,observer.z) : observer.y;
        double to = Double.isNaN(y) || y == 0 ? navigation.floor(x,z) : y;
        return from != 0 && to != 0 && observer.distance2(x,z)+(from-to)*(from-to) <= radius*radius
                && terrain.visible(observer.x,from+1.5,observer.z,x,to+1.5,z);
    }

    State state(Squad s) { return orders.computeIfAbsent(s.id,id -> new State()); }

    String status(Squad s, long time) {
        State v = orders.get(s.id);
        if (v == null) return "Обычная тактика";
        String label = switch (v.doctrine) {
            case "cautious" -> "Осторожно";
            case "laststand" -> "Последний рубеж";
            default -> "Обычная тактика";
        };
        if (v.trapped) return label + " • запрашивает помощь";
        if (v.recovering) return label + (v.gathered < 0 ? " • сбор " + v.rallyX + ", " + v.rallyZ : " • отдых "
            + Math.max(0,Math.ceilDiv(v.gathered+1200-time,20)) + " с");
        return label + (v.silence >= 0 && time-v.silence > 600 ? " • связи нет" : " • на связи");
    }

    boolean canAssault(Squad s, Army army, long time) {
        State v = orders.get(s.id);
        return v == null || !v.recovering || (!v.trapped && v.gathered >= 0 && time-v.gathered >= 1200
            && s.morale.score() < 35 && assembled(s,army,v));
    }

    private static boolean assembled(Squad s, Army army, State v) {
        for (long id : s.members) if (army.fighter(id).distance2(v.rallyX,v.rallyZ) > 144) return false;
        return true;
    }

    private static boolean connected(Front front, Fighter f, BattleMap map) {
        if (front == null) return true;
        var rear = map.spawn(f.human);
        int depth=Grid.depth(map.length());
        if (f.distance2(rear.x(),rear.z()) <= depth*depth) return true;
        int lane = Grid.lane((int)f.x,map.width());
        int sector = Grid.sector((int)f.z,map.length());
        for (int i = Math.max(0,sector-1); i <= Math.min(map.sectors()-1,sector+1); i++) {
            var post = front.flag(i*3+lane);
            if (post.owner() == (f.human ? Front.HUMAN : Front.MOB) && post.supplied()
                    && f.distance2(post.x,post.z) <= (depth+35)*(depth+35)) return true;
        }
        return false;
    }

    private static boolean aid(Army army, Squad company, Fighter leader) {
        for (Squad other : army.squads()) {
            if (other == company || other.human != company.human || other.retreating() || other.guard()
                    || other.leader == 0) continue;
            Fighter f = army.lead(other);
            double distance = leader.distance2(f.x,f.z);
            if (distance <= 12*12 || (distance <= 72*72 && !other.pinned()
                    && (leader.distance2(other.x,other.z) <= 24*24
                        || Math.hypot(other.x-company.x,other.z-company.z) <= 12))) return true;
        }
        return false;
    }

    void withdraw(Squad s, Army army, BattleMap map, Front front, long time, boolean trapped) {
        State v = state(s);
        Fighter f = army.lead(s);
        var rear = map.spawn(s.human);
        v.rallyX = rear.x();
        v.rallyZ = rear.z();
        if (trapped) {
            v.rallyX = (int)f.x;
            v.rallyZ = (int)f.z;
        } else if (front != null) {
            double best = f.distance2(rear.x(),rear.z());
            for (var p : front.flags()) {
                if (p.owner() != (s.human ? Front.HUMAN : Front.MOB) || !p.supplied()
                        || p.contested() || (p.z-f.z)*(s.human ? -1 : 1) < 40) continue;
                if (f.distance2(p.x,p.z) < best) {
                    best = f.distance2(p.x,p.z);
                    v.rallyX = p.x;
                    v.rallyZ = p.z;
                }
            }
        }
        v.recovering = true;
        v.trapped = trapped;
        v.gathered = -1;
        Retreat assessed = s.morale;
        s.issue("retreat",v.rallyX,v.rallyZ,f);
        s.morale = assessed;
        s.resumeAt = time + 1200;
    }

    void observe(Army army, List<General.Witness> players, BattleMap map, long time, boolean open,
                 Front front, Recon human, Recon enemy, Consumer<String> message) {
        orders.keySet().removeIf(id -> army.squad(id) == null);
        human.geography(map);
        enemy.geography(map);
        int radius = terrain != null ? terrain.sight(32)
                : map.id().equals("long") ? ru.lastbahmut.campaign.Winter.at(time).sight(32) : 32;
        human.deliver(time);
        enemy.deliver(time);
        int river = map.point("bridge").z(), ford = map.point("westA").x();
        for (Squad s : army.squads()) {
            if (s.leader == 0) continue;
            Fighter lead = army.lead(s);
            State field = orders.get(s.id);
            if (field != null && field.coverUntil > 0 && time >= field.coverUntil) {
                field.coverUntil = 0;
                if (!s.human && s.action.equals("cover")) withdraw(s,army,map,front,time,false);
            }
            int direction = s.human ? -1 : 1;
            double own = 0, danger = 0, x = 0, z = 0, rearThreat = 0;
            int archers = 0, arrows = 0, count = 0;
            boolean link = connected(front,lead,map), blocked = false;
            for (Fighter f : army.fighters()) {
                if (f.squad == s.id) {
                    own += f.strength();
                    if (f.archer()) { archers++; arrows += f.arrows; }
                    continue;
                }
                if (f.human == s.human || !visible(lead,f.x,f.y,f.z,radius)
                        || (seeUnit != null && !seeUnit.test(lead.id,f.id))) continue;
                count++;
                x += f.x;
                z += f.z;
                danger += f.strength();
                if ((f.z-lead.z)*direction > 5) rearThreat += f.strength();
                if (f.distance2(ford,river) < 64) blocked = true;
            }
            for (var p : players) {
                if (lead.distance2(p.x(),p.z()) > radius*radius) continue;
                if (s.human) { link = true; continue; }
                if (!visible(lead,p.x(),p.y(),p.z(),radius)) continue;
                if (seePlayer != null && !seePlayer.test(lead.id,p.id())) continue;
                count++;
                x += p.x();
                z += p.z();
                danger += 3;
                if ((p.z()-lead.z)*direction > 5) rearThreat += 3;
                if (Math.hypot(p.x()-ford,p.z()-river) < 8) blocked = true;
            }
            var home = map.spawn(s.human);
            boolean crossing = (river-lead.z)*direction > 0;
            // A connected chain of relay posts forwards dispatches along the five-kilometre front.
            int speed=link && (s.human || relay) && map.id().equals("long") ? 60 : 12;
            int delay = Math.max(100, (int)Math.ceil(Math.sqrt(lead.distance2(home.x(),home.z()))*20/speed));
            if (!link) delay += 600;
            if (!s.human && !relay) delay += 300;
            if (!s.human && !command) link = false;
            if (!open && crossing) delay += 300;
            if (!s.human && command && s.assault() && s.obstruction!=null) s.obstruction.send(time,delay);
            if (count > 0 && (s.human || command)) {
                boolean officer = !s.human && observers != null
                        && (observers.commands(lead.id) || observers.officer(lead.id));
                if (officer && link) delay = Math.max(100,delay-100);
                // A group report locates its centre, not each individual soldier.
                int uncertainty = count == 1 ? 1 : radius;
                (s.human ? human : enemy).send((int)(x/count),(int)(z/count),count,danger,time,delay,
                        officer ? Recon.Source.OFFICER : Recon.Source.PATROL,lead.id,uncertainty);
            }
            if (s.guard()) continue; // Fortress watches still send their observations.
            State v = state(s);
            if (link) v.silence = -1;
            else if (v.silence < 0) v.silence = time;
            boolean isolated = v.silence >= 0 && time-v.silence > 600;
            boolean low = archers > 0 && 5*arrows < 24*archers;
            boolean sole = !open && crossing && lead.distance2(ford,river) < 40*40;
            boolean closing = sole && rearThreat >= Math.max(1,own/2);
            boolean trapped = sole && blocked;
            boolean threat = rearThreat > 0 || (crossing && !open);
            boolean support = aid(army,s,lead);
            var decision = s.morale.assess(s.members.size(),s.initial,own,danger,low,threat,isolated,
                support,closing || trapped,!trapped);
            if (v.recovering) {
                if (v.trapped && !trapped) withdraw(s,army,map,front,time,false);
                if (v.trapped || !assembled(s,army,v)) v.gathered = -1;
                else if (v.gathered < 0) v.gathered = time;
                if (canAssault(s,army,time)) v.recovering = false;
                continue;
            }
            if (s.retreating()) continue;
            if (decision == Retreat.Decision.HOLD) continue;
            // A repeated call cannot push back a message already in transit.
            if (threat && !support && delay < 2400 && (v.request < 0 || time-v.request > 600))
                v.request = time+delay;
            boolean fallback = decision == Retreat.Decision.RETREAT || decision == Retreat.Decision.SHELTER
                || (v.doctrine.equals("cautious") && s.morale.score() >= 45 && !support);
            if (v.doctrine.equals("laststand") || lead.distance2(home.x(),home.z()) < 36*36) fallback = false;
            if (s.human && (fallback || time >= s.resumeAt)) {
                String why = (s.members.size()*5 <= s.initial*2 ? " потери" : "")
                    + (danger >= own*1.5 ? " перевес" : "") + (low ? " стрелы" : "")
                    + (threat ? " путь" : "") + (isolated ? " связь" : "") + (support ? " помощь" : "");
                message.accept("Отряд №" + s.id + (trapped ? " окружён" : fallback ? " отходит" : " просит помощи")
                    + " • риск " + s.morale.score() + why);
                s.resumeAt = time+600;
            }
            if (fallback) withdraw(s,army,map,front,time,trapped);
        }
    }

    void validate(BattleMap map,long time) {
        for (var entry : orders.entrySet()) {
            if (entry.getKey() < 1) throw new IllegalArgumentException("Номер отряда");
            entry.getValue().validate(map,time);
        }
    }
}

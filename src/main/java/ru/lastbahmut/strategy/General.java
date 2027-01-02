package ru.lastbahmut.strategy;

import ru.lastbahmut.maps.Grid;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.front.Front.Point;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Squad;
import ru.lastbahmut.military.EnemyCommand;
import ru.lastbahmut.simulation.March;

/** Headquarters acts on delivered contact reports and its own supply, casualties and orders. */
public final class General {
    public static final int MIN_WAVE=3;
    public record Scout(double x, double z) {}
    public record Witness(String id, double x, double y, double z) {
        public Witness(String id, double x, double z) { this(id,x,Double.NaN,z); }
    }
    public enum Character { AGGRESSIVE, CAUTIOUS, MANEUVER, SIEGE }
    private Character character;
    private long preparationUntil, diversion, diversionUntil;
    private int diversionLane;
    private long nextOperation, nextWave, cutSince = -1;
    private int lane = 1, failures, number, committed, startLosses, goal;
    private boolean operating, bridgeAtStart, redirected;
    private final long[] lastFailure = {-1,-1,-1};
    private final int[] cost = {0,0,0};
    private final Recon friendly = new Recon(), enemy = new Recon();
    private final Sergeants staff = new Sergeants();
    private final Crossing crossing = new Crossing();
    private long passWatchedUntil;
    public boolean watchPass(long now,long until) {
        if(until<=now || until<=passWatchedUntil || until>now+120*20)return false;
        passWatchedUntil=until;
        return true;
    }
    private transient BiPredicate<Integer,Integer> safeMuster;
    public void deployment(BiPredicate<Integer,Integer> safe) { safeMuster=safe; }

    /** Reinforcements arrive on the road behind a supplied post. No existing squad changes position. */
    private BattleMap.Point muster(Front front,BattleMap map,Point objective,long time,boolean starting,int lane) {
        var rear=map.spawn(false);
        var home=front.flag((map.sectors()-1)*3+1);
        boolean forward=front.lost(Front.MOB)==0 && home.ready(time);
        if(safeMuster!=null && map.id().equals("long")) {
            if(home.owner()!=Front.MOB || !home.ready(time))return null;
            if(forward)for(int index=lane;index<(map.sectors()-1)*3;index+=3) {
                if(index/3==7 && time<passWatchedUntil)continue;
                var post=front.flag(index);
                if(post.owner()!=Front.MOB || !post.ready(time) || post.z<objective.z+300) continue;
                if(!front.bridgeOpen() && post.z<map.point("bridge").z()) continue;
                int x=Grid.laneX(lane,map.width()),z=post.z+2;
                if(safeMuster.test(x,z))return new BattleMap.Point(x,64,z);
            }
            // The final courtyard is part of the battlefield too. A raid can close every exit.
            if(!starting && forward && safeMuster.test(rear.x(),rear.z()-26))return rear.offset(0,0,-26);
            return safeMuster.test(rear.x(),rear.z())?rear:null;
        }
        var departure = starting || !forward ? rear : rear.offset(0,0,-26);
        if (safeMuster == null || safeMuster.test(departure.x(),departure.z())) return departure;
        return null;
    }
    public Crossing crossing() { return crossing; }

    // Gson also uses this constructor when reading campaigns from before field reporting.
    private General() {}
    public General(long start) { nextOperation = start; }
    public Character character(long seed) {
        if (character == null) character = Character.values()[Math.floorMod(seed,4)];
        return character;
    }
    public boolean preparation(long time) { return operating && time < preparationUntil; }
    public void observers(EnemyCommand command) { staff.observers(command); }
    public void startAt(long tick) { if(number==0)nextOperation=tick; }

    public int operation() { return number; }
    public long nextOperation() { return nextOperation; }
    /** Existing detachments keep fighting. No new operation or reinforcement wave during recovery. */
    public void regroup(long now,Profile profile) {
        nextOperation=Math.max(nextOperation,now+profile.minPause);
    }
    public long pauseLeft(long now) { return Math.max(0,nextOperation-now); }
    public int lane() { return lane; }
    public Recon friendly() { return friendly; }
    public void geography(BattleMap map) { friendly.geography(map); enemy.geography(map); }
    public List<Recon.Contact> reports(long time) { return enemy.reports(time); }
    public void conditions(March terrain, boolean relay, boolean command) {
        staff.conditions(terrain,relay,command);
    }
    public void sight(BiPredicate<Long,Long> npc, BiPredicate<Long,String> player) { staff.sight(npc,player); }

    public static boolean isDoctrine(String action) {
        return "cautious".equals(action) || "laststand".equals(action) || "balanced".equals(action);
    }
    public void doctrine(Squad s, String action) {
        if (!isDoctrine(action)) throw new IllegalArgumentException("Неизвестная доктрина");
        staff.state(s).doctrine = action;
    }
    public String status(Squad s, long time) { return staff.status(s,time); }
    public boolean canAssault(Squad s, Army army, long time) { return staff.canAssault(s,army,time); }

    public void observe(Army army, List<Scout> players, BattleMap map, long time, boolean open, Consumer<String> message) {
        var seen = players.stream().map(p -> new Witness("",p.x,p.z)).toList();
        staff.observe(army,seen,map,time,open,null,friendly,enemy,message);
    }
    public void observe(Army army, List<Witness> players, BattleMap map, long time, Front front, Consumer<String> message) {
        staff.observe(army,players,map,time,front.bridgeOpen(),front,friendly,enemy,message);
    }

    private static Point objective(Front front, int lane, int sectors) {
        for (int sector = sectors - 1; sector >= 0; sector--) {
            Point flag = front.flag(3*sector + lane);
            if (flag.owner() != Front.MOB) return flag;
        }
        for (Point p : front.magnets()) if (p.owner() == Front.HUMAN && !p.disabled()) return p;
        return null;
    }

    private int recent(int index, long time) {
        if (lastFailure[index] < 0) return 0;
        return (int)(cost[index] * Math.max(0,1.0-(time-lastFailure[index])/(20.0*Profile.MINUTE)));
    }

    /** A lost factory only becomes a priority when the post itself changed hands. */
    private static boolean recoveryTarget(Front front, BattleMap map, Point target, long time) {
        if (target.magnet || target.owner() != Front.HUMAN || target.capturedAt() <= 0
                || time-target.capturedAt() > 5L*Profile.MINUTE) return false;
        for (String id : List.of("siege","foundry","camp","necropolis","enemyStore","enemyBarracks")) {
            var site = map.points().get(id);
            if (site != null && front.flag(front.slot(site.x(),site.z())) == target) return true;
        }
        return false;
    }

    private int bestLane(Front front, BattleMap map, long time, int available, int equipment) {
        int chosen = lane;
        double best = Double.POSITIVE_INFINITY;
        var rear = map.spawn(false);
        for (int i = 0; i < 3; i++) {
            Point target = objective(front,i,map.sectors());
            if (target == null || (failures >= 2 && i == lane)) continue;
            boolean detour = !front.bridgeOpen() && target.z < map.point("bridge").z();
            int entry = detour ? map.point("westA").x() : rear.x();
            int distance = Math.abs(rear.x()-entry) + Math.abs(entry-target.x) + Math.abs(rear.z()-target.z);
            double supplySeconds = distance/6.0;
            double threat = enemy.defenders(i,target.z,time) / Math.max(1,available + .5*Math.min(equipment,available));
            double priority = target.magnet ? 18 : target.z >= map.length()-Grid.depth(map.length()) ? 14 : 0;
            if (character != null && recoveryTarget(front,map,target,time)) priority += 12;
            // Keep a viable supply corridor. A broken bridge still leaves the western ford.
            double pressure = character == Character.AGGRESSIVE ? 10 : character == Character.CAUTIOUS ? 32 : 20;
            double flank = character == Character.MANEUVER && i != 1 ? 8 : 0;
            double score = supplySeconds / 20 + pressure*threat + recent(i,time)*.2 - flank
                + (!front.bridgeOpen() && i != 0 ? 4 : 0) - priority;
            if (score < best || (score == best && recent(i,time) < recent(chosen,time))) {
                best = score;
                chosen = i;
            }
        }
        return chosen;
    }

    private void endOperation(List<Squad> groups, Army army, Front front, BattleMap map, Profile profile,
                              long time, long seed, int losses) {
        Squad screen = null;
        if (character != null && groups.size() > 1) {
            for (Squad s : groups) {
                if (!s.assault() || s.members.size() < MIN_WAVE || s.leader == 0) continue;
                if (screen == null || s.members.size() > screen.members.size()) screen = s;
            }
        }
        for (Squad s : groups) {
            if (s.retreating()) continue;
            if (s == screen) {
                var lead = army.lead(s);
                s.issue("cover",lead.x,lead.z,lead);
                staff.state(s).coverUntil = time+300;
            } else staff.withdraw(s,army,map,front,time,false);
        }
        cost[lane] = Math.addExact(recent(lane,time),losses);
        lastFailure[lane] = time;
        int spread = profile.maxPause - profile.minPause;
        nextOperation = time + profile.minPause + Math.floorMod(seed + number * 8191L, spread+1)
            + (front.lost(Front.MOB) >= 2 ? 200 : 0);
        operating = false;
        preparationUntil = diversion = diversionUntil = 0;
        cutSince = -1;
        failures++;
    }

    /** Intercept only a delivered raid on our supply line. One mobile squad can be detached. */
    private long intercept(List<Squad> mobile, Army army, Front front, long time, long repair) {
        if (character == null || mobile.size() < (repair == 0 ? 2 : 3)) return 0;
        for (var contact : enemy.reports(time)) {
            if (time-contact.seen() > 1200) continue;
            for (var post : front.flags()) {
                if (post.owner() != Front.MOB || !post.supplied()
                        || Math.hypot(contact.x()-post.x,contact.z()-post.z) > 48) continue;
                Squad nearest = null;
                double best = Double.POSITIVE_INFINITY;
                for (Squad s : mobile) {
                    if (s.id == repair || s.retreating() || s.leader == 0 || s.members.size() < MIN_WAVE) continue;
                    double distance = army.lead(s).distance2(post.x,post.z);
                    if (distance < best) {
                        nearest = s;
                        best = distance;
                    }
                }
                if (nearest == null) continue;
                if (!nearest.assault() || nearest.x != post.x || nearest.z != post.z)
                    nearest.issue("assault",post.x,post.z,army.lead(nearest));
                return nearest.id;
            }
        }
        return 0;
    }

    private boolean shouldWithdraw(List<Squad> groups, Front front, int size, int difficulty, long time, int temperament) {
        if (size == 0 || (committed-size)*100 >= committed*(65+5*difficulty+5*temperament)) return true;
        int withdrawing = 0, requests = 0;
        boolean isolated = false;
        for (Squad s : groups) {
            var v = staff.state(s);
            if (s.retreating()) withdrawing++;
            if (v.request >= 0 && time >= v.request && time-v.request <= 600) requests++;
            // Only own posts can confirm the loss of their supply connection.
            for (Point p : front.flags()) if (p.x == s.x && p.z == s.z && p.owner() == Front.MOB && !p.supplied()) {
                isolated = true;
                break;
            }
        }
        if (!isolated) cutSince = -1;
        else if (cutSince < 0) cutSince = time;
        // A cut-off group carries three minutes of stores. Leave while two minutes remain.
        return withdrawing == groups.size() || requests*2 >= groups.size()
            || (cutSince >= 0 && time-cutSince > Profile.MINUTE);
    }

    enum Occupation { INSPECT, FALL_BACK, REOPEN, FORTIFY, RECOVER, RELEASE }

    enum DepotOrder { DEFEND, EVACUATE, ABANDON }
    /** A local guard tries to disrupt the initial assault, then covers the surviving shipment. */
    static DepotOrder depotOrder(boolean hasGuard,int progress,boolean open,boolean valuable) {
        if(hasGuard && progress<300)return DepotOrder.DEFEND;
        if(open && (hasGuard || valuable))return DepotOrder.EVACUATE;
        return DepotOrder.ABANDON;
    }

    /** Use only owned positions, completed inspection, traffic and reported pressure. */
    static Occupation occupation(boolean inspected, boolean supplied, boolean brokenCrossing,
                                 boolean valuable, boolean cargo, boolean threatened) {
        if(!supplied && threatened)return Occupation.FALL_BACK;
        if(!inspected)return Occupation.INSPECT;
        if(!supplied || brokenCrossing)return Occupation.REOPEN;
        if(valuable || threatened)return Occupation.FORTIFY;
        return cargo ? Occupation.RECOVER : Occupation.RELEASE;
    }
    static int budget(Profile profile,int number, int difficulty, int players, int equipment) {
        int full = switch (number) {
            case 1 -> 12 + difficulty*4;
            case 2,3 -> 30 + difficulty*8;
            default -> Math.min(150,80 + (number-4)*5 + difficulty*10);
        };
        if(profile!=Profile.BLITZ && number>=6) {
            if(profile==Profile.LONG && number%5==0)full=new int[]{400,500,650,800}[difficulty];
            else if(number%3==0)full=new int[]{150,220,280,350}[difficulty];
        }
        int requested = Math.max(3,Profile.scale(full,players));
        return equipment < requested/2 ? Math.max(3,requested*2/3) : requested;
    }

    /** Every 15 s choose a plan and return only the number of newly allocated fighters. */
    public int plan(Army army, Front front, BattleMap map, Profile profile, int difficulty, int players,
                    int reserve, int equipment, long time, long seed) {
        return plan(army,front,map,profile,difficulty,players,reserve,equipment,time,seed,null,null,true,true);
    }

    public int plan(Army army, Front front, BattleMap map, Profile profile, int difficulty, int players,
                    int reserve, int equipment, long time, long seed, EnemyCommand command, Convoys supplies,
                    boolean siege, boolean relay) {
        return plan(army,front,map,profile,difficulty,players,reserve,equipment,time,seed,command,supplies,
                siege,relay,false);
    }

    public int plan(Army army, Front front, BattleMap map, Profile profile, int difficulty, int players,
                    int reserve, int equipment, long time, long seed, EnemyCommand command, Convoys supplies,
                    boolean siege, boolean relay, boolean evacuating) {
        if (command != null && !command.active()) return 0;
        if (command != null) character(seed);
        if (supplies != null) reserve = supplies.available(reserve);
        int temperament = character == Character.AGGRESSIVE ? 1 : character == Character.CAUTIOUS ? -1 : 0;
        // A defeated force can still break off. Its rest starts now, not when the last cart arrives.
        boolean hold=evacuating || time<nextOperation;
        if (hold && !operating) return 0;
        List<Squad> mobile = new ArrayList<>();
        int size = 0;
        for (Squad s : army.squads()) if (!s.human && !s.guard()) {
            // A stranded detachment from an earlier operation cannot freeze every other front.
            if (!operating && !staff.canAssault(s,army,time)) continue;
            if (operating && s.retreating() && staff.state(s).operation != number) continue;
            mobile.add(s);
            size += s.members.size();
        }
        if (operating && shouldWithdraw(mobile,front,size,difficulty,time,temperament)) {
            endOperation(mobile,army,front,map,profile,time,seed,Math.max(0,committed-size));
            return 0;
        }
        if (hold) return 0;
        boolean starting = !operating;
        int available = Math.min(reserve+size,starting ? budget(profile,number+1,difficulty,players,equipment) : goal);
        int preferred = bestLane(front,map,time,available,equipment);
        BattleMap.Point staging=null;
        if (starting) {
            if (size == 0) {
                var target=objective(front,preferred,profile.sectors);
                if(reserve<MIN_WAVE || target==null)return 0;
                staging=muster(front,map,target,time,true,preferred);
                if(staging==null)return 0;
            }
            if (preferred != lane) failures = 0;
            lane = preferred;
            bridgeAtStart = front.bridgeOpen();
            redirected = false;
            goal = budget(profile,++number,difficulty,players,equipment);
            if (character == Character.CAUTIOUS && goal >= 12) goal -= goal/4;
            committed = size;
            startLosses = army.losses(false);
            nextWave = time;
            if (character == Character.SIEGE && supplies != null && supplies.shells() > 0) {
                var target = objective(front,lane,profile.sectors);
                if (target != null && enemy.defenders(lane,target.z,time) > 0)
                    preparationUntil = time+600;
            }
        } else {
            Point current = objective(front,lane,profile.sectors);
            boolean resistance = current != null && !current.magnet
                && enemy.defenders(lane,current.z,time) >= Math.max(3,size*1.25);
            var alternative = objective(front,preferred,profile.sectors);
            boolean retake = character != null && alternative != null
                    && recoveryTarget(front,map,alternative,time);
            if (preferred != lane && ((bridgeAtStart && !front.bridgeOpen()) || (resistance || retake) && !redirected)) {
                lane = preferred;
                failures = 0;
                redirected = true;
            }
            bridgeAtStart = front.bridgeOpen();
        }
        Point target = objective(front,lane,profile.sectors);
        if (target == null) return 0;
        int spent = 0;
        if (time >= nextWave && committed < goal && (starting || !preparation(time))) {
            int cap = starting ? Math.clamp(goal/4,3,8) : Math.clamp(goal*(5+temperament)/10,4,32);
            int wanted = Math.min(Math.min(reserve,goal-committed),cap);
            // Do not strand the last one or two soldiers in an unusable fragment.
            if (goal-committed-wanted < MIN_WAVE && reserve >= goal-committed) wanted = goal-committed;
            var rear=staging!=null?staging:muster(front,map,target,time,starting,lane);
            while (rear!=null && wanted >= MIN_WAVE) {
                // Earlier squads may already have issued the last spare kits to skeleton archers.
                if (supplies != null) wanted = supplies.available(wanted);
                if (wanted < MIN_WAVE) break;
                int count = Math.min(wanted,16);
                if (wanted > 16 && wanted-count < MIN_WAVE) count = wanted-MIN_WAVE;
                Squad formed = supplies == null
                    ? army.form(Army.ENEMY,count,rear.x(),rear.z(),spent+count <= equipment)
                    : supplies.muster(army,count,rear.x(),rear.z(),starting,siege);
                mobile.add(formed);
                if (command != null && count >= 8) command.nominate(army.lead(formed));
                wanted -= count;
                spent += count;
            }
            committed += spent;
            int interval = starting ? 600 : 300;
            if (character == Character.AGGRESSIVE && starting) interval = 300;
            if (character == Character.CAUTIOUS) interval += 300;
            nextWave = time + interval + (relay ? 0 : 300)
                    + (front.lost(Front.MOB)>=2?200:0);
        }
        long repair=crossing.dispatch(mobile,army,front,map,supplies,time);
        long intercept = intercept(mobile,army,front,time,repair);
        int free = mobile.size() - (repair == 0 ? 0 : 1) - (intercept == 0 ? 0 : 1);
        if (character == Character.MANEUVER && diversion == 0 && free >= 2 && !redirected) {
            for (Squad s : mobile) {
                if (s.id == repair || s.id == intercept || s.retreating() || s.members.size() > 8) continue;
                diversionLane = lane == 0 ? 2 : 0;
                if (objective(front,diversionLane,profile.sectors) == null) break;
                diversion = s.id;
                diversionUntil = time+1200;
                break;
            }
        }
        boolean posted = false;
        for (Squad s : mobile) {
            if (!starting && s.retreating()) continue;
            staff.state(s).operation = number;
            if (s.id==repair || s.id==intercept) continue;
            if (s.id == diversion && time < diversionUntil && !redirected && free >= 2) {
                var decoy = objective(front,diversionLane,profile.sectors);
                if (decoy != null) {
                    if (!s.assault() || s.x != decoy.x || s.z != decoy.z)
                        s.issue("assault",decoy.x,decoy.z,army.lead(s));
                    continue;
                }
            }
            if (!starting && s.assault()) {
                boolean stay=false;
                for(int index=0;index<profile.sectors*3;index++) {
                    Point p=front.flag(index);
                    if(p.x!=s.x || p.z!=s.z || p.owner()!=Front.MOB || p.capturedAt()==0)continue;
                    long age=time-p.capturedAt();
                    boolean crossing=Math.abs(p.z-map.point("bridge").z())<=Grid.depth(map.length())/2+map.riverRadius() && index%3==1;
                    boolean cut=crossing && !front.bridgeOpen();
                    boolean threat=enemy.defenders(index%3,p.z,time)>=Math.max(3,s.members.size());
                    var cache=supplies==null?null:supplies.trophies();
                    Occupation policy=occupation(age>=300 && (cache==null || cache.checked(index)),
                            p.supplied(),cut,crossing || p.z>=map.length()-Grid.depth(map.length()),
                            cache==null || cache.hasCargo(index),threat);
                    if(policy==Occupation.FALL_BACK) {
                        staff.withdraw(s,army,map,front,time,false);
                        stay=true;
                    } else if(policy==Occupation.INSPECT && age<600)stay=true;
                    else if(!posted && mobile.size()>1 && army.lead(s).distance2(p.x,p.z)<=144) {
                        long duration=switch(policy) {
                            case FORTIFY -> profile==Profile.BLITZ ? Profile.MINUTE : 10L*Profile.MINUTE;
                            case REOPEN -> 2L*Profile.MINUTE;
                            case RECOVER -> Profile.MINUTE;
                            default -> 0;
                        };
                        if(age<duration) { posted=true; stay=true; }
                    }
                    break;
                }
                if(stay)continue;
            }
            if (!s.assault() || s.x != target.x || s.z != target.z)
                s.issue("assault",target.x,target.z,army.lead(s));
        }
        operating = true;
        return spent;
    }

    public void validate() {
        if (nextOperation < 0 || lane < 0 || lane > 2 || failures < 0 || number < 0
                || startLosses < 0 || committed < 0 || committed > 36000 || goal < 0 || goal > 36000
                || nextWave < 0 || cutSince < -1 || lastFailure.length != 3 || cost.length != 3
                || friendly == null || enemy == null || staff == null)
            throw new IllegalArgumentException("Повреждён план операции");
    }

    public void validate(BattleMap map, long time) {
        validate();
        if(passWatchedUntil<0 || passWatchedUntil>time+120*20 || passWatchedUntil>0 && !map.id().equals("long"))
            throw new IllegalArgumentException("Неверный срок наблюдения за перевалом");
        if (cutSince > time || crossing==null || preparationUntil < 0 || preparationUntil > time+600
                || diversion < 0 || diversionUntil < 0 || diversionUntil > time+1200
                || diversionLane < 0 || diversionLane > 2 || (diversion == 0) != (diversionUntil == 0)
                || diversion != 0 && character != Character.MANEUVER
                || preparationUntil != 0 && character != Character.SIEGE)
            throw new IllegalArgumentException("Повреждены сведения о переправе или план операции");
        crossing.validate(time);
        for (int i=0;i<3;i++) if (lastFailure[i] < -1 || lastFailure[i] > time || cost[i] < 0 || cost[i] > 36000)
            throw new IllegalArgumentException("Потери на направлении");
        staff.validate(map,time);
        friendly.validate(map,time);
        enemy.validate(map,time);
    }
}

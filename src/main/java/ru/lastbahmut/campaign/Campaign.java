package ru.lastbahmut.campaign;

import ru.lastbahmut.maps.Grid;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import ru.lastbahmut.campaign.opening.Muster;
import ru.lastbahmut.campaign.opening.OpeningBattle;
import ru.lastbahmut.campaign.settlement.Settlement;
import ru.lastbahmut.military.ServiceRecord;
import ru.lastbahmut.simulation.Engagement;
import ru.lastbahmut.simulation.RemoteCombat;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.economy.ProductionPlan;
import ru.lastbahmut.economy.Trophies;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.EnemyIndustry;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.CommandPlan;
import ru.lastbahmut.evacuation.Withdrawal;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;
import ru.lastbahmut.military.EnemyCommand;
import ru.lastbahmut.simulation.March;
import ru.lastbahmut.military.Approach;
import ru.lastbahmut.strategy.General;
import ru.lastbahmut.strategy.EnemyWithdrawal;
import ru.lastbahmut.strategy.Mobilization;
import ru.lastbahmut.strategy.Recon;
import ru.lastbahmut.solo.WinterGoals;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.intelligence.Dispatch;

import static ru.lastbahmut.campaign.Profile.MINUTE;
import static ru.lastbahmut.campaign.Profile.SECOND;
import static ru.lastbahmut.front.Front.HUMAN;
import static ru.lastbahmut.front.Front.MOB;
import static ru.lastbahmut.front.Front.NEUTRAL;

/** Server-thread facade for a single battle. No wall clock, level or network dependencies. */
public final class Campaign {
    public record Player(String id, double x, double y, double z, boolean active) {
        public Player(String id, double x, double z, boolean active) {
            this(id,x,Double.NaN,z,active);
        }
    }
    public record Presence(long id, double x, double y, double z, double health) {
        public Presence(long id, double x, double z, double health) { this(id,x,0,z,health); }
    }
    public record Report(int x, int z, long seen, long expires, String label, boolean patrol) {}
    public record Convoy(long id, boolean human, double x, double y, double z, int boxes, String cargo, long driverId) {
        public Convoy(long id, boolean human, double x, double z, int boxes, String cargo) {
            this(id,human,x,0,z,boxes,cargo,0);
        }
        public Convoy(long id, boolean human, double x, double y, double z, int boxes, String cargo) {
            this(id,human,x,y,z,boxes,cargo,0);
        }
    }
    public record Wreck(long id, boolean human, double x, double z, int boxes, String cargo) {}
    public record Unit(long id, boolean human, String role, long squad, double x, double y, double z,
                       double health, double targetX, double targetY, double targetZ) {
        public Unit(long id, boolean human, String role, long squad, double x, double z,
                    double health, double targetX, double targetZ) {
            this(id,human,role,squad,x,0,z,health,targetX,0,targetZ);
        }
    }
    public record Objective(String id, boolean magnet, String owner, int x, int z, int progress,
                            int required, boolean disabled, boolean supplied) {}

    public record Contribution(int captures, Chronicle.Personal service) {}

    /** Frozen before the server moves the party to the results screen. */
    public record Outcome(long tick, String winner, int people, int enemies, int humanLosses,
                          int enemyLosses, long deliveries, long lostConvoys, int reserve,
                          int wounded, int rescued, int spentLives, List<Logistics.Store> stores,
                          List<Objective> objectives, Map<String,Contribution> contributions) {
        public Outcome {
            stores = stores.stream().map(s -> new Logistics.Store(s.id(),s.x(),s.z(),s.slots(),s.open(),
                    Map.copyOf(s.goods()))).toList();
            objectives = List.copyOf(objectives);
            contributions = Map.copyOf(contributions);
        }

        public String reasonKey() {
            return "lastbahmut.04.outcome." + switch (winner) {
                case "human" -> "victory";
                case "mob" -> "defeat";
                default -> "stopped";
            };
        }
        public List<String> args() { return List.of(); }
    }

    private static final Gson JSON = new Gson();
    private static final int SCHEMA = 3;

    private final int schema, mapVersion, difficulty, players;
    private final Profile profile;
    private final long seed;
    private final Front front;
    private Outcome outcome;
    private final Set<String> participants = new java.util.LinkedHashSet<>();
    private Muster muster;
    private Map<Long,Muster.Position> landing;
    private OpeningBattle opening;
    private final Settlement settlement = new Settlement();
    private final TeamSignals signals = new TeamSignals();
    // Short campaigns have one team and no winter operation plan.
    private final Set<String> signalTeam = new HashSet<>();
    private final Set<String> signalAbsent = new HashSet<>();
    private final Set<String> signalInactive = new HashSet<>();
    private final Army army;
    private final Depot depot;
    private final Convoys traffic;
    private final General general;
    private EnemyCommand command;
    private Mobilization strength;
    private ru.lastbahmut.strategy.GuardRecovery guardsOnRoad=new ru.lastbahmut.strategy.GuardRecovery();
    private EnemyIndustry industry = new EnemyIndustry();
    private EnemyWithdrawal retreat;
    private final Set<Integer> secured=new java.util.LinkedHashSet<>();
    private Withdrawal withdrawal = new Withdrawal();
    private Rescue rescue = new Rescue();
    private final Set<String> officers = new HashSet<>();
    private final List<String> events = new ArrayList<>();
    private transient BattleMap map;
    private transient March march;
    private String chief,deputy;
    private transient BiPredicate<Integer,Integer> breach;
    private transient BiPredicate<Long,Long> sight;
    private boolean manualPause, emptyPause;
    private Winter.Mode weatherMode = Winter.Mode.DYNAMIC;
    private boolean settingsApplied;
    private long time, nextBriefing, battleAt;
    private int potential, spentLives, hamletMask;
    private boolean hamletDriver, sawyer;
    private static final String MILL="largeSawmill";
    private long sawmillRevision;
    private java.util.Map<String,Integer> captures=new java.util.HashMap<>();
    private transient Chronicle chronicle;
    public void chronicle(Chronicle events) {
        chronicle=events;
        if (chronicle != null && !waitingForLanding()) {
            chronicle.snapshot(time,objectives(),units());
            if (outcome != null) chronicle.finish(outcome);
        }
        logistics().chronicle(events);
        rescue.chronicle(events);
        withdrawal.chronicle(events);
    }
    private ru.lastbahmut.solo.Solo solo;
    private OperationPlan plan;
    private PostWatch postWatch;
    private final FieldRequests requests=new FieldRequests();
    private transient Dispatch mail;
    private transient BattleDamage fieldDamage;
    private transient List<Player> observers;
    private transient Set<String> bandages,repairers;
    public void fieldDamage(BattleDamage damage) { fieldDamage = damage; }
    public void evidence(Dispatch dispatch,BattleDamage damage,
                         Set<String> equipped,Set<String> staff) {
        mail=dispatch;
        fieldDamage=damage;
        bandages=Set.copyOf(equipped);
        repairers=Set.copyOf(staff);
    }
    public FieldRequests.View request(String id) {
        if(plan==null || !plan.connected(id) || finished())return null;
        var view=requests.view(plan.number(id),id,time,mail);
        if(view!=null && (view.kind()==FieldRequests.Kind.CART || view.kind()==FieldRequests.Kind.ISOLATED
                || view.kind()==FieldRequests.Kind.WORKSHOP) && !signalHeadquarters(id))return null;
        if(view!=null && view.kind()==FieldRequests.Kind.BREACH) {
            var d=fieldDamage==null?null:fieldDamage.damage(view.source());
            if(d==null || d.x()!=view.x() || d.z()!=view.z() || observers==null ||
                    observers.stream().noneMatch(p->p.active() && id.equals(p.id()) && showDamage(d,p.x(),p.z())))return null;
        }
        return view;
    }
    private long[] patrols;
    public ru.lastbahmut.solo.Solo solo() { return solo; }
    public void solo(String player) {
        if(player==null) {
            if(solo!=null && plan!=null) {
                plan.inherit(solo,front);
                logistics().winterEnd();
            }
            solo=null;
        }
        else if(muster==null && players==1 && time==0 && solo==null && (plan==null || plan.escort(army)==0)) {
            solo=ru.lastbahmut.solo.Solo.start(this,player,map.sectors());
            if(plan!=null) {
                roster(List.of(player));
                logistics().winterStart();
            }
            message("Охранение №"+solo.escort()+" следует за вами.");
        }
    }
    public boolean soloAid(double x,double z,java.util.function.LongPredicate reachable) {
        return accepting() && solo!=null && solo.aid(this,army,x,z,reachable);
    }
    public BattleMap.Point reinforcementPost(double x,double z,java.util.function.Predicate<BattleMap.Point> safe) {
        return reinforcementPost(x,z,-1,safe);
    }
    public BattleMap.Point reinforcementPost(double x,double z,int lane,java.util.function.Predicate<BattleMap.Point> safe) {
        return preparationLeft()>0 ? reinforcementPoint() :
                ru.lastbahmut.solo.Relay.select(front,army,time,x,z,reinforcementPoint(),lane,
                    pos->friendlyAt(pos.x(),pos.z()) && !withdrawal.closed(pos.x(),pos.z()) && safe.test(pos),navigation());
    }
    public boolean roadSafe(double x,double z) {
        if(!inside(x,z) || withdrawal.closed((int)x,(int)z))return false;
        for(var f:army.fighters())if(!f.human && f.distance2(x,z)<48*48)return false;
        return true;
    }
    public int captures(String id) { return captures.getOrDefault(id,0); }
    public void magnetAccess(Front.Access access) { front.access(access); }
    public void flagAccess(Front.Access access) { front.flagAccess(access); }

    private Campaign(Profile profile, int difficulty, int players, long seed, boolean dynamic) {
        this.schema = SCHEMA;
        this.profile = profile;
        this.difficulty = difficulty;
        this.players = players;
        this.seed = seed;
        map = BattleMap.load(profile.key);
        mapVersion = map.version();
        march = new March(map);
        withdrawal.navigation(navigation());
        front = buildFront();
        depot = new Depot(profile, players, difficulty);
        traffic = new Convoys(players);
        traffic.attach(front,true);
        army = new Army();
        connectMedics();
        logistics();
        battleAt=profile.preparation;
        general = new General(battleAt);
        general.character(seed);
        general.geography(map);
        int guard = Math.max(3, Profile.scale(profile.men * 8 / 100, players));
        guard = Math.min(guard, depot.reserve());
        if (!depot.enlist(guard, true)) throw new IllegalStateException("Нет начального гарнизона");
        guards(guard, true);
        int enemyGuard = Math.max(3, Profile.scale(profile.sectors + 6 + difficulty * 2, players));
        potential = profile.potential(players, difficulty) - enemyGuard;
        if(profile==Profile.LONG) {
            strength=new Mobilization(profile.potential(players,difficulty));
            strength.deploy(enemyGuard,true);
        }
        int watch=profile==Profile.LONG?Math.min(enemyGuard-2,4):0;
        guards(enemyGuard-watch, false);
        if(profile==Profile.LONG)retreat=new EnemyWithdrawal(map,army,watch);
        command = new EnemyCommand(army);
        assignGunners();
        if(profile==Profile.LONG) {
            plan=new OperationPlan();
            patrols=new long[3];
            deployPatrols(dynamic ? 5 + difficulty / 2 : 0);
        }
        message("При равном времени захвата приоритет у " + ((seed & 1) == 0 ? "людей" : "мобов"));
    }

    private Front buildFront() {
        Front result = new Front((seed & 1) == 0, map);
        int index = 0;
        for (var point : map.flags()) {
            int sector = index++ / 3;
            result.addFlag(point.x(), point.z(), sector == 0 ? HUMAN : sector == 1 ? NEUTRAL : MOB);
        }
        for (boolean human : List.of(true, false)) {
            int n = 0;
            for (var point : map.magnets(human)) result.addMagnet(human, n++, point.x(), point.z());
        }
        result.supply();
        return result;
    }

    private void guards(int count, boolean human) {
        var rear = map.spawn(human);
        int groups = Math.min(3, Math.max((count + 15) / 16, count / 4));
        boolean watch=human && profile==Profile.LONG && count>=12;
        for (int i = 0; i < groups; i++) {
            var post = map.magnets(human).get(groups == 1 ? 1 : groups == 2 ? 2*i : i);
            int size = count / (groups - i);
            if (human && size >= 4 && !depot.spend(Item.ARROWS, (size / 4) * 24))
                throw new IllegalStateException("Нет начального боезапаса");
            var roles=Army.formation(size,true);
            if(watch)roles.remove("infantry"); // One paid infantryman per magnet. All archers stay.
            var s = army.form(human ? Army.GUARD : Army.ENEMY, roles, rear.x(), rear.z());
            s.issue("hold", post.x(), post.z() + (human ? 8 : -8), army.lead(s));
            count -= size;
        }
        if(watch)postWatch=new PostWatch(army,map);
    }

    public static Campaign start(String profile, int difficulty, int players, long seed) {
        Profile.validate(players, difficulty);
        return new Campaign(Profile.find(profile), difficulty, players, seed, false);
    }

    public static Campaign reserveWinter(long departure, List<String> roster, int difficulty, long seed, boolean dynamic) {
        Profile.validate(roster.size(), difficulty);
        if (roster.stream().anyMatch(id -> !validPlayer(id))) throw new IllegalArgumentException("Invalid roster");
        var c = new Campaign(Profile.LONG, difficulty, roster.size(), seed, dynamic);
        c.muster = Muster.quote(departure, roster, dynamic, c.depot, c.army.nextId());
        return c;
    }

    public Muster muster() { return muster; }
    public Settlement settlement() { return settlement; }
    public OpeningBattle.View openingBattle() { return opening == null ? null : opening.view(); }

    private boolean waitingForLanding() { return muster != null && muster.state() != Muster.State.LANDED; }

    public boolean cancelDeparture(long departure) {
        if (muster == null || muster.departure() != departure || muster.state() == Muster.State.LANDED) return false;
        if (muster.state() == Muster.State.RESERVED) muster = muster.completed(Muster.State.CANCELLED);
        return true;
    }

    public boolean canLand(long departure, Map<Long,Muster.Position> positions) {
        if (muster == null || departure != muster.departure() || positions == null) return false;
        if (muster.state() == Muster.State.LANDED) return landing.equals(positions);
        return workplaces(positions) != null;
    }

    /** Local shifts start at an unoccupied doorway or loading bay, before any reserve is charged. */
    private List<Muster.Position> workplaces(Map<Long,Muster.Position> positions) {
        if (muster.state() != Muster.State.RESERVED || time != 0 || !muster.canPay(depot,army.nextId())
                || positions.size() != muster.crew().size()) return null;
        var checked = new ArrayList<Muster.Position>();
        var fort = map.point("fort");
        var gate = ru.lastbahmut.maps.SiteAccess.entrances(map,"fort").getFirst();
        double boundary = Math.hypot(gate.x()-fort.x(),gate.z()-fort.z());
        for (var person : muster.crew()) {
            var p = positions.get(person.id());
            if (!safePlace(p,checked) || Math.hypot(p.x()-fort.x(),p.z()-fort.z()) > boundary) return null;
            checked.add(p);
        }
        var workers = new ArrayList<Muster.Position>();
        for (String site : workerSites()) {
            var origin = map.point(site);
            Muster.Position place = null;
            for (int dz = 8; dz <= 15 && place == null; dz++) {
                for (int dx = -5; dx <= 5 && place == null; dx++) {
                    int x = origin.x() + dx, z = origin.z() + dz;
                    var candidate = new Muster.Position(x+.5,map.feet(x,z),z+.5);
                    if (safePlace(candidate,checked)) place = candidate;
                }
            }
            if (place == null) return null;
            workers.add(place);
            checked.add(place);
        }
        return workers;
    }

    private boolean safePlace(Muster.Position p, List<Muster.Position> checked) {
        if (p == null || !inside(p.x(),p.z()) || p.x() < 1 || p.z() < 1 || !Double.isFinite(p.y())
                || p.y() <= 0 || p.y() >= 320 || navigation().floor(p.x(),p.y(),p.z()) != p.y()
                || !navigation().fits(p.x(),p.y(),p.z(),.30,2)) return false;
        return checked.stream().noneMatch(other -> Math.hypot(p.x()-other.x(),p.z()-other.z()) < .9);
    }

    private List<String> workerSites() {
        var sites = new ArrayList<String>();
        for (var recipe : Depot.Recipe.values()) {
            for (int i = 0; i < muster.shifts().getOrDefault(recipe,0); i++) sites.add(recipe.site);
        }
        while (sites.size() < muster.workers()) sites.add("store");
        return sites;
    }

    /** Quick start without a scene still uses the same checked landing transaction. */
    public boolean land(long departure) {
        if (muster == null || muster.departure() != departure) return false;
        if (muster.state() == Muster.State.LANDED) return true;
        var positions = new LinkedHashMap<Long,Muster.Position>();
        var spawn = map.spawn(true);
        var crew = muster.crew().iterator();
        for (int dz = 0; dz < 24 && crew.hasNext(); dz++) {
            for (int dx = -10; dx <= 10 && crew.hasNext(); dx++) {
                double x = spawn.x() + dx + .5, z = spawn.z() + dz + .5;
                double y = map.feet((int)x,(int)z);
                if (navigation().fits(x,y,z,.30,2)) positions.put(crew.next().id(), new Muster.Position(x,y,z));
            }
        }
        return land(departure,positions);
    }

    public boolean land(long departure, Map<Long,Muster.Position> positions) {
        if (muster == null || departure != muster.departure() || positions == null) return false;
        if (muster.state() == Muster.State.LANDED) return landing.equals(positions);
        var workers = workplaces(positions);
        if (workers == null) return false;
        landing = Map.copyOf(positions);
        if (!depot.enlist(muster.kits(),true) || !depot.spend(Item.ARROWS,muster.arrows())
                || !depot.opening(muster.builders(),muster.drivers(),muster.workers(),muster.protectedPeople(),
                    muster.protectedBandages(),muster.protectedMaterials()))
            throw new IllegalStateException("Muster payment failed");
        muster = muster.completed(Muster.State.LANDED);
        roster(muster.roster());
        if (muster.dynamic()) {
            battleAt = 1;
            opening = new OpeningBattle(map,front,general.character(seed));
            general.startAt(4 * MINUTE);
        }
        var yard = OpeningBattle.yard(map,front);
        var spawn = map.spawn(true);
        for (int n = 0; n < muster.groups(); n++) {
            var squad = army.muster(players == 1 ? muster.roster().getFirst() : Army.SERGEANT,
                    muster.size(),spawn.x(),spawn.z());
            for (long id : squad.members) {
                var fighter = army.fighter(id);
                var p = landing.get(id);
                fighter.x = p.x();
                fighter.y = p.y();
                fighter.z = p.z();
            }
            if (players == 1) {
                squad.issue("follow",spawn.x(),spawn.z(),army.lead(squad));
                solo = ru.lastbahmut.solo.Solo.adopt(squad.owner,map.sectors(),squad.id);
                if (opening != null) solo.defendUntilOrdered(squad.orderRevision());
                logistics().winterStart();
            } else {
                squad.issue("hold",yard.x,yard.z,army.lead(squad));
            }
        }
        openSettlement(workers);
        if (chronicle != null) chronicle.snapshot(time,objectives(),units());
        return true;
    }

    private void openSettlement(List<Muster.Position> workers) {
        var staff = new ArrayList<Settlement.Assignment>();
        var positions = new LinkedHashMap<Long,Muster.Position>();
        var drivers = new ArrayList<Long>();
        for (var person : muster.crew()) {
            if (person.role() != Muster.Role.BUILDER && person.role() != Muster.Role.DRIVER) continue;
            boolean builder = person.role() == Muster.Role.BUILDER;
            String duty = builder ? "builder" : "driver";
            long id = army.issueStaff(duty);
            if (id != person.id()) throw new IllegalStateException("Muster ID mismatch");
            if (!builder) drivers.add(id);
            staff.add(new Settlement.Assignment(id,duty,builder ? "gate" : "store"));
            positions.put(id,landing.get(id));
        }
        depot.bindDrivers(drivers);
        var sites = workerSites();
        for (int i = 0; i < workers.size(); i++) {
            long id = army.issueStaff("worker");
            staff.add(new Settlement.Assignment(id,"worker",sites.get(i)));
            positions.put(id,workers.get(i));
        }
        settlement.open(map,staff,positions);
    }

    public Winter.Mode weatherMode() { return weatherMode; }
    public Winter.Forecast weather() { return Winter.at(time,weatherMode); }

    /** Apply the signed rules before the first simulation tick. Repeated delivery cannot reset later orders. */
    public boolean settings(String weather, String quartermaster) {
        if (time != 0 || finished() || weather == null || quartermaster == null) return false;
        var mode = Winter.Mode.parse(weather);
        var rear = switch (quartermaster) {
            case "auto" -> ru.lastbahmut.economy.RearPlanner.Mode.AUTO;
            case "manual" -> ru.lastbahmut.economy.RearPlanner.Mode.MANUAL;
            default -> null;
        };
        if (mode == null || rear == null) return false;
        if (settingsApplied) return mode == weatherMode && logistics().planner().mode() == rear;
        weatherMode = mode;
        logistics().planner().mode(rear);
        settingsApplied = true;
        applyWeather();
        return true;
    }

    private void applyWeather() { march.weather(time,weatherMode); }

    public void pause(boolean paused) {
        if (finished()) return;
        manualPause=paused;
        if(paused) {
            withdrawal.invalidatePreviews();
            yardOffers=null;
        }
    }
    public boolean paused() { return manualPause || emptyPause || waitingForLanding(); }
    /** No time limit. Do not offer retirement while either side has a route to recovery. */
    public boolean exhausted(boolean livingPlayer,boolean woundedPlayer) {
        if(finished() || preparationLeft()>0 || livingPlayer || woundedPlayer || reserve()>0
                || rescue.wounded()>0 || guardsOnRoad.active()>0 || evacuating()
                || depot.workers()+depot.drivers()+depot.storekeepers()+workersHired()
                    +withdrawal.staff()+rescue.staff()+millCrew()>0)
            return false;
        // Let contested points settle, including the 30 seconds before a recovered store reopens.
        for(var f:front.flags())if(f.challenger()!=NEUTRAL || f.disputed()
                || f.capturedAt()>0 && time-f.capturedAt()<600)return false;
        for(var m:front.magnets())if(!m.disabled() && (m.challenger()!=NEUTRAL || m.disputed()))return false;
        for(var s:army.squads())if(!fortressWatch(s))return false;
        // A successor is appointed from surviving officers, never from unissued potential.
        if(potential>=General.MIN_WAVE && (command.active()
                || army.fighters().stream().anyMatch(f->command.officer(f.id))))return false;
        return !traffic.recruitsPossible(ready("store"),army.count(true)>0);
    }

    /** Only the fixed magnet watches are neither orderable nor eligible for demobilisation. */
    private boolean fortressWatch(Squad s) {
        if(!s.guard() || !s.action.equals("hold") || s.leader==0 || s.demobilizing)return false;
        if(map.magnets(s.human).stream().noneMatch(p->s.x==p.x() && s.z==p.z()+(s.human?8:-8)))return false;
        int first=s.human?0:map.flags().size()-3;
        for(int i=first;i<first+3;i++)if(front.flag(i).owner()!=(s.human?HUMAN:MOB))return false;
        for(long id:s.members)if(army.fighter(id).distance2(s.x,s.z)>16*16)return false;
        return true;
    }
    public boolean finished() { return outcome != null; }
    public Outcome outcome() { return outcome; }
    public Chronicle.PublicReplay publicReplay(String player) {
        return finished() && chronicle!=null && player!=null && outcome.contributions().containsKey(player)
                ? chronicle.publicReplay(player) : null;
    }

    /** The server checks authority, the current revision and confirmation before requesting closure. */
    public boolean end(String actor) {
        if (finished() || waitingForLanding() || time == 0 || !validPlayer(actor) || !actor.equals(chief)
                || plan != null && !plan.connected(actor)) return false;
        finish();
        return true;
    }

    private Outcome finalReport(Map<String,Contribution> contributions) {
        return new Outcome(time,front.winner() == NEUTRAL ? "none" : side(front.winner()),army.count(true),army.count(false),
                losses(true),losses(false),traffic.arrivals(),traffic.lost(true),reserve(),
                rescue.wounded(),rescue.saved(),spentLives,logistics().stores(),objectives(),contributions);
    }

    private Map<String,Contribution> contributions() {
        var result = new LinkedHashMap<String,Contribution>();
        for (String id : participants) {
            var service = chronicle == null ? null : chronicle.personal(id);
            result.put(id,new Contribution(captures(id),service));
        }
        return result;
    }

    private void finish() {
        if (finished()) return;
        if (plan != null) plan.cancel();
        army.closeOrders();
        withdrawal.invalidatePreviews();
        yardOffers = null;
        outcome = finalReport(contributions());
        if (chronicle != null) {
            chronicle.front(time,outcome.objectives());
            chronicle.finish(outcome);
        }
        signals.update(this);
    }
    public long ticks() { return time; }
    public int preparationLeft() {
        int countdown=plan==null?0:plan.countdown(time);
        return countdown>0?countdown:(int)Math.max(0,(battleAt-time+SECOND-1)/SECOND);
    }
    public boolean startsNextTick() { return !waitingForLanding() && battleAt==time+1; }

    public record Operation(WinterGoals.Route target,String summary,List<String> duties,List<String> owners,
                            int duty,boolean ready,int readyCount,int total,int countdown,long escort) {}
    public record Wing(int number,int priority,int firstCount,int secondCount,
                       WinterGoals.Route other,boolean headquarters,int reserve,String shortage) {}
    public void roster(Collection<String> team) {
        if (waitingForLanding() || finished()) return;
        team.stream().filter(Campaign::validPlayer).forEach(participants::add);
        if (solo != null && (team.size() > 1 || team.size() == 1 && !solo.owns(team.iterator().next()))) solo(null);
        if(plan!=null) {
            plan.roster(team,front);
            if(postWatch!=null && plan.watchPost()<3)postWatch.recall(army,map);
            if(!plan.split())requests.merge();
            logistics().preferredLane(plan.supplyLane());
        } else {
            signalTeam.clear();
            team.stream().filter(Campaign::validPlayer).forEach(signalTeam::add);
            signalAbsent.retainAll(signalTeam);
            signalInactive.retainAll(signalTeam);
        }
        signals.update(this);
    }
    boolean headquarters(String id) {return id.equals(chief) || id.equals(deputy);}
    boolean signalHeadquarters(String id) {return plan!=null && plan.active(id) && headquarters(id);}
    public Wing wing(String id) {
        if(plan==null || !plan.split() || !plan.member(id))return null;
        return plan.wing(id,front,headquarters(id),reserve(),headquarters(id)?logistics().shortage():"");
    }
    public boolean prioritize(String id,int number) {
        if(!accepting() || plan==null || !plan.active(id) || !headquarters(id) || !plan.prioritize(number))return false;
        logistics().preferredLane(plan.supplyLane());
        message("Штаб · при равной срочности снабжать группу "+number+" первой");
        return true;
    }
    private boolean safePost(double x,double z) {
        if(!roadSafe(x,z) || !friendlyAt((int)x,(int)z))return false;
        var f=front.flag(front.slot((int)x,(int)z));
        if(!f.ready(time) || f.disputed() || f.planting()>0 || f.progress()>0)return false;
        var home=map.spawn(true);
        var barracks=map.point("barracks");
        return Math.hypot(x-home.x(),z-home.z())<=16 || Math.hypot(x-barracks.x(),z-barracks.z())<=12
                || Math.hypot(x-f.x,z-f.z)<=12 || Math.hypot(x-f.x,z-f.z+32)<=18;
    }
    public boolean wing(String id,int number,double x,double z) {
        if (!accepting() || plan==null || !plan.split() || !safePost(x,z) || !plan.switchGroup(id,number)) return false;
        signals.update(this);
        return true;
    }
    public Operation operation(String id) {
        if(plan==null || !plan.member(id))return null;
        return plan.view(id,front,time,time<battleAt,army,
                solo!=null && army.squad(solo.escort())!=null?solo.escort():0,postWatch,openingBattle());
    }
    public ArrivalBrief arrivalBrief(String id) {
        return plan==null || !plan.member(id) || finished() ? null : plan.brief(id,operation(id),front);
    }
    public TeamSignals teamSignals() { return signals; }
    public int operationWing(String id) {
        if(plan!=null)return plan.connected(id)?plan.number(id):0;
        return signalTeam.contains(id) && !signalAbsent.contains(id)?1:0;
    }
    boolean signalLive() { return accepting(); }
    boolean canAssist(String id) {
        return plan!=null?plan.active(id):operationWing(id)!=0 && !signalInactive.contains(id);
    }
    boolean signalTarget(BattleMap.Point p) { return inside(p.x(),p.z()) && p.y()>=-64 && p.y()<320; }

    /** A contact is a current projection, never a search through unobserved remote forces. */
    public BattleMap.Point contactTarget(long id) {
        var f=army.fighter(id);
        if(!accepting() || time<battleAt || f==null || f.human || !f.local || f.health<=0
                || army.passenger(id) || !inside(f.x,f.z) || f.y<=0 || f.y>=320)return null;
        return new BattleMap.Point((int)f.x,(int)Math.floor(f.y),(int)f.z);
    }

    /** Source candidates for the server adapter. It checks the current entity and block sight lines. */
    public List<TeamSignals.Target> signalTargets(Player actor,BattleMap.Point origin) {
        if(!signalOrigin(actor,origin) || !actor.active() || !canAssist(actor.id()))return List.of();
        var result=new ArrayList<TeamSignals.Target>();
        if(fieldDamage!=null)for(var damage:fieldDamage.damage()) {
            if(!repairable(damage))continue;
            int y=damage.gate()?map.feet(damage.x(),damage.z()):
                    (int)navigation().floor(damage.x()+.5,damage.z()+.5);
            if(y>0)result.add(new TeamSignals.Target(TeamSignals.Kind.REPAIR,TeamSignals.repairDamage(damage.id()),
                    new BattleMap.Point(damage.x(),y,damage.z())));
        }
        for(var store:logistics().stores()) {
            if(!store.open() || !logistics().supplied(store.id()))continue;
            int y=(int)navigation().floor(store.x()+.5,store.z()+.5);
            if(y>0)result.add(new TeamSignals.Target(TeamSignals.Kind.SUPPLY,TeamSignals.supplyStore(store.id()),
                    new BattleMap.Point(store.x(),y,store.z())));
        }
        for(var trip:convoys()) {
            if(!trip.human() || trip.boxes()<=0 || trip.y()<=0 || !logistics().carrying(trip.id()))continue;
            result.add(new TeamSignals.Target(TeamSignals.Kind.SUPPLY,TeamSignals.supplyTrip(trip.id()),
                    new BattleMap.Point((int)trip.x(),(int)Math.floor(trip.y()),(int)trip.z())));
        }
        for(var patient:rescue.patients()) {
            var point=rescue.helpAddress(patient.id(),time);
            if(point!=null)result.add(new TeamSignals.Target(TeamSignals.Kind.HELP,patient.id(),point));
        }
        return result.stream().filter(t->signalRange(actor,origin,t)).toList();
    }

    private boolean repairable(BattleDamage.Damage damage) {
        return (!damage.gate() || Math.abs(damage.z()-map.spawn(true).z())<=38)
                && fieldDamage.repairs().stream().noneMatch(r->r.damage()==damage.id());
    }

    boolean signalOrigin(Player actor,BattleMap.Point origin) {
        return actor!=null && origin!=null && accepting() && operationWing(actor.id())!=0
                && inside(actor.x(),actor.z()) && signalTarget(origin)
                && (int)actor.x()==origin.x() && (int)actor.z()==origin.z()
                && (Double.isNaN(actor.y()) || Double.isFinite(actor.y()) && (int)Math.floor(actor.y())==origin.y());
    }

    boolean signalRange(Player actor,BattleMap.Point origin,TeamSignals.Target target) {
        var point=target.point();
        double dx=actor.x()-point.x()-.5, dz=actor.z()-point.z()-.5;
        double dy=origin.y()-point.y();
        double range=target.kind()==TeamSignals.Kind.HELP?4:12;
        return signalTarget(point) && dx*dx+dy*dy+dz*dz<=range*range;
    }

    /** A sighting is a dated observation. A task instead depends on the object still being actionable. */
    boolean signalTask(TeamSignals.Kind kind,long id) {
        if(id<=0)return true;
        return switch(kind) {
            case HELP -> rescue.helpAddress(id,time)!=null;
            case REPAIR -> id%2==1 || fieldDamage!=null && fieldDamage.damage(id/2)!=null
                    && repairable(fieldDamage.damage(id/2));
            case SUPPLY -> switch ((int)(id%3)) {
                case 1 -> id/3<=Integer.MAX_VALUE && logistics().supplied((int)(id/3));
                case 2 -> logistics().carrying(id/3);
                default -> true;
            };
            default -> true;
        };
    }
    public boolean mayPlan(String id) {
        if(plan==null || !plan.active(id))return false;
        if(solo!=null)return solo.owns(id);
        return plan.split()?plan.senior(id,chief,deputy):headquarters(id);
    }
    public boolean ready(String id,boolean yes) {
        if(!accepting() || plan==null || solo!=null)return false;
        int before=plan.countdown(time);
        if(!plan.ready(id,yes,time,battleAt))return false;
        if(before>0)message("Досрочное наступление отменено");
        else if(plan.countdown(time)>0)message("Все готовы · до наступления 10 с");
        return true;
    }
    public boolean duty(String id,int task) {
        return duty(id,task,Double.NaN,Double.NaN);
    }
    public boolean duty(String id,int task,double x,double z) {
        if(!accepting() || plan==null || !plan.member(id))return false;
        if(plan.split() && plan.assigned(id) && !safePost(x,z))return false;
        if(!plan.duty(id,task))return false;
        if(task==1 && postWatch!=null)postWatch.recall(army,map);
        return true;
    }
    /** A disconnect is a server event, including while a campaign is paused. */
    public void forgetChoices(String id) {
        withdrawal.invalidatePreview(id);
        if(yardOffers!=null)yardOffers.remove(id);
    }
    public boolean disconnected(String id) {
        forgetChoices(id);
        if(plan==null) {
            if(!signalTeam.contains(id) || !signalAbsent.add(id))return false;
            signals.update(this);
            return true;
        }
        if(!plan.member(id))return false;
        boolean senior=plan.split() && mayPlan(id);
        boolean withdrew=plan.ready(id,false,time,battleAt);
        plan.absent(id);
        boolean released=plan.releaseDisconnected(id);
        signals.update(this);
        return released || withdrew || senior;
    }
    public boolean reconnected(String id) {
        if (plan == null) return signalAbsent.remove(id);
        if (!plan.reconnected(id)) return false;
        if (postWatch!=null && plan.watchPost()<3) postWatch.recall(army,map);
        return true;
    }

    public record Capture(int x,int z,int radius,String title,String action,int progress,int total,boolean blocked) {
        /** Lodestones use the boundaries of a room instead of the field flag's circular perimeter. */
        public boolean magnet() { return radius==0; }
    }

    public Capture captureNear(String player,double x,double z) {
        if(!accepting() || !inside(x,z))return null;
        Front.Point nearest=null;
        double range=14;
        if(time>=battleAt)for(var point:front.magnets()) {
            if(point.disabled() || point.owner()==HUMAN && !point.contested() && !point.disputed())continue;
            double distance=Math.hypot(point.x+.5-x,point.z+.5-z);
            if(distance<range) {
                nearest=point;
                range=distance;
            }
        }
        if(nearest==null)return captureNear(x,z);
        var room=ru.lastbahmut.maps.MagnetRoom.of(nearest.id);
        boolean inside=front.inRoom(nearest,x,z,player,0);
        boolean home=nearest.owner()==HUMAN;
        String action=!inside?(range>6?room.approach:"К узлу на нижнем этаже"):
                nearest.disputed()?"Вытесните врага из комнаты":
                home?"Не покидайте узел":"Удерживайте узел";
        return new Capture(nearest.x,nearest.z,0,(home?"Оборона ":"Магнетит ")+room.title,
                action,nearest.progress(),Front.MAGNET,inside && nearest.disputed());
    }

    public boolean securing(double x,double z) {
        if(!accepting() || time<battleAt || !inside(x,z))return false;
        var f=front.flag(Grid.slot((int)x,(int)z,map));
        return f.owner()!=HUMAN && f.challenger()==HUMAN && !f.disputed()
                && (f.planting()>0 || f.progress()>0) && Math.hypot(f.x-x,f.z-z)<=12;
    }

    /** Nearby players need the capture state, never the positions or number of hidden defenders. */
    public Capture captureNear(double x,double z) {
        if(!accepting() || !inside(x,z))return null;
        var index=Grid.slot((int)x,(int)z,map);
        var f=front.flag(index);
        if(Math.hypot(f.x-x,f.z-z)>36)return null;
        boolean inside=Math.hypot(f.x-x,f.z-z)<=12;
        if(f.owner()==HUMAN && !f.contested() && !f.disputed() && (f.capturedAt()==0 || time-f.capturedAt()>=600))return null;
        String title=profile==Profile.LONG?WinterGoals.name(index):"Сектор "+(index/3+1);
        if(time<battleAt)return new Capture(f.x,f.z,12,title,solo!=null && profile==Profile.LONG
                ?"B → Штаб · начать бой":"Захват после подготовки",0,0,false);
        if(f.owner()==HUMAN && f.challenger()==NEUTRAL && !f.disputed())
            return new Capture(f.x,f.z,12,title,f.supplied()?"Закрепление":"Восстановите снабжение",
                    (int)Math.min(600,time-f.capturedAt()),600,!f.supplied());
        boolean threat=f.challenger()==MOB;
        boolean planting=f.planting()<Front.PLANT;
        String action=f.disputed()?"Вытесните врага из круга":threat?"Отбейте знамя":
                !inside?"Войдите в круг":planting?"Поднимаем знамя":"Удерживайте круг";
        return new Capture(f.x,f.z,12,title,action,planting?f.planting():f.progress(),
                planting?Front.PLANT:f.required(),f.disputed() || threat);
    }

    public boolean canOpenFront(String player) {
        return accepting() && mayPlan(player)
                && battleAt==profile.preparation && time+1<battleAt;
    }
    public List<WinterGoals.Route> directions(String player) {
        return plan!=null && plan.member(player)?WinterGoals.choices(front):List.of();
    }
    public boolean redirect(String player,int index) {
        if(!accepting() || !mayPlan(player) || time<battleAt || opening != null && opening.active() ||
                directions(player).stream().noneMatch(r->r.index()==index))return false;
        setObjective(player,index);
        return true;
    }

    private void setObjective(String player,int index) {
        if(postWatch!=null && plan.watchPost()!=index)postWatch.recall(army,map);
        plan.propose(player,index);
        logistics().preferredLane(plan.supplyLane());
        if(solo!=null)solo.openFront(index,front.flag(index),time,this::message);
        else message((plan.split()?"Группа "+plan.number(player):"Общая цель")+" · "+
                WinterGoals.name(index)+" · "+WinterGoals.benefit(index));
    }

    /** A solo order starts combat on the next tick. A shared proposal needs each member's consent. */
    public boolean openFront(String player,int lane) {
        if(!canOpenFront(player) || lane<0 || lane>=3)return false;
        int index=3+lane;
        var flag=front.flag(index);
        if(flag.owner()==HUMAN || front.flag(lane).owner()!=HUMAN)return false;
        if(solo!=null) {
            battleAt=time+1;
            general.startAt(battleAt);
        }
        setObjective(player,index);
        return true;
    }

    public record FirstShift(int lane,String name,String site,Depot.Recipe recipe,long captured,int waitSeconds,
                             int x,int z,String blocked,int seconds) {}

    /** Offer the most recent idle plant on the opening line, without replacing an active order. */
    public FirstShift firstShift(String player) {
        if(!accepting() || !mayPlan(player) || time<battleAt)return null;
        FirstShift choice=null;
        for(int lane=0;lane<3;lane++) {
            if(plan.split() && !headquarters(player) && plan.lane(player)!=lane)continue;
            var flag=front.flag(3+lane);
            if(flag.owner()!=HUMAN || flag.capturedAt()==0 || choice!=null && flag.capturedAt()<=choice.captured)continue;
            var recipe=lane==1?Depot.Recipe.LUMBER:Depot.Recipe.FARM;
            if(!depot.unused(recipe))continue;
            String site=lane==2?"farmEast":recipe.site;
            int seconds=(int)Math.max(0,Math.ceilDiv(flag.capturedAt()+600-time,SECOND));
            String blocked=seconds>0?"Закрепление · "+seconds+" с":!flag.supplied()?"Нужна дорога к тылу":
                    !ready(site)?"Работа приостановлена":reserve()<recipe.team?"Резерв "+reserve()+" / "+recipe.team:"";
            String name=switch(lane){ case 0->"Западная ферма";case 1->"Лесопилка";default->"Восточная ферма"; };
            choice=new FirstShift(lane,name,site,recipe,flag.capturedAt(),seconds,flag.x,flag.z,blocked,
                    logistics().progress(recipe).seconds());
        }
        return choice;
    }

    public boolean startShift(String player,int lane) {
        var offer=firstShift(player);
        return offer!=null && offer.lane==lane && offer.blocked.isEmpty()
                && logistics().productionAt(offer.site,offer.recipe,offer.recipe.team,0,1,3);
    }
    public String winner() { return finished() ? outcome.winner() : "none"; }
    public int reserve() { return depot.reserve(); }
    public int enemyReserve() { return potential; }
    public int rations() { return depot.get(Item.FOOD); }
    public int materials() { return depot.get(Item.MATERIAL); }
    public int reinforced() { return depot.get(Item.REINFORCED); }
    public int workersHired() { return depot.builders(); }
    public int constructionWorkers() { return depot.constructionWorkers(); }
    public boolean fundWork(int basic,int reinforced) { return accepting() && depot.fund(basic,reinforced); }
    public void refundWork(int basic,int reinforced) { depot.refund(basic,reinforced); }
    public boolean hireWorkers(int count) { return accepting() && depot.hire(count); }
    public void releaseWorkers(int count) { depot.releaseBuilders(count); }
    public boolean friendlyAt(int x,int z) {
        if (!inside(x,z)) return false;
        var sector = front.flag(front.slot(x,z));
        return sector.owner() == HUMAN && sector.supplied() && !sector.contested();
    }
    public boolean decisiveTick() { return front.decisiveTick(); }
    public boolean bridgeOpen() { return front.bridgeOpen(); }
    public List<Front.Link> supplyLinks() { return front.links(); }
    public boolean supplyLink(int first,int second,long revision,boolean open) {
        return !finished() && !waitingForLanding() && first < second && revision == navigation().revision()
                && front.supplyLink(first,second,open);
    }
    public ru.lastbahmut.simulation.Navigation navigation() { return march.navigation(); }
    /** World actors are checked by the building tool. Include virtual army members, not work crews. */
    public boolean occupied(Blueprint plan) {
        var cells=plan.cells(plan.kind().maxHealth);
        for (Fighter f:army.fighters()) if (!f.local && navigation().intersects(cells,f.role,f.x,f.z)) return true;
        return false;
    }
    public void breach(BiPredicate<Integer,Integer> action) { breach = action; }
    public void shellDamage(BiPredicate<Double,Double> crater,BiPredicate<Double,Double> smoke) {
        march.terrain(crater,smoke);
        traffic.craters(crater);
    }
    public int sightRange(int clearRange) { return march.sight(clearRange); }
    public boolean visible(double x,double y,double z,double tx,double ty,double tz) {
        return march.visible(x,y,z,tx,ty,tz);
    }
    public boolean visible(double x,double z,double tx,double tz) { return march.visible(x,z,tx,tz); }
    public boolean clearAir(double x,double z,double tx,double tz) { return march.clearAir(x,z,tx,tz); }
    public double movement(double x,double z) { return march.movement(x,z); }
    public void sight(BiPredicate<Long,Long> npc) { sight(npc,null); }
    public void sight(BiPredicate<Long,Long> npc, BiPredicate<Long,String> player) {
        sight = npc;
        general.sight(npc,player);
    }
    public Logistics logistics() {
        return traffic.logistics(map,depot).repairCrew(rescue,army.veterans(),settlement::smithAvailable)
                .unloading(settlement::unload,settlement::cancelUnloading);
    }
    public String hamletSmith() { return rescue.smithStatus(army,ready("hospital"),map.point("hospital"),logistics()); }
    public Withdrawal withdrawal() { return withdrawal; }
    public String withdrawalDisplay(String player,boolean canCommand) {
        return withdrawal.display(logistics(),time,rescue,player,canCommand,map,front);
    }
    public String withdraw(String player,String[] a) {
        return withdraw(player,a,false);
    }
    /** The platform can also authorize the local owner or a server operator. */
    public String withdraw(String player,String[] a,boolean operator) {
        if(a.length>1 && a[1].equals("transfer") && (player==null || !headquarters(player)))
            return "Перегрузку назначает ведущий или заместитель";
        if(a.length>1 && (a[1].equals("base") || a[1].equals("confirm") || a[1].equals("draft"))
                && (player==null || !operator && !headquarters(player)))
            return "Приказ об отходе доступен ведущему и заместителю";
        return accepting() ? withdrawal.execute(player,a,time,map,front,army,depot,logistics(),rescue,this::message)
            : "Кампания приостановлена";
    }
    public java.util.Map<Long,CommandPlan.View> commands(String player) {
        return CommandPlan.views(army,player,time);
    }
    public java.util.Map<Long,CommandPlan.View> commands(String player,boolean staff,
            java.util.function.Function<String,String> name) {
        return CommandPlan.views(army,player,time,staff,name);
    }
    public void commanders(String chief,String deputy) {
        if(!java.util.Objects.equals(this.chief,chief) || !java.util.Objects.equals(this.deputy,deputy))
            withdrawal.invalidatePreviews();
        this.chief=chief;
        this.deputy=deputy;
    }
    public String transfer(String actor,long id,String recipient) {
        if (!canCommand(actor) || !actor.equals(chief)) return "Только командующий меняет подчинение";
        Squad s=army.squad(id);
        if(s==null || !s.human || s.guard()) return "Выберите полевой отряд";
        if(s.demobilizing)return "Сначала отмените роспуск отряда";
        String target=recipient==null?s.owner:recipient;
        if(!validPlayer(target) || muster != null && !plan.connected(target)) return "Неизвестный командир";
        if(target.equals(s.principal()) && s.standIn==null)return "Отряд уже под этим командованием";
        if(!hasCommandSlot(target,s))return "У командира нет места для отряда";
        if (s.autonomous() && !army.assign(id,target)) return "Отряд недоступен";
        s.delegate=target.equals(s.owner)?null:target;
        s.standIn=null;
        s.changed();
        message("Отряд №"+id+(s.delegate==null?" возвращён владельцу":" передан в подчинение"));
        return "Приказы отряда №"+id+" сохранены";
    }
    private int commandLimit(String player) { return officers.contains(player)?5:3; }
    private int commanded(String player,Squad except) {
        int used=0;
        for(var s:army.squads()) if(s!=except && s.human && !s.guard()
                && (s.principal().equals(player)||s.controller().equals(player))) used++;
        return used;
    }
    private boolean hasCommandSlot(String player,Squad except) {
        return commanded(player,except)<commandLimit(player);
    }
    private void substitute(List<Player> online) {
        if (time%20!=1 || !validPlayer(chief)) return;
        Set<String> present=new HashSet<>();
        for (var player:online) present.add(player.id);
        for (var s:army.squads()) if(s.standIn!=null && (present.contains(s.principal())
                || !present.contains(s.standIn) || !s.standIn.equals(chief) && !s.standIn.equals(deputy))) {
            s.standIn=null;
            s.changed();
            if(present.contains(s.principal()))message("Отряд №"+s.id+" снова под своим командиром");
        }
        for (var s:army.squads()) if(s.human && !s.guard() && !s.demobilizing && s.standIn==null && !s.autonomous() && !present.contains(s.principal())) {
            if (present.contains(deputy) && hasCommandSlot(deputy,s)) s.standIn=deputy;
            else if(present.contains(chief) && hasCommandSlot(chief,s)) s.standIn=chief;
            if(s.standIn!=null) {
                s.changed();
                message("Штаб временно принял отряд №"+s.id);
            }
        }
    }
    public String command(String player,String selection,String op,int x,int z) {
        if(!canCommand(player))return "Приём приказов закрыт";
        return CommandPlan.apply(army,player,selection,op,x,z,map,time,preparationLeft()>0,
                s -> general.canAssault(s,army,time),navigation());
    }
    public Rescue rescue() { return rescue; }
    public Rescue.Patient medicTarget(long id) { return rescue.medicTarget(id); }
    public double fighterY(long id) {
        var f = army.fighter(id);
        return f == null ? 0 : f.y;
    }
    public Engagement engagement(long id) {
        var f = army.fighter(id);
        return f == null ? null : f.engagement;
    }
    public ServiceRecord.View serviceRecord(long id) { return army.serviceRecord(id); }
    public boolean badge(long squad,String player,String name,int emblem) {
        return canCommand(player) && army.badge(squad,player,name,emblem);
    }
    public CommandPlan.Status commandStatus(long squad, String player) {
        var s = army.squad(squad);
        return s != null && s.human && !s.guard() && !s.autonomous() && s.controller().equals(player)
                ? CommandPlan.status(army,s,navigation(),time) : null;
    }
    public String squadName(long squad) {
        var s = army.squad(squad);
        return s == null ? "" : s.name();
    }
    public int squadEmblem(long squad) {
        var s = army.squad(squad);
        return s == null ? 0 : s.emblem();
    }
    private int hamletStaff() { return hamletDriver?1:0; }
    public boolean hamletCrew(boolean hire) {
        if(profile!=Profile.LONG || hamletDriver==hire || hire && (!accepting() || !depot.enlist(1,false)))
            return false;
        if(!hire)depot.releaseStaff(1);
        hamletDriver=hire;
        return true;
    }
    public boolean hamletPatient(int index) {
        if(profile!=Profile.LONG || !accepting() || index<0 || index>1 || (hamletMask & (1<<index))!=0)
            return false;
        var hospital=map.point("hospital");
        var group=army.form(Army.GUARD,1,hospital.x()+2,hospital.z(),false);
        var patient=army.lead(group);
        // Register the same identity in the loss ledger and in triage, without a field rescue alert.
        rescue.down(patient,time,ignored->{});
        army.kill(patient.id,time,ignored->{});
        rescue.queueHamlet(patient.id,time,index==0);
        hamletMask |= 1<<index;
        return true;
    }
    public String rescue(long id) {
        if(!accepting())return "Сейчас нельзя";
        if(rescue.queued(id))return rescue.transfer(id,time,map,ready("hospital"),logistics(),depot,this::message);
        return rescue.request(id,time,map,front.bridgeOpen(),depot,this::message);
    }
    private void connectMedics() {
        army.bind(navigation());
        depot.staff(army);
        depot.busyStorekeepers(settlement::busyStorekeepers);
        rescue.bind(army);
        army.medicalTargets(rescue::medicTarget);
        rescue.navigation(navigation());
        rescue.visibility(march::visible);
        rescue.soloBusy(id -> solo!=null && solo.treating(id));
        army.onLoss(f -> {
            if (chronicle != null) chronicle.loss(time,f.id,f.squad,f.human);
            if (f.human) {
                var squad=army.squad(f.squad);
                if(chronicle!=null && (squad==null || !squad.guard()))chronicle.casualty(f.squad,squad!=null);
                rescue.down(f,time,this::message);
            }
            else {
                guardsOnRoad.down(army,f,time);
                command.lost(f.id,time);
            }
        });
    }

    public void served(long id) { var f=army.fighter(id); if(f!=null)f.service++; }
    public boolean isGeneral(long fighterId) { return command.commands(fighterId); }
    public boolean isOfficer(long fighterId) { return command.officer(fighterId); }
    public List<ru.lastbahmut.engineering.FortGarrison.Guard> guardsAtWorks() {
        return army.fighters().stream().filter(f->f.human && f.health>0 && f.post!=null
                && !sheltering(f.id) && army.squad(f.squad).pinned()
                && army.medicTarget(f.id)==null && Math.abs(f.y-f.postY)<1
                && (passengers==null || !passengers.contains(f.id)))
                .map(f->new ru.lastbahmut.engineering.FortGarrison.Guard(f.id,f.squad,f.dutyX,f.dutyZ,
                        f.post.x(),f.post.z(),f.post.role(),f.x,f.z)).toList();
    }
    public boolean atPost(long id) { var f=army.fighter(id); return f!=null && f.post!=null; }
    public boolean engineeringAt(int x,int z) { return CommandPlan.engineeringAt(army,x,z,time); }
    public boolean holdPosition(long fighterId) {
        Fighter f = army.fighter(fighterId);
        if (f == null) return true;
        Squad group = army.squad(f.squad);
        return group.pinned() || group.leader == 0 || group.retreating() || command.commands(fighterId);
    }
    public boolean healed(long fighterId) {
        Fighter f = army.fighter(fighterId);
        return time > 0 && f != null && f.healedAt == time;
    }
    public String commandReport() { return command.report(time) + " • операций " + general.operation(); }
    public String enemyLogistics() { return traffic.enemyReport() + industry.report()+" • некрополь спас "+guardsOnRoad.saved()
            +(strength==null?"":" • "+strength.report())+(retreat==null?"":" • "+retreat.report()); }
    public void contact(long squad) { march.tactics.contact(army.squad(squad),time); }
    public Approach.Task task(long squad) {
        Squad s=army.squad(squad);
        return s==null?Approach.Task.MARCH:march.tactics.task(s);
    }
    public boolean sheltering(long fighter) {
        Fighter f=army.fighter(fighter);
        return f!=null && !army.squad(f.squad).retreating()
                && (f.shelterUntil>time || "shelter".equals(army.squad(f.squad).action));
    }
    public boolean anchored(long fighter) {
        Fighter f=army.fighter(fighter);
        if(f==null)return true;
        Squad s=army.squad(f.squad);
        return s.pinned() || s.action.equals("follow") || task(s.id)==Approach.Task.SECURE;
    }
    public double pursuit(long fighter) {
        Fighter f=army.fighter(fighter);
        if(f==null || f.gunner() || f.sapper() || command.commands(fighter) || sheltering(fighter))return 0;
        Squad s=army.squad(f.squad);
        if(s.leader==0 || s.retreating())return 0;
        if(s.pinned() && f.post!=null)return f.archer() || f.duty!=null ? 0 : Math.min(2,s.plan().radius);
        if(s.pinned() && s.plan!=null)return s.plan.radius;
        if(s.pinned())return s.action.equals("cover")?7:4;
        if(s.action.equals("follow"))return 8;
        if(s.action.equals("patrol"))return 10;
        return switch(march.tactics.task(s)) {
            case RESERVE -> 4;
            case LEFT, RIGHT -> 5;
            case SECURE -> 10;
            default -> 13;
        };
    }
    public boolean withdrawing(long fighterId) {
        Fighter f = army.fighter(fighterId);
        return f != null && army.squad(f.squad).retreating();
    }
    public boolean batteryAccess(boolean inspected) {
        var p=enemyBattery();
        int slot=front.slot(p.x(),p.z());
        var flag=front.flag(slot);
        return flag.owner()==HUMAN && (!inspected || !flag.contested() && spoils().checked(slot) && flag.supplied());
    }
    public BattleMap.Point enemyBattery() { return map.point("enemyBunker").offset(10,0,0); }
    private long observedYardUntil,crewRecalledAt,crewPaidAt,crewReturnedAt;
    private boolean yardMapped;
    private boolean crewAway(){return crewRecalledAt>0 && crewReturnedAt==0;}
    private long refitDue(){return crewRecalledAt+(yardMapped?2L:1L)*MINUTE;}
    private int yardSlot() {
        var site=map.point("siege");
        return front.slot(site.x(),site.z());
    }
    public List<Long> enemyGunners() {
        return crewAway()?List.of():command.gunners();
    }
    private void observeYard(Dispatch.Spot report) {
        String target=report.target();
        if(!target.startsWith("site:"))return;
        String site=target.substring(5);
        var at=map.points().get(site);
        if(at==null || at.x()!=report.x() || at.z()!=report.z())return;
        if(site.equals("passWest") || site.equals("passEast")) {
            if(!"Башня перевала".equals(report.label()))return;
            int range=Winter.at(report.seen(),weatherMode).sight(96);
            long until=Math.min(report.expires(),report.seen()+range*25L);
            if(general.watchPass(time,until))
                message("Штаб · перевал под наблюдением ещё "+Math.ceilDiv(until-time,SECOND)
                        +" с. Резерву врага придётся выходить дальше от перевала.");
        } else if((site.equals("gunWest") || site.equals("gunEast")) && "Батарея".equals(report.label())) {
            long until=Math.min(report.expires(),report.seen()+Dispatch.lifetime("Батарея"));
            if(until<=observedYardUntil)return;
            observedYardUntil=until;
            if(crewAway() && crewPaidAt==0 && !yardMapped) {
                yardMapped=true;
                message("Штаб сопоставил ведомость с наблюдением. Смена расчёта займёт ещё минуту.");
            } else if(!spoils().documentsRead(yardSlot())) {
                message("Позиции осадного двора отмечены. Изымите ведомость после осмотра знамени.");
            }
        }
    }
    private void disruptBattery() {
        crewRecalledAt=time;
        yardMapped=observedYardUntil>time;
        stationCrew(true);
        message("Ведомость изъята. Расчёт отозван к казарме. Переоснащение займёт не менее "
                +(yardMapped?"двух минут.":"минуты."));
    }

    private void stationCrew(boolean rear) {
        var site=rear?map.point("enemyBarracks"):enemyBattery();
        int column=0;
        for(var id:command.gunners()) {
            var f=army.fighter(id);
            int x=site.x()+2+column++,z=site.z()+(rear?-9:3);
            var team=army.squad(f.squad);
            if(team.x!=x || team.z!=z)team.issue("hold",x,z,f);
        }
    }

    private void returnCrew() {
        if(!crewAway() || !command.active())return;
        boolean crewReturning=crewPaidAt>0;
        stationCrew(!crewReturning);
        var ids=command.gunners();
        if(ids.size()<2)return;
        var target=crewReturning?enemyBattery():map.point("enemyBarracks");
        for(var id:ids)if(army.fighter(id).distance2(target.x(),target.z())>(crewReturning?36:144))return;
        if(crewReturning) {
            crewReturnedAt=time;
        } else if(time>=refitDue() && ready("enemyBarracks",MOB)
                && ready("enemyStore",MOB) && traffic.payCrew(2)) {
            crewPaidAt=time;
            stationCrew(false);
        }
    }
    private long yardLostAt;
    private long nextYardOffer;
    private record Choice(long id,boolean haul,long expires,long captured) {}
    private transient java.util.Map<String,Choice> yardOffers;
    public record Yard(String detail,boolean haul,boolean disable,long offer,boolean hauling,
                       int x,int z,boolean standing,boolean papers) {
        public boolean aimed(int bx,int by,int bz) {
            return standing && by>=64 && by<=68 && Math.abs(bx-x)<=3 && Math.abs(bz-z)<=3;
        }
    }

    public boolean yardGunRemoved() { return profile==Profile.LONG && spoils().gunRemoved(); }
    private void loseReserveGun() {
        if(yardLostAt!=0 || !yardGunRemoved())return;
        yardLostAt=time;
        int lost=Math.min(ru.lastbahmut.siege.FireControl.MAGAZINE,enemyShells());
        if(lost>0)traffic.issueShells(lost);
        message("Западное орудие "+(spoils().gun()==Trophies.Gun.HAULED?"погружено":"обезврежено")+
                ". Враг потерял снарядов · "+lost+". Подвоз к цитадели прерван на минуту. Заряженная пушка ещё опасна.");
    }
    private boolean atYard(String actor,double x,double z) {
        return profile==Profile.LONG && accepting() && preparationLeft()==0 && validPlayer(actor)
                && inside(x,z) && (plan==null || plan.member(actor)) && observers!=null
                && observers.stream().anyMatch(p->p.active() && actor.equals(p.id()) && Math.hypot(p.x()-x,p.z()-z)<=4);
    }
    private Choice pendingYard(String actor) {
        var offer=yardOffers==null?null:yardOffers.get(actor);
        return offer!=null && offer.expires>time && offer.captured==front.flag(yardSlot()).capturedAt()?offer:null;
    }
    public Yard yard(String actor,double x,double z,boolean engineer) {
        if(!atYard(actor,x,z))return null;
        var gun=map.point("gunWest");
        var flag=front.flag(yardSlot());
        if(Math.hypot(gun.x()-x,gun.z()-z)>12 && Math.hypot(flag.x-x,flag.z-z)>12)return null;
        var state=spoils().gun();
        int seconds=spoils().gunSeconds();
        String detail=switch(state) {
            case RESERVED -> seconds==0?"Повозка в пути к орудию":"Погрузка · "+seconds+" с";
            case DISMANTLING -> "Обезвреживание · "+seconds+" с. Оставайтесь у орудия.";
            case HAULED -> "Орудие вывезено. Проверьте доставку груза в журнале.";
            case DISABLED -> "Орудие обезврежено. Груза нет.";
            case READY -> {
                if(flag.owner()!=HUMAN || flag.contested() || flag.disputed())
                    yield "Удержите знамя двора · "+flag.x+" / "+flag.z;
                if(!spoils().checked(yardSlot()))yield "Инженеру · осмотрите склад у знамени.";
                if(spoils().documentsRead(yardSlot()))yield "Ведомость изъята. Западное орудие остаётся во дворе.";
                if(!spoils().hasCargo(yardSlot()))yield "Склад уже пуст.";
                if(!engineer)yield "Для работы у орудия нужен инженер на земле.";
                yield "Западное орудие · "+gun.x()+" / "+gun.z()+". Вместо ведомости враг потеряет до 6 снарядов и минуту подвоза."
                        +(flag.supplied()?"":" Для вывоза восстановите снабжение.");
            }
        };
        boolean haul=engineer && spoils().gunAvailable(front,map,x,z,true);
        boolean disable=engineer && spoils().gunAvailable(front,map,x,z,false);
        var choice=pendingYard(actor);
        boolean confirm=choice!=null && (choice.haul?haul:disable);
        return new Yard(detail,haul,disable,confirm?choice.id:0,confirm && choice.haul,
                gun.x(),gun.z(),!yardGunRemoved(),state==Trophies.Gun.READY && flag.owner()==HUMAN && !flag.contested()
                && Math.hypot(flag.x-x,flag.z-z)<=12 && spoils().checked(yardSlot()) && spoils().hasCargo(yardSlot())
                && !spoils().documentsRead(yardSlot()));
    }
    public String yardOrder(String actor,double x,double z,String action,long offer) {
        if(!atYard(actor,x,z))return "Недоступно · вернитесь к осадному двору.";
        if(yardOffers==null)yardOffers=new java.util.HashMap<>();
        if(action.equals("confirm") || action.equals("cancel")) {
            var choice=pendingYard(actor);
            if(choice==null || choice.id!=offer)return "План уже изменён. Выберите действие заново.";
            yardOffers.remove(actor);
            if(action.equals("cancel"))return "Выбор орудия отменён.";
            return spoils().gun(front,map,depot,traffic,actor,x,z,choice.haul);
        }
        boolean haul=action.equals("haul");
        if(!haul && !action.equals("disable") || offer!=0)return "Укажите haul или disable.";
        if(!spoils().gunAvailable(front,map,x,z,haul))
            return "Проверьте доступ к орудию, отметку на ящике и контроль двора.";
        var choice=new Choice(++nextYardOffer,haul,time+10*SECOND,front.flag(yardSlot()).capturedAt());
        yardOffers.put(actor,choice);
        return "Выбор орудия · "+(haul?"1 возница, 20 с погрузки, 50 материалов по прибытии":"12 с на месте, без груза")
                +". Вместо ведомости и ящика. За 10 с подтвердите /lb yard confirm "+choice.id;
    }

    public int enemyShells() { return traffic.shells(); }
    public List<ru.lastbahmut.siege.FireControl.Contact> breachTargets() {
        return command.active() && accepting() && preparationLeft()==0 ? march.support.targets(army,time) : List.of();
    }
    private boolean friendlyFire;
    public boolean friendlyFire() { return friendlyFire; }
    public void friendlyFire(boolean enabled) {
        if (time == 0) friendlyFire = enabled;
    }
    public boolean enemyPreparation() { return general.preparation(time); }
    public List<Recon.Contact> enemyTargets() {
        return command.active() && accepting() && preparationLeft() == 0 ? general.reports(time) : List.of();
    }
    public boolean enemyFireReady() {
        return accepting() && preparationLeft() == 0 && command.active() && enemyGunners().size() == 2
            && (yardLostAt==0 || time-yardLostAt>=MINUTE) && enemyShells() > 0 && ready("enemyStore",MOB);
    }
    public boolean enemyFireMission(int shots) { return enemyFireReady() && traffic.issueShells(shots); }
    private void assignGunners() {
        int count = Math.min(strength==null?potential:strength.available(),command.replacements(time));
        if (count > 0 && ready("enemyBarracks",MOB) && traffic.payCrew(count)) {
            command.assign(army,map,enemyBattery(),count);
            potential -= count;
            if(strength!=null)strength.deploy(count,false);
        }
    }

    public List<Report> reports() {
        return general.friendly().reports(time).stream()
                .map(r -> new Report(r.x(),r.z(),r.seen(),r.expires(),r.label(),r.count()>0)).toList();
    }
    private transient Recon.Outlook pendingForecast;
    public String forecast() {
        var intel=general.friendly();
        var report=intel.forecast(time);
        var outlook=intel.outlook(time,front,map);
        return outlook==null?report:report+" • "+outlook.description();
    }
    /** An enemy gate is observable terrain, never a remote report of the garrison's repairs. */
    public boolean showDamage(BattleDamage.Damage d,double x,double z) {
        return !d.gate() || Math.abs(d.z()-map.spawn(true).z())<=38 ||
                inside(x,z) && Math.hypot(x-d.x(),z-d.z())<=48 && visible(x,z,d.x(),d.z());
    }

    /** Check both virtual units and the loaded blocks/entities supplied by the siege adapter. */
    public boolean mendGate(BattleDamage damage,long id,boolean clear) {
        var d=damage.damage(id);
        if(profile!=Profile.LONG || !accepting() || time<battleAt || d==null || !d.gate()
                || Math.abs(d.z()-map.spawn(false).z())>38)return false;
        boolean garrison=false;
        if(clear && ready("enemyStore",MOB) && traffic.bridgeKitsReady())for(var f:army.fighters()) {
            double dist=f.distance2(d.x(),d.z());
            if(dist<=16 || f.human && dist<=144) {garrison=false;break;}
            if(!f.human && dist<=128*128 && army.squad(f.squad).guard())garrison=true;
        }
        return damage.mend(id,time,garrison,traffic::spendBridgeKits);
    }

    boolean arrowDelivery(long squad) { return traffic.arrowDelivery(squad); }
    // The patient and countdown live on the player roster. Renew this observation before
    // each tick so a disconnection, a completed admission or a stale save cannot freeze the front.
    private transient long stretcherFrame;
    public void stretcher(boolean carrying) { stretcherFrame=carrying?time+1:0; }
    boolean evacuating() {
        if(opening!=null)return stretcherFrame>0 && stretcherFrame>=time
                || rescue.wagons().stream().anyMatch(w->w.aboard()>0)
                || withdrawal.wagons().stream().anyMatch(w->w.passengers()>0);
        return stretcherFrame>0 && stretcherFrame>=time || hamletDriver || withdrawal.active()
                || rescue.wagons().stream().anyMatch(w->w.aboard()>0 || w.reserved()>0);
    }
    public boolean respite() {
        return !finished() && time>=battleAt && (opening == null || !opening.active()) && general.pauseLeft(time)>0;
    }
    public List<String> council() {
        var rows=new ArrayList<String>();
        if(!finished() && time>=battleAt) {
            long rest=general.pauseLeft(time);
            if(rest>0)rows.add("Передышка · без новых волн ещё "+Math.ceilDiv(rest,SECOND)+" с");
            else if(evacuating())rows.add("Идёт эвакуация · новые волны отложены");
            if(reserve()<6) {
                if(depot.workers()>0)rows.add("Резерв · освободите смену в тылу. Занято "+depot.workers());
                if(workersHired()>0)rows.add("Резерв · верните строителей. В бригаде "+workersHired());
                if(army.squads().stream().anyMatch(s->s.human && !s.guard() && !s.demobilizing))
                    rows.add("Резерв · владелец может распустить полевой отряд у казармы");
                if(traffic.recruitsPossible(ready("store"),army.count(true)>0))
                    rows.add("Пополнение · отправка обоза через "+Math.ceilDiv(30*MINUTE-time%(30*MINUTE),SECOND)+" с");
                else rows.add("Пополнение · склад закрыт или нет места для всего груза. Освободите склад или смените получателя");
            }
        }
        var recovered=withdrawal.recovery();
        if(!recovered.isEmpty())rows.add(recovered);
        return List.copyOf(rows);
    }
    /** One actionable rear task based only on friendly flags and the state of their road. */
    public WinterGoals.Route defence() {
        if(plan==null || time<battleAt || finished())return null;
        int cutoff=-1;
        for(int i=0;i<map.flags().size();i++) {
            var f=front.flag(i);
            if(f.owner()!=HUMAN)continue;
            if(f.challenger()==MOB || f.disputed())return new WinterGoals.Route(i,f.x,f.z,
                    WinterGoals.name(i),"Отбейте знамя");
            if(!f.supplied() && cutoff<0)cutoff=i;
        }
        if(cutoff<0)return null;
        if(!front.bridgeOpen() && front.flag(cutoff).z>map.point("bridge").z()) {
            var bridge=map.point("bridge");
            return new WinterGoals.Route(16,bridge.x(),bridge.z(),"Мост","Восстановите переправу");
        }
        for(int i=cutoff-3;i>=0;i-=3) {
            var f=front.flag(i);
            if(f.owner()!=HUMAN && front.connects(i))return new WinterGoals.Route(i,f.x,f.z,
                    WinterGoals.name(i),"Верните подвоз");
        }
        return null;
    }
    /** A delivered bulletin is a snapshot. Later changes only affect the next one. */
    private void brief() {
        if (time < nextBriefing || general.friendly().reports(time).stream()
                .noneMatch(r -> r.due() > nextBriefing - MINUTE)) return;
        message("Штаб • " + forecast());
        if(ru.lastbahmut.core.Playtest.ENABLED)pendingForecast=general.friendly().outlook(time,front,map);
        nextBriefing = time + MINUTE;
    }
    /** Only a fresh, addressed server publication is evidence for a field objective. */
    public void intelligence(Dispatch post,Dispatch.Spot report) {
        if(post==null || report==null || !accepting() || !validPlayer(report.author()) || report.id()<=0
                || report.seen()<0 || report.arrival()<report.seen() || report.arrival()>time || report.expires()<=time
                || !report.confirmed(time) || !inside(report.x(),report.z())
                || !post.published(ru.lastbahmut.intelligence.PostOffice.BASE,time).contains(report))return;
        intelligence(report.x(),report.z(),report.seen());
        if(profile==Profile.LONG && report.seen()>=battleAt)observeYard(report);
    }

    /** Only the adapter that publishes a delivered scout report should call this method. */
    public void intelligence(int x, int z, long seen) {
        if (accepting() && inside(x,z) && seen >= 0 && seen <= time) {
            general.friendly().publish(x,z,seen,time);
            logistics().threat(x,z,seen);
        }
    }
    public int respawnSeconds() { return front.lost(HUMAN) >= 2 ? 25 : 15; }
    public int losses(boolean human) { return army.losses(human); }
    public String stock() {
        return depot.report() + " • Доставок " + traffic.arrivals() + " • Потеряно обозов " + traffic.lost(true)
            + depot.shifts(this::ready);
    }

    public Map<Long,Long> driverTrips() { return depot.driverTrips(); }
    public List<Convoy> convoys() {
        return traffic.view().stream().map(t -> new Convoy(t.id(), t.human(), t.x(), t.y(), t.z(),
                t.boxes(), t.cargo(), t.human() ? depot.driverId(t.id()) : 0)).toList();
    }

    public void destroyConvoy(long id) { if (accepting()) traffic.destroy(id,depot,this::message); }
    public boolean spendRations(int amount) { return accepting() && depot.spend(Item.FOOD, amount); }
    public boolean spendMaterial(int amount) { return accepting() && depot.spend(Item.MATERIAL, amount); }

    public String workforce(String recipe, int workers) {
        return accepting() ? depot.assign(recipe, workers) : "Нет действующей смены";
    }

    public ru.lastbahmut.economy.Trophies spoils() { return traffic.trophies(); }
    public String documents(String actor,double x,double z) {
        if(!accepting() || !validPlayer(actor) || !inside(x,z) || plan!=null && !plan.member(actor)
                || observers==null || observers.stream().noneMatch(p->p.active() && actor.equals(p.id())
                        && Math.hypot(p.x()-x,p.z()-z)<=4))return "Недоступно";
        if(profile==Profile.LONG && front.slot((int)x,(int)z)==yardSlot() && spoils().gun()!=Trophies.Gun.READY)
            return "Ведомость недоступна · выбрано западное орудие.";
        int i=spoils().recoverDocuments(front,x,z);
        if(i<0)return "Нужен осмотренный склад с оставленными документами";
        var flag=front.flag(i);
        if(profile==Profile.LONG && i==yardSlot()) {
            disruptBattery();
            return "Ведомость расчёта изъята · батарея прервала огонь";
        }
        intelligence(flag.x,flag.z,time);
        logistics().frontNews(true,time);
        message("Соседний фронт получил документы. К следующему обозу добавлены пайки и стройматериалы.");
        return "Переданы путевые листы участка "+(i+1)+" · следующая поставка усилена";
    }
    public int gains(boolean human) { return front.gains(human); }
    public long foodSpent() { return depot.consumed(); }
    public String mark(String id,double x,double z,boolean start) {
        if(!accepting() || !validPlayer(id) || !inside(x,z))return "Недоступно";
        return spoils().mark(front,id,x,z,start);
    }
    public String inspect(String player, double x, double z) {
        if (!accepting() || !validPlayer(player) || !inside(x,z)) return "Осмотр недоступен";
        return traffic.trophies().inspect(front,player,x,z);
    }

    public String salvage(String player, double x, double z) {
        if (!accepting() || !validPlayer(player) || !inside(x,z)) return "Вывоз недоступен";
        String recovery=traffic.recover(map,depot,x,z);
        if (!recovery.isEmpty()) return recovery;
        return traffic.trophies().salvage(front,map,depot,traffic,x,z);
    }

    public List<Wreck> wrecks() {
        return traffic.wrecks().stream().map(w -> new Wreck(w.id(),w.human(),w.x(),w.z(),w.boxes(),w.cargo())).toList();
    }

    public String wreckAt(double x,double z) { return inside(x,z) ? traffic.wreckAt(x,z) : ""; }

    public String trophies(double x, double z) {
        if (!inside(x,z)) return "";
        String flag=traffic.trophies().status(front,x,z);
        if(!flag.isEmpty() && profile==Profile.LONG && front.slot((int)x,(int)z)==yardSlot()
                && spoils().gun()==Trophies.Gun.READY && spoils().checked(yardSlot())
                && spoils().hasCargo(yardSlot()) && !spoils().documentsRead(yardSlot()))
            return "Ведомость расчёта · /lb documents"+(observedYardUntil>time?" · позиции разведаны":"")+" · "+flag;
        return flag.isEmpty() ? wreckAt(x,z) : flag;
    }

    public void bridgeWork(java.util.function.BooleanSupplier restore) { general.crossing().connect(restore); }
    public void bridge(boolean open) {
        if (finished() || waitingForLanding()) return;
        if(open) bridgeWork(null);
        front.bridge(open);
        navigation().bridge(open);
        traffic.bridge(map,depot,open,this::message);
    }

    public void setOfficer(String player, boolean enabled) {
        if (!validPlayer(player) || finished()) return;
        if (enabled) officers.add(player); else officers.remove(player);
    }

    public boolean armoryOpen() { return ready("barracks"); }
    public int kits() { return depot.get(Item.KIT); }
    public int arrows() { return depot.get(Item.ARROWS); }
    public boolean outerYard() {
        return front.lost(HUMAN)==0 && (opening == null || front.flag(opening.flag()).owner() == HUMAN);
    }
    public BattleMap.Point reinforcementPoint() {
        var rear=map.spawn(true);
        return outerYard() && friendlyAt(rear.x(),rear.z()+26) ? rear.offset(0,0,26) : rear;
    }
    /** Player lives and equipment are separate. A missing kit cannot lock out a reinforcement. */
    public boolean exchangeKit(boolean returned, int arrowsBack, int arrowsNeeded) {
        if (manualPause || finished() || waitingForLanding() || arrowsBack<0 || arrowsBack>64 || arrowsNeeded<0 || arrowsNeeded>64
                || !returned && kits()<1 || arrows()+arrowsBack<arrowsNeeded) return false;
        if(!returned && !depot.spend(Item.KIT,1))return false;
        if(arrowsNeeded>arrowsBack)depot.spend(Item.ARROWS,arrowsNeeded-arrowsBack);
        if(arrowsBack>arrowsNeeded)depot.returnArrows(arrowsBack-arrowsNeeded);
        return true;
    }
    public boolean respawn() {
        return accepting() && admitReinforcement();
    }

    /** The first newcomer can join a deserted front. The next occupied tick resumes its clock. */
    public boolean admitReinforcement() {
        if (manualPause || finished() || waitingForLanding() || !depot.enlist(1, false)) return false;
        spentLives++;
        return true;
    }

    /** Test command only. Permission checks are performed by the command adapter. */
    public boolean skipPreparation() {
        if (!accepting() || preparationLeft() == 0) return false;
        if(plan!=null)plan.cancel();
        time = battleAt - 1;
        applyWeather();
        command.tick(army,map,front,time);
        return true;
    }

    public String status() {
        String phase = finished() ? switch (winner()) {
                case "human" -> "Победа";
                case "mob" -> "Поражение";
                default -> "Партия закрыта";
            }
            : paused() ? "Пауза" : preparationLeft() > 0 ? "Подготовка " + preparationLeft() + " с" : "Бой";
        String report = phase + " • цели " + (3-front.lost(HUMAN)) + " / " + (3-front.lost(MOB))
            + " • в строю " + army.count(true) + " • резерв " + reserve() + " • пайки " + rations();
        return finished() ? report + " • минут " + time / MINUTE + " • пополнений " + spentLives
            + " • потери " + losses(true) + " / " + losses(false) + " • пайков съедено " + depot.consumed()
            + " • доставок " + traffic.arrivals() + " • обозов потеряно " + traffic.lost(true)
            + " • " + commandReport() : report;
    }

    static boolean validPlayer(String id) { return id != null && !id.isBlank() && id.length() <= 128 && !id.startsWith("@"); }
    private boolean accepting() { return !paused() && !finished(); }
    private boolean canCommand(String player) {
        return accepting() && validPlayer(player) && (muster == null || plan.connected(player));
    }
    private static String side(int owner) { return owner == HUMAN ? "human" : owner == MOB ? "mob" : "neutral"; }
    private boolean inside(double x, double z) { return x >= 0 && x < map.width() && z >= 0 && z < map.length(); }
    private void message(String text) {
        if (events.size() == 64) events.removeFirst();
        events.add(text);
    }
    public List<String> drainEvents() {
        List<String> result = List.copyOf(events);
        events.clear();
        return result;
    }

    public List<Long> squads(String player) {
        return army.squads().stream().filter(s -> s.human && !s.guard() && s.controller().equals(player)).map(s -> s.id).toList();
    }

    public record Assignment(long id, int x, int z, int targetX, int targetZ, String action) {}
    public List<Assignment> assignments(String player) {
        var records = new ArrayList<Assignment>();
        for (long id : squads(player)) {
            var squad=army.squad(id);
            if (squad.members.isEmpty()) continue;
            var lead=army.lead(squad);
            if (lead==null) continue;
            records.add(new Assignment(id,(int)lead.x,(int)lead.z,(int)squad.x,(int)squad.z,squad.action));
        }
        return List.copyOf(records);
    }

    public record Straggler(long squad,int x,int z,String label,boolean blocked) {}

    public List<Straggler> stragglers(String player) {
        if(!validPlayer(player))return List.of();
        var result=new ArrayList<Straggler>();
        for(long id:squads(player))result.addAll(stragglers(army.squad(id)));
        return List.copyOf(result);
    }

    private List<Straggler> stragglers(Squad s) {
        if(s.leader==0 || s.members.isEmpty())return List.of();
        Fighter lead=army.lead(s);
        var home=map.point("barracks");
        boolean gathering=s.demobilizing && presentAt(s,home)>0;
        var result=new ArrayList<Straggler>();
        for(long id:s.members) {
            Fighter f=army.fighter(id);
            if(f.shelterUntil>time)continue;
            boolean away=f.distance2(lead.x,lead.z)>22*22;
            double distance=s.demobilizing?f.distance2(home.x(),home.z()):f.distance2(lead.x,lead.z);
            if(s.demobilizing && distance<=144)continue;
            String reason=navigation().halt(f);
            boolean blocked=!reason.isEmpty();
            if(!blocked && !gathering && !away)continue;
            if(!blocked)reason="Отстал";
            if(!s.demobilizing && !away)distance=f.distance2(f.targetX,f.targetZ);
            String destination=s.demobilizing?" до казармы":away?" до сержанта":" до места";
            String label="№"+s.id+" • "+reason+" · боец "+id+" · "+Math.round(Math.sqrt(distance))+" м"+destination;
            result.add(new Straggler(s.id,(int)f.x,(int)f.z,label,blocked));
        }
        result.sort(java.util.Comparator.comparing(Straggler::blocked).reversed());
        return result;
    }

    private String progress(Squad s) {
        if(s.leader==0)return "Ждут нового сержанта";
        var late=stragglers(s);
        String movement;
        if(s.demobilizing) {
            int present=presentAt(s,map.point("barracks"));
            movement="У казармы "+present+"/"+s.members.size()+" · осталось "+(s.members.size()-present);
            if(!ready("barracks"))movement+=" · в осаде";
        } else {
            var lead=army.lead(s);
            double distance=lead.distance2(s.patrolBack?s.originX:s.x,s.patrolBack?s.originZ:s.z);
            String waiting=s.plan==null?"":s.plan.pauseReason(time);
            if(!waiting.isEmpty())movement=waiting;
            else if(distance>16)movement="До цели "+Math.round(Math.sqrt(distance))+" м";
            else movement=s.pinned()?"На позиции · ждут приказа":"У цели";
        }
        if(late.isEmpty())return movement;
        long stopped=late.stream().filter(Straggler::blocked).count();
        return movement+(s.demobilizing?"":" · отстали "+late.size())
                +(stopped==0?"":" · остановились "+stopped);
    }

    public List<String> squadInfo(String player, long id) {
        Squad s = army.squad(id);
        if (!validPlayer(player) || s == null || !s.human || !s.controller().equals(player)) return List.of();
        int heavy = 0, archers = 0, arrows = 0, wounded = 0;
        double hp = 0;
        for (long member : s.members) {
            Fighter f = army.fighter(member);
            if (f.heavy()) heavy++;
            if (f.archer()) { archers++; arrows += f.arrows; }
            if (f.health < 20) wounded++;
            hp += f.health;
        }
        String task = s.demobilizing ? returnStatus(s) : switch (s.action) {
            case "shelter" -> "В укрытие";
            case "gather" -> "Сбор";
            case "assault" -> "Штурм";
            case "follow" -> "Сопровождение";
            case "cover" -> "Прикрытие";
            case "patrol" -> "Патруль";
            case "retreat" -> "Отход";
            default -> "Оборона";
        };
        int count = s.members.size();
        if (count==0) return List.of("Отряд расформирован");
        return List.of("Отряд №" + id + " • " + count + "/" + s.initial
                + (s.leader == 0 ? " • смена сержанта" : " • сержант №" + s.leader),
            progress(s),
            "Пехота " + (count-heavy-archers) + " • тяжёлые " + heavy + " • лучники " + archers,
            "Здоровье " + Math.round(5*hp/count) + "% • ранено " + wounded,
            "Стрелы " + arrows + "/" + 24*archers + " • пайки тыла " + rations(),
            task + " (" + (int)s.x + ", " + (int)s.z + ") • риск " + s.morale.score(),
            general.status(s,time)+(march.tactics.task(s).label.isEmpty()?"":" • "+march.tactics.task(s).label));
    }

    public record Recruitment(int controlled,int owned,int limit,long escort,boolean open,int people,int kits,int arrows) {
        public String summary() { return "Отряды "+Math.max(controlled,owned)+"/"+limit; }
        public String reason(int size) {
            if(size<3 || size>16)return "В отряде от 3 до 16 бойцов";
            if(Math.max(controlled,owned)>=limit)return "Достигнут предел отрядов";
            if(!open)return "Казарма в осаде";
            if(people<size)return "Не хватает людей в резерве";
            if(kits<size)return "Не хватает комплектов оружия";
            if(arrows<size/4*24)return "Не хватает стрел";
            return "";
        }
    }
    public Recruitment recruitment(String player) {
        int owned=0;
        for(var s:army.squads())if(s.owner.equals(player))owned++;
        return new Recruitment(commanded(player,null),owned,commandLimit(player),
                solo!=null && solo.owns(player) && army.squad(solo.escort())!=null?solo.escort():0,
                ready("barracks"),reserve(),kits(),arrows());
    }
    public String recruit(String player, int size) {
        if (!canCommand(player)) return "Набор сейчас недоступен";
        String blocked=recruitment(player).reason(size);
        if(!blocked.isEmpty())return blocked;
        int ammunition = (size / 4) * 24;
        if (!depot.enlist(size, true)) return "Нужны свободные бойцы и комплекты оружия";
        if (ammunition > 0) depot.spend(Item.ARROWS, ammunition);
        var at = map.spawn(true);
        var s = army.form(player, size, at.x(), at.z(), true);
        s.issue("follow", at.x(), at.z(), army.lead(s));
        return "Отряд №" + s.id + " сформирован, бойцов " + size;
    }

    public String order(String player, long squad, String action, int x, int z) {
        if (!canCommand(player)) return "Приём приказов закрыт";
        if ("shelter".equals(action) || "gather".equals(action))
            return command(player,Long.toString(squad),action,x,z);
        boolean doctrine = General.isDoctrine(action);
        if (!doctrine && !Army.ORDERS.contains(action)) return "Неизвестный приказ";
        if (!inside(x,z)) return "Цель за пределами карты";
        if (!doctrine && preparationLeft() > 0 && (action.equals("assault") || z >= Grid.depth(map.length()))) return "Идёт подготовка";
        int count = 0;
        for (Squad s : army.squads()) {
            if (!s.human || !s.controller().equals(player) || (squad != 0 && squad != s.id)) continue;
            if (squad==0 && s.demobilizing) continue;
            if (doctrine) {
                general.doctrine(s,action);
                count++;
                continue;
            }
            if (action.equals("assault") && !general.canAssault(s, army, time)) {
                if (squad != 0) return "Штурм отложен • " + general.status(s,time) + " • нужен риск ниже 35";
                continue;
            }
            if (squad == 0 && s.pinned()) continue;
            s.issue(action, x, z, army.lead(s));
            count++;
        }
        return count == 0 ? "Нет доступных отрядов" : "Приказ получен. Отрядов: " + count;
    }

    public String demobilize(String player, long squad) {
        Squad s = army.squad(squad);
        if (!canCommand(player) || s == null || !s.owner.equals(player)
                || !s.controller().equals(player)) return "Распустить отряд может его владелец после отзыва";
        if(s.demobilizing)return returnStatus(s);
        if (!ready("barracks")) return "Казарма в осаде";
        var barracks=map.point("barracks");
        if(presentAt(s,barracks)==s.members.size())return releaseSquad(s);
        s.issue("retreat",barracks.x(),barracks.z()+9,army.lead(s));
        s.demobilizing=true;
        return "Отряд №"+s.id+" идёт к казарме и распустится по прибытии";
    }

    private int presentAt(Squad s,BattleMap.Point home) {
        int arrived=0;
        for(long id:s.members)if(army.fighter(id).distance2(home.x(),home.z())<=144)arrived++;
        return arrived;
    }
    private String returnStatus(Squad s) {
        return ready("barracks")?"К казарме · прибыли "+presentAt(s,map.point("barracks"))+"/"+s.members.size()
                :"Роспуск ждёт снятия осады";
    }
    private void finishReturns() {
        List<Squad> arrived=null;
        for(var s:army.squads())if(s.demobilizing && ready("barracks")
                && presentAt(s,map.point("barracks"))==s.members.size()) {
            if(arrived==null)arrived=new ArrayList<>();
            arrived.add(s);
        }
        if(arrived!=null)for(var s:arrived)message("Отряд №"+s.id+" распущен. "+releaseSquad(s));
    }
    private String releaseSquad(Squad s) {
        int arrows = 0;
        for (long id : s.members) if (army.fighter(id).archer()) arrows += army.fighter(id).arrows;
        int count = army.dismiss(s);
        depot.release(count, arrows);
        if(chronicle!=null)chronicle.returned(time,s.owner,s.id,count,s.demobilizing);
        return "В резерв вернулись " + count;
    }

    public void killed(long id) { if (accepting()) army.kill(id, time, this::message); }

    /** A committed shell impact. The level handles live entities; hit only their remote counterparts. */
    public void shell(double x, double z, Set<Long> projected) {
        shell(x,z,projected,true,25,6);
    }
    public void shell(double x,double z,Set<Long> projected,boolean humanGun,double damage,double radius) {
        if (!inside(x,z)) return;
        shell(x,navigation().floor(x,z),z,projected,humanGun,damage,radius);
    }
    public void shell(double x,double y,double z,Set<Long> projected,boolean humanGun,double damage,double radius) {
        if (!accepting() || preparationLeft() > 0 || !inside(x,z) || !(damage > 0 && radius > 0)
                || !Double.isFinite(y) || y < -64 || y >= 320
                || !Double.isFinite(damage) || !Double.isFinite(radius)) return;
        march.tactics.burst(army,x,y,z,radius+3,time);
        CommandPlan.burst(army,x,z,radius,time);
        if (!humanGun) withdrawal.impact(x,z,radius,time,this::message);
        int previous=industry.repairSeconds(MILL);
        industry.hit(map,x,z,damage,radius,humanGun);
        if(previous!=industry.repairSeconds(MILL)) {
            sawmillRevision++;
            if(supplied(MILL,HUMAN))message("Большая лесопилка повреждена · откройте снабжение для ремонта");
        }
        for (Fighter f : List.copyOf(army.fighters())) {
            if (f.human == humanGun && !(humanGun && friendlyFire)) continue;
            if (f.local || projected.contains(f.id) || passengers != null && passengers.contains(f.id)) continue;
            double distance = Math.hypot(Math.sqrt(f.distance2(x,z)),f.y-y);
            if (distance < radius && (f.health -= damage * (1 - distance / radius)) <= 0) killed(f.id);
        }
    }

    public boolean isCommander(long fighterId) {
        Fighter f = army.fighter(fighterId);
        return f != null && army.squad(f.squad).leader == fighterId;
    }

    public boolean armed(long id) {
        Fighter f = army.fighter(id);
        return f != null && f.archer() && f.arrows > 0;
    }

    public boolean shoot(long id) {
        if (!accepting() || !armed(id)) return false;
        army.fighter(id).arrows--;
        return true;
    }

    public List<Unit> units() {
        var result = new ArrayList<Unit>(army.fighters().size());
        for (Fighter f : army.fighters()) result.add(unit(f));
        return List.copyOf(result);
    }
    public Unit unit(long id) {
        var fighter=army.fighter(id);
        return fighter==null?null:unit(fighter);
    }
    private static Unit unit(Fighter f) {
        return new Unit(f.id, f.human, f.role, f.squad, f.x, f.y, f.z, f.health, f.targetX, f.targetY, f.targetZ);
    }
    private static Objective objective(Front.Point point) {
        return new Objective(point.id, point.magnet, side(point.owner()), point.x, point.z, point.progress(),
            point.required(), point.disabled(), point.supplied());
    }
    public List<Objective> objectives() {
        var result = new ArrayList<Objective>();
        for (var point : front.flags()) result.add(objective(point));
        for (var point : front.magnets()) result.add(objective(point));
        return List.copyOf(result);
    }

    public boolean ready(String site) { return ready(site,HUMAN); }
    public record MillRepair(int seconds,boolean working,long revision,String lock) {}
    public MillRepair millRepair() {
        if(profile!=Profile.LONG || industry.running(MILL) || !supplied(MILL,HUMAN))return null;
        return new MillRepair(industry.repairSeconds(MILL),sawyer,sawmillRevision,
                withdrawal.closed(map,MILL)?"Идёт эвакуация":!sawyer && reserve()==0?"Нужен один человек из резерва":"");
    }
    public String repairMill(String actor,long revision,boolean operator) {
        if(!accepting() || !validPlayer(actor) || !operator && !headquarters(actor) && !actor.equals(logistics().officer()))
            return "Нет полномочий для назначения смены";
        var job=millRepair();
        if(job==null || job.revision()!=revision || sawyer)return "Смена недоступна · обновите сведения";
        if(!job.lock().isEmpty())return job.lock();
        if(!depot.enlist(1,false))return "Нужен один человек из резерва";
        sawyer=true;
        sawmillRevision++;
        return "Начат ремонт большой лесопилки · 1 человек · "+job.seconds()+" с";
    }
    private int millCrew() {return sawyer?1:0;}
    private boolean repairingMill() {
        return sawyer && supplied(MILL,HUMAN) && !withdrawal.closed(map,MILL);
    }
    public String plantLock(String site) {
        return plantRestriction(site).text();
    }
    public ProductionPlan.Restriction plantRestriction(String site) {
        if(MILL.equals(site)) {
            var job=millRepair();
            if(job==null)return ProductionPlan.Restriction.OPEN;
            return job.working()
                    ? ProductionPlan.Restriction.of("mill","Ремонт лесопилки · "+job.seconds()+" с",job.seconds())
                    : ProductionPlan.Restriction.of("shift","Нужна смена · Тыл → Снабжение");
        }
        if(profile!=Profile.LONG || !EnemyIndustry.convertible(site))return ProductionPlan.Restriction.OPEN;
        var at=map.point(site);
        int i=front.slot(at.x(),at.z());
        var f=front.flag(i);
        if(f.owner()!=HUMAN || !f.ready(time))return ProductionPlan.Restriction.OPEN;
        if(!spoils().checked(i))return ProductionPlan.Restriction.of("inspect",
                "Инженеру · /lb inspect у знамени "+f.x+" / "+f.z,f.x,f.z);
        if(!industry.running(site)) {
            int seconds=industry.repairSeconds(site);
            return ProductionPlan.Restriction.of("repair","Ремонт цеха · "+seconds+" с",seconds);
        }
        return ProductionPlan.Restriction.OPEN;
    }
    private boolean ready(String site, int side) {
        if(side==HUMAN && !site.equals("hospital") && withdrawal.closed(map,site))return false;
        if(side==HUMAN && !plantLock(site).isEmpty())return false;
        return (side != MOB || industry.running(site)) && supplied(site,side);
    }
    private boolean supplied(String site, int side) {
        // The small battlefield combines the coal pit and the iron mine.
        if (site.equals("coal") && !map.points().containsKey(site)) site = "mine";
        var at = map.point(site);
        Front.Point p = front.flag(front.slot(at.x(),at.z()));
        return p.owner() == side && p.ready(time);
    }

    private void synchronize(List<Presence> visible) {
        for (Fighter f : army.fighters()) f.local = false;
        for (Presence live : visible) {
            Fighter f = army.fighter(live.id);
            if (f == null || f.local || !Double.isFinite(live.health)) continue;
            if (live.health <= 0) { killed(live.id); continue; }
            f.local = true;
            if (inside(live.x, live.z)) {
                f.x = live.x;
                if (live.y != 0 && live.y >= -64 && live.y < 320) f.y = live.y;
                f.z = live.z;
            }
            f.health = Math.min(20, live.health);
        }
    }

    private void escort(List<Player> online) {
        for (Squad s : army.squads()) {
            if (!s.action.equals("follow") || s.members.stream().anyMatch(army::passenger)) continue;
            Player leader = null;
            for (Player p : online) if (s.controller().equals(p.id) && p.active && inside(p.x,p.z)) { leader = p; break; }
            if (leader == null) {
                if(solo!=null && solo.keepWatch(s,online))continue;
                s.rally(army.lead(s));
            } else if (time >= battleAt || leader.z < Grid.depth(map.length())) {
                s.x = leader.x;
                s.z = leader.z;
            }
        }
    }

    private void supplies() {
        industry.second(site -> MILL.equals(site)?repairingMill():
                supplied(site,MOB) || profile==Profile.LONG && EnemyIndustry.convertible(site)
                && supplied(site,HUMAN) && spoils().checked(front.slot(map.point(site).x(),map.point(site).z())));
        if(sawyer && (industry.running(MILL) || !repairingMill())) {
            depot.releaseStaff(1);
            sawyer=false;
            sawmillRevision++;
            message(industry.running(MILL)?"Большая лесопилка восстановлена · смена вернулась":
                    "Прерван ремонт большой лесопилки · смена вернулась в резерв");
        }
        int before = rations();
        if (time % 300 == 0) logistics().planner().tick(this);
        depot.second(army.count(true) + rescue.staff() + withdrawal.staff() + hamletStaff()+millCrew(),
                site -> ready(site) && settlement.available(site), true);
        if (before != 0 && rations() == 0) message("Пайки закончились. Отряды движутся медленнее");
        if (time % (30 * MINUTE) == 0) {
            traffic.reinforcement(map,players);
            message("Тыловая поставка вошла на карту");
        }
        if (time % (15*SECOND) == 0) traffic.dispatch(map,depot,army,this::ready);
        if(retreat!=null)retreat.second(map,front,army,traffic,industry,time,players,difficulty,ready("enemyStore",MOB));
        else if (time % (3*MINUTE) == 0 && ready("enemyStore",MOB)) {
            traffic.industrial(map,players,difficulty,site -> ready(site,MOB));
            traffic.support(map,players,difficulty,site -> ready(site,MOB));
        }
    }

    /** Medicine and demolition share the same decisions inside and outside ticking chunks. */
    private void specialists() {
        List<Long> spent = null;
        for (Fighter f : army.fighters()) {
            if (f.human) continue;
            if (f.siege() && breach != null && time >= f.nextStrike && army.squad(f.squad).assault()
                    && march.support.strike(army,f,breach)) {
                f.nextStrike = time + 120;
                if (f.sapper()) {
                    if (spent == null) spent = new ArrayList<>();
                    spent.add(f.id);
                }
            }
            if (f.remedies == 0 || time%100 != 0) continue;
            Fighter patient = null;
            for (Fighter other : army.fighters()) {
                if (other.human || other == f || other.health >= 20 || other.healedAt == time
                        || f.distance2(other.x,other.z) > 144 || !march.visible(f.x,f.z,other.x,other.z)
                        || (sight != null && !sight.test(f.id,other.id))) continue;
                if (patient == null || other.health < patient.health) patient = other;
            }
            if (patient != null) {
                patient.health = Math.min(20,patient.health+5);
                patient.healedAt = time;
                f.remedies--;
            }
        }
        if (spent != null) spent.forEach(this::killed);
    }

    /** Veto spawning inside an observed area without disclosing any target to the opposing staff. */
    private boolean clearMuster(List<Player> online,int x,int z) {
        for(var p:online)if(p.active && Math.hypot(p.x-x,p.z-z)<192)return false;
        for(var f:army.fighters())if(f.human && f.distance2(x,z)<96*96)return false;
        for(int dx=-2;dx<=2;dx++)for(int dz=0;dz>=-3;dz--)
            if(!navigation().canProject("ravager",x+dx,z+dz))return false;
        return true;
    }

    /** Muster once, before anyone chooses a target. The west road has a distant reserve and can be bypassed. */
    private void deployPatrols(int forwardReserve) {
        for(int lane=0;lane<3;lane++) {
            var rear=front.flag(lane+6);
            var post=front.flag(lane+3);
            if(rear.owner()!=MOB || !rear.ready(time) || post.owner()!=NEUTRAL)continue;
            int count=lane==0?2:lane==1?3:4;
            count=Math.min(traffic.available(strength.available())-forwardReserve,Math.clamp(count+difficulty-1,2,5));
            if(count<2)continue;
            int x=Grid.laneX(lane,map.width());
            for(int z=post.z+(lane==0?280:140);z<=rear.z;z+=12) {
                if(!clearMuster(List.of(),x,z))continue;
                var patrol=traffic.muster(army,count,x,z,lane!=0,false);
                strength.deploy(count,false);
                potential-=count;
                patrols[lane]=patrol.id;
                patrol.issue("hold",post.x+(lane-1)*6,post.z+(lane==0?115:34),army.lead(patrol));
                break;
            }
        }
    }

    private void reinforcePosts() {
        for(int lane=0;lane<patrols.length;lane++) {
            if(patrols[lane]==0)continue;
            var group=army.squad(patrols[lane]);
            if(group==null || !group.pinned()) {patrols[lane]=0;continue;}
            var post=front.flag(3+lane);
            if(group.leader==0 || post.owner()!=HUMAN && (lane==0 || !post.contested()))continue;
            group.issue("hold",post.x+(lane-1)*2,post.z+1,army.lead(group));
            patrols[lane]=0;
        }
    }

    public void tick(List<Player> online, List<Presence> visible) {
        if (waitingForLanding() || finished()) return;
        observers=List.copyOf(online);
        emptyPause = online.isEmpty();
        if (!accepting()) return;
        time++;
        if(plan!=null) {
            plan.attendance(online);
            if(plan.due(time)) {
                battleAt=time;
                general.startAt(battleAt);
            }
            if(time==battleAt)plan.cancel();
            if(time>=battleAt && time%SECOND==0)reinforcePosts();
        } else if(!signalTeam.isEmpty()) {
            signalInactive.clear();
            signalInactive.addAll(signalTeam);
            for(var player:online) {
                signalAbsent.remove(player.id());
                if(player.active())signalInactive.remove(player.id());
            }
        }
        applyWeather();
        traffic.witnesses(online,navigation());
        synchronize(visible);
        signals.update(this);
        settlement.tick(time,map,army,depot,rescue,logistics(),opening != null && opening.threat(army),
                fieldDamage,navigation(),this::ready,this::message);
        withdrawal.tick(time,map,front,army,depot,logistics(),rescue,this::message);
        rescue.tick(time,map,front.bridgeOpen(),ready("hospital"),army,depot,logistics(),this::message);
        army.successors(time, this::message);
        if(time%20==0 && guardsOnRoad.active()>0) {
            int healed=guardsOnRoad.tick(army,map,time,ready("necropolis",MOB));
            potential+=healed;
            if(strength!=null)for(int i=0;i<healed;i++)strength.recover();
        }
        command.tick(army,map,front,time);
        if(time%SECOND==0)returnCrew();
        escort(online);
        if(solo!=null)solo.tick(this,army,map,front,online,this::message);
        substitute(online);
        CommandPlan.update(army,time,preparationLeft()>0,Grid.depth(map.length()),s -> general.canAssault(s,army,time),this::message,navigation());
        if (time>=battleAt) march.tactics.update(army,time);
        march.move(army, front.bridgeOpen(), rations() == 0,solo);
        if(time%10==0)finishReturns();
        if (time % SECOND == 0) {
            CommandPlan.aid(army,time,march);
            supplies();
        }
        traffic.receiving(ready("enemyStore",MOB));
        if (time < battleAt) {
            traffic.tick(time,map,depot,army,players,this::ready,this::message);
            return;
        }
        if (time == battleAt && opening == null) message("Наступление началось");
        RemoteCombat.tick(army,time,rations()==0,this::message,march,passengers,friendlyFire,this::pursuit,this::anchored);
        if (time % SECOND == 0) {
            march.support.update(army,time,this::message);
            specialists();
        }
        for (Player p : online) if (p.active && inside(p.x,p.z)) front.present(p.x, p.z, true, true,p.id,0);
        for (Fighter f : army.fighters()) if(passengers==null || !passengers.contains(f.id))
            front.present(f.x, f.z, f.human, army.squad(f.squad).assault(),null,f.id);
        int previous=front.gains(true);
        front.advance(time, this::message);
        if(front.gains(true)>previous) for(var flag:front.flags()) {
            if(flag.owner()!=HUMAN || flag.capturedAt()!=time)continue;
            if(chronicle!=null)chronicle.captured(time,flag.x,flag.z);
            for(var p:online)if(p.active && front.inFlag(flag,p.x,p.z,p.id,0))
                captures.merge(p.id,1,Integer::sum);
        }
        if (chronicle != null && (time % SECOND == 0 || decisiveTick() || front.gains(true)>previous))
            chronicle.front(time,objectives());
        if (front.winner() != NEUTRAL) {
            finish();
            return;
        }
        if (opening != null && opening.active()) opening.tick(time,map,front,army,traffic,strength,
                navigation(),difficulty,players,command.active(),ready("enemyStore",MOB),general,this::message,
                (x,z)->online.stream().noneMatch(p->p.active() && Math.hypot(p.x()-x,p.z()-z)<48));
        if (opening != null) potential = strength.total();
        if(postWatch!=null && time%SECOND==0)
            postWatch.update(army,map,front,time,withdrawal.active() || opening != null && opening.active() ? -1 : plan.watchPost());
        if(plan!=null)for(int i=3;i<map.flags().size();i++) {
            var f=front.flag(i);
            if(f.owner()==HUMAN && f.capturedAt()>0 && f.ready(time) && !f.disputed()
                    && f.challenger()==NEUTRAL && secured.add(i/3)) {
                if(general.pauseLeft(time)==0)message("Рубеж закреплён · "+profile.minPause/MINUTE+" мин без новых волн");
                general.regroup(time,profile);
            }
        }
        spoils().expire(time);
        traffic.trophies().advance(front,map,traffic,army,online,this::message);
        traffic.tick(time,map,depot,army,players,this::ready,this::message);
        loseReserveGun();
        if (!front.bridgeOpen() && general.crossing().advance(army,online,front,map,traffic,time,weather(),march)) {
            bridge(true);
            message("Противник восстановил мост");
        }
        if (time % 100 == 0) {
            var witnesses = new ArrayList<General.Witness>();
            for (var p : online) if (p.active && inside(p.x,p.z))
                witnesses.add(new General.Witness(p.id,p.x,p.y,p.z));
            general.conditions(march,ready("crossingTower2",MOB),command.active());
            general.observers(command);
            general.observe(army, witnesses, map, time, front, this::message);
            brief();
        }
        if(plan!=null && time%SECOND==0) {
            var signals=new FieldSignals(this,map,army,front,mail,fieldDamage,bandages,repairers,general);
            settlement.observe(time,map,army,front,depot,rescue,logistics(),withdrawal,mail,wrecks(),chronicle,
                    online,navigation(),weather());
            requests.updateWithIncidents(time,signals.near(online,plan,1),
                    plan.split()?signals.near(online,plan,2):List.of(),online,plan,this);
        }
        if (time % 300 == 0) {
            if(strength!=null && time%(3*MINUTE)==0 && ready("enemyBarracks",MOB)
                    && strength.available()<Profile.scale(1000,players))strength.muster(Profile.scale(180,players));
            assignGunners();
            if (opening != null && opening.active()) return;
            boolean depotOpen = ready("enemyStore",MOB);
            boolean workshop = ready(map.points().containsKey("siege") ? "siege" : "foundry",MOB);
            general.deployment((x,z)->clearMuster(online,x,z));
            int allocated = general.plan(army, front, map, profile, difficulty, players,
                depotOpen ? traffic.available(strength==null?potential:strength.available()) : 0, traffic.weapons(), time, seed,
                command,traffic,workshop,ready("crossingTower2",MOB),evacuating());
            if(allocated>0 && pendingForecast!=null) {
                ru.lastbahmut.core.Playtest.log(pendingForecast.result(general.lane(),time));
                pendingForecast=null;
            }
            potential -= allocated;
            general.deployment(null);
            if(strength!=null)strength.deploy(allocated,false);
        }
    }

    public String save() { return JSON.toJson(this); }

    public static Campaign load(String data) {
        if (data == null || data.length() > 4_000_000) throw new IllegalArgumentException("Некорректный объём сохранения");
        try {
            JsonObject raw = JsonParser.parseString(data).getAsJsonObject();
            for (String key : List.of("schema", "profile", "mapVersion", "difficulty", "players", "seed", "front", "army",
                    "depot", "traffic", "general", "officers", "manualPause", "emptyPause", "events", "time", "potential", "spentLives"))
                if (!raw.has(key) || raw.get(key).isJsonNull()) throw new IllegalArgumentException("Отсутствует " + key);
            Campaign c = JSON.fromJson(raw, Campaign.class);
            if (c.schema == 1 || c.schema == 2) {
                boolean legacyFlags = c.schema == 1;
                raw.addProperty("schema",SCHEMA);
                c = JSON.fromJson(raw, Campaign.class);
                if (legacyFlags) c.traffic.attach(c.front,true);
                c.depot.upgrade();
                if (c.command == null) c.command = new EnemyCommand(c.army);
                if (c.industry == null) c.industry = new EnemyIndustry();
            }
            c.validate();
            return c;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Невозможно восстановить кампанию: " + e.getMessage(), e);
        }
    }

    private void validate() {
        if (schema != SCHEMA || weatherMode == null || time < 0 || time > Long.MAX_VALUE-100000 || nextBriefing < 0
                || battleAt<1 || battleAt>profile.preparation
                || battleAt!=profile.preparation && (profile!=Profile.LONG || battleAt>time+1)
                || nextBriefing > time+MINUTE || potential < 0 || spentLives < 0)
            throw new IllegalArgumentException("Версия или счётчики");
        Profile.validate(players, difficulty);
        map = BattleMap.load(profile.key);
        if (map.version() != mapVersion || events.size() > 64 || events.stream().anyMatch(Objects::isNull)
            || officers.stream().anyMatch(p -> !validPlayer(p))) throw new IllegalArgumentException("Версия карты или игроки");
        march = new March(map);
        applyWeather();
        if(captures==null)captures=new java.util.HashMap<>();
        if(guardsOnRoad==null)guardsOnRoad=new ru.lastbahmut.strategy.GuardRecovery();
        guardsOnRoad.validate(army,time);
        if(strength!=null)strength.validate(potential);
        front.validate(buildFront(), time);
        navigation().bridge(front.bridgeOpen());
        army.validate(map.width(), map.length());
        if((postWatch!=null)!=(profile==Profile.LONG && players>=3))
            throw new IllegalArgumentException("Неверный состав гарнизона");
        if(postWatch!=null)postWatch.validate(army,map);
        if((profile==Profile.LONG)!=(plan!=null) || (plan!=null)!=(patrols!=null))
            throw new IllegalArgumentException("Неверный профиль операции");
        if(plan!=null) {
            plan.validate(map,army,time,battleAt);
            requests.validate(map,time,plan.split());
            var ids=new HashSet<Long>();
            if(patrols.length!=3)throw new IllegalArgumentException("Повреждены дозоры");
            for(long id:patrols)if(id!=0 && (!ids.add(id) ||
                    (army.squad(id)==null?!army.wasIssued(id):army.squad(id).human)))
                throw new IllegalArgumentException("Неверный дозор");
        }
        if(solo!=null) {
            if(players!=1)throw new IllegalArgumentException("Число игроков в одиночной кампании");
            solo.validate(map,army,time);
        }
        march.tactics.validate(army,time);
        march.support.restore(army,time);
        command.validate(army,time);
        industry.validate(map);
        if(sawmillRevision<0 || sawyer && (profile!=Profile.LONG || industry.running(MILL) || sawmillRevision==0))
            throw new IllegalArgumentException("Неверная смена большой лесопилки");
        if((profile==Profile.LONG)!=(retreat!=null) || secured.stream().anyMatch(i->i<1 || i>=profile.sectors))
            throw new IllegalArgumentException("Неверные рубежи");
        if(retreat!=null)retreat.validate(army);
        if (rescue == null) rescue = new Rescue();
        rescue.validate(map,army,time);
        connectMedics();
        depot.validate();
        traffic.attach(front,false);
        traffic.restore(players);
        logistics(); // Bind the field hospital and veteran roster before validating refit crews.
        traffic.validate(map,depot,front.bridgeOpen());
        if(nextYardOffer<0 || yardLostAt<0 || yardLostAt>time || yardGunRemoved()!=(yardLostAt>0)
                || yardLostAt>0 && (yardLostAt<battleAt || crewRecalledAt!=0))
            throw new IllegalArgumentException("Повреждено состояние западного орудия");
        if(crewRecalledAt<0 || crewRecalledAt>time || crewRecalledAt>0 && crewRecalledAt<battleAt
                || (profile==Profile.LONG && spoils().documentsRead(yardSlot()))!=(crewRecalledAt>0)
                || observedYardUntil<0 || observedYardUntil>time+Dispatch.lifetime("Батарея")
                || observedYardUntil>0 && profile!=Profile.LONG
                || yardMapped && (crewRecalledAt==0 || observedYardUntil<=crewRecalledAt)
                || crewPaidAt>time || crewPaidAt!=0 && (crewRecalledAt==0 || crewPaidAt<refitDue())
                || crewReturnedAt>time || crewReturnedAt!=0 && (crewPaidAt==0 || crewReturnedAt<crewPaidAt))
            throw new IllegalArgumentException("Повреждена ведомость расчёта");
        if(plan!=null)logistics().preferredLane(plan.supplyLane());
        if (withdrawal==null) withdrawal=new Withdrawal();
        withdrawal.navigation(navigation());
        withdrawal.validate(time,map,front,army,logistics());
        rescue.validateField(logistics());
        withdrawal.validatePatients(rescue);
        general.validate(map,time);
        if(!participants.containsAll(signalTeam) || signalTeam.size()>12
                || !signalTeam.containsAll(signalAbsent) || !signalTeam.containsAll(signalInactive)
                || plan!=null && !signalTeam.isEmpty())
            throw new IllegalArgumentException("Повреждён состав связи");
        signals.validate(map,time);
        settlement.validate(time,map,army);
        if (chief!=null && !chief.isEmpty() && !validPlayer(chief)
                || deputy!=null && !deputy.isEmpty() && !validPlayer(deputy))
            throw new IllegalArgumentException("Повреждены сведения о командовании");
        if (participants.stream().anyMatch(id -> !validPlayer(id))
                || front.winner() != NEUTRAL && outcome == null
                || outcome != null && (time == 0 || waitingForLanding()
                    || !participants.equals(outcome.contributions().keySet())
                    || outcome.contributions().entrySet().stream().anyMatch(e -> e.getValue().captures() != captures(e.getKey()))
                    || !outcome.equals(finalReport(outcome.contributions()))))
            throw new IllegalArgumentException("Invalid final report");
        if (muster == null && (landing != null || opening != null))
            throw new IllegalArgumentException("Unreserved delivery");
        if (muster != null) {
            if (profile != Profile.LONG || muster.roster().size() != players || muster.roster().stream().anyMatch(id -> !validPlayer(id))
                    || (opening != null) != (muster.dynamic() && !waitingForLanding())
                    || (landing != null) != !waitingForLanding()
                    || waitingForLanding() && (time != 0 || !muster.equals(Muster.quote(muster.departure(),muster.roster(),
                        muster.dynamic(),depot,army.nextId()).withState(muster.state()))))
                throw new IllegalArgumentException("Invalid departure");
            if (landing != null) {
                if (landing.size()!=muster.crew().size() || !participants.containsAll(muster.roster()))
                    throw new IllegalArgumentException("Invalid landing");
                var checked = new ArrayList<Muster.Position>();
                for (var c : muster.crew()) {
                    var p = landing.get(c.id());
                    if (p == null || !inside(p.x(),p.z()) || !(p.y() > 0 && p.y() < 320)
                            || army.serviceRecord(c.id()) == null || checked.stream().anyMatch(other ->
                                    Math.hypot(p.x()-other.x(),p.z()-other.z()) < .9))
                        throw new IllegalArgumentException("Invalid landing");
                    checked.add(p);
                }
            }
            if (opening != null) opening.validate(time,map,front,army);
        }
        if ((hamletMask & ~3)!=0 || ((hamletMask&1)!=0)!=rescue.hasSmith() || profile!=Profile.LONG && (hamletMask!=0 || hamletDriver)
            || (long)potential + army.count(false) + army.losses(false) != profile.potential(players, difficulty)
            || (long)reserve() + army.count(true) + army.losses(true) + spentLives + depot.workers() + workersHired()
                + depot.drivers() + depot.lostDrivers() + rescue.staff() + withdrawal.staff() + hamletStaff()+millCrew()
                != profile.men(players) + depot.delivered() * Profile.scale(5, players) + Integer.bitCount(hamletMask))
            throw new IllegalArgumentException("Не сходится учёт бойцов");
    }

    public List<ru.lastbahmut.transport.PassengerTrip.Vehicle> passengerVehicles(){return traffic.passengers();}
    private transient java.util.Set<Long> passengers;
    public void passengerRoster(java.util.Set<Long> ids) {
        passengers=ids==null?null:Set.copyOf(ids);
        army.passengerRoster(passengers);
    }
    public List<Long> passengerEscort(String player) {
        var s=army.squad(solo!=null?solo.escort():plan!=null?plan.escort(army):0);
        return s!=null && s.human && !s.demobilizing && s.controller().equals(player)
                && "follow".equals(s.action)?List.copyOf(s.members):List.of();
    }
    public Presence seated(long id,double x,double z,double health) {
        var f=army.fighter(id);
        if(f==null || !inside(x,z))return null;
        double y=navigation().floor(x,f.y,z);
        if(y<=0)y=navigation().floor(x,z);
        return seated(id,x,y,z,health);
    }
    public Presence seated(long id,double x,double y,double z,double health) {
        var f=army.fighter(id);
        if(f==null || !f.human || !inside(x,z) || !Double.isFinite(y) || y<=0 || y>=320)return null;
        f.x=x;f.y=y;f.z=z;f.local=true;
        if(health>0)f.health=Math.min(f.health,health);
        return new Presence(id,x,y,z,f.health);
    }
}

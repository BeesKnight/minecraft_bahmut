package ru.lastbahmut.campaign;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.EnemyIndustry;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;
import ru.lastbahmut.military.EnemyCommand;
import ru.lastbahmut.simulation.March;
import ru.lastbahmut.military.Approach;
import ru.lastbahmut.strategy.General;
import ru.lastbahmut.strategy.Recon;

import static ru.lastbahmut.campaign.Profile.MINUTE;
import static ru.lastbahmut.campaign.Profile.SECOND;
import static ru.lastbahmut.front.Front.HUMAN;
import static ru.lastbahmut.front.Front.MOB;
import static ru.lastbahmut.front.Front.NEUTRAL;

/** Server-thread facade for a single battle. No wall clock, level or network dependencies. */
public final class Campaign {
    public record Player(String id, double x, double z, boolean active) {}
    public record Presence(long id, double x, double z, double health) {}
    public record Report(int x, int z, long seen, long expires, String label, boolean patrol) {}
    public record Convoy(long id, boolean human, double x, double z, int boxes, String cargo) {}
    public record Wreck(long id, boolean human, double x, double z, int boxes, String cargo) {}
    public record Unit(long id, boolean human, String role, long squad, double x, double z,
                       double health, double targetX, double targetZ) {}
    public record Objective(String id, boolean magnet, String owner, int x, int z, int progress,
                            int required, boolean disabled, boolean supplied) {}

    private static final Gson JSON = new Gson();
    private static final int SCHEMA = 3;

    private final int schema, mapVersion, difficulty, players;
    private final Profile profile;
    private final long seed;
    private final Front front;
    private final Army army;
    private final Depot depot;
    private final Convoys traffic;
    private final General general;
    private EnemyCommand command;
    private EnemyIndustry industry = new EnemyIndustry();
    private Rescue rescue = new Rescue();
    private final Set<String> officers = new HashSet<>();
    private final List<String> events = new ArrayList<>();
    private transient BattleMap map;
    private transient March march;
    private transient BiPredicate<Integer,Integer> breach;
    private transient BiPredicate<Long,Long> sight;
    private boolean manualPause, emptyPause;
    private long time, nextBriefing;
    private int potential, spentLives;

    private Campaign(Profile profile, int difficulty, int players, long seed) {
        this.schema = SCHEMA;
        this.profile = profile;
        this.difficulty = difficulty;
        this.players = players;
        this.seed = seed;
        map = BattleMap.load(profile.key);
        mapVersion = map.version();
        march = new March(map);
        front = buildFront();
        depot = new Depot(profile, players, difficulty);
        traffic = new Convoys(players);
        traffic.attach(front,true);
        army = new Army();
        connectMedics();
        general = new General(profile.preparation);
        int guard = Math.max(3, Profile.scale(profile.men * 8 / 100, players));
        guard = Math.min(guard, depot.reserve());
        if (!depot.enlist(guard, true)) throw new IllegalStateException("Нет начального гарнизона");
        guards(guard, true);
        int enemyGuard = Math.max(3, Profile.scale(profile.sectors + 6 + difficulty * 2, players));
        potential = profile.potential(players, difficulty) - enemyGuard;
        guards(enemyGuard, false);
        command = new EnemyCommand(army);
        assignGunners();
        message("При равном времени захвата приоритет у " + ((seed & 1) == 0 ? "людей" : "мобов"));
    }

    private Front buildFront() {
        Front result = new Front((seed & 1) == 0, map.point("bridge").z());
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
        for (int i = 0; i < groups; i++) {
            var post = map.magnets(human).get(groups == 1 ? 1 : groups == 2 ? 2*i : i);
            int size = count / (groups - i);
            if (human && size >= 4 && !depot.spend(Item.ARROWS, (size / 4) * 24))
                throw new IllegalStateException("Нет начального боезапаса");
            var s = army.form(human ? Army.GUARD : Army.ENEMY, size, rear.x(), rear.z(), true);
            s.issue("hold", post.x(), post.z() + (human ? 8 : -8), army.lead(s));
            count -= size;
        }
    }

    public static Campaign start(String profile, int difficulty, int players, long seed) {
        Profile.validate(players, difficulty);
        return new Campaign(Profile.find(profile), difficulty, players, seed);
    }

    public void pause(boolean paused) { manualPause = paused; }
    public boolean paused() { return manualPause || emptyPause; }
    public boolean finished() { return front.winner() != NEUTRAL; }
    public long ticks() { return time; }
    public int preparationLeft() { return (int)Math.max(0, (profile.preparation - time + SECOND - 1) / SECOND); }
    public String winner() { return finished() ? side(front.winner()) : "none"; }
    public int reserve() { return depot.reserve(); }
    public int enemyReserve() { return potential; }
    public int rations() { return depot.get(Item.FOOD); }
    public int materials() { return depot.get(Item.MATERIAL); }
    public int reinforced() { return depot.get(Item.REINFORCED); }
    public int workersHired() { return depot.builders(); }
    public boolean fundWork(int basic,int reinforced) { return accepting() && depot.fund(basic,reinforced); }
    public void refundWork(int basic,int reinforced) { depot.refund(basic,reinforced); }
    public boolean hireWorkers(int count) { return accepting() && depot.hire(count); }
    public void releaseWorkers(int count) { depot.releaseBuilders(count); }
    public boolean friendlyAt(int x,int z) {
        if (!inside(x,z)) return false;
        var sector = front.flag(z/200*3 + (x < 160 ? 0 : x < 340 ? 1 : 2));
        return sector.owner() == HUMAN && sector.supplied() && !sector.contested();
    }
    public boolean bridgeOpen() { return front.bridgeOpen(); }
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
    public boolean visible(double x,double z,double tx,double tz) { return march.visible(x,z,tx,tz); }
    public double movement(double x,double z) { return march.movement(x,z); }
    public void sight(BiPredicate<Long,Long> npc) { sight(npc,null); }
    public void sight(BiPredicate<Long,Long> npc, BiPredicate<Long,String> player) {
        sight = npc;
        general.sight(npc,player);
    }
    public Rescue rescue() { return rescue; }
    public String rescue(long id) {
        return accepting() ? rescue.request(id,time,map,front.bridgeOpen(),depot,this::message) : "Сейчас нельзя";
    }
    private void connectMedics() {
        army.onLoss(f -> {
            if (f.human) rescue.down(f,time,this::message);
            else command.lost(f.id,time);
        });
    }

    public boolean isGeneral(long fighterId) { return command.commands(fighterId); }
    public boolean isOfficer(long fighterId) { return command.officer(fighterId); }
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
    public String enemyLogistics() { return traffic.enemyReport() + industry.report(); }
    public void contact(long squad) { march.tactics.contact(army.squad(squad),time); }
    public Approach.Task task(long squad) {
        Squad s=army.squad(squad);
        return s==null?Approach.Task.MARCH:march.tactics.task(s);
    }
    public boolean sheltering(long fighter) {
        Fighter f=army.fighter(fighter);
        return f!=null && f.shelterUntil>time && !army.squad(f.squad).retreating();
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
    public BattleMap.Point enemyBattery() { return map.point("enemyBunker").offset(10,0,0); }
    public List<Long> enemyGunners() { return command.gunners(); }
    public int enemyShells() { return traffic.shells(); }
    public List<Recon.Contact> enemyTargets() {
        return command.active() && accepting() && preparationLeft() == 0 ? general.reports(time) : List.of();
    }
    public boolean enemyFireReady() {
        return accepting() && preparationLeft() == 0 && command.active() && enemyGunners().size() == 2
            && enemyShells() > 0 && ready("enemyStore",MOB);
    }
    public boolean enemyFireMission(int shots) { return enemyFireReady() && traffic.issueShells(shots); }
    private void assignGunners() {
        int count = Math.min(potential,command.replacements(time));
        if (count > 0 && ready("enemyBarracks",MOB) && traffic.payCrew(count)) {
            command.assign(army,map,enemyBattery(),count);
            potential -= count;
        }
    }

    public List<Report> reports() {
        return general.friendly().reports(time).stream()
                .map(r -> new Report(r.x(),r.z(),r.seen(),r.expires(),r.label(),r.count()>0)).toList();
    }
    public String forecast() { return general.friendly().forecast(time); }
    /** A delivered bulletin is a snapshot. Later changes only affect the next one. */
    private void brief() {
        if (time < nextBriefing || general.friendly().reports(time).stream()
                .noneMatch(r -> r.due() > nextBriefing - MINUTE)) return;
        message("Штаб • " + forecast());
        nextBriefing = time + MINUTE;
    }
    /** Only the adapter that publishes a delivered scout report should call this method. */
    public void intelligence(int x, int z, long seen) {
        if (accepting() && inside(x,z) && seen >= 0 && seen <= time)
            general.friendly().publish(x,z,seen,time);
    }
    public int respawnSeconds() { return front.lost(HUMAN) >= 2 ? 25 : 15; }
    public int losses(boolean human) { return army.losses(human); }
    public String stock() {
        return depot.report() + " • Доставок " + traffic.arrivals() + " • Потеряно обозов " + traffic.lost(true)
            + depot.shifts(this::ready);
    }

    public List<Convoy> convoys() {
        return traffic.view().stream().map(t -> new Convoy(t.id(), t.human(), t.x(), t.z(), t.boxes(), t.cargo())).toList();
    }

    public void destroyConvoy(long id) { if (accepting()) traffic.destroy(id,depot,this::message); }
    public boolean spendRations(int amount) { return accepting() && depot.spend(Item.FOOD, amount); }
    public boolean spendMaterial(int amount) { return accepting() && depot.spend(Item.MATERIAL, amount); }

    public String workforce(String recipe, int workers) {
        return accepting() ? depot.assign(recipe, workers) : "Нет действующей смены";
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
        return flag.isEmpty() ? wreckAt(x,z) : flag;
    }

    public void bridge(boolean open) {
        if (finished()) return;
        front.bridge(open);
        navigation().bridge(open);
        traffic.bridge(map,depot,open,this::message);
    }

    public void setOfficer(String player, boolean enabled) {
        if (!validPlayer(player) || finished()) return;
        if (enabled) officers.add(player); else officers.remove(player);
    }

    public boolean respawn() {
        return accepting() && admitReinforcement();
    }

    /** The first newcomer can join a deserted front. The next occupied tick resumes its clock. */
    public boolean admitReinforcement() {
        if (manualPause || finished() || !depot.enlist(1, false)) return false;
        spentLives++;
        return true;
    }

    /** Test command only. Permission checks are performed by the command adapter. */
    public boolean skipPreparation() {
        if (!accepting() || preparationLeft() == 0) return false;
        time = profile.preparation - 1;
        command.tick(army,map,front,time);
        return true;
    }

    public String status() {
        String phase = finished() ? (winner().equals("human") ? "Победа" : "Поражение")
            : paused() ? "Пауза" : preparationLeft() > 0 ? "Подготовка " + preparationLeft() + " с" : "Бой";
        String report = phase + " • цели " + (3-front.lost(HUMAN)) + " / " + (3-front.lost(MOB))
            + " • в строю " + army.count(true) + " • резерв " + reserve() + " • пайки " + rations();
        return finished() ? report + " • минут " + time / MINUTE + " • пополнений " + spentLives
            + " • потери " + losses(true) + " / " + losses(false) + " • пайков съедено " + depot.consumed()
            + " • доставок " + traffic.arrivals() + " • обозов потеряно " + traffic.lost(true)
            + " • " + commandReport() : report;
    }

    private static boolean validPlayer(String id) { return id != null && !id.isBlank() && id.length() <= 128 && !id.startsWith("@"); }
    private boolean accepting() { return !paused() && !finished(); }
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
        return army.squads().stream().filter(s -> s.human && !s.guard() && s.owner.equals(player)).map(s -> s.id).toList();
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

    public List<String> squadInfo(String player, long id) {
        Squad s = army.squad(id);
        if (!validPlayer(player) || s == null || !s.human || !s.owner.equals(player)) return List.of();
        int heavy = 0, archers = 0, arrows = 0, wounded = 0;
        double hp = 0;
        for (long member : s.members) {
            Fighter f = army.fighter(member);
            if (f.heavy()) heavy++;
            if (f.archer()) { archers++; arrows += f.arrows; }
            if (f.health < 20) wounded++;
            hp += f.health;
        }
        String task = switch (s.action) {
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
            "Пехота " + (count-heavy-archers) + " • тяжёлые " + heavy + " • лучники " + archers,
            "Здоровье " + Math.round(5*hp/count) + "% • ранено " + wounded,
            "Стрелы " + arrows + "/" + 24*archers + " • пайки тыла " + rations(),
            task + " (" + (int)s.x + ", " + (int)s.z + ") • риск " + s.morale.score(),
            general.status(s,time)+(march.tactics.task(s).label.isEmpty()?"":" • "+march.tactics.task(s).label));
    }

    public String recruit(String player, int size) {
        if (!accepting() || !validPlayer(player)) return "Набор сейчас недоступен";
        if (size < 3 || size > 16) return "В отряде от 3 до 16 бойцов";
        if (squads(player).size() >= (officers.contains(player) ? 5 : 3)) return "Достигнут предел отрядов";
        if (!ready("barracks")) return "Казарма в осаде";
        int ammunition = (size / 4) * 24;
        if (depot.get(Item.ARROWS) < ammunition) return "Не хватает стрел";
        if (!depot.enlist(size, true)) return "Нужны свободные бойцы и комплекты оружия";
        if (ammunition > 0) depot.spend(Item.ARROWS, ammunition);
        var at = map.spawn(true);
        var s = army.form(player, size, at.x(), at.z(), true);
        s.issue("follow", at.x(), at.z(), army.lead(s));
        return "Отряд №" + s.id + " сформирован, бойцов " + size;
    }

    public String order(String player, long squad, String action, int x, int z) {
        if (!accepting() || !validPlayer(player)) return "Приём приказов закрыт";
        boolean doctrine = General.isDoctrine(action);
        if (!doctrine && !Army.ORDERS.contains(action)) return "Неизвестный приказ";
        if (!inside(x,z)) return "Цель за пределами карты";
        if (!doctrine && preparationLeft() > 0 && (action.equals("assault") || z >= 400)) return "Идёт подготовка";
        int count = 0;
        for (Squad s : army.squads()) {
            if (!s.human || !s.owner.equals(player) || (squad != 0 && squad != s.id)) continue;
            if (doctrine) {
                general.doctrine(s,action);
                count++;
                continue;
            }
            if (action.equals("assault") && !general.canAssault(s, army, time)) {
                if (squad != 0) return "Штурм отложен • " + general.status(s,time) + " • нужен риск ниже 35";
                continue;
            }
            if (squad == 0 && action.equals("follow") && s.pinned()) continue;
            s.issue(action, x, z, army.lead(s));
            count++;
        }
        return count == 0 ? "Нет доступных отрядов" : "Приказ получен. Отрядов: " + count;
    }

    public String demobilize(String player, long squad) {
        Squad s = army.squad(squad);
        if (!accepting() || !validPlayer(player) || s == null || !s.owner.equals(player)) return "Нет прав на отряд";
        var home = map.spawn(true);
        if (!ready("barracks")) return "Казарма в осаде";
        for (long id : s.members) if (army.fighter(id).distance2(home.x(), home.z()) > 144)
            return "Верните весь отряд к казарме";
        int arrows = 0;
        for (long id : s.members) if (army.fighter(id).archer()) arrows += army.fighter(id).arrows;
        int count = army.dismiss(s);
        depot.release(count, arrows);
        return "В резерв вернулись " + count;
    }

    public void killed(long id) { if (accepting()) army.kill(id, time, this::message); }

    /** A committed shell impact. The level handles live entities; hit only their remote counterparts. */
    public void shell(double x, double z, Set<Long> projected) {
        shell(x,z,projected,true,25,6);
    }
    public void shell(double x,double z,Set<Long> projected,boolean humanGun,double damage,double radius) {
        if (!accepting() || preparationLeft() > 0 || !inside(x,z) || !(damage > 0 && radius > 0)
                || !Double.isFinite(damage) || !Double.isFinite(radius)) return;
        march.tactics.burst(army,x,z,radius+3,time);
        if (humanGun) industry.hit(map,x,z,damage,radius);
        for (Fighter f : List.copyOf(army.fighters())) {
            if (f.human == humanGun || f.local || projected.contains(f.id)) continue;
            double distance = Math.sqrt(f.distance2(x,z));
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
        for (Fighter f : army.fighters()) result.add(new Unit(f.id, f.human, f.role, f.squad,
            f.x, f.z, f.health, f.targetX, f.targetZ));
        return List.copyOf(result);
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

    private boolean ready(String site) { return ready(site,HUMAN); }
    private boolean ready(String site, int side) {
        return (side != MOB || industry.running(site)) && supplied(site,side);
    }
    private boolean supplied(String site, int side) {
        // The small battlefield combines the coal pit and the iron mine.
        if (site.equals("coal") && !map.points().containsKey(site)) site = "mine";
        var at = map.point(site);
        int lane = at.x() < 160 ? 0 : at.x() < 340 ? 1 : 2;
        Front.Point p = front.flag((at.z()/200)*3 + lane);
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
                f.z = live.z;
            }
            f.health = Math.min(20, live.health);
        }
    }

    private void escort(List<Player> online) {
        for (Squad s : army.squads()) {
            if (!s.action.equals("follow")) continue;
            Player leader = null;
            for (Player p : online) if (s.owner.equals(p.id) && p.active && inside(p.x,p.z)) { leader = p; break; }
            if (leader == null) {
                s.issue("hold", s.x, s.z, army.lead(s));
            } else if (time >= profile.preparation || leader.z < 400) {
                s.x = leader.x;
                s.z = leader.z;
            }
        }
    }

    private void supplies() {
        industry.second(site -> supplied(site,MOB));
        int before = rations();
        depot.second(army.count(true) + rescue.staff(), this::ready, true);
        if (before != 0 && rations() == 0) message("Пайки закончились. Отряды движутся медленнее");
        if (time % (30 * MINUTE) == 0) {
            traffic.reinforcement(map,players);
            message("Тыловая поставка вошла на карту");
        }
        if (time % (15*SECOND) == 0) traffic.dispatch(map,depot,army,this::ready);
        if (time % (3*MINUTE) == 0 && ready("enemyStore",MOB)) {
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
                    && breach.test((int)f.x,(int)f.z)) {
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

    public void tick(List<Player> online, List<Presence> visible) {
        emptyPause = online.isEmpty();
        if (!accepting()) return;
        time++;
        synchronize(visible);
        rescue.tick(time,map,front.bridgeOpen(),ready("hospital"),army,depot,this::message);
        army.successors(time, this::message);
        command.tick(army,map,front,time);
        escort(online);
        if (time>=profile.preparation) march.tactics.update(army,time);
        march.move(army, front.bridgeOpen(), rations() == 0);
        if (time % SECOND == 0) supplies();
        traffic.receiving(ready("enemyStore",MOB));
        if (time < profile.preparation) {
            traffic.tick(time,map,depot,army,players,this::ready,this::message);
            return;
        }
        if (time == profile.preparation) message("Наступление началось");
        if (time % SECOND == 0) {
            March.combat(army,time,rations() == 0,this::message,march);
            specialists();
        }
        for (Player p : online) if (p.active && inside(p.x,p.z)) front.present(p.x, p.z, true, true);
        for (Fighter f : army.fighters()) front.present(f.x, f.z, f.human, army.squad(f.squad).assault());
        front.advance(time, this::message);
        traffic.trophies().advance(front,map,traffic,army,online,this::message);
        if (finished()) return;
        traffic.tick(time,map,depot,army,players,this::ready,this::message);
        if (time % 100 == 0) {
            var witnesses = new ArrayList<General.Witness>();
            for (var p : online) if (p.active && inside(p.x,p.z))
                witnesses.add(new General.Witness(p.id,p.x,p.z));
            general.conditions(march,ready("crossingTower2",MOB),command.active());
            general.observe(army, witnesses, map, time, front, this::message);
            brief();
        }
        if (time % 300 == 0) {
            assignGunners();
            boolean depotOpen = ready("enemyStore",MOB);
            boolean workshop = ready(map.points().containsKey("siege") ? "siege" : "foundry",MOB);
            int allocated = general.plan(army, front, map, profile, difficulty, players,
                depotOpen ? traffic.available(potential) : 0, traffic.weapons(), time, seed,
                command,traffic,workshop,ready("crossingTower2",MOB));
            potential -= allocated;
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
        if (schema != SCHEMA || time < 0 || time > Long.MAX_VALUE-100000 || nextBriefing < 0
                || nextBriefing > time+MINUTE || potential < 0 || spentLives < 0)
            throw new IllegalArgumentException("Версия или счётчики");
        Profile.validate(players, difficulty);
        map = BattleMap.load(profile.key);
        if (map.version() != mapVersion || events.size() > 64 || events.stream().anyMatch(Objects::isNull)
            || officers.stream().anyMatch(p -> !validPlayer(p))) throw new IllegalArgumentException("Версия карты или игроки");
        march = new March(map);
        front.validate(buildFront(), time);
        navigation().bridge(front.bridgeOpen());
        army.validate(map.width(), map.length());
        march.tactics.validate(army,time);
        command.validate(army,time);
        industry.validate(map);
        if (rescue == null) rescue = new Rescue();
        rescue.validate(map,army,time);
        connectMedics();
        depot.validate();
        traffic.attach(front,false);
        traffic.restore(players);
        traffic.validate(map,depot,front.bridgeOpen());
        general.validate(map,time);
        if ((long)potential + army.count(false) + army.losses(false) != profile.potential(players, difficulty)
            || (long)reserve() + army.count(true) + army.losses(true) + spentLives + depot.workers() + workersHired()
                + depot.drivers() + depot.lostDrivers() + rescue.staff()
                != profile.men(players) + depot.delivered() * Profile.scale(5, players))
            throw new IllegalArgumentException("Не сходится учёт бойцов");
    }
}

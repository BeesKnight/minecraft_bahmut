package ru.lastbahmut.medical;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.simulation.Navigation;

/** One casualty record per missing soldier, never a second active army unit. */
public final class Rescue {
    public enum Supply {
        BANDAGE("1 бинт с местного склада"), MATERIAL("2 стройматериала из крепости"), MISSING("нет припасов"), DRILL("");
        public final String label;
        Supply(String label){this.label=label;}
    }
    public static final String SHORTAGE="Госпиталь ждёт 1 бинт на открытом складе в радиусе 24 блоков или 2 стройматериала в крепости";
    /** Called only after checking control, stabilisation and an available bed. No partial payment. */
    public static Supply payForBed(BattleMap.Point ward,Logistics stores){
        if(stores.takeNear(ward.x(),ward.z(),Depot.Item.BANDAGE,1,24))return Supply.BANDAGE;
        if(stores.open(0) && stores.withdraw(0,Map.of(Depot.Item.MATERIAL,2)))return Supply.MATERIAL;
        return Supply.MISSING;
    }
    /** A preview never holds or withdraws goods. Admission still pays against the live stock. */
    public static boolean stocked(BattleMap.Point ward,Logistics stores) {
        if(stores.open(0) && stores.available(0).getOrDefault(Depot.Item.MATERIAL,0)>=2)return true;
        for(var s:stores.stores())if(s.open() && Math.hypot(s.x()-ward.x(),s.z()-ward.z())<=24
                && stores.available(s.id()).getOrDefault(Depot.Item.BANDAGE,0)>0)return true;
        return false;
    }
    public enum Phase { BLEEDING, STABLE, CARRIED, RIDING, QUEUED, IN_BED }
    public enum Leg { OUT, FETCH, CARRY, LOAD, RETURN, UNLOAD }
    public record Patient(long id, long squad, Phase phase, long deadline, double x, double y, double z, int bed, int cart) {}
    public record Wagon(int id, Leg leg, double x, double y, double z, float yaw, int aboard,
                        double teamX, double teamY, double teamZ, int reserved, long unloading,
                        Routing.Status routeStatus,List<Long> crew) {
        public Wagon { crew=List.copyOf(crew); }
    }
    public record Dressing(long id, String player, double x, double y, double z, long attempt) {}
    public record CareStatus(long helper, String volunteer, long remaining, int queuePosition,
                             boolean field, boolean approaching) {}
    @FunctionalInterface
    public interface Visibility {
        boolean visible(double x,double y,double z,double targetX,double targetY,double targetZ);
    }
    private static final int CAPACITY = 3, FLEET = 2, BEDS = 6;

    /** A single staffed field ward occupies the apron of an existing local store. */
    public record Field(int store,int x,int y,int z) {
        public BattleMap.Point site(){return new BattleMap.Point(x,y,z);}
    }
    private Field field;
    private boolean preferField;
    public Field field(){return field;}
    public boolean prefersField(){return preferField;}
    public String ward(String arg,Logistics stores,BattleMap map){
        if(arg.equals("main") || arg.equals("field")){
            if(arg.equals("field") && field==null)return "Сначала оборудуйте лазарет у склада";
            preferField=arg.equals("field");
            return preferField?"Сначала лазарет, запасной адрес — госпиталь":"Сначала госпиталь, запасной адрес — лазарет";
        }
        if(field!=null)return "Лазарет уже развёрнут у склада №"+field.store;
        var s=stores.store(Integer.parseInt(arg));
        if(s==null || s.id()<=0 || !stores.supplied(s.id()) || s.slots()<8 || s.x()<5 || s.x()>=map.width()-5
                || s.z()<5 || s.z()>=map.length()-5 || Math.abs(s.z()-map.point("bridge").z())<=map.riverRadius()+4)
            return "Нужен снабжаемый местный склад от 8 мест на сухом берегу";
        if(!stores.withdraw(s.id(),Map.of(Depot.Item.MATERIAL,8,Depot.Item.BANDAGE,2)))
            return "На складе №"+s.id()+" нужны 8 стройматериалов и 2 бинта. Оставьте бинты для лечения";
        field=new Field(s.id(),s.x(),map.feet(s.x(),s.z()),s.z());
        return "Лазарет у склада №"+s.id()+" • 2 койки, на приём нужен ещё 1 бинт";
    }
    public void validateField(Logistics stores){
        if(field==null)return;
        var s=stores.store(field.store);
        require(s!=null && s.x()==field.x && s.z()==field.z && s.slots()>=8 && height(field.y));
    }
    public boolean fieldOpen(Logistics stores){
        return field!=null && stores!=null && stores.supplied(field.store);
    }
    public Supply payField(Logistics stores){
        return fieldOpen(stores) && stores.withdraw(field.store,Map.of(Depot.Item.BANDAGE,1))
                ? Supply.BANDAGE:Supply.MISSING;
    }
    private int occupied(long now){
        int mask=playerBeds;
        for(var w:roster.values())if(w.phase==Phase.IN_BED && w.deadline>now)mask|=1<<w.bed;
        return mask;
    }
    public int freeFieldBeds(long now){return 2-Integer.bitCount(occupied(now)&192);}
    public boolean useField(boolean hospital,Logistics stores,BattleMap map,long now){
        if(!fieldOpen(stores) || freeFieldBeds(now)==0 || stores.available(field.store).getOrDefault(Depot.Item.BANDAGE,0)<1)
            return false;
        if(preferField || !hospital || (occupied(now)&63)==63)return true;
        return !stocked(map.point("hospital"),stores);
    }

    private static final class Wound {
        VeteranReserve.Record veteran;
        long id, squad, deadline, helper, ready, approachUntil, attempt;
        int bed = -1, cart, arrows;
        boolean atField,leader,transferred;
        double x,y,z;
        Phase phase = Phase.BLEEDING;
        String player,dressedBy;
        transient Preview preview;
        boolean available() { return cart == 0 && (phase == Phase.BLEEDING || phase == Phase.STABLE); }
    }

    private record Preview(Routing.Position start,Routing.Position patient,Routing.Position ward,long revision,
                           Routing.Search outbound,Routing.Search inbound) {}

    private static final class Trip {
        int id, work;
        boolean toField,transfer;
        Routing.Status routeStatus=Routing.Status.CALCULATING;
        double x,y,z,teamX,teamY,teamZ,stop;
        float yaw;
        Leg leg = Leg.OUT;
        List<Long> crew=List.of();
        final List<Long> pickups = new ArrayList<>(), aboard = new ArrayList<>();
    }

    private final Map<Long,Wound> roster = new LinkedHashMap<>();
    private final List<Trip> trips = new ArrayList<>();
    private int saved, lost;
    // The same veteran can later be recruited, wounded again or dismissed. No extra worker.
    private long smith;
    private boolean smithDischarged;
    private transient ru.lastbahmut.campaign.Chronicle chronicle;
    public void chronicle(ru.lastbahmut.campaign.Chronicle observer){chronicle=observer;}
    private transient int playerBeds;
    private boolean shortageAnnounced;
    private long nextAttempt;
    private transient Visibility visibility;
    private transient LongPredicate soloBusy;
    private transient Navigation navigation;
    private transient Army army;
    private transient Map<Long,Patient> playerTargets;

    public void bind(Army army) {
        this.army=army;
        playerTargets=new LinkedHashMap<>();
    }
    public void visibility(Visibility visibility) { this.visibility=visibility; }
    public void soloBusy(LongPredicate busy) { soloBusy=busy; }
    public void navigation(Navigation navigation) { this.navigation=navigation; }

    public Patient medicTarget(long id) {
        if(id<=0)return null;
        if(playerTargets!=null && playerTargets.containsKey(id))return playerTargets.get(id);
        for(var wound:roster.values())if(wound.helper==id)return patient(wound);
        return null;
    }

    /** Player care is persisted with the player's injury. Rebuild only the movement targets each tick. */
    public void beginPlayerCare() {
        if(playerTargets!=null)playerTargets.clear();
    }

    public long medicForPlayer(long previous,double x,double y,double z,long now,long deadline) {
        if(army==null || previous==0 && deadline-now<60)return 0;
        var target=new Patient(0,0,Phase.BLEEDING,deadline,x,y,z,-1,0);
        Army.Fighter best=null;
        double closest=Double.POSITIVE_INFINITY;
        for(var f:army.fighters()) {
            if(previous!=0 && previous!=f.id || !medic(f) || medicTarget(f.id)!=null || !reachable(f,x,y,z,now))continue;
            var squad=army.squad(f.squad);
            if(squad==null || squad.demobilizing)continue;
            double distance=f.distance2(x,z);
            if(distance>256 || distance>=closest || previous==0 && now+60+Math.max(0,Math.sqrt(distance)-4)/.1>deadline)continue;
            best=f;
            closest=distance;
        }
        if(best==null)return 0;
        playerTargets.put(best.id,target);
        return best.id;
    }

    public boolean completePlayerCare(long id) {
        if(playerTargets==null || playerTargets.remove(id)==null)return false;
        var fighter=army.fighter(id);
        if(fighter==null || !medic(fighter))return false;
        fighter.dressings--;
        fighter.service++;
        return true;
    }

    public CareStatus careStatus(long id,long now) {
        var wound=roster.get(id);
        if(wound==null)return null;
        int position=0;
        if(wound.phase==Phase.QUEUED) {
            position=1;
            for(var other:roster.values())if(other.phase==Phase.QUEUED && other.atField==wound.atField
                    && URGENCY.compare(other,wound)<0)position++;
        }
        return new CareStatus(wound.helper,wound.player,Math.max(0,wound.ready-now),position,
                wound.atField,wound.approachUntil>0);
    }

    public int staff() { return trips.size() * 3; }
    public int saved() { return saved; }
    public int lost() { return lost; }
    public int wounded() { return roster.size(); }
    public boolean hasSmith() { return smith!=0; }
    public boolean dischargedSmith(long id) { return smithDischarged && id==smith; }
    public long availableSmith(VeteranReserve reserve) {
        return smithDischarged && reserve.contains(smith)?smith:0;
    }
    public String smithStatus(Army army,boolean hospital,BattleMap.Point ward,Logistics stores) {
        var patient=roster.get(smith);
        if(patient!=null && patient.phase==Phase.QUEUED && !patient.atField) {
            String name="Кузнец Илья №"+smith+" · ";
            if(!hospital)return name+"госпиталь потерян";
            if(!stocked(ward,stores))return name+SHORTAGE;
        }
        return smithStatus(army);
    }
    String smithStatus(Army army) {
        if(!hasSmith())return "";
        String name="Кузнец Илья №"+smith+" · ";
        var patient=roster.get(smith);
        if(patient!=null)return name+switch(patient.phase) {
            case IN_BED -> "лечится";
            case QUEUED -> "ждёт койку";
            default -> "снова ранен";
        };
        if(availableSmith(army.veterans())!=0)return name+"в резерве. Ремонт повозки 10 с вместо 15 с.";
        var fighter=army.fighter(smith);
        return name+(fighter==null?"погиб":"служит в отряде №"+fighter.squad);
    }
    public boolean veteranLeader(long id) {
        var w=roster.get(id);
        return w!=null && w.leader && w.available() && w.player==null;
    }
    public boolean wounded(long id) { return roster.containsKey(id); }
    public boolean queued(long id) {
        var wound=roster.get(id);
        return wound!=null && wound.phase==Phase.QUEUED;
    }

    /** A player and a soldier share the ward. At equal deadlines the soldier is first. */
    public int waitingBefore(boolean atField,long deadline) {
        int earlier=0;
        for(var patient:roster.values())if(patient.phase==Phase.QUEUED && patient.atField==atField
                && patient.deadline<=deadline)earlier++;
        return earlier;
    }

    /** A help signal names the current casualty, never a departed fighter or a treatment bed. */
    public BattleMap.Point helpAddress(long id,long now) {
        var wound=helpPatient(id,now);
        if(wound==null)return null;
        return new BattleMap.Point((int)Math.floor(wound.x),(int)Math.floor(wound.y),(int)Math.floor(wound.z));
    }

    public Patient helpPatient(long id,long now) {
        var wound=roster.get(id);
        if(wound==null || !wound.available() || wound.deadline<=now || wound.player!=null
                || wound.helper!=0 || wound.y<=0)return null;
        return patient(wound);
    }
    public boolean busy(String player) {
        return roster.values().stream().anyMatch(w -> player.equals(w.player));
    }
    public List<Dressing> dressings() {
        return roster.values().stream().filter(w -> w.player != null)
                .map(w -> new Dressing(w.id,w.player,w.x,w.y,w.z,w.attempt)).toList();
    }
    public boolean aid(long id, String player, boolean medic, long now) {
        Wound w = roster.get(id);
        if (w == null || w.phase != Phase.BLEEDING || w.deadline<=now || w.player != null || player == null || player.isBlank()
                || player.length() > 128 || busy(player)) return false;
        // A volunteer may take over an NPC's dressing before any supplies are consumed.
        w.player = player;
        w.helper = w.approachUntil = 0;
        w.attempt = ++nextAttempt;
        w.ready = now + (medic ? 60 : 100);
        return true;
    }
    /** Returns true exactly once, when a real bandage must leave the helper's inventory. */
    public boolean continueAid(Dressing d, boolean reachable, long now) {
        Wound w = roster.get(d.id);
        if (w == null || w.player == null || w.attempt!=d.attempt || !w.player.equals(d.player)) return false;
        if (!reachable || now > w.deadline) {
            w.player = null;
            w.ready = 0;
            return false;
        }
        if (now < w.ready) return false;
        w.dressedBy=w.player;
        if(chronicle!=null)chronicle.dressed(w.player);
        stabilize(w,now);
        return true;
    }
    private static void stabilize(Wound w, long now) {
        w.phase = Phase.STABLE;
        w.deadline = now + MedicalStation.EVACUATION_TICKS;
        w.player = null;
        w.helper = w.ready = w.approachUntil = 0;
    }
    public void playerBeds(Set<String> occupied) {
        playerBeds = 0;
        for (int i=0; i<BEDS; i++) if (occupied.contains("hospital/"+i)) playerBeds |= 1<<i;
        for(int i=0;i<2;i++)if(occupied.contains("field/"+i))playerBeds|=1<<(BEDS+i);
    }
    public void reserveBeds(Set<String> occupied, long next) {
        for (var w : roster.values()) if (w.phase == Phase.IN_BED && w.deadline > next)
            occupied.add(w.atField?"field/"+(w.bed-BEDS):"hospital/"+w.bed);
    }
    private static final Comparator<Wound> URGENCY=Comparator.comparingLong((Wound w)->w.deadline)
            .thenComparingLong(w->w.id);
    private static Patient patient(Wound w) {
        return new Patient(w.id,w.squad,w.phase,w.deadline,w.x,w.y,w.z,w.bed,w.cart);
    }
    public List<Patient> patients() {
        return roster.values().stream().sorted(URGENCY).map(Rescue::patient).toList();
    }
    // The field column and the two ambulances share one roster. A reservation is exclusive
    // and never changes the deadline. The column ticks just before hospital admissions.
    public static boolean withdrawalCart(int cart) { return cart>=101 && cart<=103; }
    public boolean reserveSeat(long id,int cart) {
        var w=roster.get(id);
        if(!withdrawalCart(cart) || w==null || w.phase!=Phase.STABLE || w.cart!=0) return false;
        w.cart=cart;
        return true;
    }
    public boolean assigned(long id,int cart) {
        var w=roster.get(id);
        return withdrawalCart(cart) && w!=null && w.cart==cart;
    }
    public void carry(long id,int cart,double x,double z) {
        if(!assigned(id,cart))throw new IllegalStateException("Нет брони на носилки");
        var w=roster.get(id);
        w.phase=Phase.CARRIED;
        w.x=x;
        w.y=feet(x,w.y,z);
        w.z=z;
    }
    public void board(long id,int cart,double x,double z) {
        if(!assigned(id,cart)) throw new IllegalStateException("Нет брони на носилки");
        var w=roster.get(id);
        w.phase=Phase.RIDING;
        w.x=x;
        w.y=feet(x,w.y,z);
        w.z=z;
    }
    public void disembark(long id,int cart,boolean atHospital) {
        disembark(id,cart,atHospital,false);
    }
    public void disembark(long id,int cart,boolean atHospital,boolean atField) {
        if(!assigned(id,cart)) return;
        var w=roster.get(id);
        w.cart=0;
        w.atField=atHospital && atField;
        w.phase=atHospital ? Phase.QUEUED : Phase.STABLE;
    }
    public List<Wagon> wagons() {
        return trips.stream().map(t -> new Wagon(t.id,t.leg,t.x,t.y,t.z,t.yaw,t.aboard.size(),
                t.teamX,t.teamY,t.teamZ,t.pickups.size(),t.leg == Leg.UNLOAD && t.work > 0 && !t.aboard.isEmpty()
                        ? t.aboard.getFirst() : 0,t.routeStatus,t.crew)).toList();
    }

    public void down(Army.Fighter f, long time, Consumer<String> message) {
        if (!f.human || roster.containsKey(f.id)) return;
        var w = new Wound();
        w.id = f.id;
        w.veteran = VeteranReserve.Record.of(f);
        w.leader=f.fallenLeader && (f.service>0 || f.served);
        w.squad = f.squad;
        w.x = f.x;
        w.y = f.y;
        w.z = f.z;
        w.arrows = f.archer() ? f.arrows : 0;
        w.deadline = time + MedicalStation.DOWN_TICKS;
        roster.put(w.id,w);
        message.accept("✚ №" + w.id + " ранен у " + (int)w.x + " " + (int)w.z + " • /lb rescue " + w.id);
    }

    /** Import a stabilised casualty at the hospital. The normal bed, payment and recovery rules follow. */
    public void queueHamlet(long id,long time,boolean blacksmith) {
        var wound=roster.get(id);
        if(wound==null || !wound.available() || wound.phase!=Phase.BLEEDING || wound.deadline<=time)
            throw new IllegalStateException("Нет нового раненого у госпиталя");
        if(blacksmith) {
            if(hasSmith())throw new IllegalStateException("Кузнец уже зарегистрирован");
            smith=id;
        }
        wound.phase=Phase.QUEUED;
        wound.deadline=time+MedicalStation.EVACUATION_TICKS;
    }

    private Trip outbound(Wound first,BattleMap map) {
        var trip = new Trip();
        trip.id = trips.isEmpty() || trips.getFirst().id != 1 ? 1 : 2;
        trip.x = map.point("hospital").x() + (navigation==null?(trip.id == 1 ? -2 : 2):.5);
        trip.y = map.point("hospital").y();
        trip.z = map.point("hospital").z() - (navigation==null?11:13.5);
        trip.teamX = trip.x;
        trip.teamY = trip.y;
        trip.teamZ = trip.z;
        double river = map.point("bridge").z();
        trip.stop = Math.abs(first.z - river) > map.riverRadius()+2 ? first.z
                : river + (first.z <= river ? -1 : 1) * (map.riverRadius()+3);
        return trip;
    }

    private static int firstTripSeconds(Trip trip,Wound first,BattleMap map,boolean bridge,Field field) {
        double road=map.point("bridge").x(),river=map.point("bridge").z();
        double homeX=field==null?trip.x:field.x+(trip.id==1?-2:2);
        double homeZ=field==null?trip.z:field.z-3;
        double distance=Math.abs(trip.x-road)+Math.abs(trip.z-trip.stop)
                +Math.abs(homeX-road)+Math.abs(homeZ-trip.stop);
        if(!bridge) {
            double detour=2*(road-map.point("westA").x());
            if((trip.z>river)!=(trip.stop>river))distance+=detour;
            if((homeZ>river)!=(trip.stop>river))distance+=detour;
        }
        double foot=Math.hypot(road-first.x,trip.stop-first.z);
        return (int)Math.ceil(distance/6+foot/4+foot/2.5+12);
    }

    /** A local request cannot promise a trip that already misses the evacuation deadline. */
    public boolean canEvacuate(long id,long now,BattleMap map,boolean bridge,boolean hospital,Logistics stores) {
        var first=roster.get(id);
        if(first==null || !first.available() || first.phase!=Phase.STABLE || trips.size()>=FLEET)return false;
        boolean local=useField(hospital,stores,map,now);
        if(!local && (!hospital || !stocked(map.point("hospital"),stores)))return false;
        if(!local && (occupied(now)&63)==63)return false;
        var trip=outbound(first,map);
        if(navigation!=null) {
            navigation.bridge(bridge);
            return canReach(first,trip,now,map,local);
        }
        return now+20L*firstTripSeconds(trip,first,map,bridge,local?field:null)<first.deadline;
    }

    private boolean canReach(Wound wound,Trip trip,long now,BattleMap map,boolean local) {
        var start=new Routing.Position(trip.x,trip.y,trip.z);
        var patient=pickup(trip,wound,map);
        var ward=destination(map,local);
        long revision=navigation.routing().revision();
        var preview=wound.preview;
        if(preview==null || preview.revision!=revision || !preview.start.equals(start)
                || !preview.patient.equals(patient) || !preview.ward.equals(ward)) {
            var search=navigation.routing().search(start,patient,pickupRadius(trip),AMBULANCE,Routing.Conditions.OPEN);
            preview=wound.preview=new Preview(start,patient,ward,revision,search,null);
        }
        var out=preview.outbound.advance(1024,1_000_000L);
        if(out.status()!=Routing.Status.READY && out.status()!=Routing.Status.ARRIVED)return false;
        var pickup=out.at(out.ticks());
        if(preview.inbound==null) {
            var search=navigation.routing().search(pickup,ward,local?3:0,AMBULANCE,Routing.Conditions.OPEN);
            preview=wound.preview=new Preview(start,patient,ward,revision,preview.outbound,search);
        }
        var back=preview.inbound.advance(1024,1_000_000L);
        if(back.status()!=Routing.Status.READY && back.status()!=Routing.Status.ARRIVED)return false;
        double distance=Math.hypot(pickup.x()-wound.x,pickup.z()-wound.z);
        long ticks=(long)Math.ceil(out.ticks())+(long)Math.ceil(back.ticks())
                +(long)Math.ceil(distance/.2)+(long)Math.ceil(distance/.125)+240;
        return now+ticks<wound.deadline;
    }

    public String request(long id, long now, BattleMap map, boolean bridge, Depot depot, Consumer<String> message) {
        if (trips.size() >= FLEET) return "Обе санитарные повозки в рейсе";
        var candidates = roster.values().stream().filter(w->w.available() && w.deadline>now)
                .sorted(URGENCY).toList();
        var first = id == 0 && !candidates.isEmpty() ? candidates.getFirst() : roster.get(id);
        if (first == null || !first.available() || first.deadline<=now) return "Нет свободной заявки на эвакуацию";
        var trip=outbound(first,map);
        if(!dispatch(trip,first,depot))return "Нужны два носильщика и возница из резерва";
        double river=map.point("bridge").z();
        for (var w : candidates) {
            if (trip.pickups.size() >= CAPACITY) break;
            if (w != first && w.deadline>now && Math.abs(w.y-first.y)<=2 && Math.hypot(w.x-first.x,w.z-first.z) <= 12
                    && (first.z - river)*(w.z - river) >= 0) {
                trip.pickups.add(w.id);
                w.cart = trip.id;
                w.preview=null;
            }
        }
        String order="Санитарная повозка "+trip.id+" выехала за "+trip.pickups;
        if(navigation==null) {
            int eta=firstTripSeconds(trip,first,map,bridge,null);
            order+=" • первый рейс от "+eta+" с";
            if(now+eta*20>first.deadline)order+=first.phase==Phase.BLEEDING?
                    " • нужна перевязка на месте":" • срок под угрозой";
        } else {
            order+=" • расчёт пути";
            if(first.phase==Phase.BLEEDING)order+=" • нужна перевязка на месте";
        }
        message.accept(order);
        return order;
    }

    private boolean dispatch(Trip trip,Wound first,Depot depot) {
        if(!depot.enlist(3,false))return false;
        if(army!=null)trip.crew=List.of(army.issueStaff("ambulance_driver"),
                army.issueStaff("stretcher"),army.issueStaff("stretcher"));
        trips.add(trip);
        trip.pickups.add(first.id);
        first.cart=trip.id;
        first.preview=null;
        return true;
    }

    /** A transfer is an explicit single-patient order. It retains the original medical deadline. */
    public String transfer(long id,long now,BattleMap map,boolean hospital,Logistics stores,
                           Depot depot,Consumer<String> message) {
        var patient=roster.get(id);
        if(patient==null || patient.phase!=Phase.QUEUED || patient.deadline<=now || patient.cart!=0)
            return "Пациент больше не ждёт койку";
        if(patient.transferred)return "Перевод этого раненого уже выполнен";
        if(trips.size()>=FLEET)return "Обе санитарные повозки в рейсе";
        boolean local=!patient.atField;
        if(local ? !useField(false,stores,map,now)
                : !hospital || (occupied(now)&63)==63 || !stocked(map.point("hospital"),stores))
            return "Нет доступной койки с припасами для перевода";
        var trip=outbound(patient,map);
        trip.toField=local;
        trip.transfer=true;
        if(navigation!=null && !canReach(patient,trip,now,map,local))
            return "Проверьте дорогу и оставшийся срок эвакуации";
        if(!dispatch(trip,patient,depot))return "Нужны два носильщика и возница из резерва";
        patient.phase=Phase.STABLE;
        patient.atField=false;
        patient.transferred=true;
        String order="Санитарная повозка "+trip.id+" • перевод №"+id+" в "+(local?"лазарет":"госпиталь");
        message.accept(order);
        return order;
    }

    public void tick(long now, BattleMap map, boolean bridge, boolean hospital, Army army, Depot depot,
                     Consumer<String> message) {
        tick(now,map,bridge,hospital,army,depot,null,message);
    }

    public void tick(long now, BattleMap map, boolean bridge, boolean hospital, Army army, Depot depot,
                     Logistics stores,Consumer<String> message) {
        if (roster.isEmpty() && trips.isEmpty()) return;
        for(var wound:roster.values())if(wound.y==0)wound.y=map.feet((int)wound.x,(int)wound.z);
        dress(now,army,depot,message);
        for (var iter = trips.iterator(); iter.hasNext();) {
            var t=iter.next();
            if(!t.transfer && field!=null && (t.leg==Leg.RETURN && now%20==0 || t.leg==Leg.UNLOAD && t.work==0)){
                boolean redirect=useField(hospital,stores,map,now);
                if(redirect!=t.toField){
                    t.toField=redirect;
                    t.leg=Leg.RETURN;
                    message.accept("✚ Обоз "+t.id+" • новый адрес — "+(redirect?"полевой лазарет":"госпиталь"));
                }
            }
            if (advance(t,map,bridge,now,message)) {
                if(navigation!=null)navigation.routing().forget(routeId(t));
                for(long id:t.crew)if(!army.releaseStaff(id))throw new IllegalStateException("Нет санитара №"+id);
                depot.releaseStaff(3);
                iter.remove();
            }
        }

        int beds = playerBeds;
        List<Wound> waiting = new ArrayList<>();
        for (var iter = roster.values().iterator(); iter.hasNext();) {
            Wound w = iter.next();
            if (w.phase == Phase.QUEUED) waiting.add(w);
            if (w.phase != Phase.IN_BED) continue;
            if (now < w.deadline) beds |= 1 << w.bed;
            else {
                army.recover(w.id);
                army.veterans().add(w.veteran);
                depot.release(1,w.arrows);
                saved++;
                if(chronicle!=null)chronicle.discharged(now,w.dressedBy,w.id,w.squad);
                if(w.id==smith) {
                    smithDischarged=true;
                    message.accept("✚ Кузнец Илья №"+smith+" в резерве · ремонт повозок 10 с вместо 15 с");
                } else message.accept("✚ №" + w.id + " выписан, вернулся в резерв");
                iter.remove();
            }
        }
        boolean shortage=false;
        if (!waiting.isEmpty()) {
            waiting.sort(URGENCY);
            for (var w : waiting) {
                if(w.atField?!fieldOpen(stores):!hospital)continue;
                int bed=Integer.numberOfTrailingZeros(~beds & (w.atField?192:63));
                if (bed >= BEDS+2) continue;
                var supply=w.atField?payField(stores):stores!=null ? payForBed(map.point("hospital"),stores)
                        : depot.spend(Depot.Item.MATERIAL,2) ? Supply.MATERIAL : Supply.MISSING;
                if(supply==Supply.MISSING){
                    if(!shortage && !shortageAnnounced)message.accept("✚ №"+w.id+" • "+
                            (w.atField?"Нужен бинт на складе №"+field.store:SHORTAGE));
                    shortage=true;
                    continue;
                }
                w.bed = bed;
                beds |= 1 << bed;
                w.phase = Phase.IN_BED;
                w.deadline = now + MedicalStation.TREATMENT_TICKS;
                w.x = w.atField?field.x+(bed==BEDS?-2:2):map.point("hospital").x() + (bed < 3 ? -5.5 : 5.5);
                w.y = w.atField?field.site().y():map.point("hospital").y();
                w.z = w.atField?field.z:map.point("hospital").z() + (bed % 3 - 1) * 4;
                message.accept("✚ №" + w.id + (w.atField?" • лазарет":" • госпиталь")+" • койка " +
                        (bed%BEDS+1) + ", лечение 60 с • "+supply.label);
            }
        }
        shortageAnnounced=shortage;
        // Admit before expiring: reaching the last free bed on the last tick is successful.
        for (var iter = roster.values().iterator(); iter.hasNext();) {
            Wound w = iter.next();
            if (w.deadline > now) continue;
            for (var t : trips) {
                if (!t.pickups.isEmpty() && t.pickups.getFirst() == w.id) {
                    if (t.leg == Leg.CARRY || t.leg == Leg.LOAD) t.leg = Leg.FETCH;
                    t.work = 0;
                }
                if (!t.aboard.isEmpty() && t.aboard.getFirst() == w.id) t.work = 0;
                t.pickups.remove(Long.valueOf(w.id));
                t.aboard.remove(Long.valueOf(w.id));
            }
            army.patientLost(w.id);
            lost++;
            message.accept((w.id==smith?"Кузнец Илья №":"№") + w.id + " скончался до госпитализации");
            iter.remove();
        }
    }

    private double feet(double x,double previous,double z) {
        if(navigation==null)return previous;
        int floor=navigation.floor(x,previous,z);
        return floor==0?previous:floor;
    }

    private boolean reachable(Army.Fighter f,double x,double y,double z,long now) {
        return f!=null && f.human && f.shelterUntil<=now && (army==null || !army.passenger(f.id))
                && (soloBusy==null || !soloBusy.test(f.id))
                && (visibility==null || Math.abs(f.y-y)<=2 && visibility.visible(f.x,f.y+1.6,f.z,x,y+.75,z));
    }

    private static boolean medic(Army.Fighter f) {
        return "medic".equals(f.duty) && f.dressings>0;
    }

    private void dress(long now, Army army, Depot depot, Consumer<String> message) {
        var engaged = new HashSet<Long>();
        for (var w : roster.values()) {
            if (w.helper > 0) {
                var f = army.fighter(w.helper);
                boolean approaching=w.approachUntil>now && f!=null && medic(f);
                if(reachable(f,w.x,w.y,w.z,now) && f.distance2(w.x,w.z)<=(approaching?256:16)) {
                    engaged.add(w.helper);
                    if(w.approachUntil>0 && f.distance2(w.x,w.z)<=16) {
                        w.approachUntil=0;
                        w.ready=now+60;
                    }
                } else {
                    w.helper=w.ready=w.approachUntil=0;
                    message.accept("✚ №"+w.id+" • помощь прервана, нужен другой помощник");
                }
            }
        }
        var waiting=roster.values().stream().filter(w->w.phase==Phase.BLEEDING && w.player==null)
                .sorted(URGENCY).toList();
        for (var w : waiting) {
            if (w.helper == 0 && now % 5 == 0) assign(w,army,engaged,now);
            if(w.helper==0 || w.approachUntil>0 || now<w.ready || now>w.deadline)continue;
            var f=army.fighter(w.helper);
            if(f!=null && medic(f)) {
                f.dressings--;
                f.service++;
            } else if(!depot.spend(Depot.Item.MATERIAL,1)) {
                if(now==w.ready)message.accept("Нет материала для бинта №" + w.id + " • подойдите с бумагой и нажмите H");
                continue;
            }
            stabilize(w,now);
            message.accept("✚ №" + w.id + " перевязан • "
                    + (w.cart == 0 ? "/lb rescue " + w.id : "обоз в пути"));
        }
    }

    private void assign(Wound w,Army army,Set<Long> engaged,long now) {
        Army.Fighter best=null;
        double earliest=Double.POSITIVE_INFINITY;
        for(var f:army.fighters()) {
            if(engaged.contains(f.id) || playerTargets!=null && playerTargets.containsKey(f.id)
                    || !reachable(f,w.x,w.y,w.z,now))continue;
            double distance=Math.sqrt(f.distance2(w.x,w.z));
            if(distance>(medic(f)?16:4))continue;
            double duration=medic(f)?60+Math.max(0,distance-4)/.1:100;
            if(now+duration>w.deadline || duration>=earliest)continue;
            best=f;
            earliest=duration;
        }
        if(best==null)return;
        engaged.add(best.id);
        w.helper=best.id;
        if(best.distance2(w.x,w.z)>16)w.approachUntil=now+160;
        else w.ready=now+(medic(best)?60:100);
    }

    private static long routeId(Trip trip) { return Long.MIN_VALUE/4 + trip.id; }
    private static final Routing.Profile AMBULANCE=Routing.Profile.wagon(.3,.15);

    private Routing.Position destination(BattleMap map,boolean local) {
        var ward=local?field.site():map.point("hospital");
        return new Routing.Position(ward.x()+.5,ward.y(),ward.z()-(local?4.5:13.5));
    }

    private Routing.Position pickup(Trip trip,Wound patient,BattleMap map) {
        if(trip.transfer)return destination(map,!trip.toField);
        return new Routing.Position(patient.x,patient.y,patient.z);
    }

    private static double pickupRadius(Trip trip) {
        return !trip.transfer?5:trip.toField?0:3;
    }

    private boolean travel(Trip trip,BattleMap map,boolean bridge,boolean home,Consumer<String> message) {
        navigation.bridge(bridge);
        var routes=navigation.routing();
        var from=new Routing.Position(trip.x,trip.y,trip.z);
        Routing.Position destination;
        double radius;
        if(home) {
            destination=destination(map,trip.toField);
            radius=trip.toField?3:0;
        } else {
            var first=roster.get(trip.pickups.getFirst());
            destination=pickup(trip,first,map);
            radius=pickupRadius(trip);
        }
        var next=routes.step(routeId(trip),from,destination,radius,AMBULANCE,Routing.Conditions.OPEN);
        var status=routes.status(routeId(trip));
        if(status==Routing.Status.NO_PATH && trip.routeStatus!=status)
            message.accept("✚ Обоз "+trip.id+" • путь закрыт у "+(int)trip.x+" "+(int)trip.z);
        trip.routeStatus=status;
        if(next.x()!=trip.x || next.z()!=trip.z)
            trip.yaw=(float)Math.toDegrees(Math.atan2(trip.x-next.x(),next.z()-trip.z));
        trip.teamX=trip.x=next.x();
        trip.teamY=trip.y=next.y();
        trip.teamZ=trip.z=next.z();
        return status==Routing.Status.ARRIVED;
    }

    /** The standalone exercise has no live navigation or mutable terrain. */
    private boolean drive(Trip t, BattleMap map, boolean bridge, boolean home) {
        double road = map.point("bridge").x(), river = map.point("bridge").z();
        double west = map.point("westA").x(), a = map.point("yard").z(), b = map.point("ward").z();
        double endX = home ? (t.toField?field.x:map.point("hospital").x()) + (t.id == 1 ? -2 : 2) : road;
        double endZ = home ? (t.toField?field.z-3:map.point("hospital").z()-11) : t.stop;
        double x = road, z = t.z;
        boolean north = endZ < river;
        double entry = north ? b : a, exit = north ? a : b;
        if (t.z == endZ && (t.x == road || home)) {
            x = endX;
        } else if (t.x == west && t.z >= a && t.z <= b && t.z != exit) {
            x = west;
            z = exit;
        } else if (!bridge && t.x == road && Math.abs(t.z-river) <= map.riverRadius()+1) {
            z = entry; // The cart is still on the span. Withdraw before taking the west road.
        } else if (!bridge && (t.z <= river) != (endZ <= river) && (t.x == road || t.z == entry)) {
            if (t.z == entry) x = west;
            else z = entry;
        } else if (t.x == road) z = endZ;
        double dx = x-t.x, dz = z-t.z, d = Math.hypot(dx,dz);
        if (d > 0) {
            t.yaw = (float)Math.toDegrees(Math.atan2(-dx,dz));
            t.x = d <= .3 ? x : t.x + dx*.3/d;
            t.z = d <= .3 ? z : t.z + dz*.3/d;
        }
        t.y=feet(t.x,t.y,t.z);
        t.teamX = t.x;
        t.teamY = t.y;
        t.teamZ = t.z;
        return t.x == endX && t.z == endZ;
    }

    private boolean walk(Trip t,double x,double y,double z,double speed) {
        if(navigation!=null) {
            var routes=navigation.routing();
            var from=new Routing.Position(t.teamX,t.teamY,t.teamZ);
            var target=new Routing.Position(x,y,z);
            var next=routes.step(routeId(t),from,target,0,Routing.Profile.foot(speed),Routing.Conditions.OPEN);
            t.teamX=next.x();
            t.teamY=next.y();
            t.teamZ=next.z();
            t.routeStatus=routes.status(routeId(t));
            return t.routeStatus==Routing.Status.ARRIVED;
        }
        double dx = x-t.teamX, dz = z-t.teamZ, d = Math.hypot(dx,dz);
        t.teamX = d <= speed ? x : t.teamX + dx*speed/d;
        t.teamZ = d <= speed ? z : t.teamZ + dz*speed/d;
        t.teamY = feet(t.teamX,t.teamY,t.teamZ);
        return d <= speed;
    }

    private boolean advance(Trip t, BattleMap map, boolean bridge, long now, Consumer<String> message) {
        Wound w = t.pickups.isEmpty() ? null : roster.get(t.pickups.getFirst());
        if (w == null && t.leg != Leg.RETURN && t.leg != Leg.UNLOAD) {
            if (!walk(t,t.x,t.y,t.z,.2)) return false;
            t.leg = Leg.RETURN;
        }
        switch (t.leg) {
            case OUT -> {
                if (navigation==null?drive(t,map,bridge,false):travel(t,map,bridge,false,message)) t.leg = Leg.FETCH;
            }
            case FETCH -> {
                if (!walk(t,w.x,w.y,w.z,.2)) return false;
                if (w.phase == Phase.BLEEDING) {
                    if (w.player == null && w.helper != -t.id && (w.helper == 0 || w.approachUntil>0 || w.ready > now+60)) {
                        w.helper = -t.id;
                        w.approachUntil=0;
                        w.ready = now + 60;
                    }
                    return false;
                }
                w.phase = Phase.CARRIED;
                t.leg = Leg.CARRY;
            }
            case CARRY -> {
                if (walk(t,t.x,t.y,t.z,.125)) t.leg = Leg.LOAD;
                w.x = t.teamX;
                w.y = t.teamY;
                w.z = t.teamZ;
            }
            case LOAD -> {
                if (++t.work < 120) return false;
                t.work = 0;
                w.phase = Phase.RIDING;
                t.aboard.add(t.pickups.removeFirst());
                t.leg = t.pickups.isEmpty() ? Leg.RETURN : Leg.FETCH;
                message.accept("✚ №" + w.id + " погружен в санитарную повозку " + t.id);
            }
            case RETURN -> {
                if (navigation==null?drive(t,map,bridge,true):travel(t,map,bridge,true,message)) t.leg = Leg.UNLOAD;
                for (long id : t.aboard) {
                    Wound passenger = roster.get(id);
                    passenger.x = t.x;
                    passenger.y = t.y;
                    passenger.z = t.z;
                }
            }
            case UNLOAD -> {
                if (t.aboard.isEmpty()) return walk(t,t.x,t.y,t.z,.225);
                var p = roster.get(t.aboard.getFirst());
                var ward = t.toField?field.site():map.point("hospital");
                if(t.work<60) {
                    boolean arrived=walk(t,ward.x()+.5,ward.y(),ward.z()+.5,.225);
                    if(navigation!=null && (t.routeStatus==Routing.Status.NO_PATH
                            || t.routeStatus==Routing.Status.CALCULATING))return false;
                    p.x=t.teamX;
                    p.y=t.teamY;
                    p.z=t.teamZ;
                    if(!arrived) {
                        t.work=1;
                        return false;
                    }
                    t.work=60;
                    return false;
                }
                if(!walk(t,t.x,t.y,t.z,.225))return false;
                t.work = 0;
                p.phase = Phase.QUEUED;
                p.atField=t.toField;
                p.cart = 0;
                t.aboard.removeFirst();
                t.teamX = t.x;
                t.teamY = t.y;
                t.teamZ = t.z;
                message.accept("✚ №" + p.id + " доставлен к приёмному покою");
                return t.aboard.isEmpty();
            }
        }
        return false;
    }

    public void validate(BattleMap map, Army army, long now) {
        require(field==null?!preferField:field.store>0 && inside(map,field.x,field.z));
        require(nextAttempt>=0 && trips.size() <= FLEET && lost >= 0 && saved >= 0 && (long)lost+roster.size() <= army.losses(true));
        require(!smithDischarged || hasSmith() && saved>0);
        if(hasSmith()) {
            var fighter=army.fighter(smith);
            boolean serving=fighter!=null && fighter.human && fighter.role.equals("infantry");
            require(map.id().equals("long") && (army.wasIssued(smith) || serving));
            if(serving || army.veterans().contains(smith))require(smithDischarged);
            else if(!roster.containsKey(smith))require(lost>0);
        }
        Set<Integer> carts = new HashSet<>(), beds = new HashSet<>();
        Set<Long> assigned = new HashSet<>(), helpers = new HashSet<>(), crew = new HashSet<>();
        Set<String> players = new HashSet<>();
        for (var t : trips) {
            require(!t.toField || field!=null);
            require(!t.transfer || t.aboard.size()+t.pickups.size()<=1);
            require(t.crew!=null && (t.crew.isEmpty() || t.crew.size()==3));
            for(int i=0;i<t.crew.size();i++) {
                var id=t.crew.get(i);
                require(id!=null && crew.add(id) && army.staff(id,i==0?"ambulance_driver":"stretcher"));
            }
            require(t.id >= 1 && t.id <= FLEET && carts.add(t.id) && t.leg != null && t.routeStatus!=null
                    && t.work >= 0 && t.work < 120 && Float.isFinite(t.yaw)
                    && t.stop >= 0 && t.stop < map.length() && inside(map,t.x,t.z) && inside(map,t.teamX,t.teamZ)
                    && height(t.y) && height(t.teamY)
                    && t.aboard.size()+t.pickups.size() <= CAPACITY);
            for (long id : t.aboard) {
                var w = roster.get(id);
                require(!t.transfer || w!=null && w.transferred);
                require(assigned.add(id) && w != null && w.cart == t.id && w.phase == Phase.RIDING);
            }
            for (long id : t.pickups) {
                var w = roster.get(id);
                require(!t.transfer || w!=null && w.transferred);
                require(assigned.add(id) && w != null && w.cart == t.id
                        && (w.phase == Phase.BLEEDING || w.phase == Phase.STABLE || w.phase == Phase.CARRIED));
                boolean carrying = (t.leg == Leg.CARRY || t.leg == Leg.LOAD) && t.pickups.getFirst() == id;
                require((w.phase == Phase.CARRIED) == carrying);
            }
            if (t.leg == Leg.RETURN || t.leg == Leg.UNLOAD) require(t.pickups.isEmpty());
        }
        for (var w : roster.values()) {
            require(w == roster.get(w.id) && army.wasIssued(w.id) && w.squad > 0 && w.squad != w.id
                    && !army.veterans().contains(w.id)
                    && w.veteran!=null && w.veteran.id()==w.id
                    && w.arrows >= 0 && w.arrows <= 24 && inside(map,w.x,w.z) && height(w.y) && w.phase != null
                    && w.attempt>=0 && w.attempt<=nextAttempt
                    && (w.cart != 0) == (assigned.contains(w.id) || withdrawalCart(w.cart))
                    && (!withdrawalCart(w.cart) || w.phase==Phase.STABLE || w.phase==Phase.CARRIED || w.phase==Phase.RIDING)
                    && w.deadline > now);
            w.veteran.validate();
            int limit = switch (w.phase) {
                case BLEEDING -> MedicalStation.DOWN_TICKS;
                case IN_BED -> MedicalStation.TREATMENT_TICKS;
                default -> MedicalStation.EVACUATION_TICKS;
            };
            require(w.deadline <= now+limit);
            if (w.phase == Phase.RIDING || w.phase == Phase.CARRIED) require(w.cart > 0);
            if(w.atField)require(field!=null && (w.phase==Phase.IN_BED || w.phase==Phase.QUEUED));
            if (w.phase == Phase.IN_BED) require((w.atField?w.bed>=BEDS && w.bed<BEDS+2:w.bed >= 0 && w.bed < BEDS)
                    && beds.add(w.bed));
            else require(w.bed == -1);
            if (w.helper != 0 || w.player != null) {
                require(w.phase == Phase.BLEEDING);
                if(w.approachUntil>0)require(w.ready==0 && w.helper>0 && w.approachUntil>now && w.approachUntil<=now+160);
                else require(w.ready>0 && w.ready<=now+100);
                if (w.player != null) require(w.helper == 0 && w.attempt>0 && !w.player.isBlank() && w.player.length() <= 128 && players.add(w.player));
                else require(helpers.add(w.helper) && (w.helper > 0 || w.helper == -w.cart));
            } else require(w.ready==0 && w.approachUntil==0);
        }
    }

    private static boolean inside(BattleMap map, double x, double z) {
        return x >= 0 && x < map.width() && z >= 0 && z < map.length();
    }
    private static boolean height(double y) { return y>0 && y<320; }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Повреждён реестр санитарных рейсов");
    }
}

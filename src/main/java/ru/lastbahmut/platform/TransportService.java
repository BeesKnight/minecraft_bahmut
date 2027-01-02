package ru.lastbahmut.platform;

import ru.lastbahmut.transport.TripText;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import ru.lastbahmut.transport.WagonRoute;
import ru.lastbahmut.transport.PassengerSeats.Control;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.ClipContext;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.TransportView;
import ru.lastbahmut.api.TransportView.Option;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.maps.CityCourtyard;
import ru.lastbahmut.platform.map.CityPassage;
import ru.lastbahmut.transport.PassengerRoad;
import ru.lastbahmut.transport.PassengerTrip;
import ru.lastbahmut.transport.PassengerTrip.Result;
import ru.lastbahmut.transport.PassengerTrip.Stop;
import ru.lastbahmut.transport.PassengerTrip.Vehicle;

/** Persist the itinerary and soldier identities, never transient Minecraft mounts or displays. */
final class TransportService {
    private static TripText language(ServerPlayer p) {
        return TripText.forLanguage(p.isFakePlayer() ? "ru_ru" : p.clientInformation().language());
    }

    private static String text(ServerPlayer p,String key,Object... values) {
        return language(p).text(key,values);
    }

    private final Map<String,PassengerTrip> rides=new LinkedHashMap<>();
    private final transient WagonModels models=new WagonModels();
    private final transient Map<String,Entity> seats=new HashMap<>();
    private transient WagonRoute terrain;
    private long serial;
    WagonRoute terrain() {return terrain;}
    void terrain(WagonRoute provider) {terrain=provider;}
    private PassengerTrip ride(String id) {
        UUID player=UUID.fromString(id);
        for(var r:rides.values())if(r.seats().slot(player)>=0)return r;
        return null;
    }
    /** A reserved seat can outlive its projection and a pending route has no ETA. */
    boolean reserved(UUID id) {
        return rides.values().stream().anyMatch(r->r.seats().contains(id));
    }
    /** A reservation on another vehicle can never stand in for the missing stretcher. */
    boolean medicalPair(UUID bearer,UUID patient) {
        var r=ride(bearer.toString());
        return r!=null && r.seats().pair(bearer,patient);
    }

    private static Match.Member member(Match m,String id) {
        var member=m.s.team.get(id);
        return member!=null?member:m.s.departed.get(id);
    }

    private static int deadline(Match m,PassengerTrip r) {
        if(!r.ambulance())return 0;
        var patient=member(m,r.seats().patient().toString());
        if(patient==null || !Medics.Injury.carrying(patient,m.s.team))return 0;
        var care=patient.injury.care;
        return care.partner()==null && r.seats().riders().getFirst().toString().equals(care.lead())?patient.down:0;
    }
    private final CityCourtyard.Gate cityGate=new CityCourtyard.Gate();

    boolean cityGateOpen() {return cityGate.open();}

    private static boolean eligible(Match m,ServerPlayer p) {
        var me=m.s.team.get(Match.id(p));
        boolean test=p.isFakePlayer()
                && p.serverLevel().getServer() instanceof net.minecraft.gametest.framework.GameTestServer;
        return m.active() && m.campaign!=null && "long".equals(m.map.id()) && me!=null
                && !me.needsRestore && me.down<=0 && me.respawn<=0 && p.isAlive() && !p.isSpectator()
                && !p.isSleeping()
                && (test || Participants.enrolled(p) && p.serverLevel().dimension().equals(MatchServer.FRONT));
    }
    private static List<Vehicle> vehicles(Match m) {
        var result=m.campaign.passengerVehicles();
        var works=m.s.works.passengerVehicle();
        if(works!=null)result.add(works);
        return result;
    }
    private record Trip(String action,String title,Stop stop,PassengerRoad.Route route,List<Long> guards,
                        String note,String blocked,String condition) {
        Trip(String action,String title,Stop stop,PassengerRoad.Route route,List<Long> guards,String note,String blocked) {
            this(action,title,stop,route,guards,note,blocked,"-");
        }
        Option option(ServerPlayer p,String block) {
            String reason=!blocked.isEmpty()?blocked:route==null?text(p,"cut"):
                    route.metres()<12?text(p,"here"):"";
            String detail=reason.isEmpty()?text(p,"time",route.metres(),Board.time(route.seconds()*20L))
                    +(route.ford()?" · "+text(p,"ford"):"")+(route.delay()>0?" · "+text(p,"storm",Math.ceilDiv(route.delay(),20)):""):reason;
            // The casualty countdown ticks every second. Only a change of risk, beds or route needs a new choice.
            String terms=route==null?"":i(stop.x())+"/"+i(stop.z())+"/"+
                    (route.ford()?"ford":"road")+"/"+(route.delay()>0?"snow":"clear")+"/"+guards.hashCode()+"/"+condition
                    +"/"+route.revision()+"/"+route.fingerprint()+"/"+i(p.getX())+"/"+i(p.getY())+"/"+i(p.getZ());
            return new Option(action,title,note.isEmpty()?detail:detail+" · "+note,block.isEmpty() && reason.isEmpty(),
                    i(p.getX()),i(p.getZ()),i(stop.x()),i(stop.z()),terms);
        }
    }

    private static boolean preparing(Campaign c) {
        // A departure ordered in the same frame as the solo signal moves only on the next tick.
        return c.preparationLeft()>0 && !c.startsNextTick();
    }
    private static PassengerRoad roads(Match m,ServerPlayer p,List<Campaign.Unit> units) {
        var c=m.campaign;
        var flags=c.objectives();
        return new PassengerRoad(m.map,p.getX(),p.getZ(),c.bridgeOpen(),preparing(c),slot->{
            var at=flags.get(slot);
            return c.friendlyAt(at.x(),at.z()) && c.roadSafe(at.x(),at.z());
        },slot->flags.get(slot).owner().equals("neutral") && flags.get(slot).progress()==0,m.time(),
                PassengerRoad.avoid(units),m.s.transport.terrain);
    }
    private static boolean safeRoad(Match m,double x,double z) {
        if(!(x>0 && z>0 && x<m.map.width() && z<m.map.length()))return false;
        var c=m.campaign;
        if(!c.roadSafe(x,z) || c.preparationLeft()>0 && z+2>=Grid.depth(m.map.length()))return false;
        if(c.friendlyAt(i(x),i(z)))return true;
        int slot=Grid.slot(i(x),i(z),m.map);
        if(slot<3 || slot>=6 || z>m.map.flags().get(slot).z()-49 || c.preparationLeft()>0)return false;
        var previous=m.map.flags().get(slot-3);
        if(!c.friendlyAt(previous.x(),previous.z()))return false;
        var at=c.objectives().get(slot);
        return at.owner().equals("neutral") && at.progress()==0;
    }
    private static List<Trip> trips(Match m,ServerPlayer player,Medics.Ambulance ambulance) {
        var c=m.campaign;
        var id=Match.id(player);
        var units=c.units();
        var road=roads(m,player,units);
        var options=new ArrayList<Trip>();
        if(ambulance!=null) {
            for(var ward:ambulance.wards()) {
                boolean city=ward.id().equals("cityHospital"), raised=m.s.transport.cityGateOpen();
                var stop=city?road.hospitalStop(raised):ward.id().equals("field")?
                        new Stop(ward.x()+.5,ward.z()+.5):road.wardStop(ward.x(),ward.z());
                var route=city?road.hospitalRoute(raised):road.route(stop);
                String method=city?(raised?" gate":" court"):"";
                String name=city?(raised?text(player,"city_gate"):text(player,"city_court")):text(player,"ward."+ward.id().toLowerCase(java.util.Locale.ROOT));
                boolean risk=route!=null && route.atRisk(ambulance.remaining());
                String blocked=ward.free()<=0?text(player,"no_beds"):ward.blocked();
                options.add(new Trip("ride aid "+ward.id()+" "+ambulance.patient()+method,name,stop,route,List.of(),
                        text(player,"beds",ward.free(),ambulance.name(),Board.time(ambulance.remaining()))+
                                (risk?" · "+text(player,"risk"):""),
                        blocked.isEmpty() && route==null && road.pending()
                                ?text(player,"calculating"):blocked,ward.free()+"/"+(risk?"late":"ok")));
            }
            options.sort(Comparator.comparingInt(t->t.route==null || !t.blocked.isEmpty()?Integer.MAX_VALUE:t.route.ticks()));
            return options;
        }
        var operation=c.operation(id);
        int target=operation==null || operation.target()==null?-1:operation.target().index();
        var squads=c.assignments(id);
        var home=PassengerTrip.destination(m.map,0,0,false,true);
        for(var squad:squads) {
            if(c.solo()!=null && c.solo().escort()==squad.id())continue;
            boolean follows="follow".equals(squad.action());
            var guards=follows?guards(m,player,units,squad.id()):List.<Long>of();
            int index=road.front(guards.isEmpty()?squad:null,target);
            long wounded=c.rescue().patients().stream().filter(t->t.squad()==squad.id()).count();
            String seats=follows?text(player,"squad",guards.size(),wounded):text(player,"squad_alone");
            String reason=follows && guards.isEmpty()?text(player,"gather"):"";
            if(index>=0 || preparing(c) || road.pending()) {
                var stop=road.stop(index);
                var route = road.pending() ? null : road.route(stop);
                String name = index < 0 && !preparing(c) ? text(player,"coach") : title(player,index);
                options.add(new Trip("ride squad "+squad.id()+" "+index,"№"+squad.id()+" · "+name,
                        stop,route,guards,seats,reason.isEmpty() && road.pending() ? text(player,"calculating") : reason));
            }
            if(follows && !guards.isEmpty())options.add(new Trip("ride return "+squad.id(),
                    text(player,"return",squad.id()),home,road.route(home),guards,seats,
                    road.pending() ? text(player,"calculating") : reason));
        }
        var escort=c.solo()==null?List.<Long>of():guards(m,player,units,c.solo().escort());
        int index=road.front(null,target);
        if (index < 0 && road.pending()) {
            options.add(new Trip("ride front",text(player,"coach"),home,null,List.of(),"",text(player,"calculating")));
        } else if(index>=0 || preparing(c)) {
            var stop=road.stop(index);
            options.add(new Trip("ride front "+index,title(player,index),stop,road.route(stop),escort,
                    escort.isEmpty()?text(player,"alone"):text(player,"escort",escort.size()),
                    road.pending() ? text(player,"calculating") : ""));
        }
        options.add(new Trip("ride home",text(player,"home"),home,road.route(home),escort,"",
                road.pending() ? text(player,"calculating") : ""));
        return options;
    }

    private static String title(ServerPlayer player,int index) {
        return language(player).destination(index);
    }
    private static List<Long> guards(Match m,ServerPlayer player,List<Campaign.Unit> units,long squad) {
        if(m.campaign.assignments(Match.id(player)).stream().noneMatch(a->a.id()==squad && "follow".equals(a.action())))
            return List.of();
        return units.stream().filter(u->u.human() && u.squad()==squad && u.health()>0 && !m.s.transport.embarked(u.id())
                && !m.campaign.rescue().wounded(u.id()) && Math.hypot(u.x()-player.getX(),u.z()-player.getZ())<=24)
                .limit(6).map(Campaign.Unit::id).toList();
    }
    private static String restriction(Match m,ServerPlayer p,Medics.Ambulance ambulance) {
        if(m.s.paused)return text(p,"paused");
        if(m.s.stalled || p.isUsingItem() || p.containerMenu!=p.inventoryMenu
                || !p.inventoryMenu.getCarried().isEmpty())return text(p,"unavailable");
        if(p.isPassenger())return text(p,"leave");
        if(p.hurtTime>0 || p.getLastHurtByMob()!=null && p.tickCount-p.getLastHurtByMobTimestamp()<100)
            return text(p,"combat");
        String id=Match.id(p);
        if(ambulance==null && Medics.busy(m,id))return text(p,"aid");
        if(!safeRoad(m,p.getX(),p.getZ()))return text(p,"unsafe");
        var nav=m.campaign.navigation();
        int deck=nav.floor(p.getX(),p.getY(),p.getZ());
        if(deck<=0 || Math.abs(p.getY()-deck)>.8 || PassengerTrip.crossing(m.map,p.getX(),p.getZ())
                || p.isInWater() || !nav.fits(p.getX(),deck,p.getZ(),.30,2))
            return text(p,"flat");
        return "";
    }
    private static int i(double value){return (int)Math.floor(value);}
    private static double distance(ServerPlayer p,Vehicle v){return Math.hypot(p.getX()-v.x(),p.getZ()-v.z());}
    /** Both the walking connection and the sight line must be open on the same deck. */
    private static boolean approach(Match m,ServerPlayer p,double x,double y,double z) {
        var nav=m.campaign.navigation();
        int from=nav.floor(p.getX(),p.getY(),p.getZ());
        int to=nav.floor(x,y,z);
        if(from<=0 || to<=0 || Math.abs(to-y)>.51 || Math.abs(from-p.getY())>.8
                || !nav.clear(p.getX(),from,p.getZ(),x,to,z,.30,2)
                || !p.serverLevel().hasChunkAt(BlockPos.containing(x,y,z)))return false;
        var sight=new ClipContext(p.getEyePosition(),new Vec3(x,y+1.25,z),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p);
        return p.serverLevel().clip(sight).getType()==HitResult.Type.MISS;
    }
    private String boarding(Match m,ServerPlayer p,Vehicle v) {
        if(rides.values().stream().anyMatch(r->r.vehicle()==v.id()))return text(p,"taken");
        if(PassengerTrip.crossing(m.map,v.x(),v.z()))return text(p,"crossing");
        if(distance(p,v)>9 || Math.abs(p.getY()-v.y())>2)return text(p,"near");
        if(!safeRoad(m,v.x(),v.z()))return text(p,"closed");
        if(!approach(m,p,v.x(),v.y(),v.z()))return text(p,"obstacle");
        return "";
    }
    private static boolean near(Match m,ServerPlayer p,PassengerTrip r) {
        return r.vehicle()==0 && r.canBoard()
                && p.distanceToSqr(r.x(),r.y(),r.z())<=25
                && !PassengerTrip.crossing(m.map,r.x(),r.z()) && safeRoad(m,r.x(),r.z())
                && approach(m,p,r.x(),r.y(),r.z());
    }

    private static boolean stopAllowed(Match m,PassengerTrip r) {
        return !PassengerTrip.crossing(m.map,r.x(),r.z()) && safeRoad(m,r.x(),r.z())
                && m.campaign.navigation().fits(r.x(),r.y(),r.z(),.975,3);
    }

    private static List<Option> controls(Match m,ServerPlayer p,PassengerTrip r,Option exit) {
        var seats=r.seats();
        var result=new ArrayList<Option>();
        result.add(exit);
        if(r.vehicle()!=0 || r.ambulance() || r.leaving() || seats.leaving(p.getUUID()) || m.s.paused)return result;
        boolean safe=stopAllowed(m,r);
        for(var action:Control.values()) {
            if(!seats.allows(p.getUUID(),action,m.time(),r.stopped(m.time()),safe))continue;
            String title=switch(action) {
                case TAKE -> text(p,"take");
                case STOP -> text(p,"stop");
                case WALK -> text(p,"walk");
                case TROT -> text(p,"trot");
                case LEFT -> text(p,"left");
                case RIGHT -> text(p,"right");
                case RELEASE -> text(p,"release");
                case AUTO -> text(p,"auto");
            };
            result.add(new Option("ride drive "+r.id()+" "+action.name(),title,language(p).title(r),true,
                    i(r.x()),i(r.z()),i(r.destination().x()),i(r.destination().z()),Long.toString(seats.revision())));
        }
        return result;
    }

    static TransportView view(Match m,ServerPlayer p) {
        if(!eligible(m,p))return TransportView.NONE;
        var service=m.s.transport;
        String id=Match.id(p);
        var r=service.ride(id);
        if(r!=null) {
            var end=r.destination();
            boolean leaving=r.leaving() || r.seats().leaving(p.getUUID());
            boolean driving = p.getUUID().equals(r.seats().driver())
                    && (!r.stopped(m.time()) || !stopAllowed(m,r));
            var exit=new Option("ride leave",text(p,"down"),leaving?text(p,"waiting"):
                    driving?text(p,"stop_first"):text(p,"shoulder"),
                    !driving && !leaving && !m.s.paused,i(r.x()),i(r.z()),i(end.x()),i(end.z()),Long.toString(r.id()));
            String status=r.seconds(m.time())>=0 && r.slowed(m.time()) && !r.leaving()?text(p,"pass"):
                    text(p,r.status(m.map,m.campaign.bridgeOpen()));
            if(r.ambulance()) {
                int remaining=deadline(m,r);
                status+=" · "+text(p,"deadline",Board.time(remaining));
                if(r.seconds(m.time())<0 || r.remainingTicks(m.time())>=remaining)
                    status+=" · "+text(p,"risk");
            }
            return new TransportView(true,true,language(p).title(r),status,
                    i(r.x()),i(r.z()),i(end.x()),i(end.z()),r.remaining(),r.seconds(m.time()),r.guards().size(),controls(m,p,r,exit));
        }
        var ambulance=Medics.ambulance(m,p);
        String block=restriction(m,p,ambulance);
        List<Option> options=new ArrayList<>();
        var choices=trips(m,p,ambulance);
        for(var choice:choices)options.add(choice.option(p,block));
        if(ambulance==null)for(var ride:service.rides.values())if(near(m,p,ride)) {
            var end=ride.destination();
            options.add(new Option("ride join "+ride.id(),language(p).title(ride),text(p,"seats",ride.freeSeats()),
                    block.isEmpty(),i(ride.x()),i(ride.z()),i(end.x()),i(end.z()),Long.toString(ride.seats().revision())));
        }
        if(ambulance==null)vehicles(m).stream().filter(v->distance(p,v)<=96).sorted(Comparator.comparingDouble(v->distance(p,v)))
                .limit(4).forEach(v->{
                    int d=(int)Math.ceil(distance(p,v));
                    String reason=service.boarding(m,p,v);
                    options.add(new Option("ride board "+v.id(),v.title()+" · "+text(p,"metres",d),
                            v.status()+" → "+i(v.endX())+" "+i(v.endZ())+" · "+text(p,"seat")+(reason.isEmpty()?"":" · "+reason),
                            block.isEmpty() && reason.isEmpty(),
                            i(v.x()),i(v.z()),i(v.endX()),i(v.endZ()),i(v.endX())+"/"+i(v.endZ())+"/"+v.boxes()+"/"+Double.hashCode(v.speed())+"/"+i(v.y())));
                });
        String hint=ambulance==null?text(p,"call"):text(p,"medical");
        return new TransportView(true,false,text(p,"wagons"),block.isEmpty()?hint:block,
                i(p.getX()),i(p.getZ()),0,0,0,0,choices.isEmpty()?0:choices.getFirst().guards.size(),options);
    }

    static String command(ServerLevel level,ServerPlayer p,Match m,String[] args) {
        if(p.serverLevel()!=level || !eligible(m,p) || m.s.paused || m.s.stalled || args.length<2
                || !"ride".equals(args[0]))
            return text(p,"unavailable");
        var s=m.s.transport;
        String id=Match.id(p);
        var current=s.ride(id);
        if (current != null && current.seats().driver() != null
                && current.seats().driver().equals(p.getUUID()) && args[1].equals("leave")
                && (!current.stopped(m.time()) || !stopAllowed(m,current))) return text(p, "stop_first");
        boolean booking=args[args.length-1].startsWith("@");
        long shown=-1;
        if(booking) {
            String request=String.join(" ",args);
            var options = view(m,p).options();
            var offer=options.stream().filter(o->o.booking().equals(request)).findFirst().orElse(null);
            if (offer == null) {
                String action = String.join(" ", java.util.Arrays.copyOf(args, args.length-1));
                var pending = options.stream().filter(o -> o.action().equals(action) && !o.enabled())
                        .findFirst().orElse(null);
                return pending == null ? text(p,"changed") : pending.detail();
            }
            if(!offer.enabled())return offer.detail();
            if(args[1].equals("drive") || args[1].equals("join"))shown=Long.parseLong(offer.terms());
            args=java.util.Arrays.copyOf(args,args.length-1);
        }
        if(args[1].equals("leave") && args.length==2) {
            if(current==null)return text(p,"ground");
            current.seats().requestExit(p.getUUID());
            if(PassengerTrip.crossing(m.map,current.x(),current.z()))return text(p,"bank");
            s.release(level,p,m);
            return s.aboard(p)?text(p,"wait"):text(p,"exit");
        }
        if(args[1].equals("drive") && booking && args.length==4 && current!=null && mounted(p)
                && p.getVehicle()==s.seats.get(id) && !p.isUsingItem()) {
            // The booking matched a server-produced action above, including the trip ID and seat revision.
            return current.seats().control(p.getUUID(),shown,Control.valueOf(args[3]),m.time(),
                    current.stopped(m.time()),stopAllowed(m,current))?text(p,"accepted"):text(p,"no_reins");
        }
        if(s.reserved(p.getUUID()))return text(p,"get_off");
        var ambulance=Medics.ambulance(m,p);
        var restriction=restriction(m,p,ambulance);
        if(!restriction.isEmpty())return restriction;
        PassengerTrip r;
        long key=-8_000_000L-s.serial;
        boolean join=args[1].equals("join");
        if(join && booking && args.length==3 && ambulance==null) {
            r=s.rides.get(args[2]);
            if(r==null || !near(m,p,r))return text(p,"no_boarding");
        } else if(args[1].equals("board") && args.length==3 && ambulance==null) {
            long vehicle;
            try {vehicle=Long.parseLong(args[2]);}
            catch(NumberFormatException ex) {return text(p,"unknown");}
            var live=vehicles(m).stream().filter(v->v.id()==vehicle && distance(p,v)<=96).findFirst().orElse(null);
            if(live==null)return text(p,"gone");
            var reason=s.boarding(m,p,live);
            if(!reason.isEmpty())return reason;
            r=PassengerTrip.board(live,List.of(),key);
        } else {
            String action=String.join(" ",args);
            var d=trips(m,p,ambulance).stream().filter(t->t.action.equals(action)
                    || action.equals("ride front") && t.action.startsWith("ride front ")).findFirst().orElse(null);
            if(d==null)return text(p,"check_stop");
            var option=d.option(p,"");
            if(!option.enabled())return option.detail();
            r=PassengerTrip.scheduled(m.map,m.campaign.navigation(),p.getX(),p.getZ(),d.route,d.title,d.guards,key);
            if(r!=null)r.service(d.action);
        }
        if(r==null)return text(p,"space");
        var bench=r.bench();
        if(!approach(m,p,r.x(),r.y(),r.z()) || !safeRoad(m,r.x(),r.z()) || !safeRoad(m,bench.x(),bench.z())
                || !passable(level,m,r.x(),r.y(),r.z()) || !passable(level,m,bench.x(),r.y(),bench.z()))
            return text(p,"clearance");
        var patient=ambulance==null?null:UUID.fromString(ambulance.patient());
        if (r.freeSeats() == 0) return text(p,"taken");
        if(patient!=null && s.reserved(patient))return text(p,"taken");
        long expected=join?shown:0;
        if(expected!=r.seats().revision())return text(p,"seat_lost");
        if(!r.seats().reserve(p.getUUID(),patient,expected,
                slot->s.mount(level,p,r,m,slot,patient!=null)))return text(p,"no_seat");
        p.stopUsingItem();
        if(join)return text(p,"moving",language(p).title(r));
        s.serial++;
        s.rides.put(Long.toString(key),r);
        if(ambulance!=null)Medics.anchorStretcher(m,p);
        for(long guard:r.guards())m.campaign.seated(guard,r.x(),r.z(),m.actors.suspend(guard));
        return text(p,"with_escort",language(p).title(r),r.guards().size());
    }

    boolean aboard(ServerPlayer player){return ride(Match.id(player))!=null;}
    int rideSeconds(String id,long tick) {
        var ride=ride(id);
        return ride==null?-1:ride.leaving()?0:ride.seconds(tick);
    }
    static boolean mounted(ServerPlayer p){return p.getVehicle()!=null && p.getVehicle().getTags().contains("lb.passenger");}
    boolean embarked(long id) {return rides.values().stream().anyMatch(r->r.guards().contains(id));}
    List<Campaign.Presence> presence(Match m) {
        var live=m.actors.presence();
        if(rides.isEmpty()){m.campaign.passengerRoster(null);return live;}
        var seated=new HashSet<Long>();
        for(var r:rides.values())r.retainGuards(id->{
            var guard=m.campaign.seated(id,r.x(),r.z(),-1);
            if(guard==null)return false;
            seated.add(id);
            live.add(guard);
            return true;
        });
        m.campaign.passengerRoster(seated);
        return live;
    }
    void update(ServerLevel level,Match m,List<ServerPlayer> players) {
        if(!cityGateOpen() && "long".equals(m.map.id()) && !m.s.paused && m.campaign.preparationLeft()==0) {
            for(var p:players) {
                if(!CityCourtyard.onPad(p.getX(),p.getY(),p.getZ()))continue;
                if(cityGate.step(p.getX(),p.getY(),p.getZ(),eligible(m,p) && !aboard(p) && !p.isPassenger(),
                        ()->CityPassage.raise(level,p.blockPosition()))) {
                    m.campaign.navigation().cityGate(true);
                    m.note("Открыты ворота городского госпиталя. Носилки можно подвозить с востока.");
                    p.displayClientMessage(Component.translatable("lastbahmut.02.transport.gate"),true);
                    m.setDirty();
                    break;
                }
            }
        }
        if(rides.isEmpty() || players.isEmpty() || m.s.paused)return;
        var wagons=vehicles(m);
        var online=new HashMap<UUID,ServerPlayer>();
        for(var p:players)online.put(p.getUUID(),p);
        var occupied=new HashSet<Stop>();
        for(var r:List.copyOf(rides.values())) {
            boolean projected=false;
            for(var rider:r.seats().riders()) {
                var player=online.get(rider);
                if(player==null)continue;
                projected=true;
                var seat=seats.get(rider.toString());
                if (!eligible(m,player)) r.seats().requestExit(rider);
                else if (seat != null && seat.isAlive() && player.getVehicle() != seat) {
                    if (rider.equals(r.seats().driver()) && !r.stopped(m.time())) mount(level, player, r, m);
                    else r.seats().requestExit(rider);
                }
            }
            if (r.ambulance()) {
                String bearer=r.seats().riders().getFirst().toString();
                int remaining=deadline(m,r);
                boolean expired=r.seats().bearerExpired(projected,remaining);
                if (!projected) {
                    // Neither the stretcher nor the coach moves without its bearer.
                    if (expired) {
                        cancelOnResume(m,bearer);
                        m.checkpoint();
                    }
                    continue;
                }
                if (expired) r.leave();
            }
            // The timetable belongs to a physical vehicle. Advance it once, even with four riders.
            var live=wagons.stream().filter(v->v.id()==r.vehicle()).findFirst().orElse(null);
            boolean loaded=projected || level.hasChunkAt(BlockPos.containing(r.x(),0,r.z()));
            var driver=r.seats().driver();
            if(driver!=null && !online.containsKey(driver))r.seats().absent(driver);
            var result=r.advance(m.map,m.campaign.navigation(),m.campaign.bridgeOpen(),live,
                    (x,z)->loaded?passable(level,m,x,live==null?r.y():live.y(),z):m.campaign.navigation().free(x,z),
                    (x,z)->safeRoad(m,x,z),m.time(),terrain);
            if(result!=Result.MOVING)r.finish(result);
            for(long guard:r.guards())m.campaign.seated(guard,r.x(),r.z(),-1);
            for(var rider:r.seats().riders()) {
                var p=online.get(rider);
                boolean exit=r.leaving() || r.seats().leaving(rider) && !PassengerTrip.crossing(m.map,r.x(),r.z());
                if(p!=null && !exit && !mount(level,p,r,m)) {
                    r.seats().requestExit(rider);
                    exit=true;
                }
                if(!exit)continue;
                if(!disembark(level,m,r,rider,p,occupied)) {
                    if(p!=null && eligible(m,p) && !mounted(p))mount(level,p,r,m);
                    if(p!=null && m.time()%40==0)
                        p.displayClientMessage(Component.translatable("lastbahmut.02.transport.wait"),true);
                    continue;
                }
                if(result==Result.ARRIVED && r.detour())m.s.chronicle.ford(m.time(),rider.toString(),"прибытие · "+r.title());
                if(p==null)continue;
                String key=switch(result) {
                    case ARRIVED -> "arrived";
                    case BRIDGE -> "bridge";
                    case MISSING -> "missing";
                    case EXIT,MOVING -> "exit";
                    case THREAT -> "threat";
                    default -> "blocked";
                };
                p.displayClientMessage(Component.translatable("lastbahmut.02.transport."+key,language(p).title(r)),true);
            }
        }
    }

    boolean restore(ServerLevel level,ServerPlayer p,Match m) {
        var r=ride(Match.id(p));
        if(r==null || p.serverLevel()!=level || !eligible(m,p))return false;
        if(r.vehicle()!=0 && !r.leaving()) {
            var current=vehicles(m).stream().filter(v->v.id()==r.vehicle()).findFirst().orElse(null);
            var state=r.follow(current);
            if(state!=Result.MOVING)r.finish(state);
        }
        // The rest of the party can be hundreds of blocks away. Restore only this known
        // carriage and its last traversed bank, never the entire route.
        loadAt(level,BlockPos.containing(r.x(),r.y(),r.z()));
        loadAt(level,BlockPos.containing(bench(level,r,slot(r,p),r.ambulance())));
        if(!r.leaving() && !r.seats().leaving(p.getUUID()) && (!r.ambulance() || deadline(m,r)>0)
                && passable(level,m,r.x(),r.y(),r.z()) && safeRoad(m,r.x(),r.z()) && mount(level,p,r,m))
            return true;
        loadAt(level,BlockPos.containing(r.safeX(),r.safeY(),r.safeZ()));
        release(level,p,m);
        return !aboard(p);
    }

    private static void loadAt(ServerLevel level,BlockPos pos) {
        if(!level.hasChunkAt(pos))level.getChunk(pos.getX()>>4,pos.getZ()>>4);
    }

    private static int slot(PassengerTrip r,ServerPlayer p) {
        return p.getUUID().equals(r.seats().driver())?-1:r.seats().slot(p.getUUID());
    }
    private static Vec3 bench(ServerLevel level,PassengerTrip r,int slot,boolean medical) {
        var kind=r.vehicle()!=0?CarriageScene.Kind.FREIGHT:medical?CarriageScene.Kind.MEDICAL:CarriageScene.Kind.PASSENGER;
        return CarriageScene.bench(level,r.x(),r.y(),r.z(),r.yaw(),kind,slot);
    }

    private boolean mount(ServerLevel level,ServerPlayer p,PassengerTrip r,Match m) {
        return mount(level,p,r,m,slot(r,p),r.ambulance());
    }

    private boolean mount(ServerLevel level,ServerPlayer p,PassengerTrip r,Match m,int slot,boolean medical) {
        var bench=bench(level,r,slot,medical);
        if(!level.hasChunkAt(BlockPos.containing(bench)) || !safeRoad(m,bench.x(),bench.z())
                || !level.noCollision(new AABB(
                bench.x()-.31,bench.y()-.60,bench.z()-.31,bench.x()+.31,bench.y()+1.25,bench.z()+.31)))return false;
        String id=Match.id(p);
        Entity seat=seats.get(id);
        if(seat!=null && seat.level()!=level) {
            seat.discard();
            seats.remove(id);
            seat=null;
        }
        boolean fresh=seat==null || !seat.isAlive();
        if(fresh) {
            var stand=CarriageScene.marker(level);
            if(stand==null)return false;
            stand.setInvisible(true);
            stand.addTag("lb.passenger");
            seat=stand;
        }
        seat.moveTo(bench.x(),bench.y(),bench.z(),r.yaw(),0);
        if(fresh && !level.addFreshEntity(seat))return false;
        if(p.getVehicle()!=seat && !p.startRiding(seat,true)){seat.discard();seats.remove(id);return false;}
        seat.positionRider(p);
        seats.put(id,seat);
        p.fallDistance=0;
        return true;
    }

    private static boolean passable(ServerLevel level,Match m,double x,double deck,double z) {
        double y=m.campaign.navigation().floor(x,deck,z);
        if(y<=0 || Math.abs(y-deck)>1)return false;
        return clear(level,x,y,z) && level.noCollision(new AABB(x-.32,y+1,z-.32,x+.32,y+3.4,z+.32));
    }

    private static boolean clear(ServerLevel level,double x,double y,double z) {
        if(!Double.isFinite(y))return false;
        var floor=BlockPos.containing(x,y-.01,z);
        if(!level.hasChunkAt(floor))return false;
        var state=level.getBlockState(floor);
        var shape=state.getCollisionShape(level,floor);
        if(shape.isEmpty() || !state.getFluidState().isEmpty() || !level.getFluidState(floor.above()).isEmpty())return false;
        double top=floor.getY()+shape.max(Direction.Axis.Y);
        return Math.abs(y-top)<=.125 && level.noCollision(new AABB(x-.31,y,z-.31,x+.31,y+2,z+.31));
    }

    void release(ServerLevel level,ServerPlayer p,Match m) {
        var r=ride(Match.id(p));
        if(r!=null && !disembark(level,m,r,p.getUUID(),p,new HashSet<>()))r.seats().requestExit(p.getUUID());
    }

    private boolean disembark(ServerLevel level,Match m,PassengerTrip r,UUID rider,ServerPlayer player,Set<Stop> occupied) {
        var nav=m.campaign.navigation();
        var spots=r.landings(m.map,nav,(x,y,z)->(m.campaign.preparationLeft()<=0 || z+1<Grid.depth(m.map.length()))
                && !occupied.contains(new Stop(x,z)) && clear(level,x,y,z)
                && level.players().stream().noneMatch(other->other!=player && !other.isSpectator()
                        && other.isAlive() && other.distanceToSqr(x,y,z)<.81),(x,z)->safeRoad(m,x,z));
        if(spots.isEmpty())return false;
        var first=spots.getFirst();
        String id=rider.toString();
        if(player==null) {
            var member=m.s.team.get(id);
            if(member==null || member.field==null)return false;
            relocate(member,first.x(),first.y(),first.z());
            Medics.disconnect(m,id,r);
        } else {
            suspend(player);
            player.teleportTo(first.x(),first.y(),first.z());
            player.fallDistance=0;
            Medics.anchorStretcher(m,player);
        }
        occupied.add(first.stop());
        r.seats().remove(rider);
        if(r.occupants()==0) {
            rides.remove(Long.toString(r.id()));
            int n=1;
            for(var guard:r.guards()) {
                var point=spots.get(n++%spots.size());
                m.campaign.seated(guard,point.x(),point.z(),-1);
                occupied.add(point.stop());
            }
        }
        return true;
    }

    private static void relocate(Match.Member member,double x,double y,double z) {
        var f=member.field;
        member.field=new Participants.FieldState(f.items(),f.selected(),f.health(),f.food(),x,y,z,f.yaw(),f.pitch());
        member.needsRestore=true;
    }

    /** Explicit leave or death. An ordinary network interruption uses suspend and preserves the seat. */
    void disconnect(ServerLevel level,ServerPlayer p,Match m) {
        release(level,p,m);
        String id=Match.id(p);
        var r=ride(id);
        Medics.disconnect(m,id,r);
        if(r==null)return;
        suspend(p);
        forget(m,id,r);
        double y=r.safeY();
        if(clear(level,r.safeX(),y,r.safeZ()))p.teleportTo(r.safeX(),y,r.safeZ());
    }

    private void forget(Match m,String id,PassengerTrip r) {
        r.seats().remove(UUID.fromString(id));
        if(r.occupants()>0)return;
        rides.remove(Long.toString(r.id()));
        for(var guard:r.guards())m.campaign.seated(guard,r.safeX(),r.safeZ(),-1);
    }

    /** A planned break discards only the projected seat, including when a player logs out. */
    void suspend(ServerPlayer p) {
        var ride=ride(Match.id(p));
        if(ride!=null)ride.seats().absent(p.getUUID());
        var seat=seats.remove(Match.id(p));
        if(seat==null)return;
        if(p.getVehicle()==seat)p.stopRiding();
        seat.discard();
    }

    /** MatchServer.logout before Participants.capture. This is not a resignation from the team. */
    void logout(ServerPlayer p,Match m) {
        suspend(p);
        if(!m.s.paused && !reserved(p.getUUID()))Medics.disconnect(m,Match.id(p),null);
    }

    void cancelOnResume(Match m,String id) {
        var r=ride(id);
        Medics.disconnect(m,id,r);
        if(r==null)return;
        forget(m,id,r);
        var member=m.s.team.get(id);
        if(member!=null && member.field!=null)
            relocate(member,r.safeX(),r.safeY(),r.safeZ());
    }

    void briefing(Match m,List<String> lines) {
        lines.addAll(TripBriefing.lines(m.campaign,rides,id->member(m,id).name,m.s.works.passengerVehicle()));
    }

    void briefing(Match m,List<String> lines,ServerPlayer recipient) {
        lines.addAll(TripBriefing.lines(m.campaign,rides,id->member(m,id).name,
                m.s.works.passengerVehicle(),language(recipient)));
    }

    void project(ServerLevel level,Match m,List<ServerPlayer> players) {
        if(m.map.id().equals("long"))models.passengers(level,m,players,vehicles(m),rides);
    }
    void clear() {
        seats.values().forEach(Entity::discard);
        seats.clear();
        models.clear();
    }
    void validate(Match m) {
        if(cityGateOpen()) {
            if(m.campaign==null || !m.map.id().equals("long"))throw new IllegalStateException("Нет городских ворот");
            m.campaign.navigation().cityGate(true);
        }
        var assigned=new HashSet<Long>();
        var units=new HashSet<Long>();
        var players=new HashSet<UUID>();
        for(var e:rides.entrySet()) {
            var r=e.getValue();
            if(m.campaign==null || !m.map.id().equals("long") || !e.getKey().equals(Long.toString(r.id()))
                    || r.occupants()==0 || r.id()>-8_000_000L || r.id()<=-8_000_000L-serial
                    || r.vehicle()!=0 && !assigned.add(r.vehicle()))
                throw new IllegalStateException("Дублирование места в повозке");
            r.validate(m.map);
            for(var rider:r.seats().riders())if(!players.add(rider) || !m.s.team.containsKey(rider.toString()))
                throw new IllegalStateException("Дублирование пассажира");
            if(r.ambulance() && (!players.add(r.seats().patient())
                    || member(m,r.seats().patient().toString())==null || !r.leaving() && deadline(m,r)<=0))
                throw new IllegalStateException("Неверная бронь носилок");
            for(var id:r.guards())if(!units.add(id))throw new IllegalStateException("Повторная посадка бойца");
        }
    }
}

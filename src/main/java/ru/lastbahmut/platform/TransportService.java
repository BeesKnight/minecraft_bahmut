package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.TransportView;
import ru.lastbahmut.api.TransportView.Option;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.maps.CityCourtyard;
import ru.lastbahmut.platform.map.CityPassage;
import ru.lastbahmut.solo.WinterGoals;
import ru.lastbahmut.transport.PassengerRoad;
import ru.lastbahmut.transport.PassengerTrip;
import ru.lastbahmut.transport.PassengerTrip.Result;
import ru.lastbahmut.transport.PassengerTrip.Stop;
import ru.lastbahmut.transport.PassengerTrip.Vehicle;

/** Persist the itinerary and soldier identities, never transient Minecraft mounts or displays. */
final class TransportService {
    private final Map<String,PassengerTrip> rides=new LinkedHashMap<>();
    private final transient WagonModels models=new WagonModels();
    private final transient Map<String,Entity> seats=new HashMap<>();
    private long serial;
    private final CityCourtyard.Gate cityGate=new CityCourtyard.Gate();

    boolean cityGateOpen() {return cityGate.open();}

    private static boolean eligible(Match m,ServerPlayer p) {
        var me=m.s.team.get(Match.id(p));
        boolean test=p.isFakePlayer()
                && p.serverLevel().getServer() instanceof net.minecraft.gametest.framework.GameTestServer;
        return m.active() && m.campaign!=null && "long".equals(m.map.id()) && me!=null
                && !me.needsRestore && me.down<=0 && me.respawn<=0 && p.isAlive() && !p.isSpectator()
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
            String reason=!blocked.isEmpty()?blocked:route==null?"Дорога отрезана":
                    route.metres()<12?"Вы уже на месте":"";
            String detail=reason.isEmpty()?route.metres()+" м · ≈ "+Board.time(route.seconds()*20L)
                    +(route.ford()?" · брод":"")+(route.delay()>0?" · метель +"+Math.ceilDiv(route.delay(),20)+" с":""):reason;
            // The casualty countdown ticks every second. Only a change of risk, beds or route needs a new choice.
            String terms=route==null?"":i(stop.x())+"/"+i(stop.z())+"/"+route.seconds()+"/"+
                    (route.ford()?"ford":"road")+"/"+(route.delay()>0?"snow":"clear")+"/"+guards.size()+"/"+condition;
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
                PassengerRoad.avoid(units));
    }
    private static boolean safeRoad(Match m,double x,double z) {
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
                var stop=city?road.hospitalStop(raised):new Stop(ward.x()+.5,ward.z()+.5);
                var route=city?road.hospitalRoute(raised):road.route(stop);
                String method=city?(raised?" gate":" court"):"";
                String name=city?(raised?"Городской · ворота":"Городской · дворы"):ward.title();
                boolean risk=route!=null && route.seconds()*20L>=ambulance.remaining();
                options.add(new Trip("ride aid "+ward.id()+" "+ambulance.patient()+method,name,stop,route,List.of(),
                        "койки "+ward.free()+" · "+ambulance.name()+" "+Board.time(ambulance.remaining())+
                                (risk?" · срок под угрозой":""),ward.blocked(),ward.free()+"/"+(risk?"late":"ok")));
            }
            options.sort(Comparator.comparingInt(t->t.route==null || !t.blocked.isEmpty()?Integer.MAX_VALUE:t.route.seconds()));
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
            String seats=follows?guards.size()+" едут · "+wounded+" ранены":"К отряду · без охранения";
            String reason=follows && guards.isEmpty()?"Соберите отряд в 24 м":"";
            if(index>=0 || preparing(c)) {
                var stop=road.stop(index);
                options.add(new Trip("ride squad "+squad.id()+" "+index,"№"+squad.id()+" · "+title(index),
                        stop,road.route(stop),guards,seats,reason));
            }
            if(follows && !guards.isEmpty())options.add(new Trip("ride return "+squad.id(),
                    "№"+squad.id()+" · в крепость",home,road.route(home),guards,seats,reason));
        }
        var escort=c.solo()==null?List.<Long>of():guards(m,player,units,c.solo().escort());
        int index=road.front(null,target);
        if(index>=0 || preparing(c)) {
            var stop=road.stop(index);
            options.add(new Trip("ride front "+index,title(index),stop,road.route(stop),escort,
                    escort.isEmpty()?"Без охранения":"Охрана "+escort.size(),""));
        }
        options.add(new Trip("ride home","В крепость",home,road.route(home),escort,"",""));
        return options;
    }

    private static String title(int index) {
        return index<0?"К хутору":"К цели · "+WinterGoals.name(index);
    }
    private static List<Long> guards(Match m,ServerPlayer player,List<Campaign.Unit> units,long squad) {
        if(m.campaign.assignments(Match.id(player)).stream().noneMatch(a->a.id()==squad && "follow".equals(a.action())))
            return List.of();
        return units.stream().filter(u->u.human() && u.squad()==squad && u.health()>0 && !m.s.transport.embarked(u.id())
                && !m.campaign.rescue().wounded(u.id()) && Math.hypot(u.x()-player.getX(),u.z()-player.getZ())<=24)
                .map(Campaign.Unit::id).toList();
    }
    private static String restriction(Match m,ServerPlayer p,Medics.Ambulance ambulance) {
        if(m.s.paused)return "Матч на паузе";
        if(p.isPassenger())return "Сначала сойдите";
        if(p.hurtTime>0 || p.getLastHurtByMob()!=null && p.tickCount-p.getLastHurtByMobTimestamp()<100)
            return "Выйдите из боя · 5 с без ударов";
        String id=Match.id(p);
        if(ambulance==null && Medics.busy(m,id))return "Сначала завершите помощь";
        if(!safeRoad(m,p.getX(),p.getZ()))return "Нужна открытая дорога без угрозы";
        if(Math.abs(p.getY()-64)>.8 || PassengerTrip.crossing(m.map,p.getX(),p.getZ())
                || p.isInWater() || !m.campaign.navigation().free(p.getX(),p.getZ()))
            return "Выйдите на ровную дорогу вдали от реки";
        return "";
    }
    private static int i(double value){return (int)Math.floor(value);}
    private static double distance(ServerPlayer p,Vehicle v){return Math.hypot(p.getX()-v.x(),p.getZ()-v.z());}
    private String boarding(Match m,ServerPlayer p,Vehicle v) {
        if(rides.values().stream().anyMatch(r->r.vehicle()==v.id()))return "Место занято";
        if(PassengerTrip.crossing(m.map,v.x(),v.z()))return "Дождитесь выхода с переправы";
        if(distance(p,v)>9)return "Подойдите на 9 м";
        if(!safeRoad(m,v.x(),v.z()))return "Участок закрыт";
        if(!m.campaign.navigation().clear(p.getX(),p.getZ(),v.x(),v.z()))return "Обойдите препятствие";
        return "";
    }
    static TransportView view(Match m,ServerPlayer p) {
        if(!eligible(m,p))return TransportView.NONE;
        var service=m.s.transport;
        String id=Match.id(p);
        var r=service.rides.get(id);
        if(r!=null) {
            var end=r.destination();
            var exit=new Option("ride leave","Сойти",r.leaving()?r.status(m.map,m.campaign.bridgeOpen()):"У ближайшей обочины",
                    !r.leaving() && !m.s.paused,i(r.x()),i(r.z()),i(end.x()),i(end.z()),"");
            String status=r.slowed(m.time()) && !r.leaving()?"Перевал · метель · скорость 50%":
                    r.status(m.map,m.campaign.bridgeOpen());
            return new TransportView(true,true,r.title(),status,
                    i(r.x()),i(r.z()),i(end.x()),i(end.z()),r.remaining(),r.seconds(m.time()),r.guards().size(),List.of(exit));
        }
        var ambulance=Medics.ambulance(m,p);
        String block=restriction(m,p,ambulance);
        List<Option> options=new ArrayList<>();
        var choices=trips(m,p,ambulance);
        for(var choice:choices)options.add(choice.option(p,block));
        if(ambulance==null)vehicles(m).stream().filter(v->distance(p,v)<=96).sorted(Comparator.comparingDouble(v->distance(p,v)))
                .limit(4).forEach(v->{
                    int d=(int)Math.ceil(distance(p,v));
                    String reason=service.boarding(m,p,v);
                    options.add(new Option("ride board "+v.id(),v.title()+" · "+d+" м",
                            v.status()+" → "+i(v.endX())+" "+i(v.endZ())+" · 1 место"+(reason.isEmpty()?"":" · "+reason),
                            block.isEmpty() && reason.isEmpty(),
                            i(v.x()),i(v.z()),i(v.endX()),i(v.endZ()),i(v.endX())+"/"+i(v.endZ())));
                });
        String hint=ambulance==null?"Вызов отсюда · попутки до 9 м":"Санитарный рейс · койка оплачивается по прибытии";
        return new TransportView(true,false,"Повозки",block.isEmpty()?hint:block,
                i(p.getX()),i(p.getZ()),0,0,0,0,choices.isEmpty()?0:choices.getFirst().guards.size(),options);
    }

    static String command(ServerLevel level,ServerPlayer p,Match m,String[] args) {
        if(p.serverLevel()!=level || !eligible(m,p) || m.s.paused || args.length<2)
            return "Поездка недоступна.";
        var s=m.s.transport;
        String id=Match.id(p);
        var current=s.rides.get(id);
        if(args[1].equals("leave") && args.length==2) {
            if(current==null)return "Вы уже на земле.";
            current.leave();
            if(PassengerTrip.crossing(m.map,current.x(),current.z()))return "Сойдём на берегу.";
            s.release(level,p,m);
            return s.aboard(p)?"Нет безопасного выхода. Ожидаем свободную обочину.":"Высадились.";
        }
        if(current!=null)return "Сначала сойдите с повозки.";
        // UI bookings carry the displayed terms. Chat users may also name a route directly.
        if(args[args.length-1].startsWith("@")) {
            String booking=String.join(" ",args);
            var offer=view(m,p).options().stream().filter(o->o.booking().equals(booking)).findFirst().orElse(null);
            if(offer==null)return "Рейс изменился. Проверьте путь, срок и места.";
            if(!offer.enabled())return offer.detail();
            args=java.util.Arrays.copyOf(args,args.length-1);
        }
        var ambulance=Medics.ambulance(m,p);
        var restriction=restriction(m,p,ambulance);
        if(!restriction.isEmpty())return restriction;
        PassengerTrip r;
        long key=-8_000_000L-s.serial;
        if(args[1].equals("board") && args.length==3 && ambulance==null) {
            long vehicle;
            try {vehicle=Long.parseLong(args[2]);}
            catch(NumberFormatException ex) {return "Неизвестный рейс.";}
            var live=vehicles(m).stream().filter(v->v.id()==vehicle && distance(p,v)<=96).findFirst().orElse(null);
            if(live==null)return "Рейса уже нет поблизости.";
            var reason=s.boarding(m,p,live);
            if(!reason.isEmpty())return reason;
            r=PassengerTrip.board(live,List.of(),key);
        } else {
            String action=String.join(" ",args);
            var d=trips(m,p,ambulance).stream().filter(t->t.action.equals(action)
                    || action.equals("ride front") && t.action.startsWith("ride front ")).findFirst().orElse(null);
            if(d==null)return "Рейс изменился. Проверьте остановку и отряд.";
            var option=d.option(p,"");
            if(!option.enabled())return option.detail();
            r=PassengerTrip.scheduled(m.map,m.campaign.navigation(),p.getX(),p.getZ(),d.route,d.title,d.guards,key);
        }
        if(r==null)return "Не хватает места для повозки. Выйдите на широкую дорогу.";
        var bench=r.bench();
        if(!safeRoad(m,r.x(),r.z()) || !safeRoad(m,bench.x(),bench.z())
                || !passable(level,r.x(),r.z()) || !passable(level,bench.x(),bench.z()))
            return "Посадка перекрыта. Нужен ровный участок со свободным проходом.";
        if(!s.mount(level,p,r))return "Сиденье недоступно. Дождитесь остановки или выберите другой рейс.";
        p.stopUsingItem();
        s.serial++;
        s.rides.put(id,r);
        if(ambulance!=null)Medics.anchorStretcher(m,p);
        for(long guard:r.guards())m.campaign.seated(guard,r.x(),r.z(),m.actors.suspend(guard));
        return "В пути · "+r.title()+" · охранение "+r.guards().size();
    }

    boolean aboard(ServerPlayer player){return rides.containsKey(Match.id(player));}
    int rideSeconds(String id,long tick) {
        var ride=rides.get(id);
        return ride==null?-1:ride.leaving()?0:ride.seconds(tick);
    }
    static boolean mounted(ServerPlayer p){return p.getVehicle()!=null && p.getVehicle().getTags().contains("lb.passenger");}
    boolean embarked(long id) {return rides.values().stream().anyMatch(r->r.guards().contains(id));}
    List<Campaign.Presence> presence(Match m) {
        var live=m.actors.presence();
        if(rides.isEmpty()){m.campaign.passengerRoster(null);return live;}
        var seated=new HashSet<Long>();
        for(var r:rides.values())r.guards().removeIf(id->{
            var guard=m.campaign.seated(id,r.x(),r.z(),-1);
            if(guard==null)return true;
            seated.add(id);
            live.add(guard);
            return false;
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
                    p.displayClientMessage(Component.literal("Ворота подняты · открыта короткая дорога"),true);
                    m.setDirty();
                    break;
                }
            }
        }
        if(rides.isEmpty())return;
        var wagons=vehicles(m);
        for(var p:players) {
            String id=Match.id(p);
            var r=rides.get(id);
            if(r==null)continue;
            if(!eligible(m,p)){release(level,p,m);continue;}
            var seat=seats.get(id);
            if(seat!=null && seat.isAlive() && p.getVehicle()!=seat)r.leave();
            var live=wagons.stream().filter(v->v.id()==r.vehicle()).findFirst().orElse(null);
            var result=r.advance(m.map,m.campaign.navigation(),m.campaign.bridgeOpen(),live,
                    (x,z)->passable(level,x,z),(x,z)->safeRoad(m,x,z),m.time());
            if(result!=Result.MOVING || !mount(level,p,r)) {
                if(result!=Result.ARRIVED && "long".equals(System.getProperty("lastbahmut.smoke")))
                    System.out.println("LB-ROAD exit "+result+" position "+r.x()+" "+r.z()+" passenger="+p.isPassenger());
                release(level,p,m);
                if(aboard(p))continue;
                if(result==Result.ARRIVED && r.detour())m.s.chronicle.ford(m.time(),id,"прибытие · "+r.title());
                String notice=switch(result) {
                    case ARRIVED -> "Прибыли · "+r.title();
                    case BRIDGE -> "Мост разрушен · высадились на берегу";
                    case MISSING -> "Рейс завершён · высадились";
                    case EXIT -> "Высадились";
                    case THREAT -> "Дорога под угрозой · дальше пешком";
                    default -> "Проезд закрыт · высадились";
                };
                p.displayClientMessage(Component.literal(notice),true);
            } else {
                for(long guard:r.guards())m.campaign.seated(guard,r.x(),r.z(),-1);
            }
        }
    }

    private boolean mount(ServerLevel level,ServerPlayer p,PassengerTrip r) {
        String id=Match.id(p);
        Entity seat=seats.get(id);
        boolean fresh=seat==null || !seat.isAlive();
        if(fresh) {
            var stand=EntityType.ARMOR_STAND.create(level);
            if(stand==null)return false;
            var data=stand.saveWithoutId(new CompoundTag());
            data.putBoolean("Marker",true);
            stand.load(data);
            stand.setInvisible(true);
            stand.setNoGravity(true);
            stand.setInvulnerable(true);
            stand.noPhysics=true;
            stand.addTag(Actors.ACTOR);
            stand.addTag("lb.passenger");
            seat=stand;
        }
        var bench=r.bench();
        seat.moveTo(bench.x(),65.4,bench.z(),r.yaw(),0);
        if(fresh && !level.addFreshEntity(seat))return false;
        if(p.getVehicle()!=seat && !p.startRiding(seat,true)){seat.discard();return false;}
        seat.positionRider(p);
        seats.put(id,seat);
        p.fallDistance=0;
        return true;
    }

    private static boolean passable(ServerLevel level,double x,double z) {
        return clear(level,x,z) && level.noCollision(new AABB(x-.32,65,z-.32,x+.32,67.25,z+.32));
    }

    private static boolean clear(ServerLevel level,double x,double z) {
        var floor=BlockPos.containing(x,63,z);
        if(!level.hasChunkAt(floor))return false;
        var state=level.getBlockState(floor);
        var shape=state.getCollisionShape(level,floor);
        // Winter roads mix full paving with mud ruts. The latter have a 14/16 collision surface.
        return !shape.isEmpty() && shape.max(Direction.Axis.Y)>=14./16 && state.getFluidState().isEmpty()
                && level.getFluidState(floor.above()).isEmpty()
                && level.noCollision(new AABB(x-.31,64,z-.31,x+.31,66,z+.31));
    }

    void release(ServerLevel level,ServerPlayer p,Match m) {
        String id=Match.id(p);
        var r=rides.get(id);
        if(r==null)return;
        var nav=m.campaign.navigation();
        var spots=r.exits(m.map,nav,(x,z)->(m.campaign.preparationLeft()<=0 || z+1<Grid.depth(m.map.length()))
                && clear(level,x,z),(x,z)->safeRoad(m,x,z));
        if(spots.isEmpty()) {
            // A temporarily unloaded or obstructed bank is not a valid place to teleport to.
            r.leave();
            return;
        }
        rides.remove(id);
        var seat=seats.remove(id);
        if(seat!=null){if(p.getVehicle()==seat)p.stopRiding();seat.discard();}
        var first=spots.getFirst();
        p.teleportTo(first.x(),64,first.z());
        p.fallDistance=0;
        Medics.anchorStretcher(m,p);
        int n=1;
        for(var guard:r.guards()) {
            var point=spots.get(n++%spots.size());
            m.campaign.seated(guard,point.x(),point.z(),-1);
        }
    }

    void disconnect(ServerLevel level,ServerPlayer p,Match m) {
        release(level,p,m);
        // A dimension transfer or log-out cannot wait on a chunk. Cancel the reservation
        // and keep the escort on its own bank, never on a destroyed span.
        String id=Match.id(p);
        var r=rides.remove(id);
        Medics.disconnect(m,id,r);
        if(r==null)return;
        var seat=seats.remove(id);
        if(seat!=null){if(p.getVehicle()==seat)p.stopRiding();seat.discard();}
        for(var guard:r.guards())m.campaign.seated(guard,r.safeX(),r.safeZ(),-1);
        if(clear(level,r.safeX(),r.safeZ()))p.teleportTo(r.safeX(),64,r.safeZ());
    }

    /** A planned break discards only the projected seat, including when a player logs out. */
    void suspend(ServerPlayer p) {
        var seat=seats.remove(Match.id(p));
        if(seat==null)return;
        if(p.getVehicle()==seat)p.stopRiding();
        seat.discard();
    }

    void cancelOnResume(Match m,String id) {
        var r=rides.remove(id);
        Medics.disconnect(m,id,r);
        if(r==null)return;
        for(var unit:r.guards())m.campaign.seated(unit,r.safeX(),r.safeZ(),-1);
        var member=m.s.team.get(id);
        if(member!=null && member.field!=null) {
            var f=member.field;
            member.field=new Participants.FieldState(f.items(),f.selected(),f.health(),f.food(),r.safeX(),64,r.safeZ(),f.yaw(),f.pitch());
            member.needsRestore=true;
        }
    }

    void briefing(Match m,List<String> lines) {
        lines.addAll(TripBriefing.lines(m.campaign,rides,id->m.s.team.get(id).name,m.s.works.passengerVehicle()));
    }

    void project(ServerLevel level,Match m,List<ServerPlayer> players) {
        if(m.map.id().equals("long") && m.time()%2==0)models.passengers(level,m,players,vehicles(m),rides);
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
        for(var e:rides.entrySet()) {
            var r=e.getValue();
            if(m.campaign==null || !m.map.id().equals("long") || !m.s.team.containsKey(e.getKey())
                    || r.vehicle()!=0 && !assigned.add(r.vehicle()))
                throw new IllegalStateException("Дублирование места в повозке");
            r.validate(m.map);
            for(var id:r.guards())if(!units.add(id))throw new IllegalStateException("Повторная посадка бойца");
        }
    }
}

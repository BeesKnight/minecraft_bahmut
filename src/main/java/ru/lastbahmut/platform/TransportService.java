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
import ru.lastbahmut.api.TransportView;
import ru.lastbahmut.api.TransportView.Option;
import ru.lastbahmut.campaign.Campaign;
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
    private record DirectionChoice(String title,Stop stop) {}
    private static DirectionChoice choice(Match m,String player,boolean home) {
        var c=m.campaign;
        if(home)return new DirectionChoice("В крепость",PassengerTrip.destination(m.map,0,0,false,true));
        var order=c.solo()!=null && c.solo().owns(player)?c.solo().order():null;
        if(order!=null) {
            var title=c.directions(player).stream().filter(route->route.x()==order.x() && route.z()==order.z())
                    .map(ru.lastbahmut.solo.WinterGoals.Route::title).findFirst().orElse(order.caption());
            return new DirectionChoice("К цели · "+title,PassengerTrip.destination(m.map,order.x(),order.z(),true,false));
        }
        if(c.preparationLeft()<=0) {
            var post=c.objectives().stream().filter(o->!o.magnet() && !c.friendlyAt(o.x(),o.z()))
                    .min(Comparator.comparingInt(Campaign.Objective::z).thenComparingInt(o->Math.abs(o.x()-500))).orElse(null);
            if(post!=null)return new DirectionChoice("На передовую",
                    PassengerTrip.destination(m.map,post.x(),post.z(),true,false));
        }
        var village=m.map.point("village");
        return new DirectionChoice("К деревне",PassengerTrip.destination(m.map,village.x(),village.z(),false,false));
    }
    private static String restriction(Match m,ServerPlayer p) {
        if(m.s.paused)return "Матч на паузе";
        if(p.isPassenger())return "Сначала сойдите";
        if(p.hurtTime>0 || p.getLastHurtByMob()!=null && p.tickCount-p.getLastHurtByMobTimestamp()<100)
            return "Выйдите из боя · 5 с без ударов";
        String id=Match.id(p);
        if(m.campaign.rescue().busy(id) || m.s.team.values().stream().anyMatch(me->me.injury!=null
                && me.injury.care!=null && me.injury.care.occupied(id)))return "Сначала освободите носилки";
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
                    !r.leaving() && !m.s.paused,i(r.x()),i(r.z()),i(end.x()),i(end.z()));
            return new TransportView(true,true,r.title(),r.status(m.map,m.campaign.bridgeOpen()),
                    i(r.x()),i(r.z()),i(end.x()),i(end.z()),r.remaining(),r.seconds(),r.guards().size(),List.of(exit));
        }
        String block=restriction(m,p);
        List<Option> options=new ArrayList<>();
        vehicles(m).stream().filter(v->distance(p,v)<=96).sorted(Comparator.comparingDouble(v->distance(p,v)))
                .limit(4).forEach(v->{
                    int d=(int)Math.ceil(distance(p,v));
                    String reason=service.boarding(m,p,v);
                    options.add(new Option("ride board "+v.id(),v.title()+" · "+d+" м",
                            v.status()+" → "+i(v.endX())+" "+i(v.endZ())+(reason.isEmpty()?"":" · "+reason),
                            block.isEmpty() && reason.isEmpty(),
                            i(v.x()),i(v.z()),i(v.endX()),i(v.endZ())));
                });
        for(boolean home:new boolean[]{false,true}) {
            var dir=choice(m,id,home);
            var dest=dir.stop();
            int d=(int)Math.ceil(Math.hypot(p.getX()-dest.x(),p.getZ()-dest.z()));
            options.add(new Option(home?"ride home":"ride front",dir.title(),d<12?"Вы уже на месте":
                    d+" м · "+i(dest.x())+" "+i(dest.z()),block.isEmpty() && d>=12,
                    i(p.getX()),i(p.getZ()),i(dest.x()),i(dest.z())));
        }
        return new TransportView(true,false,"Повозки",block.isEmpty()?"Вызов отсюда · попутки до 9 м":block,
                i(p.getX()),i(p.getZ()),0,0,0,0,m.campaign.passengerEscort(id).size(),options);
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
        var restriction=restriction(m,p);
        if(!restriction.isEmpty())return restriction;
        var guards=m.campaign.passengerEscort(id);
        PassengerTrip r;
        long key=-8_000_000L-s.serial;
        if(args[1].equals("board") && args.length==3) {
            long vehicle;
            try {vehicle=Long.parseLong(args[2]);}
            catch(NumberFormatException ex) {return "Неизвестный рейс.";}
            var live=vehicles(m).stream().filter(v->v.id()==vehicle && distance(p,v)<=96).findFirst().orElse(null);
            if(live==null)return "Рейса уже нет поблизости.";
            var reason=s.boarding(m,p,live);
            if(!reason.isEmpty())return reason;
            r=PassengerTrip.board(live,guards,key);
        } else if(args.length==2 && (args[1].equals("front") || args[1].equals("home"))) {
            var d=choice(m,id,args[1].equals("home"));
            if(Math.hypot(d.stop.x()-p.getX(),d.stop.z()-p.getZ())<12)return "Вы уже на месте.";
            r=PassengerTrip.express(m.map,m.campaign.navigation(),p.getX(),p.getZ(),d.stop,d.title,guards,key);
        } else return "Такого рейса нет.";
        if(r==null)return "Не хватает места для повозки. Выйдите на широкую дорогу.";
        if(!clear(level,r.x(),r.z()))return "Посадка перекрыта. Нужен ровный участок со свободным проходом.";
        if(!s.mount(level,p,r))return "Сиденье недоступно. Дождитесь остановки или выберите другой рейс.";
        s.serial++;
        s.rides.put(id,r);
        for(long guard:r.guards())m.campaign.seated(guard,r.x(),r.z(),m.actors.suspend(guard));
        return "В пути · "+r.title()+" · охранение "+r.guards().size();
    }

    boolean aboard(ServerPlayer player){return rides.containsKey(Match.id(player));}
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
                    (x,z)->clear(level,x,z) && level.noCollision(new AABB(x-.32,65,z-.32,x+.32,67,z+.32)));
            if(result!=Result.MOVING || !mount(level,p,r)) {
                if(result!=Result.ARRIVED && "long".equals(System.getProperty("lastbahmut.smoke")))
                    System.out.println("LB-ROAD exit "+result+" position "+r.x()+" "+r.z()+" passenger="+p.isPassenger());
                release(level,p,m);
                if(aboard(p))continue;
                String notice=switch(result) {
                    case ARRIVED -> "Прибыли · "+r.title();
                    case BRIDGE -> "Мост разрушен · высадились на берегу";
                    case MISSING -> "Рейс завершён · высадились";
                    case EXIT -> "Высадились";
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
        double yaw=Math.toRadians(r.yaw());
        // Front bench, ahead of the passengers and the cargo.
        seat.moveTo(r.x()-Math.sin(yaw)*1.24,65.4,r.z()+Math.cos(yaw)*1.24,r.yaw(),0);
        if(fresh && !level.addFreshEntity(seat))return false;
        if(p.getVehicle()!=seat && !p.startRiding(seat,true)){seat.discard();return false;}
        seat.positionRider(p);
        seats.put(id,seat);
        p.fallDistance=0;
        return true;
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
        var spots=r.exits(m.map,nav,(x,z)->clear(level,x,z));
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
        if(r==null)return;
        var seat=seats.remove(id);
        if(seat!=null){if(p.getVehicle()==seat)p.stopRiding();seat.discard();}
        for(var guard:r.guards())m.campaign.seated(guard,r.safeX(),r.safeZ(),-1);
        if(clear(level,r.safeX(),r.safeZ()))p.teleportTo(r.safeX(),64,r.safeZ());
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

package ru.lastbahmut.platform;

import static ru.lastbahmut.platform.CarriageFrame.LAST_SEAT;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Rotations;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.entity.animal.horse.Variant;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.evacuation.MillSession.Wagon;
import ru.lastbahmut.evacuation.MillSession;
import ru.lastbahmut.evacuation.Withdrawal;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.platform.CarriageScene.Kind;
import ru.lastbahmut.transport.PassengerTrip;

/** One transient model per wagon, shared by all nearby observers. Cargo and progress stay in the source service. */
final class WagonModels {
    private static final BattleMap MAP = BattleMap.load("mill");
    private static final double EAST = MAP.point("yard").x()+0.5;
    private static final double WEST = MAP.point("westA").x()+0.5;
    private static final double START = MAP.point("yard").z()+0.5;
    private static final double END = MAP.point("ward").z()+0.5;
    private static final double TURN = EAST-WEST;
    private static final double SOUTH = TURN+END-START;
    private static final double LENGTH = SOUTH+TURN;
    private static final double AXLE_Y = CarriageFrame.RADIUS;
    private static final double AXLE_Z = CarriageFrame.AXLE;
    private final Map<String,Cart> carts=new HashMap<>();

    void clear() {
        carts.values().forEach(Cart::clear);
        carts.clear();
    }

    private static Component label(String key,Object... values) {
        return Component.translatable("lastbahmut.02.carriage."+key,values);
    }

    private static boolean loaded(ServerLevel level,double x,double z) {
        return level.hasChunkAt(BlockPos.containing(x,0,z));
    }

    private static double nearest(Iterable<ServerPlayer> players,double x,double z) {
        double nearest=Double.POSITIVE_INFINITY;
        for(var p:players) {
            double dx=p.getX()-x,dz=p.getZ()-z;
            nearest=Math.min(nearest,dx*dx+dz*dz);
        }
        return nearest;
    }

    private static CarriageFrame campaign(ServerLevel level,double x,double z,float yaw) {
        // Standalone scenes have no Match attached to their level. Do not create a second
        // campaign save just to draw a cart. On the front always use the selected road deck.
        if (!MatchServer.FRONT.equals(level.dimension())) {
            int top=level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,(int)Math.floor(x),(int)Math.floor(z));
            return CarriageScene.frame(level,x,top,z,yaw);
        }
        return campaign(level,Match.of(level),x,z,yaw);
    }

    private static CarriageFrame campaign(ServerLevel level,Match match,double x,double z,float yaw) {
        if (match.campaign==null) return null;
        double surface=match.campaign.navigation().floor(x,z);
        return !Double.isFinite(surface) ? null : CarriageScene.frame(level,x,surface,z,yaw);
    }

    private void retain(Set<String> seen) {
        carts.entrySet().removeIf(entry->{
            if(seen.contains(entry.getKey()))return false;
            entry.getValue().clear();
            return true;
        });
    }

    void hamlet(ServerLevel level,ru.lastbahmut.evacuation.Hamlet event,double nearest) {
        var cart=carts.computeIfAbsent("hamlet",key->new Cart(true));
        cart.update(level,CarriageScene.frame(level,event.x(),event.y(),event.z(),event.yaw()),nearest,Kind.FREIGHT,
                event.passengers(),event.boxes(),0,label("hamlet",event.boxes(),event.passengers()),false);
        if(cart.horse!=null)cart.horse.addTag("lb.hamlet");
    }

    void construction(ServerLevel level,ru.lastbahmut.engineering.ConstructionWagon wagon) {
        double nearest=nearest(level.players(),wagon.x(),wagon.z());
        if(!wagon.running() || nearest>96*96 || !loaded(level,wagon.x(),wagon.z())) {
            clear();
            return;
        }
        var cart=carts.computeIfAbsent("works",k->new Cart(false));
        int boxes=Math.ceilDiv(wagon.load(),4);
        cart.update(level,CarriageScene.frame(level,wagon.x(),wagon.y(),wagon.z(),wagon.yaw()),nearest,Kind.FREIGHT,
                0,boxes,0,label("construction",wagon.passengers(),boxes),false);
        cart.boarding(level,"lbRide",wagon.passengerVehicle().id());
    }

    void passengers(ServerLevel level,Match m,List<ServerPlayer> players,List<PassengerTrip.Vehicle> wagons,
                    Map<String,PassengerTrip> rides) {
        Set<String> seen=new HashSet<>();
        Map<Long,Transport> freight=new HashMap<>();
        Map<Long,Long> drivers=new HashMap<>();
        if(!wagons.isEmpty()) {
            for(var trip:m.campaign.logistics().trips())freight.put(trip.id(),trip.type());
            m.campaign.driverTrips().forEach((person,trip)->{
                if(trip>0)drivers.merge(trip,person,Math::min);
            });
        }
        for(var v:wagons) {
            if(v.id()<=0 || freight.get(v.id())==Transport.TRAIN)continue;
            Entity pack=m.actors.mule(v.id());
            if(pack==null || !pack.isAlive())continue;
            double nearest=nearest(players,v.x(),v.z());
            if(nearest>64*64 || !loaded(level,v.x(),v.z()))continue;
            String key="freight-"+v.id();
            seen.add(key);
            var cart=carts.computeIfAbsent(key,k->new Cart(false));
            cart.mule=pack;
            Kind kind=freight.get(v.id())==Transport.SLED?Kind.SLED:Kind.FREIGHT;
            cart.update(level,CarriageScene.frame(level,v.x(),v.y(),v.z(),v.yaw()),nearest,kind,0,v.boxes(),0,null,false);
            var driver=drivers.get(v.id());
            if(driver!=null)cart.identify(-1,new Convoy.Crew(driver,Convoy.Role.DRIVER));
            if(!pack.getTags().contains(Actors.ENEMY))cart.boarding(level,"lbRide",v.id());
            else cart.hideBoarding();
        }
        for(var entry:rides.entrySet()) {
            var r=entry.getValue();
            if(r.vehicle()!=0 || !loaded(level,r.x(),r.z()))continue;
            double nearest=nearest(players,r.x(),r.z());
            if(nearest>96*96)continue;
            String key="express-"+entry.getKey();
            seen.add(key);
            var cart=carts.computeIfAbsent(key,k->new Cart(true));
            int guards=0;
            while(guards<r.guards().size() && guards<6 && !r.occupied(LAST_SEAT-guards))guards++;
            cart.humanDriver=r.seats().driver()!=null;
            cart.update(level,CarriageScene.frame(level,r.x(),r.y(),r.z(),r.yaw()),nearest,
                    r.ambulance()?Kind.MEDICAL:Kind.PASSENGER,r.ambulance()?1:0,0,guards,
                    guards==0?null:label("passenger",r.guards().size()),false);
            if(!r.ambulance())cart.boarding(level,"lbPassenger",r.id());
            for(int i=0;i<guards;i++)cart.identify(LAST_SEAT-i,new Convoy.Crew(r.guards().get(i),Convoy.Role.SOLDIER));
        }
        retain(seen);
    }

    void update(ServerLevel level,MillSession.View view,List<ServerPlayer> players) {
        Set<String> seen=new HashSet<>();
        for(Wagon wagon:view.wagons()) {
            var p=pose(wagon);
            double nearest=nearest(players,p.x,p.z);
            if(nearest>96*96 || !loaded(level,p.x,p.z) || !seen.add(wagon.id()))continue;
            var cart=carts.computeIfAbsent(wagon.id(),id->new Cart(id.equals("A")));
            // MillSession's route is outdoors, on the top deck of the bridge.
            int y=level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,(int)Math.floor(p.x),(int)Math.floor(p.z));
            var frame=CarriageScene.frame(level,p.x,y,p.z,p.yaw);
            cart.update(level,frame,nearest,wagon.gun()?Kind.HEAVY:Kind.MEDICAL,
                    wagon.patients(),wagon.boxes(),0,label("mill",wagon.id(),wagon.patients(),
                    wagon.boxes(),wagon.gun()?"⚒":""),false);
        }
        retain(seen);
    }

    void ambulances(ServerLevel level,List<Rescue.Wagon> wagons,List<ServerPlayer> players) {
        Set<String> seen=new HashSet<>();
        for(var wagon:wagons) {
            double x=wagon.x(),z=wagon.z();
            double nearest=nearest(players,x,z);
            String id="medical-"+wagon.id();
            if(nearest>96*96 || !loaded(level,x,z) || !seen.add(id))continue;
            var cart=carts.computeIfAbsent(id,key->new Cart(wagon.id()==1));
            int passengers=Math.max(0,wagon.aboard()-(wagon.unloading()>0?1:0));
            // Rescue supplies the axle position on the selected deck in world coordinates.
            var frame=CarriageScene.frame(level,x,wagon.y(),z,wagon.yaw());
            cart.update(level,frame,nearest,Kind.MEDICAL,
                    passengers,0,0,label("medical",wagon.id(),passengers),false);
        }
        retain(seen);
    }

    void withdrawal(ServerLevel level,List<Withdrawal.Wagon> wagons,List<ServerPlayer> players) {
        Set<String> seen=new HashSet<>();
        for(var w:wagons) {
            double a=Math.toRadians(w.yaw());
            double lane=switch(w.id()%100){case 2->-2.15; case 3->2.15; default->0;};
            double x=w.x()+.5+lane*Math.cos(a);
            double z=w.z()+.5+lane*Math.sin(a);
            if(w.relief()) {
                x-=Math.sin(a)*4.7;
                z+=Math.cos(a)*4.7;
            }
            double nearest=nearest(players,x,z);
            String id="withdraw-"+w.id();
            if(nearest>96*96 || !loaded(level,x,z) || !seen.add(id))continue;
            var cart=carts.computeIfAbsent(id,key->new Cart(w.id()%2!=0));
            Kind kind=w.broken()?Kind.WRECK:w.passengers()>0?Kind.MEDICAL:Kind.FREIGHT;
            cart.update(level,campaign(level,x,z,w.yaw()),nearest,kind,Math.min(3,w.passengers()),
                    w.boxes(),0,label("withdrawal",w.id(),w.boxes(),w.passengers()),false);
        }
        retain(seen);
    }

    private record Point(double x,double z) {
        Point mix(Point other,double t) {
            return new Point(x+(other.x-x)*t,z+(other.z-z)*t);
        }
        Point bend(Point control,Point end,double t) {
            return mix(control,t).mix(control.mix(end,t),t);
        }
        Point bend(Point first,Point second,Point end,double t) {
            return bend(first,second,t).mix(first.bend(second,end,t),t);
        }
    }

    /**
     * Offset the centreline without changing simulation time. The vehicles occupy different lanes
     * even if they depart together. Quadratic bends preserve the tangent at the two west junctions.
     */
    private static Point detour(double distance,double lane) {
        double lead = 14, radius=6;
        if (lane>0 && distance<20) {
            // The outside team clears the other horse before steering across the loading yard.
            Point bend=new Point(EAST-3,START+5.5);
            if(distance<8) return new Point(EAST+lane,START).bend(new Point(EAST+lane,START+4.4),
                    new Point(EAST-.5,START+5.5),bend,distance/8);
            return bend.bend(new Point(EAST-7,START+5.5),new Point(EAST-16,START+lane),
                    new Point(EAST-20,START+lane),(distance-8)/12);
        }
        if (distance<lead) {
            return new Point(EAST+lane,START).bend(new Point(EAST+lane,START+1),
                    new Point(EAST-9.3,START+lane),new Point(EAST-lead,START+lane),distance/lead);
        }
        if (distance<TURN-radius) return new Point(EAST-distance,START+lane);
        if (distance<TURN+radius) {
            double t=(distance-TURN+radius)/(2*radius);
            return new Point(WEST+radius,START+lane)
                    .bend(new Point(WEST+lane,START+lane),new Point(WEST+lane,START+radius),t);
        }
        if (distance<SOUTH-radius) return new Point(WEST+lane,START+distance-TURN);
        if (distance<SOUTH+radius) {
            double t=(distance-SOUTH+radius)/(2*radius);
            return new Point(WEST+lane,END-radius)
                    .bend(new Point(WEST+lane,END-lane),new Point(WEST+radius,END-lane),t);
        }
        if (distance<LENGTH-lead) return new Point(WEST+distance-SOUTH,END-lane);
        double t=(distance-LENGTH+lead)/lead;
        return new Point(EAST-lead,END-lane).bend(new Point(EAST-9.3,END-lane),
                new Point(EAST+lane,END-(lane>0?8:4)),new Point(EAST+lane,END),t);
    }

    private record Pose(double x,double z,float yaw) {}

    private static Pose pose(Wagon w) {
        double lane=w.id().equals("A")?-2:2;
        double x=w.x()+0.5,z=w.z()+0.5;
        if (w.state().equals("RETURNING")) return new Pose(x+lane,z,lane>0?180:-180);
        if (!w.detour() || w.departureTick()<0 || w.arrivalTick()>=0)
            return new Pose(x+lane,z,0);
        double d=z<=START ? EAST-x : z>=END ? SOUTH+x-WEST : TURN+z-START;
        Point spot=detour(d,lane);
        Point before=detour(Math.max(0,d-.5),lane),after=detour(Math.min(LENGTH,d+.5),lane);
        float angle=(float)Math.toDegrees(Math.atan2(before.x-after.x,after.z-before.z));
        return new Pose(spot.x,spot.z,angle);
    }

    private record Load(Kind kind,int patients,int boxes,boolean close,int guards,boolean humanDriver) {}
    static final class Cart {
        private final boolean first;
        private final Map<Part,Display.BlockDisplay> parts=new LinkedHashMap<>();
        private final Map<Integer,ArmorStand> people=new HashMap<>();
        Horse horse;
        private Entity mule;
        private boolean humanDriver;
        private Interaction boarding;
        CarriageFrame previous;
        private Load load;
        private double left,right;

        Cart(boolean first) { this.first=first; }

        void clear() {
            hideBoarding();
            if(horse!=null)horse.discard();
            horse=null;
            people.values().forEach(Entity::discard);
            people.clear();
            parts.values().forEach(part->{if(part!=null)part.discard();});
            parts.clear();
            load=null;
            previous=null;
        }

        boolean free(int slot) {
            return horse!=null && horse.isAlive() && load!=null && slot>=0 && slot<=LAST_SEAT-load.guards
                    && (load.kind==Kind.PASSENGER || load.kind==Kind.SLED);
        }

        void hideBoarding() {
            if(boarding!=null)boarding.discard();
            boarding=null;
        }

        /** A pointer target only. The ride service still checks range, version, owner and vacancy. */
        void boarding(ServerLevel level,String tag,long vehicle) {
            if(previous==null)return;
            if(horse!=null)horse.getPersistentData().putLong(tag,vehicle);
            boolean create=boarding==null || boarding.isRemoved();
            if(create) {
                boarding=EntityType.INTERACTION.create(level);
                if(boarding==null)return;
                var data=boarding.saveWithoutId(new CompoundTag());
                data.putFloat("width",2.0f);
                data.putFloat("height",1.3f);
                boarding.load(data);
                protect(boarding);
            }
            boarding.getPersistentData().putLong(tag,vehicle);
            boarding.moveTo(previous.x(),previous.y()+.34,previous.z());
            if(create && !level.addFreshEntity(boarding))boarding=null;
        }

        /** Mark displays for inspection without registering them as damageable lbUnit actors. */
        void manifest(Convoy.Wagon wagon) {
            if(wagon.driver()!=null)identify(-1,wagon.driver());
            if(wagon.kind()==Convoy.Kind.PEOPLE) {
                for(int i=0;i<wagon.riders().size();i++)identify(LAST_SEAT-i,wagon.riders().get(i));
                return;
            }
            int cargo=0,patient=0;
            for(var entry:parts.entrySet()) {
                var block=entry.getKey().block;
                var display=entry.getValue();
                if(block==Blocks.WHITE_WOOL && entry.getKey().x==0 && patient<wagon.riders().size()) {
                    long id=wagon.riders().get(patient++).id();
                    if(display!=null)display.getPersistentData().putLong("lbArrivalCrew",id);
                }
                if((block==Blocks.BARREL || block==Blocks.STRIPPED_SPRUCE_LOG) && cargo<wagon.cargo().size()) {
                    int end=Math.min(cargo+2,wagon.cargo().size());
                    if(display!=null && !display.getPersistentData().contains("lbArrivalCargo"))
                        display.getPersistentData().putLongArray("lbArrivalCargo",wagon.cargo().subList(cargo,end));
                    cargo=end;
                }
            }
        }

        private void identify(int slot,Convoy.Crew member) {
            var actor=people.get(slot);
            if(actor==null)return;
            var data=actor.getPersistentData();
            if(data.contains("lbArrivalCrew") && data.getLong("lbArrivalCrew")==member.id())return;
            data.putLong("lbArrivalCrew",member.id());
            data.putString("lbArrivalRole",member.role().name());
            var coat=new ItemStack(Items.LEATHER_CHESTPLATE);
            coat.set(DataComponents.DYED_COLOR,new DyedItemColor(switch(member.role()) {
                case BUILDER -> 0x72604A;
                case SOLDIER -> 0x24456A;
                case MEDIC -> 0xD5D1B9;
                default -> 0x59442D;
            },false));
            actor.setItemSlot(EquipmentSlot.CHEST,coat);
            actor.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(switch(member.role()) {
                case BUILDER -> Items.IRON_SHOVEL;
                case SOLDIER -> Items.CROSSBOW;
                case MEDIC -> Items.PAPER;
                default -> Items.AIR;
            }));
        }

        void update(ServerLevel level,CarriageFrame at,double nearest,Kind kind,int patients,int boxes,
                    int guards,Component label,boolean startled) {
            if(at==null) {
                clear();
                return;
            }
            if(previous!=null && !previous.equals(at)) {
                left=(left+at.spin(previous,1))%360;
                right=(right+at.spin(previous,-1))%360;
            }
            boolean moved=!at.equals(previous);
            int detailDistance=load!=null && load.close?38:32;
            var current=new Load(kind,Math.clamp(patients,0,3),Math.clamp(boxes,0,14),
                    nearest<=detailDistance*detailDistance,Math.clamp(guards,0,6),humanDriver);
            if(!current.equals(load)) {
                var wanted=geometry(first,current);
                var keys=new HashSet<>(wanted);
                parts.entrySet().removeIf(e->{
                    if(keys.contains(e.getKey()))return false;
                    if(e.getValue()!=null)e.getValue().discard();
                    return true;
                });
                for(Part part:wanted)parts.putIfAbsent(part,null);
                load=current;
            }
            var body=at.local(0,0,0);
            var hitch=at.hitch();
            for(var entry:parts.entrySet()) {
                Part part=entry.getKey();
                Display.BlockDisplay display=entry.getValue();
                boolean create=display==null || display.isRemoved();
                if(create) {
                    display=part.spawn(level,2);
                    if(display==null)continue;
                }
                if(moved || create) {
                    var origin=body;
                    float pitch=at.pitch();
                    if(part.axle==2) {
                        origin=hitch;
                        pitch=at.shafts();
                    } else if(part.axle!=0) {
                        origin=at.hub(part.axle,part.x>0?1:-1);
                        pitch=part.rotating?(float)(part.x>0?left:right):0;
                    }
                    display.moveTo(origin.x(),origin.y(),origin.z(),at.yaw(),pitch);
                }
                if(create && level.addFreshEntity(display))entry.setValue(display);
            }
            if(kind==Kind.WRECK) {
                if(horse!=null)horse.discard();
                horse=null;
                people.values().forEach(Entity::discard);
                people.clear();
            } else {
                updateHorse(level,at,label,startled);
                people.entrySet().removeIf(e->{
                    if(e.getKey()<0 ? !humanDriver : e.getKey()>LAST_SEAT-load.guards)return false;
                    e.getValue().discard();
                    return true;
                });
                if(!humanDriver)crew(level,at,-1,startled);
                for(int n=0;n<load.guards;n++)crew(level,at,LAST_SEAT-n,startled);
            }
            previous=at;
        }

        /** Marker, locked equipment and no AI: a seated projection cannot fight, die or be looted. */
        private void crew(ServerLevel level,CarriageFrame frame,int slot,boolean startled) {
            boolean driver=slot<0;
            var actor=people.get(slot);
            boolean create=actor==null || actor.isRemoved();
            if(create) {
                actor=CarriageScene.marker(level);
                if(actor==null)return;
                actor.setShowArms(true);
                actor.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.PLAYER_HEAD));
                var coat=new ItemStack(Items.LEATHER_CHESTPLATE);
                coat.set(DataComponents.DYED_COLOR,new DyedItemColor(driver?0x59442D:first?0x344961:0x506048,false));
                actor.setItemSlot(EquipmentSlot.CHEST,coat);
                actor.setItemSlot(EquipmentSlot.LEGS,new ItemStack(Items.LEATHER_LEGGINGS));
                actor.setItemSlot(EquipmentSlot.FEET,new ItemStack(Items.LEATHER_BOOTS));
                actor.setLeftLegPose(new Rotations(-63,8,2));
                actor.setRightLegPose(new Rotations(-63,-8,-2));
                actor.setRightArmPose(new Rotations(driver?-72:-39,-17,0));
                actor.setLeftArmPose(new Rotations(driver?-73:-37,17,0));
            }
            var at=frame.crew(slot);
            float angle=frame.yaw()+(driver?0:slot%2==0?90:-90);
            actor.moveTo(at.x(),at.y(),at.z(),angle,0);
            actor.setYBodyRot(angle);
            actor.setYHeadRot(angle);
            if(create || startled || level.getGameTime()%8==0) {
                double scan=(level.getGameTime()+slot*19)*.035;
                actor.setHeadPose(new Rotations(startled?24:driver?2:6,(float)Math.sin(scan)*(driver?7:22),0));
                actor.setBodyPose(new Rotations(startled?16:driver?6:1,0,0));
            }
            if(create && level.addFreshEntity(actor))people.put(slot,actor);
        }

        private void updateHorse(ServerLevel level,CarriageFrame frame,Component label,boolean startled) {
            var at=frame.horse();
            if(!loaded(level,at.x(),at.z()))return;
            if(mule!=null) {
                // Keep the original damageable draft animal as the only target of the convoy.
                mule.moveTo(at.x(),at.y(),at.z(),frame.yaw(),0);
                mule.setYBodyRot(frame.yaw());
                mule.setYHeadRot(frame.yaw());
                return;
            }
            boolean spawn=horse==null || !horse.isAlive();
            if(spawn) {
                horse=EntityType.HORSE.create(level);
                if(horse==null)return;
                protect(horse);
                horse.setNoAi(true);
                horse.setPersistenceRequired();
                horse.setTamed(true);
                horse.setSilent(true);
                horse.setVariant(first?Variant.CHESTNUT:Variant.DARK_BROWN);
                horse.equipSaddle(new ItemStack(Items.SADDLE),null);
            }
            if(!java.util.Objects.equals(horse.getCustomName(),label)) {
                horse.setCustomNameVisible(label!=null);
                horse.setCustomName(label);
            }
            if(spawn || horse.distanceToSqr(at.x(),at.y(),at.z())>.0001 || horse.getYRot()!=frame.yaw())
                horse.moveTo(at.x(),at.y(),at.z(),frame.yaw(),0);
            horse.setStanding(startled);
            horse.setDeltaMovement(Vec3.ZERO);
            horse.setYBodyRot(frame.yaw());
            horse.setYHeadRot(frame.yaw());
            if(spawn && !level.addFreshEntity(horse))horse=null;
        }
    }

    static void protect(Entity entity) {
        entity.addTag(Actors.ACTOR);
        entity.addTag("lb.carriage");
        entity.setInvulnerable(true);
        entity.setNoGravity(true);
        entity.noPhysics=true;
    }

    static Display.BlockDisplay stretcher(ServerLevel level) {
        return new Part(Blocks.WHITE_WOOL,0,.065,0,2.06,.13,.86,0,0,false).spawn(level);
    }

    static Display.BlockDisplay crate(ServerLevel level,Block block) {
        return new Part(block,0,.5,0,1,1,1,0,0,false).spawn(level);
    }

    /**
     * Local coordinates use +Z along the shafts. The row-major matrix rotates a unit block around
     * its own centre before shifting it into the cart. Yaw and wheel pitch are entity rotations.
     */
    private record Part(Block block,double x,double y,double z,double width,double height,double depth,
                        double angle,int axle,boolean rotating) {
        Display.BlockDisplay spawn(ServerLevel level) {
            return spawn(level,2);
        }
        Display.BlockDisplay spawn(ServerLevel level,int duration) {
            var display=EntityType.BLOCK_DISPLAY.create(level);
            if (display==null) return null;
            CompoundTag tag=display.saveWithoutId(new CompoundTag());
            tag.put("block_state",NbtUtils.writeBlockState(block.defaultBlockState()));
            tag.putInt("teleport_duration",duration);
            double c=Math.cos(angle),s=Math.sin(angle);
            ListTag matrix=new ListTag();
            for (double v:new double[]{
                    width,0,0,x-width/2,
                    0,c*height,-s*depth,y-(c*height-s*depth)/2,
                    0,s*height,c*depth,z-(s*height+c*depth)/2,
                    0,0,0,1}) matrix.add(FloatTag.valueOf((float)v));
            tag.put("transformation",matrix);
            if (block==Blocks.LANTERN) {
                var light=new CompoundTag();
                light.putInt("sky",15);
                light.putInt("block",15);
                tag.put("brightness",light);
            }
            display.load(tag);
            protect(display);
            return display;
        }
    }

    private static void box(List<Part> model,Block block,double x,double y,double z,double w,double h,double d) {
        model.add(new Part(block,x,y,z,w,h,d,0,0,false));
    }

    private static List<Part> geometry(boolean first,Load load) {
        var model=new ArrayList<Part>();
        if(load.kind==Kind.WRECK) {
            // A broken tongue, one intact axle and a tyre lying flat. No horse or replacement cargo.
            for(int side:new int[]{-1,1}) {
                wheel(model,side,-1,load.close);
                model.add(new Part(Blocks.SPRUCE_PLANKS,.84*side,.70,0,.13,.43,3.2,.18,0,false));
            }
            model.add(new Part(Blocks.DARK_OAK_PLANKS,0,.39,0,1.8,.26,3.4,.18,0,false));
            box(model,Blocks.IRON_BLOCK,0,AXLE_Y,-AXLE_Z,2.38,.22,.22);
            box(model,Blocks.DARK_OAK_WOOD,.59,.13,1.96,.14,.15,1.11);
            box(model,Blocks.DARK_OAK_WOOD,-.54,.12,1.51,.99,.15,.96);
            if(load.close) {
                box(model,Blocks.STRIPPED_OAK_WOOD,-.54,.21,1.51,.78,.08,.08);
                box(model,Blocks.STRIPPED_OAK_WOOD,-.54,.21,1.51,.08,.08,.78);
            }
            return model;
        }
        if(load.kind==Kind.SLED) {
            for(int side:new int[]{-1,1}) {
                box(model,Blocks.STRIPPED_SPRUCE_WOOD,.76*side,.14,-.12,.19,.19,3.52);
                box(model,Blocks.IRON_BLOCK,.76*side,.03,-.12,.20,.06,3.52);
                model.add(new Part(Blocks.STRIPPED_SPRUCE_WOOD,.76*side,.33,1.84,.19,.18,.69,-.74,0,false));
                for(int end:new int[]{-1,1})
                    box(model,Blocks.DARK_OAK_WOOD,.76*side,.42,1.14*end,.16,.59,.24);
            }
        } else {
            for(int axle:new int[]{-1,1}) {
                box(model,Blocks.IRON_BLOCK,0,AXLE_Y,axle*AXLE_Z,2.38,.22,.22);
                for(int side:new int[]{-1,1})wheel(model,side,axle,load.close);
            }
        }
        box(model,Blocks.DARK_OAK_PLANKS,0,.68,0,1.88,.18,3.54);
        box(model,Blocks.OAK_PLANKS,0,.81,0,1.83,.12,3.48);
        for(int side:new int[]{-1,1}) {
            box(model,Blocks.SPRUCE_PLANKS,.857*side,1.09,0,.12,.50,3.5);
            box(model,Blocks.STRIPPED_OAK_WOOD,.86*side,1.37,0,.14,.08,3.6);
            box(model,Blocks.SPRUCE_PLANKS,0,1.08,side*1.68,1.62,.45,.12);
            if(load.close) {
                for(double z:new double[]{-1.64,0,1.64})
                    box(model,Blocks.DARK_OAK_LOG,side*.928,1.14,z,.068,.62,.14);
                box(model,Blocks.LANTERN,1.065*side,1.27,-1.62,.55,.72,.55);
            }
            // All traces share the pivot of the two rigid shafts.
            model.add(new Part(Blocks.STRIPPED_SPRUCE_WOOD,.64*side,0,1.17,.10,.12,2.36,0,2,false));
            model.add(new Part(Blocks.DARK_OAK_PLANKS,.64*side,.25,2.26,.10,.56,.11,0,2,false));
            if(load.close)
                model.add(new Part(Blocks.BROWN_TERRACOTTA,.56*side,.77,1.25,.046,.05,2.27,.13,2,false));

            if(load.kind==Kind.FREIGHT) {
                box(model,Blocks.STRIPPED_SPRUCE_WOOD,.86*side,1.59,-.34,.12,.24,2.70);
                box(model,Blocks.DARK_OAK_WOOD,.86*side,1.46,-1.54,.14,.68,.16);
            }
        }
        model.add(new Part(Blocks.DARK_OAK_PLANKS,0,.46,2.32,1.34,.13,.10,0,2,false));
        boolean benches=load.kind==Kind.PASSENGER || (load.kind==Kind.SLED && load.boxes==0);
        for(int slot=-1;slot<=(benches?LAST_SEAT:0);slot++) {
            boolean crew=slot<0 ? !load.humanDriver : slot>LAST_SEAT-load.guards;
            double top=CarriageFrame.cushion(slot,crew);
            double x=(slot%2==0?1:-1)*.595,z=CarriageFrame.row(slot);
            double cushionDepth=slot<=0?.52:.76;
            Block cover=slot<=0?(first?Blocks.CYAN_WOOL:Blocks.ORANGE_WOOL)
                    :load.kind==Kind.SLED?Blocks.RED_WOOL:Blocks.BROWN_WOOL;
            // Each cushion meets its actual mount point, including the low crew seats.
            box(model,Blocks.STRIPPED_OAK_WOOD,x,(top+.79)/2,z,.49,top-.91,cushionDepth);
            if(load.close)box(model,cover,x,top-.03,z,.51,.06,cushionDepth);
        }
        if(load.kind==Kind.MEDICAL || load.patients>0) {
            box(model,Blocks.WHITE_CONCRETE,0,1.10,-1.764,.69,.60,.05);
            box(model,Blocks.RED_CONCRETE,0,1.10,-1.802,.17,.48,.04);
            box(model,Blocks.RED_CONCRETE,0,1.10,-1.804,.49,.16,.04);
            for(int side:new int[]{-1,1}) {
                box(model,Blocks.STRIPPED_OAK_WOOD,.31*side,.98,-.38,.078,.09,2.8);
                box(model,Blocks.WHITE_WOOL,.93*side,1.13,-.7,.06,.42,.88);
                box(model,Blocks.RED_WOOL,.97*side,1.13,-.7,.04,.32,.11);
                box(model,Blocks.RED_WOOL,.97*side,1.13,-.7,.04,.11,.34);
            }
        }
        for(int i=0;i<load.patients;i++) {
            double height=1.07+i*.29;
            box(model,Blocks.WHITE_WOOL,0,height,-.43,.57,.26,2.0);
            if(load.close) {
                box(model,Blocks.LIGHT_GRAY_WOOL,0,height+.07,-1.23,.51,.22,.38);
                box(model,Blocks.RED_WOOL,0,height,-.72,.59,.275,.12);
            }
        }
        // A visible package represents up to two boxes. Exact totals stay in the manifest.
        for(int i=0;i<(load.boxes+1)/2 && i<7;i++) {
            boolean mixed=load.patients>0;
            double x=(i%2==0?-1:1)*(mixed?.57:.38),z=i%4<2?-.96:.16;
            double w=mixed?.42:.71;
            box(model,i%3==0?Blocks.BARREL:Blocks.STRIPPED_SPRUCE_LOG,x,1.20+i/4*.67,z,w,.65,.66);
            if(load.close && i%3!=0)
                box(model,Blocks.DARK_OAK_PLANKS,x,1.20+i/4*.67,z,.095,.66,.68);
        }
        if(load.kind==Kind.HEAVY) {
            double height=load.boxes>8?2.54:2.00;
            box(model,Blocks.POLISHED_DEEPSLATE,0,height,-.48,.50,.44,2.47);
            box(model,Blocks.COAL_BLOCK,0,height,-1.74,.53,.48,.18);
            box(model,Blocks.IRON_BLOCK,0,height,.46,.53,.47,.16);
            for(int side:new int[]{-1,1}) {
                box(model,Blocks.DARK_OAK_LOG,.43*side,height-.31,-.34,.21,1.29,.76);
                box(model,Blocks.IRON_BLOCK,.44*side,height,-.34,.29,.26,.23);
            }
        }
        return model;
    }

    private static void wheel(List<Part> model,int side,int axle,boolean close) {
        double x=CarriageFrame.TRACK*side;
        if (!close) {
            // At a distance two superimposed squares form the same octagonal silhouette.
            double width=Math.sqrt(2)*AXLE_Y;
            for (int n=0;n<2;n++)
                model.add(new Part(Blocks.DARK_OAK_PLANKS,x,0,0,.17,width,width,n*Math.PI/4,axle,false));
            return;
        }
        double r=AXLE_Y-.0675;
        for(int i=0;i<8;i++) {
            double a=i*Math.PI/4;
            model.add(new Part(Blocks.DARK_OAK_WOOD,x,r*Math.cos(a),r*Math.sin(a),
                    .19,.135,.41,a,axle,false));
        }
        for(int i=0;i<3;i++)
            model.add(new Part(Blocks.STRIPPED_OAK_WOOD,x,0,0,.13,.082,.86,i*Math.PI/3,axle,true));
    }
}

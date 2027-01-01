package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.entity.animal.horse.Variant;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.evacuation.MillSession;
import ru.lastbahmut.evacuation.MillSession.Wagon;
import ru.lastbahmut.evacuation.Withdrawal;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.transport.PassengerTrip;

/** One transient model per wagon, shared by all nearby observers. Cargo and progress belong to MillSession. */
final class WagonModels {
    private static final BattleMap MAP = BattleMap.load("mill");
    private static final double Y = MAP.point("yard").y();
    private static final double EAST = MAP.point("yard").x()+0.5;
    private static final double WEST = MAP.point("westA").x()+0.5;
    private static final double START = MAP.point("yard").z()+0.5;
    private static final double END = MAP.point("ward").z()+0.5;
    private static final double TURN = EAST-WEST;
    private static final double SOUTH = TURN+END-START;
    private static final double LENGTH = SOUTH+TURN;
    private static final double HORSE = 3.12;
    private static final double AXLE_Y = .54;
    private static final double AXLE_Z = 1.10;
    private final Map<String,Cart> carts=new HashMap<>();

    void clear() {
        carts.values().forEach(Cart::clear);
        carts.clear();
    }

    void hamlet(ServerLevel level,ru.lastbahmut.evacuation.Hamlet event,double nearest) {
        var cart=carts.computeIfAbsent("hamlet",key->new Cart(true));
        cart.update(level,new Pose(event.x(),event.z(),event.yaw()),nearest,event.passengers(),event.boxes(),
                false,"§6Последний обоз  §f"+event.view(false).status());
        if(cart.horse!=null)cart.horse.addTag("lb.hamlet");
    }

    void construction(ServerLevel level,ru.lastbahmut.engineering.ConstructionWagon wagon) {
        double nearest=Double.POSITIVE_INFINITY;
        if(wagon.running())for(var player:level.players())
            nearest=Math.min(nearest,player.distanceToSqr(wagon.x(),Y,wagon.z()));
        if(nearest>96*96 || level.getChunkSource().getChunkNow((int)wagon.x()>>4,(int)wagon.z()>>4)==null){
            clear();return;
        }
        var cart=carts.computeIfAbsent("works",k->new Cart(false));
        int boxes=Math.ceilDiv(wagon.load(),4);
        cart.update(level,new Pose(wagon.x(),wagon.z(),wagon.yaw()),nearest,0,boxes,false,
                "§6Бригада "+wagon.passengers()+"  §f"+wagon.status(),true);
        if(cart.horse!=null)cart.horse.getPersistentData().putLong("lbRide",wagon.passengerVehicle().id());
    }

    void passengers(ServerLevel level,Match m,List<ServerPlayer> players,List<PassengerTrip.Vehicle> wagons,
                    Map<String,PassengerTrip> rides) {
        Set<String> seen=new HashSet<>();
        for(var v:wagons) {
            if(v.id()<=0)continue;
            Entity pack=m.actors.mule(v.id());
            if(pack==null || !pack.isAlive())continue;
            double nearest=Double.POSITIVE_INFINITY;
            for(var p:players)nearest=Math.min(nearest,p.distanceToSqr(v.x(),Y,v.z()));
            if(nearest>64*64 || level.getChunkSource().getChunkNow((int)v.x()>>4,(int)v.z()>>4)==null)continue;
            String key="freight-"+v.id();
            seen.add(key);
            var cart=carts.computeIfAbsent(key,k->new Cart(false));
            cart.mule=pack;
            cart.update(level,new Pose(v.x(),v.z(),v.yaw()),nearest,0,v.boxes(),false,v.title(),true);
        }
        for(var entry:rides.entrySet()) {
            var r=entry.getValue();
            if(r.vehicle()!=0 || level.getChunkSource().getChunkNow((int)r.x()>>4,(int)r.z()>>4)==null)continue;
            String key=entry.getKey();
            seen.add(key);
            var cart=carts.computeIfAbsent(key,k->new Cart(true));
            cart.guards=Math.min(4,r.guards().size());
            cart.update(level,new Pose(r.x(),r.z(),r.yaw()),0,0,0,false,
                    "§b"+r.title()+(cart.guards==0?"":"  §fОхранение · "+r.guards().size()),true);
        }
        carts.entrySet().removeIf(entry->{
            if(seen.contains(entry.getKey()))return false;
            entry.getValue().clear();
            return true;
        });
    }

    void update(ServerLevel level,MillSession.View view,List<ServerPlayer> players) {
        Set<String> seen=new HashSet<>();
        for (Wagon wagon:view.wagons()) {
            double nearest=Double.MAX_VALUE;
            for (var player:players) {
                double x=wagon.x()-player.getX(),z=wagon.z()-player.getZ();
                nearest=Math.min(nearest,x*x+z*z);
            }
            if (nearest>96*96 || level.getChunkSource().getChunkNow((int)wagon.x()>>4,(int)wagon.z()>>4)==null) continue;
            if (!seen.add(wagon.id())) continue;
            var cart=carts.computeIfAbsent(wagon.id(),id -> new Cart(id.equals("A")));
            cart.update(level,wagon,nearest);
        }
        carts.entrySet().removeIf(entry -> {
            if (seen.contains(entry.getKey())) return false;
            entry.getValue().clear();
            return true;
        });
    }

    void ambulances(ServerLevel level,List<Rescue.Wagon> wagons,List<ServerPlayer> players) {
        Set<String> seen = new HashSet<>();
        for (var wagon : wagons) {
            double nearest = Double.MAX_VALUE;
            for (var player : players)
                nearest = Math.min(nearest,player.distanceToSqr(wagon.x(),Y,wagon.z()));
            if (nearest > 96*96 || level.getChunkSource().getChunkNow((int)wagon.x()>>4,(int)wagon.z()>>4)==null) continue;
            String id = "medical-" + wagon.id();
            if (!seen.add(id)) continue;
            var cart = carts.computeIfAbsent(id,ignored -> new Cart(wagon.id()==1));
            int passengers = wagon.aboard() - (wagon.unloading() > 0 ? 1 : 0);
            cart.update(level,new Pose(wagon.x()+.5,wagon.z()+.5,wagon.yaw()),nearest,
                    passengers,0,false,"§a✚ " + wagon.id() + "  §f" + passengers + "/3");
        }
        carts.entrySet().removeIf(entry -> {
            if (seen.contains(entry.getKey())) return false;
            entry.getValue().clear();
            return true;
        });
    }

    void withdrawal(ServerLevel level,List<Withdrawal.Wagon> wagons,List<ServerPlayer> players) {
        Set<String> seen = new HashSet<>();
        for(var w:wagons){
            double a=Math.toRadians(w.yaw());
            double lane=switch(w.id()%100){case 2->-2.15; case 3->2.15; default->0;};
            double x=w.x()+.5+lane*Math.cos(a);
            double z=w.z()+.5+lane*Math.sin(a);
            if(w.relief()){
                x-=Math.sin(a)*4.7;
                z+=Math.cos(a)*4.7;
            }
            double nearest=Double.MAX_VALUE;
            for(var p:players)nearest=Math.min(nearest,p.distanceToSqr(x,Y,z));
            if(nearest>96*96 || level.getChunkSource().getChunkNow((int)x>>4,(int)z>>4)==null)continue;
            String id="withdraw-"+w.id();
            if(!seen.add(id))continue;
            var cart=carts.computeIfAbsent(id,key->new Cart(w.id()%2!=0));
            String name=(w.broken()?"§c":"§6")+(w.relief()?w.phase():"Отход №"+w.id()+"  §f"+w.phase()+
                    " · "+w.boxes()+" ящ. · "+w.passengers()+" ран.");
            cart.update(level,new Pose(x,z,w.yaw()),nearest,Math.min(3,w.passengers()),w.boxes(),false,name);
        }
        carts.entrySet().removeIf(entry->{
            if(seen.contains(entry.getKey()))return false;
            entry.getValue().clear();
            return true;
        });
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

    private record Pose(double x,double z,float yaw) {
        double atX(double ahead) { return x-Math.sin(Math.toRadians(yaw))*ahead; }
        double atZ(double ahead) { return z+Math.cos(Math.toRadians(yaw))*ahead; }
    }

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

    private record Load(int patients,int boxes,boolean gun,boolean close,boolean construction,int guards) {}
    private static final class Cart {
        private final boolean first;
        private final Map<Part,Display.BlockDisplay> parts=new LinkedHashMap<>();
        private Horse horse;
        private Entity mule;
        private int guards;
        private Pose previous;
        private Load load;
        private String label;
        private double roll;

        Cart(boolean first) { this.first=first; }

        void clear() {
            if (horse!=null) horse.discard();
            parts.values().forEach(part->{if(part!=null)part.discard();});
            parts.clear();
        }

        void update(ServerLevel level,Wagon wagon,double nearest) {
            update(level,pose(wagon),nearest,wagon.patients(),wagon.boxes(),wagon.gun(),
                    (first?"§bА":"§6Б")+"  §f"+wagon.patients()+" ран.  "+wagon.boxes()+" ящ."+(wagon.gun()?"  ⚒":""));
        }

        void update(ServerLevel level,Pose at,double nearest,int patients,int boxes,boolean gun,String name) {
            update(level,at,nearest,patients,boxes,gun,name,false);
        }
        void update(ServerLevel level,Pose at,double nearest,int patients,int boxes,boolean gun,String name,boolean construction) {
            if (previous!=null) {
                float turn=Mth.wrapDegrees(at.yaw-previous.yaw);
                // When the span falls, turn the team around instead of flipping it in a single frame.
                if (Math.abs(turn)>35) at=new Pose(at.x,at.z,previous.yaw+Math.clamp(turn,-35f,35f));
                roll=(roll+Math.toDegrees(Math.hypot(previous.x-at.x,previous.z-at.z)/AXLE_Y))%360;
            }
            boolean moved=!at.equals(previous);
            int detailDistance=load!=null && load.close?52:44;
            Load current=new Load(patients,boxes,gun,nearest<=detailDistance*detailDistance,construction,guards);
            if (!current.equals(load)) {
                var wanted=geometry(first,current);
                var keys=new HashSet<>(wanted);
                parts.entrySet().removeIf(e->{
                    if (keys.contains(e.getKey())) return false;
                    if (e.getValue()!=null) e.getValue().discard();
                    return true;
                });
                for (Part part:wanted) parts.putIfAbsent(part,null);
                load=current;
            }
            if(!name.equals(label)) {
                label=name;
                if (horse!=null) horse.setCustomName(Component.literal(label));
            }
            // Only a changed load/LOD creates or removes parts. Parked displays receive no motion packets.
            for (var entry:parts.entrySet()) {
                Part part=entry.getKey();
                Display.BlockDisplay display=entry.getValue();
                boolean create=display==null || display.isRemoved();
                if (create) {
                    display=part.spawn(level,guards>0?4:2);
                    if (display==null) continue;
                }
                if (moved || create) {
                    double pivot=part.axle*AXLE_Z;
                    double height=Y+(part.axle==0?0:AXLE_Y);
                    display.moveTo(at.atX(pivot),height,at.atZ(pivot),at.yaw,part.rotating?(float)roll:0f);
                }
                if (create && level.addFreshEntity(display)) entry.setValue(display);
            }
            updateHorse(level,at);
            previous=at;
        }

        private void updateHorse(ServerLevel level,Pose pose) {
            double x=pose.atX(HORSE), z=pose.atZ(HORSE);
            if(level.getChunkSource().getChunkNow((int)x>>4,(int)z>>4)==null) return;
            if(mule!=null) {
                // Keep the original damageable draft animal as the only target of the convoy.
                mule.moveTo(x,Y,z,pose.yaw,0);
                mule.setYBodyRot(pose.yaw);
                mule.setYHeadRot(pose.yaw);
                return;
            }
            boolean spawn=horse==null || !horse.isAlive();
            if (spawn) {
                horse=EntityType.HORSE.create(level);
                if (horse==null) return;
                protect(horse);
                horse.setNoAi(true);
                horse.setPersistenceRequired();
                horse.setTamed(true);
                horse.setVariant(first?Variant.CHESTNUT:Variant.DARK_BROWN);
                horse.equipSaddle(new ItemStack(Items.SADDLE),null);
                horse.setCustomNameVisible(true);
                horse.setCustomName(Component.literal(label));
            }
            if (spawn || horse.distanceToSqr(x,Y,z)>.0001 || horse.getYRot()!=pose.yaw)
                horse.moveTo(x,Y,z,pose.yaw,0);
            horse.setDeltaMovement(Vec3.ZERO);
            horse.setYBodyRot(pose.yaw);
            horse.setYHeadRot(pose.yaw);
            if (spawn && !level.addFreshEntity(horse)) horse=null;
        }
    }

    private static void protect(Entity entity) {
        entity.addTag(Actors.ACTOR);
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
        // Axles pass through the chassis and end in exposed iron hubs.
        for(int axle : new int[]{-1,1}) {
            box(model,Blocks.IRON_BLOCK,0,AXLE_Y,axle*AXLE_Z,2.38,.22,.22);
            for (int side : new int[]{-1,1}) wheel(model,side,axle,load.close);
        }
        box(model,Blocks.DARK_OAK_PLANKS,0,.68,0,1.88,.18,3.54);
        box(model,Blocks.OAK_PLANKS,0,.81,0,1.83,.12,3.48);
        for (int side : new int[]{-1,1}) {
            box(model,Blocks.SPRUCE_PLANKS,.857*side,1.09,0,.12,.50,3.5);
            box(model,Blocks.STRIPPED_OAK_WOOD,.86*side,1.37,0,.14,.08,3.6);
            box(model,Blocks.SPRUCE_PLANKS,0,1.08,side*1.68,1.62,.45,.12);
            if (load.close) {
                for (double z : new double[]{-1.64,0,1.64})
                    box(model,Blocks.DARK_OAK_LOG,side*.928,1.14,z,.068,.62,.14);
                box(model,Blocks.LANTERN,.79*side,1.65,-1.62,.55,.72,.55);
            }
            // The breast strap and traces rise from the shaft ends to the saddle.
            box(model,Blocks.STRIPPED_SPRUCE_WOOD,.61*side,.78,2.48,.10,.12,2.48);
            box(model,Blocks.DARK_OAK_PLANKS,.61*side,1.03,3.56,.10,.56,.11);
            if (load.close)
                model.add(new Part(Blocks.BROWN_TERRACOTTA,.56*side,1.30,2.55,.055,.055,2.34,-.13,0,false));
        }
        box(model,Blocks.DARK_OAK_PLANKS,0,1.24,3.62,1.28,.13,.10);
        box(model,Blocks.STRIPPED_OAK_WOOD,0,1.27,1.45,1.60,.14,.45);
        box(model,first?Blocks.CYAN_WOOL:Blocks.ORANGE_WOOL,0,1.41,1.44,1.55,.14,.41);
        if(load.construction) {
            box(model,Blocks.SPRUCE_PLANKS,0,1.10,-1.764,1.64,.58,.11);
        } else {
            box(model,Blocks.WHITE_CONCRETE,0,1.10,-1.764,.69,.60,.05);
            box(model,Blocks.RED_CONCRETE,0,1.10,-1.802,.17,.48,.04);
            box(model,Blocks.RED_CONCRETE,0,1.10,-1.804,.49,.16,.04);
        }

        for(int i=0;i<load.guards;i++) {
            double side=i%2==0?1:-1,z=i<2?-.25:-1.12;
            box(model,Blocks.DARK_OAK_PLANKS,.46*side,1.05,z,.68,.26,.56);
            box(model,Blocks.BLUE_TERRACOTTA,.56*side,1.49,z,.44,.69,.52);
            box(model,Blocks.BROWN_WOOL,.56*side,1.39,z,.47,.12,.55);
            box(model,Blocks.TERRACOTTA,.54*side,2.01,z,.44,.42,.45);
            box(model,Blocks.BLACK_WOOL,.53*side,2.25,z,.55,.16,.53);
            box(model,Blocks.BLUE_TERRACOTTA,.48*side,2.36,z,.59,.09,.55);
            box(model,Blocks.GOLD_BLOCK,.245*side,2.25,z,.06,.09,.09);
        }
        for (int i=0;i<load.patients;i++) {
            double y=.96+i*.26;
            box(model,Blocks.WHITE_WOOL,0,y,-.92,1.51,.24,1.26);
            if (load.close) {
                box(model,Blocks.LIGHT_GRAY_WOOL,.56,y+.06,-.92,.34,.19,1.23);
                box(model,Blocks.RED_WOOL,-.42,y,-.92,.13,.255,1.27);
            }
        }
        // A visible package represents up to two boxes. Exact totals stay on the team label.
        for(int i=0;i<(load.boxes+1)/2 && i<7;i++) {
            double x=(i%2==0?-.38:.38),z=i%4<2?.13:.84;
            box(model,i%3==0?Blocks.BARREL:Blocks.STRIPPED_SPRUCE_LOG,x,1.20+i/4*.67,z,.71,.65,.66);
            if(load.close && i%3!=0)
                box(model,Blocks.DARK_OAK_PLANKS,x,1.20+i/4*.67,z,.095,.66,.68);
        }
        if(load.gun) {
            box(model,Blocks.POLISHED_DEEPSLATE,0,1.72,.38,.50,.44,2.27);
            box(model,Blocks.COAL_BLOCK,0,1.72,-.78,.53,.48,.18);
            box(model,Blocks.IRON_BLOCK,0,1.72,.96,.53,.47,.16);
            for(int side:new int[]{-1,1})
                box(model,Blocks.DARK_OAK_LOG,.43*side,1.74,.34,.21,.76,.76);
        }
        return model;
    }

    private static void wheel(List<Part> model,int side,int axle,boolean close) {
        double x=1.04*side;
        if (!close) {
            // At a distance two superimposed squares form the same octagonal silhouette.
            for (int n=0;n<2;n++)
                model.add(new Part(Blocks.DARK_OAK_PLANKS,x,0,0,.17,.91,.91,n*Math.PI/4,axle,false));
            return;
        }
        double r=.44;
        for(int i=0;i<8;i++) {
            double a=i*Math.PI/4;
            model.add(new Part(Blocks.DARK_OAK_WOOD,x,r*Math.cos(a),r*Math.sin(a),
                    .19,.135,.41,a,axle,false));
        }
        for(int i=0;i<3;i++)
            model.add(new Part(Blocks.STRIPPED_OAK_WOOD,x,0,0,.13,.082,.86,i*Math.PI/3,axle,true));
    }
}

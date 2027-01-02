package ru.lastbahmut.siege;

import ru.lastbahmut.maps.Grid;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import ru.lastbahmut.maps.BattleMap;

/** Damage is scoped to a finite set of original arena cells, never to arbitrary saved block data. */
public final class BattleDamage {
    public static final int REPAIR_TICKS = 200, DUTY_TICKS = 3*REPAIR_TICKS, SMOKE_TICKS = 300, SMOKE_RADIUS = 8;
    private static final int MAX_SITES = 256;
    public enum Surface { ROAD, RUT, COBBLESTONE, STONE_BRICKS, DEEPSLATE, COBBLED_DEEPSLATE, BARS }
    public record Cell(int x,int y,int z,Surface original) {}
    public record Gate(int x,int z,int side) {}
    public record Cloud(double x,double y,double z,long until) {}
    public record Damage(long id, int x, int z, boolean gate, List<Cell> cells) {
        public Damage { cells=List.copyOf(cells); }
        public String title() { return gate ? "Пролом ворот" : "Воронка"; }
        public double distance2(double atX,double atZ) {
            double dx=atX-x-.5,dz=atZ-z-.5;
            return dx*dx+dz*dz;
        }
    }
    public record Repair(long damage, String worker, long due,boolean duty) {}

    private final List<Cloud> clouds = new ArrayList<>();
    private final List<Damage> breaches = new ArrayList<>();
    private final List<Repair> repairs = new ArrayList<>();
    private record Watch(long since,long last) {}
    private final java.util.Map<Long,Watch> watches=new java.util.LinkedHashMap<>();
    private long next = 1;

    public List<Cloud> clouds() { return List.copyOf(clouds); }
    public List<Damage> damage() { return List.copyOf(breaches); }
    public List<Repair> repairs() { return List.copyOf(repairs); }
    public int repairHands() { return (int)repairs.stream().filter(Repair::duty).count(); }
    public void obscure(double x,double y,double z,long now) {
        clouds.add(new Cloud(x,y,z,now+SMOKE_TICKS));
    }
    public void expire(long now) { clouds.removeIf(c -> now>=c.until); }
    public boolean smoke(double x,double z) {
        for (var c : clouds) {
            double dx=x-c.x,dz=z-c.z;
            if (c.y<=71 && dx*dx+dz*dz<=SMOKE_RADIUS*SMOKE_RADIUS) return true;
        }
        return false;
    }
    public boolean crater(double x,double z) {
        for (var d : breaches) if (!d.gate && d.distance2(x,z)<=12.25) return true;
        return false;
    }

    public static boolean bridge(BattleMap map,double x,double y,double z) {
        var at=map.point("bridge");
        return Math.abs(x-at.x()-.5)<=5 && Math.abs(z-at.z()-.5)<=5 && Math.abs(y-at.y())<4;
    }

    /** Match the arch and gate towers at both ends of each campaign fortress. */
    public static Gate gate(BattleMap map,double x,double y,double z) {
        if (map.sectors()==0) return null;
        for (boolean human : new boolean[]{true,false}) {
            var at=map.spawn(human);
            double dx=x-at.x()-.5, dz=z-at.z()-.5;
            if (Math.abs(dx)<=11 && Math.abs(Math.abs(dz)-34)<=4) {
                int gateZ=at.z()+(dz>0?34:-34);
                int floor=map.feet(at.x(),gateZ);
                if(y>=floor-2 && y<=floor+9)return new Gate(at.x(),gateZ,dx<0?-1:1);
            }
        }
        return null;
    }

    public static boolean road(BattleMap map,int x,int z) {
        if (map.sectors()==0 || x<2 || z<2 || x>=map.width()-2 || z>=map.length()-2) return false;
        var crossing=map.point("bridge");
        if (Math.abs(z-crossing.z())<=map.riverRadius()+2) return false;
        // The labelled objectives and their foundations are never a source of road blocks.
        for (var p : map.flags()) if (Math.abs(p.x()-x)<=3 && Math.abs(p.z()-z)<=3) return false;
        for (boolean human : new boolean[]{true,false})
            for (var p : map.magnets(human)) if (Math.abs(p.x()-x)<=5 && Math.abs(p.z()-z)<=5) return false;
        if (Math.abs(x-crossing.x())<=3 && z>=map.spawn(true).z()-3 && z<=map.spawn(false).z()+3) return true;
        var westA=map.point("westA");
        var westB=map.point("westB");
        if (x>=westA.x()-3 && x<=crossing.x()+3 && (Math.abs(z-westA.z())<=3 || Math.abs(z-westB.z())<=3))
            return true;
        if (Math.abs(x-westA.x())<=3 && z>=westA.z() && z<=westB.z()) return true;
        int west=Grid.laneX(0,map.width()),east=Grid.laneX(2,map.width()),depth=Grid.depth(map.length());
        if (x>=west-4 && x<=east+4 && Math.abs(z%depth-depth/2)<=2) return true;
        return (Math.abs(x-west)<=2 || Math.abs(x-east)<=2) && z>=depth/2-2 && z<=map.length()-depth/2+2
                && Math.abs(z-crossing.z())>=16;
    }

    public boolean mark(int x,int z,boolean gate,List<Cell> cells) {
        if (cells.isEmpty() || breaches.size()>=MAX_SITES) return false;
        for (Damage d : breaches) if (d.gate==gate && d.distance2(x+.5,z+.5)<=(gate?1:16)) return false;
        breaches.add(new Damage(next++,x,z,gate,cells));
        return true;
    }

    public Damage damage(long id) {
        for (Damage d : breaches) if (d.id==id) return d;
        return null;
    }

    public Repair assign(long id,String worker,long now,boolean duty) {
        var site=damage(id);
        if (site==null || worker==null || worker.isBlank()) throw new IllegalArgumentException("Участок не найден.");
        if (duty && site.gate) throw new IllegalArgumentException("Пролом ворот восстанавливает инженер.");
        for (Repair r : repairs) {
            if (worker.equals(r.worker)) throw new IllegalArgumentException("Вы уже заняты ремонтом.");
            if (id==r.damage) throw new IllegalArgumentException("На этом участке уже идёт ремонт.");
        }
        var task=new Repair(id,worker,now+(duty?DUTY_TICKS:REPAIR_TICKS),duty);
        watches.remove(id);
        repairs.add(task);
        return task;
    }
    public void interrupt(Repair repair) { repairs.remove(repair); }
    public boolean finish(Repair repair,long now) {
        if (now<repair.due || !repairs.remove(repair)) return false;
        return breaches.removeIf(d -> d.id==repair.damage);
    }

    /** Settlement owns the work and its materials. The terrain adapter owns the final cell check. */
    public boolean restoreGate(long id,boolean clear) {
        var site=damage(id);
        if(!clear || site==null || !site.gate || repairs.stream().anyMatch(r->r.damage==id))return false;
        watches.remove(id);
        return breaches.remove(site);
    }

    /** The garrison needs 45 clear seconds. Booking the same tick twice cannot speed up the job. */
    public boolean mend(long id,long now,boolean clear,Runnable pay) {
        var site=damage(id);
        if(site==null || !site.gate || !clear || repairs.stream().anyMatch(r->r.damage==id)) {
            watches.remove(id);
            return false;
        }
        var watch=watches.get(id);
        long start=watch==null || now-watch.last()>20?now:watch.since();
        if(now-start<45*20) {
            watches.put(id,new Watch(start,now));
            return false;
        }
        pay.run();
        watches.remove(id);
        return breaches.remove(site);
    }

    public void validate(BattleMap map,long now) {
        require(next>0 && next<Long.MAX_VALUE && breaches.size()<=MAX_SITES && repairs.size()<=12 && clouds.size()<=1026);
        var ids = new HashSet<Long>();
        var positions = new HashSet<Long>();
        for (Damage d : breaches) {
            require(d.id>0 && d.id<next && ids.add(d.id) && !d.cells.isEmpty() && d.cells.size()<=96);
            Gate gate = gate(map,d.x+.5,map.feet(d.x,d.z)+1,d.z+.5);
            if (d.gate) require(gate!=null && d.x==gate.x+gate.side*7 && d.z==gate.z);
            else require(road(map,d.x,d.z));
            for (var c : d.cells) {
                require(c.original!=null && c.x>=1 && c.z>=1 && c.x<map.width()-1 && c.z<map.length()-1
                        && c.y>=-64 && c.y<320 && positions.add(((long)c.x<<32)+((long)c.z<<10)+c.y+64));
                if (d.gate) {
                    int dx=(c.x-gate.x)*gate.side;
                    int height=c.y-map.feet(gate.x,gate.z);
                    require(c.original!=Surface.ROAD && c.original!=Surface.RUT
                            && ((dx>=6 && dx<=9 && Math.abs(c.z-gate.z)<=3 && height>=0 && height<=2)
                            || (dx>=1 && dx<=5 && c.z==gate.z && height==5 && c.original==Surface.BARS)));
                } else require(c.y==map.feet(c.x,c.z)-1 && (c.original==Surface.ROAD || c.original==Surface.RUT)
                        && road(map,c.x,c.z) && d.distance2(c.x+.5,c.z+.5)<=9);
            }
        }
        var workers = new HashSet<String>();
        for (var r : repairs)
            require(ids.remove(r.damage) && r.worker!=null && !r.worker.isBlank() && workers.add(r.worker)
                    && (!r.duty || !damage(r.damage).gate) && r.due>=0 && r.due<=now+(r.duty?DUTY_TICKS:REPAIR_TICKS));
        for(var e:watches.entrySet()) {
            var w=e.getValue();
            require(ids.remove(e.getKey()) && damage(e.getKey()).gate && w.since>=0 && w.since<=w.last
                    && w.last<=now && w.last-w.since<45*20);
        }
        for (var c : clouds) require(c.x>=0 && c.x<map.width() && c.z>=0 && c.z<map.length()
                && c.y>=-64 && c.y<320 && c.until>=now && c.until<=now+SMOKE_TICKS);
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Повреждён реестр осады.");
    }
}

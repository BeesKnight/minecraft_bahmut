package ru.lastbahmut.engineering.roads;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.MapPlan.Tile;
import ru.lastbahmut.maps.SiteAccess;

/** Server ledger for player-built roads. The transport graph is derived, never serialized.
 * An order owns its unbuilt footprint until completion or explicit cancellation. */
public final class RoadNetwork {
    public static final int MAX_NODES=32, MAX_STEPS=512;
    private static final int CAP=65536;
    public enum Issue { NONE, INVALID, STALE, PROTECTED, BLOCKED, OCCUPIED, WATER, UNSUPPLIED,
        BRIDGE, SLOPE, RESERVED, COMPLETE, FUNDS, CHANGED, LIMIT }
    public enum Surface { GROUND, ROAD, PROTECTED, BLOCKED, OCCUPIED, WATER, UNSUPPLIED, BRIDGE, RUBBLE }
    public enum Stage { BASE, PAVED, RESTORE, DAMAGED }
    public record Node(int x,int z) {}
    public record Terrain(int feet,Surface surface,Tile tile,boolean trim) {
        public Terrain(int feet,Surface surface){this(feet,surface,Tile.DIRT);}
        public Terrain(int feet,Surface surface,Tile tile){this(feet,surface,tile,false);}
    }
    /** Feet are surveyed at the proposed carriageway, after shaving a single loose snow crest. */
    public record Cell(int x,int feet,int z,Tile original,boolean trim) {
        public Cell(int x,int feet,int z,Tile original){this(x,feet,z,original,false);}
    }
    public record Section(Node center,List<Cell> cells,boolean repair) {
        public Section {cells=List.copyOf(cells);}
        public int ticks(){return cells.size()*(repair?10:12);}
        public int cost(){return Math.ceilDiv(cells.size(),repair?9:6);}
    }
    public record Quote(long revision,List<Section> sections,int cost,int ticks,Issue issue,Node blockedAt,
                        List<Node> junctions) {
        public boolean allowed(){return issue==Issue.NONE;}
    }
    public record Order(int id,Quote quote) {}
    @FunctionalInterface public interface Ground {Terrain at(int x,int z);}
    /** A stage is atomic. Return false without writing if the expected blocks no longer match. */
    @FunctionalInterface public interface Builder {boolean apply(Section section,Stage stage);}

    private static final class Job {
        final List<Section> sections;
        int cursor,work;
        boolean prepared;
        Job(List<Section> sections){this.sections=sections;}
        Section current(){return sections.get(cursor);}
    }
    private final Map<Integer,Cell> finished=new LinkedHashMap<>();
    private final Set<Integer> damage=new HashSet<>();
    private final Map<Integer,Job> jobs=new LinkedHashMap<>();
    private transient Set<Integer> held;
    private int sequence;
    private long revision;
    private static int key(int x,int z){return z*Grid.LONG_WIDTH+x;}
    private static int key(Cell c){return key(c.x,c.z);}
    private static boolean inside(int x,int z){return x>=0 && z>=0 && x<Grid.LONG_WIDTH && z<Grid.LONG_LENGTH;}
    private Set<Integer> held(){
        if(held==null) {
            held=new HashSet<>();
            for(var job:jobs.values())for(int i=job.cursor;i<job.sections.size();i++)
                for(Cell c:job.sections.get(i).cells)held.add(key(c));
        }
        return held;
    }
    public boolean reserved(int x,int z){return inside(x,z) && held().contains(key(x,z));}
    public boolean blocked(int x,int z){return inside(x,z) && damage.contains(key(x,z));}
    public boolean paved(int x,int z){return inside(x,z) && finished.containsKey(key(x,z)) && !blocked(x,z);}
    public long revision(){return revision;}
    public Section current(int id){Job j=jobs.get(id);return j==null?null:j.current();}
    public List<Section> remaining(int id){
        Job j=jobs.get(id);
        return j==null?List.of():List.copyOf(j.sections.subList(j.cursor,j.sections.size()));
    }
    public int workLeft(int id){
        Job j=jobs.get(id);
        return j==null?0:remaining(id).stream().mapToInt(Section::ticks).sum()-j.work;
    }
    public Set<Integer> active(){return Set.copyOf(jobs.keySet());}

    private Quote deny(Issue issue,Node at){return new Quote(revision,List.of(),0,0,issue,at,List.of());}
    public Quote quote(List<Node> line,Ground ground){return price(line,ground,false);}
    public Quote quoteRepair(List<Node> line,Ground ground){return price(line,ground,true);}

    // Interpolate in the dominant axis; nearest integer ties go to the same cell in either direction.
    private static List<Node> raster(List<Node> line){
        if(line==null || line.isEmpty() || line.size()>MAX_NODES)return List.of();
        var out=new ArrayList<Node>();
        for(Node b:line){
            if(b==null || !inside(b.x,b.z))return List.of();
            if(out.isEmpty()){out.add(b);continue;}
            Node a=out.getLast();
            int dx=b.x-a.x,dz=b.z-a.z,n=Math.max(Math.abs(dx),Math.abs(dz));
            if(n==0 || n+out.size()>MAX_STEPS)return List.of();
            for(int i=1;i<=n;i++)out.add(new Node(a.x+Math.round((float)i*dx/n),a.z+Math.round((float)i*dz/n)));
        }
        return out;
    }
    private Quote price(List<Node> line,Ground ground,boolean repair){
        var points=raster(line);
        if(points.isEmpty() || !repair && points.size()<2)return deny(Issue.INVALID,null);
        var sections=new ArrayList<Section>();
        var junctions=new ArrayList<Node>();
        var seen=new HashMap<Node,Terrain>();
        int cost=0,ticks=0,area=0;
        // A three-wide sweep also covers the inside and outside corners of a diagonal bend.
        for(int i=0;i<points.size();i+=4) {
            int end=Math.min(i+4,points.size());
            var cells=new ArrayList<Cell>();
            for(int j=i;j<end;j++){
                Node p=points.get(j);
                int min=Integer.MAX_VALUE,max=Integer.MIN_VALUE;
                for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                    int x=p.x+dx,z=p.z+dz;
                    var at=new Node(x,z);
                    if(!inside(x,z))return deny(Issue.PROTECTED,at);
                    if(repair && !blocked(x,z))continue;
                    Terrain t=seen.get(at);
                    if(t==null) {
                        t=ground.at(x,z);
                        seen.put(at,t);
                        if(reserved(x,z))return deny(Issue.RESERVED,at);
                        Issue error=check(t,repair);
                        if(error!=Issue.NONE)return deny(error,at);
                        if(!repair && (t.surface==Surface.ROAD || paved(x,z)))junctions.add(at);
                        else {
                            if(!repair && blocked(x,z))return deny(Issue.BLOCKED,at);
                            Cell cell=repair?finished.get(key(x,z)):new Cell(x,t.feet,z,t.tile,t.trim);
                            if(cell.feet!=t.feet)return deny(Issue.CHANGED,at);
                            cells.add(cell);
                        }
                    }
                    min=Math.min(min,t.feet);
                    max=Math.max(max,t.feet);
                    if(!repair && max-min>1)return deny(Issue.SLOPE,at);
                }
            }
            if(cells.isEmpty())continue;
            var section=new Section(points.get((i+end-1)/2),cells,repair);
            sections.add(section);
            cost+=section.cost();
            ticks+=section.ticks();
            area+=cells.size();
        }
        if(sections.isEmpty())return deny(Issue.COMPLETE,null);
        if(jobs.size()>=128 || !repair && (finished.size()+held().size()+area>CAP))return deny(Issue.LIMIT,null);
        return new Quote(revision,List.copyOf(sections),cost,ticks,Issue.NONE,null,List.copyOf(junctions));
    }
    private static Issue check(Terrain t,boolean repair){
        return switch(t.surface){
            case ROAD,GROUND -> repair?Issue.CHANGED:Issue.NONE;
            case RUBBLE -> repair?Issue.NONE:Issue.BLOCKED;
            default -> Issue.valueOf(t.surface.name());
        };
    }

    public Order order(long version,List<Node> line,Ground ground,IntPredicate reserve){
        return approve(version,line,ground,reserve,false);
    }
    public Order repair(long version,List<Node> line,Ground ground,IntPredicate reserve){
        return approve(version,line,ground,reserve,true);
    }
    private Order approve(long version,List<Node> line,Ground ground,IntPredicate reserve,boolean repair){
        if(version!=revision)return new Order(0,deny(Issue.STALE,null));
        Quote q=price(line,ground,repair);
        if(!q.allowed())return new Order(0,q);
        if(!reserve.test(q.cost))return new Order(0,deny(Issue.FUNDS,null));
        for(var s:q.sections)for(var c:s.cells)held().add(key(c));
        jobs.put(++sequence,new Job(q.sections));
        revision++;
        return new Order(sequence,q);
    }

    /** At most one section per delivery. A blocked or changed site consumes no work or payment. */
    public Issue advance(int id,int workTicks,Ground ground,Builder builder){
        Job j=jobs.get(id);
        if(j==null || workTicks<=0)return Issue.INVALID;
        Section s=j.current();
        for(Cell c:s.cells){
            Terrain t=ground.at(c.x,c.z);
            Issue error=check(t,s.repair);
            if(error!=Issue.NONE)return error;
            Tile expected=j.prepared?Tile.DIRT:s.repair?Tile.COBBLESTONE:c.original;
            if(t.feet!=c.feet || t.tile!=expected || !s.repair &&
                    (t.surface!=Surface.GROUND || t.trim!=(!j.prepared && c.trim)))return Issue.CHANGED;
        }
        int next=j.work+Math.min(workTicks,s.ticks()-j.work);
        if(!j.prepared && next>=s.ticks()/2){
            if(!builder.apply(s,Stage.BASE))return Issue.CHANGED;
            j.prepared=true;
            revision++;
        }
        if(next<s.ticks()){j.work=next;return Issue.NONE;}
        if(!builder.apply(s,Stage.PAVED))return Issue.CHANGED;
        for(var c:s.cells){
            held().remove(key(c));
            finished.put(key(c),c);
            damage.remove(key(c));
        }
        j.prepared=false;
        j.work=0;
        if(++j.cursor==j.sections.size())jobs.remove(id);
        revision++;
        return Issue.NONE;
    }
    /** Release the undelivered/unspent sections only. -1 leaves the order intact for a retry. */
    public int cancel(int id,Builder builder){
        Job j=jobs.get(id);
        if(j==null)return 0;
        if(j.prepared && !builder.apply(j.current(),Stage.RESTORE))return -1;
        int release=0;
        for(Section s:remaining(id)){
            for(Cell c:s.cells)held().remove(key(c));
            release+=s.cost();
        }
        jobs.remove(id);
        revision++;
        return release;
    }
    /** Map-only damage uses a disc. A shell strike is a sphere centred on its actual hit. */
    public int damage(int x,int z,int radius,Builder builder){
        return damage(x,null,z,radius,builder);
    }
    public int damage(int x,double y,int z,int radius,Builder builder){
        return Double.isFinite(y)?damage(x,Double.valueOf(y),z,radius,builder):0;
    }
    private int damage(int x,Double y,int z,int radius,Builder builder){
        if(radius<0 || radius>64 || !inside(x,z))return 0;
        var cells=new ArrayList<Cell>();
        for(int u=x-radius;u<=x+radius;u++)for(int v=z-radius;v<=z+radius;v++){
            int horizontal=(x-u)*(x-u)+(z-v)*(z-v);
            if(horizontal>radius*radius || !paved(u,v))continue;
            var cell=finished.get(key(u,v));
            double dy=y==null?0:y-cell.feet();
            if(horizontal+dy*dy<=radius*radius)cells.add(cell);
        }
        if(cells.isEmpty() || !builder.apply(new Section(new Node(x,z),cells,false),Stage.DAMAGED))return 0;
        for(Cell c:cells)damage.add(key(c));
        revision++;
        return cells.size();
    }
    /** Complete replacement layer, also used immediately after a restart. */
    public List<MapPlan.Change> changes(){
        var out=new ArrayList<MapPlan.Change>();
        for(Cell c:finished.values()) {
            if(damage.contains(key(c)) && prepared(c))continue;
            RoadMap.append(out,c,damage.contains(key(c))?Stage.DAMAGED:Stage.PAVED,false);
        }
        for(Job j:jobs.values())if(j.prepared)out.addAll(RoadMap.changes(j.current(),Stage.BASE));
        return List.copyOf(out);
    }
    private boolean prepared(Cell c){
        if(!reserved(c.x,c.z))return false;
        for(Job j:jobs.values())if(j.prepared && j.current().cells.contains(c))return true;
        return false;
    }
    public void validate(BattleMap map){
        if(sequence<0 || sequence==Integer.MAX_VALUE || revision<sequence || revision==Long.MAX_VALUE || finished.size()>CAP || jobs.size()>128 || !finished.keySet().containsAll(damage))
            throw new IllegalStateException("road.ledger");
        finished.forEach((k,c)->{
            if(k!=key(c) || !valid(c,map))throw new IllegalStateException("road.surface");
        });
        var reserved=new HashSet<Integer>();
        jobs.forEach((id,j)->{
            if(id<=0 || id>sequence || j.cursor<0 || j.cursor>=j.sections.size() || j.sections.size()>MAX_STEPS/4
                    || j.work<0 || j.work>=j.current().ticks()
                    || j.work>=j.current().ticks()/2 && !j.prepared)throw new IllegalStateException("road.job");
            for(Section s:remaining(id)){
                if(s.cells.isEmpty() || s.cells.size()>24 || s.center.x<1 || s.center.x>=map.width()-1
                        || s.center.z<1 || s.center.z>=map.length()-1)throw new IllegalStateException("road.section");
                for(Cell c:s.cells)if(!valid(c,map) || !reserved.add(key(c)) || s.repair!=damage.contains(key(c))
                        || Math.abs(s.center.x-c.x)>3 || Math.abs(s.center.z-c.z)>3
                        || (s.repair?!c.equals(finished.get(key(c))):finished.containsKey(key(c))))throw new IllegalStateException("road.hold");
            }
        });
    }
    private static boolean valid(Cell c,BattleMap map){
        return c.x>0 && c.x<map.width()-1 && c.z>0 && c.z<map.length()-1
                && c.feet+(c.trim?1:0)==map.feet(c.x,c.z) && !SiteAccess.protectedCell(map,c.x,c.z)
                && (!c.trim || c.original==Tile.SNOW_BLOCK && RoadMap.crest(map,MapPlan.forMap(map),c.x,c.z))
                && RoadMap.soil(c.original);
    }
}

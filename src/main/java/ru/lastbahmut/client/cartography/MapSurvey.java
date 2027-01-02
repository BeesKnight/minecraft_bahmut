package ru.lastbahmut.client.cartography;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import ru.lastbahmut.api.TerrainWindow;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.api.TerrainWindow.Column;
import ru.lastbahmut.api.TerrainWindow.Road;
import ru.lastbahmut.api.TerrainWindow.Versions;

/**
 * Recipient-only relief. The network adapter supplies replacements on the client thread.
 * A missing cell is unknown, never a flat or passable square. Layers are independent.
 */
public final class MapSurvey {
    public static final int SIDE=32;
    public enum Feature { GROUND, ROAD, WORK, BLOCKED, FORD, BRIDGE, COVER, GATE, LADDER, DAMAGED, IMPASSABLE }
    /** Absolute foot coordinates, with support at y-1. */
    public record Cell(int x,int y,int z,Feature feature) {}
    public record Tile(int column,int row,int floor,long version,List<Cell> cells) {
        public Tile {cells=List.copyOf(cells);}
    }
    public record Run(int x,int z,int length,int argb) {}
    /** Absolute foot coordinates on the route, not a second application of terrain costs. */
    public record Point(int x,int y,int z) {}
    public enum Status { READY, ARRIVED, CALCULATING, NO_PATH }
    public record Trip(String booking,long ticks,long detourTicks,List<Point> points,Status status) {
        public Trip(String booking,long ticks,long detourTicks,List<Point> points) {
            this(booking,ticks,detourTicks,points,ticks<0?Status.CALCULATING:ticks==0?Status.ARRIVED:Status.READY);
        }
        public Trip {points=List.copyOf(points);}
    }

    private static MapSurvey current;
    public static void reset(){current=null;}
    public static void bind(String campaign,String profile,int width,int length,long revision) {
        if(width<=0 || length<=0 || campaign.isBlank()){reset();return;}
        if(current==null || !current.match.equals(campaign) || !current.profile.equals(profile)
                || current.width!=width || current.length!=length)current=new MapSurvey(campaign,profile,width,length);
        if(current.revision!=revision){current.revision=revision;current.trip=null;}
    }

    /** Read this reference afresh on each delivery to avoid crossing campaigns. */
    public static MapSurvey forMap(String campaign,String profile) {
        return current!=null && current.match.equals(campaign) && current.profile.equals(profile)?current:null;
    }

    private record Key(int column,int row,int floor) {}
    private static final Feature[] FEATURES=Feature.values();
    private static final class Patch {
        final short[] altitude=new short[SIDE*SIDE];
        final byte[] feature=new byte[SIDE*SIDE];
        List<Run> runs;
        int count;
    }
    private final String match,profile;
    private final int width,length;
    private final Map<Key,Patch> terrain=new HashMap<>();
    private final Map<Key,Long> revisions=new HashMap<>();
    private long revision;
    private Trip trip;
    private Versions versions;
    private long serial=-1;
    private final Map<Long,Column> visible=new HashMap<>();

    private static long coordinate(int x,int z) {return ((long)z<<32) | (x&0xffffffffL);}
    public Column column(int x,int z) {return visible.get(coordinate(x,z));}
    public boolean seesSector(int number) {
        for(var c:visible.values())if(Grid.sector(c.z(),length)==number)return true;
        return false;
    }

    private static Feature feature(Column c) {
        if(!c.debrisId().isEmpty())return Feature.BLOCKED;
        if(c.road()==Road.DAMAGED)return Feature.DAMAGED;
        if(c.road()==Road.RESERVED)return Feature.WORK;
        if(c.feet()==0)return Feature.IMPASSABLE;
        if(c.road()==Road.PAVED || c.road()==Road.ORIGINAL)return Feature.ROAD;
        return Feature.valueOf(c.surface().name());
    }

    /** A window can straddle four tiles. Replace only its footprint after validating every cell. */
    public boolean replace(TerrainWindow window) {
        if(!match.equals(window.campaignId()))return false;
        int x=window.x(), z=window.z(), w=window.width(), h=window.length();
        var next=window.versions();
        if(w<1 || w>SIDE || h<1 || h>SIDE || x<0 || z<0 || x>width-w || z>length-h
                || window.serial()<=serial || next==null || next.revision()<0 || next.roadRevision()<0
                || next.clearanceRevision()<0 || versions!=null && (next.revision()<versions.revision() || next.roadRevision()<versions.roadRevision()
                        || next.clearanceRevision()<versions.clearanceRevision())
                || window.columns().size()>w*h)return false;
        var cells=new Column[w*h];
        for(var c:window.columns()) {
            if(c.x()<x || c.z()<z || c.x()>=x+w || c.z()>=z+h || c.surface()==null || c.road()==null
                    || c.debrisId()==null || c.ground()!=(short)c.ground() || c.feet()!=(short)c.feet())return false;
            int offset=(c.z()-z)*w+c.x()-x;
            if(cells[offset]!=null)return false;
            cells[offset]=c;
        }
        // The server only reports the current personal window. Drop cells outside it even when
        // the next packet contains no visible columns, for example after a casualty.
        if(versions==null)terrain.keySet().removeIf(k->k.floor==0);
        for(var previous:List.copyOf(visible.values())) {
            int u=previous.x(),v=previous.z();
            if(u<x || u>=x+w || v<z || v>=z+h)updateColumn(u,v,null);
        }
        if(!next.equals(versions))trip=null;
        versions=next;
        serial=window.serial();
        for(int i=0;i<cells.length;i++) {
            int u=x+i%w,v=z+i/w;
            updateColumn(u,v,cells[i]);
        }
        return true;
    }

    private void updateColumn(int u,int v,Column c) {
        long id=coordinate(u,v);
        if(java.util.Objects.equals(c,visible.get(id)))return;
        var key=new Key(u/SIDE,v/SIDE,0);
        if(c==null)visible.remove(id);
        else visible.put(id,c);
        var patch=terrain.computeIfAbsent(key,k->new Patch());
        int at=index(u,v);
        patch.altitude[at]=c==null?0:(short)(c.feet()==0?c.ground():c.feet());
        if(patch.feature[at]==0 && c!=null)patch.count++;
        if(patch.feature[at]!=0 && c==null)patch.count--;
        patch.feature[at]=c==null?0:(byte)(feature(c).ordinal()+1);
        if(patch.count==0)terrain.remove(key);
        patch.runs=null;
        if(u%SIDE==SIDE-1)invalidate(new Key(key.column+1,key.row,0));
        if(v%SIDE==SIDE-1)invalidate(new Key(key.column,key.row+1,0));
        trip=null;
    }

    MapSurvey(String match,String profile,int width,int length) {
        this.match=match;this.profile=profile;this.width=width;this.length=length;
    }

    private boolean inside(int x,int z){return x>=0 && x<width && z>=0 && z<length;}
    private static int index(int x,int z){return (z%SIDE)*SIDE+x%SIDE;}
    public boolean replace(Tile tile) {
        if(tile.column<0 || tile.column>(width-1)/SIDE || tile.row<0 || tile.row>(length-1)/SIDE
                || tile.cells.size()>SIDE*SIDE || tile.version<0 || tile.floor<0 || tile.floor>31)return false;
        var key=new Key(tile.column,tile.row,tile.floor);
        if(revisions.getOrDefault(key,-1L)>=tile.version)return false;
        var patch=new Patch();
        for(var c:tile.cells) {
            if(!inside(c.x(),c.z()) || c.x()/SIDE!=tile.column || c.z()/SIDE!=tile.row
                    || c.y<Short.MIN_VALUE || c.y>Short.MAX_VALUE || c.feature==null)return false;
            int at=index(c.x(),c.z());
            if(patch.feature[at]!=0)return false;
            patch.altitude[at]=(short)c.y;
            patch.feature[at]=(byte)(c.feature.ordinal()+1);
        }
        if(tile.floor==0 && versions!=null)return false;
        patch.count=tile.cells.size();
        revisions.put(key,tile.version);
        if(tile.cells.isEmpty())terrain.remove(key);
        else terrain.put(key,patch);
        // Relief depends on west and north neighbours, including across tile edges.
        invalidate(new Key(tile.column+1,tile.row,tile.floor));
        invalidate(new Key(tile.column,tile.row+1,tile.floor));
        trip=null;
        return true;
    }

    private void invalidate(Key key) {
        var p=terrain.get(key);
        if(p!=null)p.runs=null;
    }

    public Versions versions(){return versions;}
    public boolean empty(){return terrain.isEmpty();}

    public Cell at(int x,int z,int floor) {
        if(!inside(x,z))return null;
        var p=terrain.get(new Key(x/SIDE,z/SIDE,floor));
        int i=index(x,z);
        return p==null || p.feature[i]==0?null:new Cell(x,p.altitude[i],z,FEATURES[p.feature[i]-1]);
    }

    public List<Integer> floors(int x,int z) {
        var result=new ArrayList<Integer>();
        for(int i=0;i<32;i++)if(at(x,z,i)!=null)result.add(i);
        return result;
    }

    /** Cache runs rather than rebuilding the whole atlas when one road section changes. */
    public List<Run> runs(int column,int row,int floor) {
        var p=terrain.get(new Key(column,row,floor));
        if(p==null)return List.of();
        if(p.runs!=null)return p.runs;
        var result=new ArrayList<Run>();
        for(int z=row*SIDE;z<(row+1)*SIDE;z++) {
            int start=column*SIDE,ink=0,end=start+SIDE;
            for(int x=start;x<=end;x++) {
                int next=x==end?0:shade(x,z,floor);
                if(next!=ink) {
                    if(ink!=0)result.add(new Run(start,z,x-start,ink));
                    start=x;ink=next;
                }
            }
        }
        return p.runs=List.copyOf(result);
    }

    private int shade(int x,int z,int floor) {
        var c=at(x,z,floor);
        if(c==null)return 0;
        return switch(c.feature) {
            case ROAD -> 0xd8d7a762;
            case WORK -> ((x+z)&1)==0?0xd4f6ca7e:0xb43d4339;
            case BLOCKED -> 0xef94402f;
            case DAMAGED -> (x+z)%2==0?0xeeb25236:0xe32d2822;
            case IMPASSABLE -> 0xa4554940;
            case FORD -> 0xe4afd9d8;
            case BRIDGE -> 0xe47e6446;
            case COVER -> 0xe4355046;
            case GATE -> 0xd4fff3ce;
            case LADDER -> 0xebc78740;
            case GROUND -> {
                var west=at(x-1,z,floor);
                var north=at(x,z-1,floor);
                int a=west==null?c.y:west.y,b=north==null?c.y:north.y;
                int band=Math.floorDiv(c.y,4);
                if(band!=Math.floorDiv(a,4) || band!=Math.floorDiv(b,4))yield 0x7d423827;
                int slope=2*c.y-a-b;
                yield slope>0?0x48fff6da:slope<0?0x5c18363c:floor>0?0x9fede3be:0;
            }
        };
    }

    /** Times are server ticks. -1 means no detour was supplied. */
    public boolean forecast(long revision,Trip value) {
        if(this.revision!=revision || value.booking.isBlank() || value.status==null || value.points.size()>8192
                || switch(value.status) {
                    case READY -> value.ticks<=0 || value.points.size()<2;
                    case ARRIVED -> value.ticks!=0 || value.points.size()>1;
                    case CALCULATING, NO_PATH -> value.ticks>=0 || !value.points.isEmpty();
                }
                || value.points.stream().anyMatch(p->!inside(p.x,p.z)))return false;
        trip=value;
        return true;
    }
    public Trip trip(String booking,int x,int z,int destX,int destZ) {
        if(trip==null || !trip.booking.equals(booking))return null;
        if(trip.points.isEmpty()) {
            if(trip.status==Status.ARRIVED && (x!=destX || z!=destZ))return null;
            return trip;
        }
        if(trip.status==Status.ARRIVED) {
            var point=trip.points.getFirst();
            return point.x==destX && point.z==destZ?trip:null;
        }
        var from=trip.points.getFirst();
        var to=trip.points.getLast();
        return from.x==x && from.z==z && to.x==destX && to.z==destZ?trip:null;
    }
}

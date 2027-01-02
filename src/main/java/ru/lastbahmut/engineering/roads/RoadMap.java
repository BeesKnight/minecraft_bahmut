package ru.lastbahmut.engineering.roads;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.MapPlan.Change;
import ru.lastbahmut.maps.MapPlan.Tile;
import ru.lastbahmut.maps.SiteAccess;
import static ru.lastbahmut.engineering.roads.RoadNetwork.*;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** Pure preview over the same block layer used by navigation. Never touches a Minecraft chunk. */
public final class RoadMap implements Ground {
    @FunctionalInterface public interface Tiles {Tile at(int x,int y,int z);}
    private final BattleMap map;
    private final MapPlan plan;
    private final Tiles tiles;
    public RoadMap(BattleMap map,Tiles tiles){
        this.map=map;
        this.plan=MapPlan.forMap(map);
        this.tiles=tiles;
    }
    @Override public Terrain at(int x,int z){
        if(x<2 || z<2 || x>=map.width()-2 || z>=map.length()-2)return new Terrain(0,Surface.PROTECTED);
        int y=map.feet(x,z);
        var bridge=map.point("bridge");
        if(Math.abs(x-bridge.x())<=map.bridgeRadius()+1 && Math.abs(z-bridge.z())<=map.riverRadius()+3)
            return new Terrain(y,Surface.BRIDGE);
        if(SiteAccess.protectedCell(map,x,z))return new Terrain(y,Surface.PROTECTED);
        boolean crest=crest(map,plan,x,z);
        if(crest)y--;
        Tile base=tiles.at(x,y-1,z);
        if(base==WATER || base==PACKED_ICE)return new Terrain(y,Surface.WATER);
        if(base==AIR || tiles.at(x,y-2,z)==AIR || tiles.at(x,y-2,z)==WATER)return new Terrain(y,Surface.BLOCKED);
        for(int h=1;h<4;h++)if(tiles.at(x,y+h,z)!=AIR)return new Terrain(y,Surface.BLOCKED);
        Tile foot=tiles.at(x,y,z);
        if(foot==COBBLESTONE && (base==COBBLESTONE || base==DIRT))return new Terrain(y,Surface.RUBBLE,base);
        if(crest && foot==SNOW_BLOCK && base==SNOW_BLOCK)return new Terrain(y,Surface.GROUND,base,true);
        if(foot!=AIR || crest && base!=POLISHED_ANDESITE && base!=DIRT)return new Terrain(y,Surface.BLOCKED);
        if(base==POLISHED_ANDESITE || plan.road(x,z))return new Terrain(y,Surface.ROAD,base);
        return new Terrain(y,soil(base)?Surface.GROUND:Surface.PROTECTED,base);
    }
    /** Only natural one-block crowns on a continuous snow bank may be lowered. Never
     * infer permission to dig from an arbitrary block placed on top of the original map. */
    static boolean crest(BattleMap map,MapPlan plan,int x,int z){
        int y=map.feet(x,z);
        if(y<=64 || !map.id().equals("long") || plan.road(x,z))return false;
        int west=map.feet(x-1,z),east=map.feet(x+1,z),north=map.feet(x,z-1),south=map.feet(x,z+1);
        return (west==y-1 && east==west || north==y-1 && south==north)
                && Math.max(Math.max(west,east),Math.max(north,south))<=y
                && plan.tileAt(x,y-1,z)==SNOW_BLOCK && plan.tileAt(x,y-2,z)==SNOW_BLOCK;
    }
    static boolean soil(Tile base){
        return switch(base){
            case DIRT,COARSE_DIRT,PODZOL,SNOW_BLOCK,GRAVEL,CLAY,SAND,MUD -> true;
            default -> false;
        };
    }
    public static List<Change> changes(Section section,Stage stage){
        var out=new ArrayList<Change>();
        for(var c:section.cells())append(out,c,stage,section.repair());
        return List.copyOf(out);
    }
    public static Tile base(Cell c,Stage stage,boolean repair){
        return switch(stage){
            case BASE -> DIRT;
            case PAVED -> POLISHED_ANDESITE;
            case DAMAGED -> COBBLESTONE;
            case RESTORE -> repair?COBBLESTONE:c.original();
        };
    }
    public static Tile top(Cell c,Stage stage,boolean repair){
        return switch(stage){
            case DAMAGED -> COBBLESTONE;
            case BASE -> repair?COBBLESTONE:AIR;
            case RESTORE -> repair?COBBLESTONE:c.trim()?SNOW_BLOCK:AIR;
            case PAVED -> AIR;
        };
    }
    static void append(List<Change> out,Cell c,Stage stage,boolean repair){
        out.add(new Change(c.x(),c.feet()-1,c.z(),base(c,stage,repair)));
        if(c.trim() || repair || stage==Stage.DAMAGED)
            out.add(new Change(c.x(),c.feet(),c.z(),top(c,stage,repair)));
    }
}

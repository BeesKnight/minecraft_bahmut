package ru.lastbahmut.maps.debris;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.maps.MapPlan.Change;
import ru.lastbahmut.maps.MapPlan.Tile;

import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** Owned blocks in dismantling order. The soil below the wreck is never part of its yield. */
public record Debris(String id, int sector, Point at, Kind kind, List<Change> blocks) {
    public record Yield(int timber,int iron,int stone) {
        public Yield plus(Yield other) {
            return new Yield(timber+other.timber,iron+other.iron,stone+other.stone);
        }
    }

    /** Labour in builder ticks. Only the original map object can produce this return. */
    public enum Kind {
        LOG(100,new Yield(6,0,0),true),
        FENCE(80,new Yield(4,0,0),false),
        SCRAP(120,new Yield(0,3,0),true),
        RUBBLE(140,new Yield(0,0,6),true);

        public final int ticks;
        public final Yield materials;
        public final boolean cover;
        Kind(int ticks,Yield materials,boolean cover) {
            this.ticks=ticks;
            this.materials=materials;
            this.cover=cover;
        }
    }

    public Debris {
        blocks=List.copyOf(blocks);
        if(blocks.isEmpty())throw new IllegalArgumentException("clearance.empty_debris");
    }

    public Debris slice(int start,int end) {
        return new Debris(id,sector,at,kind,blocks.subList(start,end));
    }

    public List<Change> scars() {
        if(kind!=Kind.RUBBLE && kind!=Kind.SCRAP)return List.of();
        var result=new ArrayList<Change>();
        for(int dx=-3;dx<=3;dx++)for(int dz=-2;dz<=2;dz++) {
            int r=dx*dx+2*dz*dz;
            if(r>10)continue;
            Tile tile=r==0?CLAY:r<=2?GRAVEL:r<=6?PODZOL:COARSE_DIRT;
            result.add(new Change(at.x()+dx,at.y()-1,at.z()+dz,tile));
        }
        return result;
    }

    @FunctionalInterface
    public interface Free {
        boolean test(int x,int z,int radius);
    }

    /** Called once during map planning, before trees and scenery. No chunk access. */
    public static List<Debris> generate(BattleMap map,Free free) {
        if(map.sectors()==0)return List.of();
        var result=new ArrayList<Debris>();
        if(map.id().equals("long")) {
            var log=map.point("hollowLog");
            var fence=map.point("hollowFence");
            result.add(create(map,log.x(),log.z(),Kind.LOG));
            result.add(create(map,fence.x(),fence.z(),Kind.FENCE));
        }
        for(String name:List.of("ruin","mill","coal","stronghold","outworks","city","cityForge",
                "passEast","gunWest","gunEast","lineEast","foundry")) {
            Point p=map.points().get(name);
            if(p==null)continue;
            var random=new Random(map.seed()*31+name.hashCode());
            for(int attempt=0,placed=0;attempt<48 && placed<7;attempt++) {
                int x=p.x()+random.nextInt(-47,48),z=p.z()+random.nextInt(-46,47);
                if(!free.test(x,z,4) || !level(map,x,z) || overlaps(result,x,z))continue;
                Kind kind=switch(placed++) {
                    case 0 -> Kind.SCRAP;
                    case 1 -> Kind.FENCE;
                    case 2 -> Kind.LOG;
                    default -> Kind.RUBBLE;
                };
                result.add(create(map,x,z,kind));
            }
        }
        return List.copyOf(result);
    }

    private static boolean overlaps(List<Debris> result,int x,int z) {
        for(var d:result)if(Math.abs(d.at.x()-x)<=8 && Math.abs(d.at.z()-z)<=8)return true;
        return false;
    }

    private static boolean level(BattleMap map,int x,int z) {
        int y=map.feet(x,z);
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++)
            if(map.feet(x+dx,z+dz)!=y)return false;
        return true;
    }

    private static Debris create(BattleMap map,int x,int z,Kind kind) {
        int y=map.feet(x,z);
        var cells=new ArrayList<Change>();
        switch(kind) {
            case LOG -> {
                for(int dz=-3;dz<=3;dz++)cells.add(new Change(x,y,z+dz,SPRUCE_BEAM_Z));
                cells.add(new Change(x,y+1,z-1,STRIPPED_BEAM_Z));
                cells.add(new Change(x,y+1,z,STRIPPED_BEAM_Z));
                cells.add(new Change(x+1,y,z+1,SPRUCE_BEAM_X));
            }
            case FENCE -> {
                for(int dz=-2;dz<=2;dz++)
                    cells.add(new Change(x,y,z+dz,Math.abs(dz)==2?STRIPPED_SPRUCE_LOG:STRIPPED_BEAM_Z));
                cells.add(new Change(x,y+1,z+2,SPRUCE_LOG));
                cells.add(new Change(x-1,y,z-1,SPRUCE_SLAB));
            }
            case SCRAP -> {
                // Inert iron and burned timbers. This is never a recoverable convoy chassis.
                for(int dz=-2;dz<=2;dz++)cells.add(new Change(x-1,y,z+dz,BASALT_Z));
                for(int dx=0;dx<=2;dx++)cells.add(new Change(x+dx,y,z,SPRUCE_BEAM_X));
                for(int dz=-2;dz<=1;dz++)cells.add(new Change(x-1,y+1,z+dz,DARK_OAK_PLANKS));
                cells.add(new Change(x-1,y+2,z-1,STRIPPED_BEAM_Z));
                cells.add(new Change(x+2,y+1,z,IRON_BLOCK));
                cells.add(new Change(x+2,y+2,z,POLISHED_BLACKSTONE_SLAB));
                cells.add(new Change(x+1,y,z+1,WEATHERED_COPPER));
                cells.add(new Change(x+1,y,z+2,SPRUCE_BEAM_Z));
            }
            case RUBBLE -> {
                cells.add(new Change(x-1,y,z-2,DEEPSLATE_SLAB));
                cells.add(new Change(x-2,y,z,MUD_SLAB));
                cells.add(new Change(x,y,z,CRACKED_STONE_BRICKS));
                cells.add(new Change(x+1,y,z,COBBLED_DEEPSLATE));
                cells.add(new Change(x+1,y+1,z,DEEPSLATE_SLAB));
                cells.add(new Change(x+2,y,z+1,BASALT_X));
            }
        }
        cells.sort(Comparator.comparingInt(Change::y).reversed());
        String id=map.id()+"/"+map.version()+"/"+map.seed()+"/"+kind+"/"+x+"/"+z;
        return new Debris(id,Grid.sector(z,map.length()),new Point(x,y,z),kind,cells);
    }
}

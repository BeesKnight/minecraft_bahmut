package ru.lastbahmut.client.cartography;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.MapPlan.Tile;

/** A horizontal section of the original architectural drawing. Never used for navigation or orders. */
public final class PrintedLevel {
    private final MapPlan plan;
    private final int y;
    private final LinkedHashMap<Long,List<MapSurvey.Run>> sections=new LinkedHashMap<>(128,.75f,true);
    public PrintedLevel(MapPlan plan,int y) {
        this.plan=plan;
        this.y=y;
    }

    /** Keep one level and a bounded number of nearby 16-block sections. No client world reads. */
    public List<MapSurvey.Run> runs(int cx,int cz) {
        long key=(long)cx<<32 | cz&0xffffffffL;
        var cached=sections.get(key);
        if(cached!=null)return cached;
        var result=draw(cx,cz);
        if(sections.size()>=256)sections.pollFirstEntry();
        sections.put(key,result);
        return result;
    }

    private List<MapSurvey.Run> draw(int cx,int cz) {
        Tile[] base=new Tile[256],cut=new Tile[256];
        int x0=cx*16,z0=cz*16;
        for(var f:plan.chunk(cx,cz)) {
            if(f.y()>y || f.y()+f.dy()<=y-1)continue;
            for(int z=f.z();z<f.z()+f.dz();z++) {
                int i=(z-z0)*16+f.x()-x0;
                if(f.y()<y)Arrays.fill(base,i,i+f.dx(),f.tile());
                if(f.y()+f.dy()>y)Arrays.fill(cut,i,i+f.dx(),f.tile());
            }
        }
        var result=new ArrayList<MapSurvey.Run>();
        for(int z=0;z<16;z++) {
            int start=0,color=0;
            for(int x=0;x<=16;x++) {
                int i=z*16+x;
                int next=x==16?0:ink(base[i],cut[i]);
                if(color==next)continue;
                if(color!=0)result.add(new MapSurvey.Run(x0+start,z0+z,x-start,color));
                start=x;color=next;
            }
        }
        return List.copyOf(result);
    }

    private static int ink(Tile base,Tile cut) {
        if(cut!=null && cut!=Tile.AIR)return switch(cut) {
            case LADDER_NORTH,LADDER_EAST,LADDER_SOUTH,LADDER_WEST -> 0xffffc96b;
            case WATER -> 0xff548995;
            case SPRUCE_LEAVES,OAK_LEAVES -> 0xff4c6151;
            default -> 0xff645d52;
        };
        return base==null || base==Tile.AIR?0:0xffe6d9bb;
    }
}

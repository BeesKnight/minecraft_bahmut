package ru.lastbahmut.platform.map;

import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntFunction;
import ru.lastbahmut.maps.MapPlan.Fill;

/** One transient vertical slab. Null means leave the generated block alone, AIR is an explicit cut. */
record ChunkRaster<T>(int low,T[] states) {
    record Edit<T>(int x,int y,int z,T state) {}

    static <T> ChunkRaster<T> compose(int cx,int cz,int floor,int ceiling,List<Fill> fills,
                                      List<Edit<T>> edits,Function<Fill,T> material,IntFunction<T[]> array) {
        int low=ceiling, high=floor;
        for(var f:fills) {
            if(f.dx()<1 || f.dy()<1 || f.dz()<1 || f.dx()>16-(f.x()&15) || f.dz()>16-(f.z()&15)
                    || (f.x()>>4)!=cx || (f.z()>>4)!=cz || f.y()<floor || (long)f.y()+f.dy()>ceiling)
                throw new IllegalArgumentException("Invalid chunk fill "+f);
            low=Math.min(low,f.y());
            high=Math.max(high,f.y()+f.dy());
        }
        for(var e:edits) {
            if((e.x>>4)!=cx || (e.z>>4)!=cz || e.y<floor || e.y>=ceiling)
                throw new IllegalArgumentException("Invalid chunk edit "+e);
            low=Math.min(low,e.y);
            high=Math.max(high,e.y+1);
        }
        T[] cells=array.apply(Math.max(0,high-low)*256);
        for(var f:fills) {
            T state=material.apply(f);
            for(int y=f.y();y<f.y()+f.dy();y++)for(int z=f.z();z<f.z()+f.dz();z++) {
                int i=(y-low)*256+(z&15)*16+(f.x()&15);
                Arrays.fill(cells,i,i+f.dx(),state);
            }
        }
        for(var e:edits) cells[(e.y-low)*256+(e.z&15)*16+(e.x&15)]=e.state;
        return new ChunkRaster<>(low,cells);
    }
}

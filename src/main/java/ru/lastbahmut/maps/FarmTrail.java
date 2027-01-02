package ru.lastbahmut.maps;

import java.util.List;

/** Shared between terrain generation and the route preview. The path crosses the truce line. */
public final class FarmTrail {
    private FarmTrail() {}
    public static final String NAME_KEY="lastbahmut.01.trail.farm";
    public static final String NAME=TerrainText.ru(NAME_KEY);
    public record Point(int x,int z) {}
    public static final List<Point> WALK=List.of(new Point(450,419),new Point(415,458),new Point(380,496),
            new Point(342,554),new Point(342,603),new Point(310,603));

    static int[] coordinates() {
        int[] path=new int[WALK.size()*2];
        for(int i=0;i<WALK.size();i++) {
            path[2*i]=WALK.get(i).x;
            path[2*i+1]=WALK.get(i).z;
        }
        return path;
    }
}

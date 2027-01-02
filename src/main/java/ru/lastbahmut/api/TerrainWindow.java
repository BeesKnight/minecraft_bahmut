package ru.lastbahmut.api;

import java.util.List;

/** A full replacement of the personal view. An omitted cell is unknown, even if previously visible. */
public record TerrainWindow(String campaignId,long serial,int x,int z,int width,int length,
                            Versions versions,List<Column> columns) {
    public enum Feature { GROUND, ROAD, WORK, BLOCKED, FORD, BRIDGE, COVER, GATE, LADDER }
    public enum Road { NONE, ORIGINAL, RESERVED, PAVED, DAMAGED }
    public record Versions(int revision,long roadRevision,long clearanceRevision) {}
    public record Column(int x,int z,int ground,int feet,Feature surface,Road road,String debrisId) {}

    public TerrainWindow {
        if(width<1 || width>32 || length<1 || length>32 || x<0 || z<0 || serial<0)
            throw new IllegalArgumentException("Invalid window");
        columns=List.copyOf(columns);
        int last=-1;
        for(var c:columns) {
            int dx=c.x-x,dz=c.z-z,index=dz*width+dx;
            if(dx<0 || dx>=width || dz<0 || dz>=length || index<=last || c.debrisId.length()>128)
                throw new IllegalArgumentException("Invalid terrain column");
            last=index;
        }
    }
}

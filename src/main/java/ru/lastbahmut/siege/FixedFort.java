package ru.lastbahmut.siege;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.maps.BattleMap;

/** Damage masks for the existing bunker template. Doors, embrasures and contents are never filled. */
public final class FixedFort {
    public static final List<String> IDS=List.of("bunker","enemyBunker","stronghold","outworks","lineWest","lineEast");
    public static final int MAX=1000;
    public enum Tile { TUFF, BRICK, ROOF, MOSS, CRACKED, AIR, RUBBLE }
    public record Change(int x,int y,int z,Tile tile) {}
    private FixedFort() {}

    public static String nearest(BattleMap map,double x,double z) {
        for (String id : IDS) {
            var p=map.points().get(id);
            if (p!=null && Math.abs(x-p.x()-.5)<=9 && Math.abs(z-p.z()-.5)<=8) return id;
        }
        return null;
    }

    private static Tile tile(int side,int y,int front,int hp) {
        if (y>=3) {
            if (y==4 && (Math.abs(side)>6 || Math.abs(front)>5)) return null;
            if (hp==0 || hp<=500 && side>0) return Tile.AIR;
            return y==4 ? Tile.MOSS : Tile.ROOF;
        }
        if (Math.abs(side)>6 || Math.abs(front)>5 || Math.abs(side)!=6 && Math.abs(front)!=5) return null;
        if (Math.abs(side)<=1 || (y==1 && Math.abs(side)==6 && Math.abs(front)<=2)
                || y==1 && front==5 && Math.abs(side)>=2 && Math.abs(side)<=4) return null;
        if (hp<=250 && side>=2 && side<=4 && front==5) return Tile.AIR;
        if (hp==0) return y==0 ? Tile.RUBBLE : Tile.AIR;
        if (hp<=750) return Tile.CRACKED;
        return Math.abs(side)==6 && Math.abs(front)==5 ? Tile.BRICK : Tile.TUFF;
    }

    public static List<Change> changes(BattleMap map,String id,int before,int after) {
        if (!IDS.contains(id) || before<0 || before>MAX || after<0 || after>MAX)
            throw new IllegalArgumentException("Состояние бункера");
        var p=map.point(id);
        int orient=id.equals("bunker") ? 1 : -1;
        var changes=new ArrayList<Change>();
        for (int s=-7; s<=7; s++) for (int f=-6; f<=6; f++) for (int y=0; y<=4; y++) {
            Tile a=tile(s,y,f,before), b=tile(s,y,f,after);
            if (a!=b) changes.add(new Change(p.x()+s*orient,p.y()+y,p.z()+f*orient,b));
        }
        return changes;
    }
}

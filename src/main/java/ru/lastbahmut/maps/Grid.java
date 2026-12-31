package ru.lastbahmut.maps;

/** Shared campaign geography. The mill is a training map without strategic sectors. */
public final class Grid {
    private Grid() {}

    public static final int LONG_WIDTH=1000, LONG_LENGTH=5000;

    public static int depth(int length) { return length==LONG_LENGTH ? LONG_LENGTH/10 : 200; }
    public static int sector(int z,int length) { return z/depth(length); }
    public static int lane(int x,int width) {
        return x<width*32/100 ? 0 : x<width*68/100 ? 1 : 2;
    }
    public static int laneX(int lane,int width) {
        return width*(14+36*lane)/100;
    }
    public static int slot(int x,int z,int width,int length) {
        return sector(z,length)*3+lane(x,width);
    }
    public static int slot(int x,int z,BattleMap map) {
        return slot(x,z,map.width(),map.length());
    }
    public static BattleMap.Point desk(BattleMap map) { return map.point("fort").offset(8,0,0); }
}

package ru.lastbahmut.maps;

import java.util.function.BiPredicate;
import java.util.function.IntPredicate;

/** Mileposts may be missing at a junction or where the telegraph line was hit.
 * The client checks only the closest row of actual lanterns in a friendly cell. */
public final class WinterBeacons {
    public static final int HEIGHT=68;
    static final int FIRST=154, STEP=24, POST=7, ARM=2;
    private WinterBeacons() {}

    public static BattleMap.Point nearest(double x,double z,IntPredicate friendly,BiPredicate<Integer,Integer> lit) {
        int row=FIRST+STEP*(int)Math.round((z-.5-FIRST)/STEP);
        if(row<FIRST || row>=4900 || x<0 || x>=Grid.LONG_WIDTH)return null;
        int lane=Grid.lane((int)x,Grid.LONG_WIDTH);
        int road=Grid.laneX(lane,Grid.LONG_WIDTH);
        int near=x<road+.5?-1:1;
        if(Math.abs(x-road-.5)>20 || !friendly.test(Grid.slot(road,row,Grid.LONG_WIDTH,Grid.LONG_LENGTH)))
            return null;
        for(int sign:new int[]{near,-near}) {
            int lamp=road+sign*(POST-ARM);
            if(Math.hypot(x-lamp-.5,z-row-.5)<=15 && lit.test(lamp,row))
                return new BattleMap.Point(lamp,HEIGHT,row);
        }
        return null;
    }
}

package ru.lastbahmut.maps;

import java.util.function.BooleanSupplier;
import ru.lastbahmut.maps.BattleMap.Point;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** The western street reaches the hospital even before the eastern grille is raised. */
public final class CityCourtyard {
    private CityCourtyard() {}
    public static final Point GATE=new Point(469,64,3164);
    public static final Point PAD=new Point(466,64,3164);
    public static final int RADIUS=2, HEIGHT=4, WEST=413, NORTH=3094, SOUTH=3215;

    /** One latch per match. A partially blocked doorway cannot open an invisible route. */
    public static final class Gate {
        private boolean open;

        public boolean open() { return open; }

        public boolean step(double x,double y,double z,boolean active,BooleanSupplier removeGrille) {
            if(open || !active || !onPad(x,y,z) || !removeGrille.getAsBoolean())return false;
            open=true;
            return true;
        }
    }

    public static boolean onPad(double x,double y,double z) {
        return x>=PAD.x() && x<PAD.x()+2 && z>=PAD.z()-1 && z<PAD.z()+2
                && y>=PAD.y()-.05 && y<=PAD.y()+.3;
    }

    static boolean protectedCell(int x,int z) {
        return x>=WEST-2 && x<=GATE.x()+2 && Math.abs(z-GATE.z())<=RADIUS
                || Math.abs(x-GATE.x())<=1 && z>=GATE.z()-27 && z<=GATE.z()+30;
    }

    static void reserve(MapPlan plan) {
        int x=GATE.x(),z=GATE.z();
        plan.reserveRoute(WEST-2,z-3,499,z+3);
        plan.reserveRoute(x-2,z-28,x+2,z+31);
    }

    static void build(MapPlan plan) {
        int x=GATE.x(),z=GATE.z();
        if(plan.feet(x,z)!=GATE.y() || plan.feet(PAD.x(),PAD.z())!=PAD.y())
            throw BattleMap.error("cityHospital",GATE,"grille and pad require the same terrace");
        plan.cover(PACKED_MUD,WEST,z-1,499,z+1);
        for(int i=WEST;i<500;i+=8)plan.set(ANDESITE,i,63,z+1);
        for(int i=0;i<2;i++) {
            int from=i==0?z-27:z+RADIUS+1,to=i==0?z-RADIUS-1:z+30;
            plan.box(BRICKS,x,64,from,x,66,to);
            plan.box(STONE_BRICKS,x,64,from,x,64,to);
            plan.box(WHITE_CARPET,x,67,from,x,67,to);
        }
        for(int sign:new int[]{-1,1}) {
            int post=z+sign*(RADIUS+1);
            plan.box(POLISHED_DEEPSLATE,x-1,64,post,x+1,68,post);
            plan.set(SEA_LANTERN,x-1,66,post);
            plan.set(SEA_LANTERN,x+1,66,post);
            int corner=sign<0?NORTH:SOUTH;
            plan.box(WHITE_CONCRETE,WEST-3,64,corner-1,WEST-3,67,corner+1);
            plan.box(RED_CONCRETE,WEST-3,64,corner,WEST-3,66,corner);
            plan.box(RED_CONCRETE,WEST-3,65,corner-1,WEST-3,65,corner+1);
            plan.set(LANTERN,WEST-3,68,corner);
        }
        plan.box(IRON_GRILLE_Z,x,64,z-RADIUS,x,63+HEIGHT,z+RADIUS);
        plan.box(DEEPSLATE_BRICKS,x-1,68,z-3,x+1,68,z+3);
        plan.box(WHITE_CONCRETE,x,69,z-2,x,71,z+2);
        plan.box(RED_CONCRETE,x,69,z,x,71,z);
        plan.box(RED_CONCRETE,x,70,z-1,x,70,z+1);
        plan.box(YELLOW_CONCRETE,PAD.x(),63,z-1,PAD.x()+1,63,z+1);
    }
}

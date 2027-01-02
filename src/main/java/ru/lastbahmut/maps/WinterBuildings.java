package ru.lastbahmut.maps;

import java.util.Random;
import ru.lastbahmut.maps.MapPlan.Tile;

import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** Infill is placed after named sites and access lanes, before forest or debris.
 * No generated house creates an inventory, a task or an additional workstation. */
final class WinterBuildings {
    private final MapPlan plan;
    private final Random rng;

    private WinterBuildings(MapPlan plan,Random rng) {
        this.plan=plan;
        this.rng=rng;
    }

    static void build(MapPlan plan,BattleMap map,Random rng) {
        CityCourtyard.build(plan);
        var buildings=new WinterBuildings(plan,rng);
        buildings.streets();
        buildings.orchards(map.point("village"));
    }

    private void streets() {
        // Bombed tenements flank the city square. They are shells with multiple exits
        // and no duplicate workstations, store inventories or simulated occupants.
        for(int x : new int[]{364,392,433,461,528,558,598,628}) {
            for(int z : new int[]{3033,3064,3112,3148,3193,3235,3273,3307,3334}) {
                if(rng.nextInt(4)==0) continue;
                if(!plan.free(x,z,8) || !plan.level(x,z,8)) continue;
                plan.reserve(x,z,8);
                tenement(x,z);
            }
        }
        for (int x : new int[]{349,379,413,456,535,594,643,690}) for(int z : new int[]{529,577,622,669,716}) {
            if(rng.nextInt(3)==0) continue;
            if(!plan.free(x,z,7) || !plan.level(x,z,7)) continue;
            plan.reserve(x,z,7);
            shed(x,z);
        }
    }

    private void tenement(int x,int z) {
        int h=rng.nextInt(6,12);
        Tile plaster=rng.nextBoolean()?TERRACOTTA:WHITE_TERRACOTTA;
        plan.box(ANDESITE,x-6,63,z-5,x+6,63,z+5);
        for (int s : new int[]{-1,1}) {
            int wall=x+6*s;
            plan.box(BRICKS,wall,64,z-5,wall,63+h,z+5);
            plan.box(CRACKED_STONE_BRICKS,wall,64,z-5,wall,65,z+5);
            plan.box(STRIPPED_BEAM_Z,wall,68,z-5,wall,68,z+5);
            plan.box(AIR,wall,64,z-1,wall,66,z+1);
            for (int i : new int[]{-3,3}) {
                plan.box(GLASS,wall,65,z+i,wall,66,z+i+1);
                plan.box(AIR,wall,69,z+i,wall,70,z+i+1);
            }
            plan.box(SNOW_BLOCK,wall,64+h,z-5,wall,64+h,z+5);
            for(int j=2;j<=5;j++) {
                int peak=rng.nextInt(1,h+1);
                plan.box(plaster,x+s*j,64,z-5,x+s*j,63+peak,z-5);
                plan.set(WHITE_CARPET,x+s*j,64+peak,z-5);
            }
            plan.box(BRICKS,x+s*5,64,z+5,x+s*5,67,z+5);
            plan.box(TUFF_BRICKS,x+s*4-1,64,z+5,x+s*4+1,64,z+5);
        }
        plan.box(BRICKS,x-5,64,z-4,x-5,67+h,z-4);
        plan.box(CHISELED_TUFF,x-5,68+h,z-4,x-5,68+h,z-4);
        plan.box(SPRUCE_BEAM_X,x-5,68,z+5,x+5,68,z+5);
        plan.box(SPRUCE_PLANKS,x-5,68,z-4,x-2,68,z+5);
        plan.box(WHITE_CARPET,x-4,69,z-3,x-3,69,z+4);
        plan.box(LADDER_EAST,x-4,64,z-4,x-4,68,z-4);
        // East stair and west ladder are independent. The east-west passage below
        // stays three blocks wide, even under the bridge to the firing slit.
        plan.box(SPRUCE_PLANKS,x-1,68,z+2,x,68,z+4);
        plan.box(STRIPPED_BEAM_X,x-2,68,z+2,x+4,68,z+2);
        for(int i=0;i<5;i++) {
            if(i>0)plan.box(BRICKS,x+5-i,64,z+3,x+5-i,63+i,z+4);
            plan.box(WOOD_STAIRS_WEST,x+5-i,64+i,z+3,x+5-i,64+i,z+4);
        }
        // Open a second entrance in the east wall at the foot of the stairs.
        plan.box(AIR,x+6,64,z+3,x+6,66,z+4);
        plan.box(BRICKS,x-5,69,z+5,x-1,69,z+5);
        plan.box(CRACKED_STONE_BRICKS,x-5,70,z+5,x-4,71,z+5);
        plan.box(IRON_GRILLE_Z,x-2,69,z-3,x-2,69,z);
        plan.set(HANGING_LIGHT,x-2,67,z+2);
        plan.set(LANTERN,x-1,70,z+5);

        plan.set(COBWEB,x+5,67,z+5);
        plan.set(BASALT,x+4,64,z-2);
        plan.set(COAL_BLOCK,x+4,64,z-3);
    }

    private void shed(int x,int z) {
        plan.box(SPRUCE_PLANKS,x-5,63,z-4,x+5,63,z+4);
        for(int s : new int[]{-1,1}) {
            plan.box(SPRUCE_PLANKS,x+s*5,64,z-4,x+s*5,67,z+4);
            plan.box(GLASS,x+s*5,65,z-1,x+s*5,66,z+1);
            for(int f : new int[]{-1,1})
                plan.box(SPRUCE_LOG,x+s*5,64,z+f*4,x+s*5,68,z+f*4);
            for(int j=0;j<3;j++) {
                int edge=z+s*(5-j*2);
                plan.box(DARK_OAK_PLANKS,x-6,68+j,edge,x+6,68+j,edge);
                plan.box(SNOW_BLOCK,x-6,69+j,edge,x+6,69+j,edge);
                plan.box(SPRUCE_BEAM_X,x-6,69+j,edge-s,x+6,69+j,edge-s);
            }
            plan.box(STRIPPED_BEAM_X,x-5,67,z+s*4,x+5,67,z+s*4);
            plan.set(HANGING_LIGHT,x,66,z+s*4);
        }
        plan.box(HAY_BLOCK,x-4,64,z-3,x-3,65,z+2);
        plan.box(STRIPPED_BEAM_Z,x+3,64,z-2,x+4,64,z+3);
    }

    /** Pollarded rows, low stone boundaries, two open ends for a litter. */
    private void orchards(BattleMap.Point village) {
        for(int dx=-80;dx<=96;dx+=22)for(int dz=-22;dz<=110;dz+=22) {
            int x=village.x()+dx,z=village.z()+dz;
            if(!plan.free(x,z,8) || !plan.level(x,z,8))continue;
            plan.reserve(x,z,8);
            for(int side:new int[]{-1,1}) {
                int row=x+4*side;
                plan.cover(PODZOL,row-1,z-6,row+1,z+6);
                plan.box(COBBLESTONE,x+7*side,64,z-6,x+7*side,64,z+6);
                for(int tree:new int[]{-5,0,5}) {
                    int at=z+tree;
                    plan.box(OAK_LOG,row,64,at,row,66,at);
                    plan.box(OAK_LEAVES,row-2,67,at-1,row+2,67,at+1);
                    plan.box(OAK_LEAVES,row-1,68,at,row+1,68,at);
                    plan.box(WHITE_CARPET,row-1,69,at,row+1,69,at);
                }
                plan.set(STRIPPED_SPRUCE_LOG,x+2*side,64,z-7);
                plan.set(LANTERN,x+2*side,65,z-7);
            }
            plan.cover(COARSE_DIRT,x-1,z-7,x+1,z+7);
        }
    }
}

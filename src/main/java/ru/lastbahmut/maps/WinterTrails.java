package ru.lastbahmut.maps;

import java.util.function.BiConsumer;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** Footpaths follow the skyline and reconnect to the main road network. They
 * never create another river crossing or change the two convoy itineraries. */
final class WinterTrails {
    private final MapPlan plan;
    private static final int[] FARM_TRAIL=FarmTrail.coordinates();
    private static final int[][] PATHS={
        // Farm, windmill and timber cut.
        {140,250, 280,340, 342,480, 342,603, 322,746, 396,901, 340,1045,
                373,1140, 398,1140, 398,1129},
        {373,1140, 275,1380, 353,1540, 322,1689, 355,1689},
        {322,1689, 292,1736, 262,1819, 272,2025, 335,2206, 245,2351, 140,2450},
        FARM_TRAIL,
        // East grain route, quarry, ore tramway and riverbank.
        {860,250, 764,432, 702,520, 690,635, 650,698, 754,846, 714,983, 792,1102, 792,1201},
        {792,2191, 693,2289, 748,2396, 619,2481, 545,2529, 535,2529},
        // Streets feed two flanking routes and a saddle across the western pass.
        {140,2650, 299,2790, 341,3010, 327,3209, 341,3356, 265,3508, 336,3660,
                301,3788, 392,3995, 351,4147, 382,4328, 341,4460, 276,4670, 140,4750},
        {860,2660, 751,2810, 650,3010, 675,3150, 651,3356, 731,3460, 786,3651,
                721,3782, 773,4021, 677,4212, 715,4372, 676,4510, 701,4711, 860,4750},
        {470,3696, 420,3709, 396,3620, 304,3579, 239,3630, 140,3651},
        {530,3696, 576,3722, 647,3588, 704,3615, 710,3688, 758,3707}
    };

    WinterTrails(MapPlan plan) { this.plan=plan; }

    /** Rasterise a leg into runs along its major axis, then widen it by a block on
     * each side. Adjacent runs overlap at corners, including steep diagonals. */
    private interface Run { void accept(int x1,int z1,int x2,int z2); }
    private static void trace(Run run) {
        for(int[] path:PATHS) for(int i=2;i<path.length;i+=2) {
            int x=path[i-2],z=path[i-1],dx=path[i]-x,dz=path[i+1]-z;
            int n=Math.max(Math.abs(dx),Math.abs(dz));
            int a=x,b=z,px=x,pz=z;
            for(int j=1;j<=n;j++) {
                int nx=x+Math.round(dx*j/(float)n),nz=z+Math.round(dz*j/(float)n);
                if(px!=nx && pz!=nz) {
                    run.accept(Math.min(a,px),Math.min(b,pz),Math.max(a,px),Math.max(b,pz));
                    a=nx; b=nz;
                }
                px=nx; pz=nz;
            }
            run.accept(Math.min(a,px),Math.min(b,pz),Math.max(a,px),Math.max(b,pz));
        }
    }

    static void walk(BiConsumer<Integer,Integer> visit) {
        trace((a,b,c,d)->{
            for(int x=a;x<=c;x++) for(int z=b;z<=d;z++) visit.accept(x,z);
        });
    }

    void lay() {
        CityCourtyard.reserve(plan);
        trace((a,b,c,d)->{
            plan.reserveRoute(a-2,b-2,c+2,d+2);
            plan.cover(PACKED_MUD,a-1,b-1,c+1,d+1);
            if((a*17+b*31)%4==0) plan.cover(COARSE_DIRT,a,b,c,d);
        });
        // The narrow-gauge line sits flush with the roadbed. The main cross streets
        // overwrite these ties to form level crossings, not raised barriers.
        rails(792,1201,2191);
        rails(800,1390,1540);
    }

    private void rails(int x,int a,int b) {
        plan.reserveRoute(x-3,a,x+3,b);
        plan.cover(ANDESITE,x-2,a,x+2,b);
        for(int z=a;z<=b;z+=4) plan.cover(STRIPPED_BEAM_X,x-2,z,x+2,z);
        for(int s:new int[]{-1,1}) plan.cover(POLISHED_DEEPSLATE,x+s,a,x+s,b);
    }

    void landmarks() {
        // Station buildings are away from the loading track and from artillery roads.
        engine(800,1472);
        waterTower(816,1456);
        waterTower(319,1594);
        waterTower(728,427);
        memorial(742,4826);
        int i=0;
        for(int[] path:PATHS) {
            var paint=i++<6?BLUE_WOOL:RED_WOOL;
            for(int j=0;j<path.length;j+=2) {
                // Clear the diagonal verge and light both sides of the preparation boundary.
                int x=path[j]+(path==FARM_TRAIL?12:8),z=path[j+1];
                if(!plan.free(x,z,3)) continue;
                plan.reserve(x,z,3);
                int y=plan.feet(x,z);
                plan.box(STRIPPED_SPRUCE_LOG,x,y,z,x,y+3,z);
                plan.set(WHITE_WOOL,x,y+1,z);
                plan.set(paint,x,y+2,z);
                plan.set(LANTERN,x,y+4,z);
                if(plan.feet(x+1,z-1)==y && plan.feet(x+1,z)==y && plan.feet(x+1,z+1)==y) {
                    plan.box(SPRUCE_BEAM_Z,x+1,y,z-1,x+1,y,z+1);
                    plan.box(WHITE_CARPET,x+1,y+1,z-1,x+1,y+1,z+1);
                }
            }
        }
        for(int z=1272;z<2191;z+=68) {
            int x=786;
            if(!plan.free(x,z,2)) continue;
            plan.reserve(x,z,2);
            int y=plan.feet(x,z);
            plan.box(SPRUCE_LOG,x,y,z,x,y+5,z);
            plan.box(STRIPPED_BEAM_X,x,y+5,z,x+2,y+5,z);
            plan.set(HANGING_LIGHT,x+2,y+4,z);
            plan.set(RED_CONCRETE,x,y+4,z);
            plan.set(WHITE_CONCRETE,x,y+3,z);
        }
    }

    private void engine(int x,int z) {
        plan.reserveRoute(x-3,z-11,x+3,z+11);
        plan.box(POLISHED_DEEPSLATE,x-2,65,z-7,x+2,65,z+6);
        plan.box(RED_TERRACOTTA,x-2,66,z-6,x+2,66,z+6);
        plan.box(BASALT_Z,x-1,67,z-6,x+1,69,z+1);
        plan.box(POLISHED_DEEPSLATE,x,70,z-6,x,70,z+1);
        plan.box(BASALT,x,70,z-5,x,73,z-5);
        plan.set(CHISELED_DEEPSLATE,x,74,z-5);
        plan.set(SEA_LANTERN,x,68,z-7);
        plan.set(BELL,x,71,z-1);
        plan.box(SPRUCE_PLANKS,x-2,67,z+2,x+2,70,z+2);
        plan.box(POLISHED_DEEPSLATE,x-3,71,z+1,x+3,71,z+7);
        plan.box(WHITE_CARPET,x-3,72,z+1,x+3,72,z+7);
        for(int s:new int[]{-1,1}) {
            for(int dz:new int[]{-5,-2,1,5}) {
                plan.box(COAL_BLOCK,x+s*2,64,z+dz-1,x+s*2,65,z+dz+1);
                plan.set(STRIPPED_BEAM_X,x+s*2,65,z+dz);
                plan.set(WEATHERED_COPPER,x+s*3,65,z+dz);
            }
            plan.box(IRON_GRILLE_Z,x+s*3,64,z-5,x+s*3,64,z+1);
            plan.box(BASALT_Z,x+s*2,68,z-5,x+s*2,68,z+1);
            plan.box(CHAIN_Z,x+s*2,69,z-4,x+s*2,69,z+1);
            plan.box(SPRUCE_LOG,x+s*2,67,z+6,x+s*2,70,z+6);
            plan.box(SPRUCE_BEAM_Z,x+s*2,70,z+2,x+s*2,70,z+6);
            plan.set(GLASS,x+s,69,z+2);
        }
        plan.box(COAL_BLOCK,x-2,67,z+5,x+2,67,z+6);
        plan.set(FURNACE,x,67,z+3);
        plan.set(HANGING_LIGHT,x,70,z+5);
        for(int j=0;j<3;j++)
            plan.box(SPRUCE_PLANKS,x-1,66-j,z+7+j,x+1,66-j,z+7+j);
    }

    private void waterTower(int x,int z) {
        if(!plan.free(x,z,6) || !plan.level(x,z,6)) return;
        plan.reserve(x,z,6);
        for(int s:new int[]{-1,1}) for(int side:new int[]{-1,1}) {
            int a=x+3*s,b=z+3*side;
            plan.box(STRIPPED_SPRUCE_LOG,a,64,b,a,74,b);
            plan.box(TUFF_BRICKS,a,64,b,a,65,b);
            for(int j=1;j<=3;j++) {
                plan.set(SPRUCE_LOG,a-s*j,67+j,b);
                plan.set(SPRUCE_LOG,a,67+j,b-side*j);
            }
        }
        for(int h:new int[]{66,71,74}) for(int s:new int[]{-1,1}) {
            plan.box(SPRUCE_BEAM_X,x-3,h,z+s*3,x+3,h,z+s*3);
            plan.box(SPRUCE_BEAM_Z,x+s*3,h,z-3,x+s*3,h,z+3);
        }
        plan.box(SPRUCE_PLANKS,x-4,75,z-4,x+4,75,z+4);
        for(int i=0;i<6;i++) {
            var tile=i%4==0?POLISHED_DEEPSLATE:WEATHERED_COPPER;
            plan.box(tile,x-3,76+i,z-2,x+3,76+i,z+2);
            plan.box(tile,x-2,76+i,z-3,x+2,76+i,z+3);
        }
        plan.box(DARK_OAK_PLANKS,x-4,82,z-4,x+4,82,z+4);
        for(int i=0;i<4;i++) plan.box(SNOW_BLOCK,x-4+i,83+i,z-4+i,x+4-i,83+i,z+4-i);
        plan.set(LANTERN,x,87,z);
        plan.box(LADDER_EAST,x+4,64,z+3,x+4,75,z+3);
    }

    private void memorial(int x,int z) {
        if(!plan.free(x,z,19) || !plan.level(x,z,19)) return;
        plan.reserve(x,z,19);
        for(int k=0;k<4;k++)
            plan.box(STONE_BRICKS,x-4+k,64+k,z-4+k,x+4-k,64+k,z+4-k);
        plan.box(POLISHED_DEEPSLATE,x-1,68,z-1,x+1,74,z+1);
        plan.box(CHISELED_TUFF,x,75,z,x,79,z);
        plan.box(CHISELED_TUFF,x-2,78,z,x+2,78,z);
        plan.set(SOUL_LANTERN,x,80,z);
        for(int side:new int[]{-1,1}) for(int j=7;j<19;j+=5) for(int dz=-15;dz<=15;dz+=6) {
            int a=x+side*j,b=z+dz;
            plan.box(COARSE_DIRT,a,63,b,a,63,b+2);
            plan.box(STONE_BRICKS,a,64,b,a,65,b);
            plan.set(STONE_SLAB,a,66,b);
            plan.set(WHITE_CARPET,a,64,b+1);
        }
    }
}

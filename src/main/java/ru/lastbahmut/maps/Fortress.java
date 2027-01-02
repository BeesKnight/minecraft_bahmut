package ru.lastbahmut.maps;

import ru.lastbahmut.maps.BattleMap.Site;
import ru.lastbahmut.maps.MapPlan.Tile;

import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** Fort, arsenal and citadel share one continuous walk at Y + 7. Coordinates are local. */
final class Fortress extends SiteTemplate {
    private static final int[] SIDES={-1,1};
    private final Tile wall,accent,cap,bunting,lamp,pendant;

    Fortress(MapPlan plan,Site site) {
        super(plan,site);
        boolean home=site.id().equals("fort");
        wall=home?STONE_BRICKS:DEEPSLATE_BRICKS;
        accent=home?CHISELED_STONE_BRICKS:CHISELED_DEEPSLATE;
        cap=home?STONE_SLAB:DEEPSLATE_SLAB;
        bunting=home?BLUE_WOOL:RED_WOOL;
        lamp=home?LANTERN:SOUL_LANTERN;
        pendant=home?HANGING_LIGHT:HANGING_SOUL;
    }

    void build() {
        for (int s : SIDES) {
            flank(s);
            gate(s);
        }
        // Leave out each tower footprint when drawing the wall. Nothing crosses a stairwell.
        for (int sx : SIDES) for (int sz : SIDES) {
            curtain(sx,sz);
            stairs(sx,sz);
            tower(40*sx,34*sz,false);
            tower(9*sx,34*sz,true);
        }
        // Both approaches face local +Z, including the rotated citadel.
        if(site.id().equals("fort") || site.id().equals("citadel")) {
            for(int s:SIDES) {
                casemate(s);
                if(site.id().equals("citadel")) watchSpire(9*s);
                else signalGantry(9*s);
            }
        }
    }

    /** A breach in the gate tower now leads to a covered flank. The outside
     * masonry remains intact until the siege code cuts it. Row 32 stays clear
     * below the gallery all the way from the tower to the far opening. */
    private void casemate(int s) {
        box(AIR,12*s,0,32,12*s,2,33);
        box(STRIPPED_BEAM_Z,12*s,3,32,12*s,3,33);
        box(STRIPPED_BEAM_X,12*s,-1,32,31*s,-1,32);
        box(POLISHED_ANDESITE,13*s,-1,30,31*s,-1,31);
        box(wall,13*s,0,30,31*s,4,30);
        box(COBBLED_DEEPSLATE,13*s,0,30,31*s,0,30);
        box(STRIPPED_BEAM_X,13*s,5,30,31*s,5,30);
        box(SPRUCE_PLANKS,13*s,6,30,31*s,6,30);
        for(int i:new int[]{13,17,21,25,27,31}) {
            box(TUFF_BRICKS,i*s,0,30,i*s,4,30);
            p(accent,i*s,2,30);
            box(STRIPPED_BEAM_Z,i*s,5,30,i*s,5,33);
        }
        // Two exits to the courtyard. The outer one is adjacent to the
        // rampart stairs. A standing rifle can fire through a low port.
        for(int i:new int[]{18,28}) {
            box(AIR,i*s,0,30,(i+2)*s,2,30);
            box(bunting,i*s,3,30,(i+2)*s,3,30);
            p(WHITE_WOOL,(i+1)*s,3,30);
            p(SEA_LANTERN,(i+1)*s,-1,30);
        }
        for(int i:new int[]{15,23}) {
            p(AIR,i*s,1,30);
            p(POLISHED_TUFF,i*s,0,30);
            p(STRIPPED_BEAM_X,i*s,2,30);
            p(IRON_BLOCK,i*s,4,30);
        }
        // Storage is recessed between the original posts, away from the passage.
        for(int i:new int[]{17,21,29}) {
            p(SPRUCE_PLANKS,i*s,0,33);
            p(BARREL_X,(i+1)*s,0,33);
            p(IRON_GRILLE_X,i*s,1,33);
            p(lamp,(i+1)*s,1,33);
        }
        // The shaft opens onto the inner edge. Both upper patrol lanes
        // (rows 32 and 33) remain continuous and there is a railing behind it.
        box(STRIPPED_SPRUCE_LOG,26*s,0,30,26*s,6,30);
        box(LADDER_SOUTH,26*s,0,31,26*s,6,31);
        box(AIR,26*s,7,31,26*s,8,31);
        box(WOOD_RAIL_X,25*s,7,30,27*s,7,30);
        p(WEATHERED_COPPER,26*s,6,32);
        p(WEATHERED_COPPER,26*s,-1,32);
        p(pendant,27*s,4,31);
    }

    /** Open timber signal frames distinguish the human fort from the stone citadel.
     * Their footings sit on the inner tower wall, clear of the roof ladder. */
    private void signalGantry(int x) {
        for(int side:SIDES) {
            box(STRIPPED_SPRUCE_LOG,x+side*2,12,31,x+side*2,17,31);
            p(IRON_BLOCK,x+side*2,15,31);
            p(side<0?CORBEL_WEST:CORBEL_EAST,x+side,16,31);
            p(RED_TERRACOTTA,x+side*2,16,31);
        }
        box(STRIPPED_BEAM_X,x-3,17,31,x+3,17,31);
        box(SPRUCE_SLAB,x-3,18,31,x+3,18,31);
        box(CHAIN,x,15,31,x,16,31);
        p(HANGING_LIGHT,x,14,31);
        for(int side:SIDES) {
            p(HANGING_LIGHT,x+3*side,16,31);
            box(BLUE_WOOL,x+2*side,14,30,x+2*side,16,30);
            p(WHITE_WOOL,x+2*side,15,30);
        }
    }

    /** Copper-capped paired lookouts with a red vertical stripe visible from the yard. */
    private void watchSpire(int x) {
        box(DEEPSLATE_BRICKS,x-2,12,31,x+2,14,31);
        box(POLISHED_DEEPSLATE,x-1,15,31,x+1,18,31);
        box(RED_TERRACOTTA,x,14,30,x,18,30);
        p(SEA_LANTERN,x,16,30);
        for(int side:SIDES) {
            box(CHISELED_DEEPSLATE,x+side*2,15,31,x+side*2,16,31);
            p(side<0?SLATE_STAIRS_EAST:SLATE_STAIRS_WEST,x+side*2,17,31);
            box(STRIPPED_BEAM_Z,x+side,18,30,x+side,18,32);
            p(HANGING_SOUL,x+side,17,30);
        }
        box(WEATHERED_COPPER,x-1,19,30,x+1,19,32);
        box(WEATHERED_COPPER,x,20,31,x,21,31);
        p(IRON_BARS,x,22,31);
        p(SOUL_LANTERN,x,23,31);
    }

    /** Two protected cells between a continuous waist-high sill and the inner railing. */
    private void flank(int s) {
        int x=40*s;
        box(COBBLESTONE,39*s,-2,-30,x,-1,30);
        box(wall,x,0,-30,x,7,30);
        box(COBBLED_DEEPSLATE,x,0,-30,x,1,30);
        box(POLISHED_TUFF,x,2,-30,x,2,30);
        box(STRIPPED_BEAM_Z,37*s,6,-30,39*s,6,30);
        box(WOOD_RAIL_Z,37*s,7,-30,37*s,7,30);
        for (int z=-30;z<=30;z++) {
            merlon(x,z,z);
            if (z%4!=0) continue;
            box(TUFF_BRICKS,41*s,0,z,41*s,4,z);
            p(accent,41*s,1,z);
            p(s>0?STONE_STAIRS_WEST:STONE_STAIRS_EAST,41*s,5,z);
            p(s>0?CORBEL_EAST:CORBEL_WEST,39*s,5,z);
            box(SPRUCE_LOG,39*s,0,z,39*s,4,z);
            box(SPRUCE_BEAM_X,37*s,5,z,38*s,5,z);
            if(z%8==0) {
                p(CHAIN,38*s,4,z);
                p(pendant,38*s,3,z);
            }
        }
        for(int z : new int[]{-17,-1,15}) {
            p(STRIPPED_SPRUCE_LOG,s*37,7,z);
            p(lamp,s*37,8,z);
        }
    }

    private void merlon(int x,int z,int along) {
        if (Math.floorMod(along,4)<2) return;
        p(wall,x,8,z);
        p(plan.winter() && Math.floorMod(along,8)==3 ? SNOW_BLOCK : cap,x,9,z);
    }

    private void curtain(int sx,int sz) {
        int z=34*sz;
        box(COBBLESTONE,13*sx,-2,z-sz,36*sx,-1,z);
        box(wall,13*sx,0,z,36*sx,7,z);
        box(COBBLED_DEEPSLATE,13*sx,0,z,36*sx,1,z);
        box(POLISHED_TUFF,13*sx,2,z,36*sx,2,z);
        box(STRIPPED_BEAM_X,13*sx,6,31*sz,36*sx,6,33*sz);
        box(WOOD_RAIL_X,13*sx,7,31*sz,36*sx,7,31*sz);
        for(int i=13;i<=36;i++) {
            int x=sx*i;
            merlon(x,z,i);
            if(i%4!=0) continue;
            box(TUFF_BRICKS,x,0,z+sz,x,4,z+sz);
            p(accent,x,1,z+sz);
            p(sz>0?STONE_STAIRS_NORTH:STONE_STAIRS_SOUTH,x,5,z+sz);
            box(SPRUCE_LOG,x,0,z-sz,x,4,z-sz);
            box(SPRUCE_BEAM_Z,x,5,z-sz,x,5,z-3*sz);
            if (i%8==0) {
                p(CHAIN,x,4,z-2*sz);
                p(pendant,x,3,z-2*sz);
                p(STRIPPED_SPRUCE_LOG,x,7,z-3*sz);
                p(lamp,x,8,z-3*sz);
            }
        }
        for (int i : new int[]{18,30}) {
            int x=sx*i;
            box(bunting,x,3,z+sz,x+sx,6,z+sz);
            box(WHITE_WOOL,x,5,z+sz,x+sx,5,z+sz);
            p(bunting,x,2,z+sz);
            box(STRIPPED_BEAM_X,x-sx,6,z+sz,x+2*sx,6,z+sz);
        }
    }

    /** Each flight rises away from the courtyard centre. There is a two-by-two turning
     * landing before entering the gallery, so the stair never cuts into the patrol route. */
    private void stairs(int sx,int sz) {
        for (int run=0;run<7;run++) {
            int z=(20+run)*sz;
            if (run>0) box(run%2==0?TUFF_BRICKS:wall,34*sx,0,z,35*sx,run-1,z);
            box(sz>0?STONE_STAIRS_SOUTH:STONE_STAIRS_NORTH,34*sx,run,z,35*sx,run,z);
            for (int side : new int[]{33,36}) {
                int x=sx*side;
                if (run%3==0) {
                    box(STRIPPED_SPRUCE_LOG,x,0,z,x,run+1,z);
                    p(accent,x,0,z);
                    if (run!=3) p(lamp,x,run+2,z);
                } else {
                    box(SPRUCE_PLANKS,x,run-1,z,x,run,z);
                    p(WOOD_RAIL_Z,x,run+1,z);
                }
            }
        }
        box(STRIPPED_BEAM_X,33*sx,6,27*sz,37*sx,6,29*sz);
        box(WOOD_RAIL_X,33*sx,7,29*sz,37*sx,7,29*sz);
        box(WOOD_RAIL_Z,33*sx,7,27*sz,33*sx,7,28*sz);
        box(AIR,37*sx,7,27*sz,37*sx,8,28*sz);
        box(SPRUCE_LOG,33*sx,0,29*sz,33*sx,7,29*sz);
        p(lamp,33*sx,8,29*sz);
        box(POLISHED_ANDESITE,34*sx,-1,18*sz,35*sx,-1,19*sz);
        box(COPPER_GRATE,34*sx,6,27*sz,35*sx,6,27*sz);
    }

    private void gate(int sz) {
        int z=34*sz;
        // The underside remains four blocks high at the edges, five down the carriageway.
        box(SPRUCE_PLANKS,-5,6,z-2,5,6,z+2);
        box(IRON_GRILLE_X,-4,5,z,4,5,z);
        box(WOOD_RAIL_X,-5,7,31*sz,5,7,31*sz);
        box(SPRUCE_BEAM_X,-5,6,31*sz,5,6,31*sz);
        box(wall,-5,7,35*sz,5,7,35*sz);
        for (int x=-5;x<=5;x++) merlon(x,35*sz,x);
        for (int s : SIDES) {
            int x=s*5;
            box(wall,x,0,z-2,x,5,z+2);
            box(accent,x,0,z-2,x,1,z+2);
            box(SPRUCE_LOG,x,1,z-1,x,5,z+1);
            box(STRIPPED_BEAM_Z,s*4,4,z-2,s*4,5,z+2);
            box(s>0?CORBEL_EAST:CORBEL_WEST,s*3,5,z-2,s*3,5,z+2);
            box(STRIPPED_BEAM_X,-3,5,z+s,3,5,z+s);
            box(POLISHED_DEEPSLATE,-5,6,z+2*s,5,6,z+2*s);
            box(bunting,-2,5,z+3*s,2,6,z+3*s);
            p(IRON_BLOCK,0,5,z+3*s);
            p(CHISELED_TUFF,0,5,z+2*s);
            for (int f : SIDES) {
                box(CHAIN,x,3,z+3*f,x,5,z+3*f);
                p(pendant,x,2,z+3*f);
                p(SPRUCE_BEAM_Z,x,6,z+3*f);
            }
            for (int lane=3;lane<=4;lane++) box(ANDESITE,lane*s,-1,z-4,lane*s,-1,z+4);
        }
    }

    private void tower(int x,int z,boolean gate) {
        int sx=Integer.signum(x), sz=Integer.signum(z), roof=gate?12:11;
        for (int s : SIDES) {
            box(wall,x-3,0,z+3*s,x+3,roof,z+3*s);
            box(wall,x+3*s,0,z-2,x+3*s,roof,z+2);
            box(COBBLESTONE,x-3,0,z+3*s,x+3,1,z+3*s);
            box(COBBLESTONE,x+3*s,0,z-2,x+3*s,1,z+2);
            for (int f : SIDES) {
                int cx=x+s*3,cz=z+f*3;
                box(TUFF_BRICKS,cx,1,cz,cx,roof-1,cz);
                p(accent,cx,2,cz);
            }
            for (int i=-2;i<=2;i++) {
                p(s>0?CORBEL_WEST:CORBEL_EAST,x+4*s,roof-1,z+i);
                p(s>0?CORBEL_NORTH:CORBEL_SOUTH,x+i,roof-1,z+4*s);
                p(cap,x+4*s,roof,z+i);
                p(cap,x+i,roof,z+4*s);
            }
            // One-block cover along the roof edge, with paired battlements between firing gaps.
            box(wall,x-3,roof+1,z+3*s,x+3,roof+1,z+3*s);
            box(wall,x+3*s,roof+1,z-2,x+3*s,roof+1,z+2);
            for(int i=-3;i<=3;i+=2) {
                p(accent,x+i,roof+2,z+3*s);
                p(accent,x+3*s,roof+2,z+i);
                if (plan.winter()) {
                    p(WHITE_CARPET,x+i,roof+3,z+3*s);
                    p(WHITE_CARPET,x+3*s,roof+3,z+i);
                }
            }
        }
        box(COBBLESTONE,x-3,-2,z-3,x+3,-1,z+3);
        box(POLISHED_ANDESITE,x-2,-1,z-2,x+2,-1,z+2);
        box(SPRUCE_PLANKS,x-2,6,z-2,x+2,6,z+2);
        box(wall,x-2,roof,z-2,x+2,roof,z+2);
        // Keep the outside sealed at ground level. SiegeTerrain can cut a gate-tower breach.
        int door=gate?x:x-sx;
        box(AIR,door,0,z-3*sz,door-sx,2,z-3*sz);
        box(accent,door,3,z-3*sz,door-sx,3,z-3*sz);
        box(AIR,x-3*sx,7,z-sz,x-3*sx,9,z-2*sz);
        if (gate) box(AIR,x+3*sx,7,z-sz,x+3*sx,9,z-2*sz);
        else box(AIR,x-sx,7,z-3*sz,x-2*sx,9,z-3*sz);
        // An external embrasure above the sill and an additional one around each corner.
        p(AIR,x,8,z+3*sz);
        if (!gate) p(AIR,x+3*sx,8,z);
        p(SHROOMLIGHT,x,roof-1,z);
        box(SPRUCE_BEAM_X,x-2,5,z,x+2,5,z);
        p(pendant,x,4,z);
        // The right-hand tower's side doorway needs the full two-block approach.
        int rack=gate && sz>0 && sx>0 && !site.id().equals("arsenal") ? z : z-2;
        p(BARREL,x+2,0,rack);
        p(BARREL_Z,x+2,1,rack);
        p(CARTOGRAPHY_TABLE,x+2,0,z+1);
        // Climb outside the two walking lanes. Both floors have a landing beside the shaft.
        int ladder=z+2*sz;
        box(sz>0?LADDER_NORTH:LADDER_SOUTH,x-2,0,ladder,x-2,roof,ladder);
        for (int h : new int[]{6,roof}) p(WEATHERED_COPPER,x-1,h,ladder);
        box(STRIPPED_SPRUCE_LOG,x,roof+1,z,x,roof+5,z);
        box(bunting,x+1,roof+4,z,x+3,roof+5,z);
        p(WHITE_WOOL,x+2,roof+4,z);
        p(bunting,x+3,roof+3,z);
        p(lamp,x,roof+6,z);
    }
}

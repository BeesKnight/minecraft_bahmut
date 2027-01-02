package ru.lastbahmut.arrival.station;

import java.util.LinkedHashMap;
import java.util.Map;
import ru.lastbahmut.arrival.station.StationPlan.Cell;
import static ru.lastbahmut.arrival.station.StationYard.Tile.*;

/**
 * Original railhead block plan. The railway runs north, the firing lanes face west into an earth
 * stop. Build the final palette in memory so placing a roof or cutting an arch never drops items.
 */
public final class StationYard {
    public enum Tile {
        SPRUCE_LOG, STRIPPED_SPRUCE_LOG, SPRUCE_PLANKS, DARK_OAK_PLANKS, SPRUCE_SLAB, SPRUCE_LEAVES,
        SPRUCE_FENCE, LANTERN, GLOWSTONE, YELLOW_STAINED_GLASS, GLASS, SNOW_BLOCK, SNOW,
        COBBLESTONE, ANDESITE, STONE_BRICKS, MOSSY_COBBLESTONE, GRAVEL, COARSE_DIRT,
        RED_WOOL, WHITE_WOOL, GREEN_WOOL, YELLOW_WOOL, CYAN_WOOL, RED_CARPET,
        IRON_BLOCK, IRON_BARS, POLISHED_BLACKSTONE, POLISHED_BLACKSTONE_SLAB,
        POLISHED_DEEPSLATE, POLISHED_DEEPSLATE_WALL, COAL_BLOCK, HAY_BLOCK, TARGET,
        CARTOGRAPHY_TABLE, SMITHING_TABLE, FLETCHING_TABLE, BOOKSHELF, LODESTONE,
        LECTERN, BELL, BRICKS, BARRIER,
        DARK_OAK_SLAB, DARK_OAK_FENCE, STRIPPED_DARK_OAK_LOG, OAK_PLANKS, OAK_SLAB,
        STONE_BRICK_SLAB, CRACKED_STONE_BRICKS, COBBLESTONE_WALL, POLISHED_ANDESITE,
        DEEPSLATE_TILES, DEEPSLATE_TILE_SLAB, BLACKSTONE, RED_TERRACOTTA, WHITE_TERRACOTTA,
        BLUE_TERRACOTTA, WAXED_CUT_COPPER, WAXED_CUT_COPPER_SLAB, WAXED_OXIDIZED_CUT_COPPER,
        WAXED_COPPER_BLOCK, WAXED_COPPER_GRATE, WAXED_EXPOSED_CUT_COPPER,
        GOLD_BLOCK, SHROOMLIGHT, OCHRE_FROGLIGHT, MUD_BRICKS, PACKED_MUD
    }

    private final Map<Cell,Tile> blocks = new LinkedHashMap<>();
    private StationYard() {}

    public static Map<Cell,Tile> build() {
        var yard = new StationYard();
        yard.perimeter();
        yard.square();
        yard.waitingPlatform();
        yard.gate();
        yard.range();
        yard.lodge(-26, -8, -15, 7);
        yard.lodge(8, 14, -13, 7);
        yard.quarters();
        yard.stables();
        new StationRailway(yard).build();
        yard.furniture();
        return yard.blocks;
    }

    void set(int x, int y, int z, Tile tile) {
        blocks.put(new Cell(x,y,z), tile);
    }

    void fill(int x, int y, int z, int endX, int endY, int endZ, Tile tile) {
        for (int i=x; i<=endX; i++) for (int j=y; j<=endY; j++) for (int k=z; k<=endZ; k++)
            set(i,j,k,tile);
    }

    private void lamp(int x, int z) {
        set(x,64,z,STONE_BRICKS);
        fill(x,65,z,x,67,z,SPRUCE_FENCE);
        set(x,68,z,LANTERN);
    }

    private void spruce(int x, int z, int height) {
        fill(x,64,z,x,64+height,z,SPRUCE_LOG);
        for (int h=height; h>=3; h--) {
            int r = Math.min(3, (height-h+1)/2) - (h%3==0 ? 1 : 0);
            for (int dx=-r; dx<=r; dx++) for (int dz=-r; dz<=r; dz++)
                if (Math.abs(dx)+Math.abs(dz)<=r+1 && (dx!=0 || dz!=0)) {
                    set(x+dx,64+h,z+dz,SPRUCE_LEAVES);
                    blocks.putIfAbsent(new Cell(x+dx,65+h,z+dz),SNOW);
                }
        }
        set(x,65+height,z,SPRUCE_LEAVES);
        set(x,66+height,z,SNOW);
    }

    private void perimeter() {
        // A timber stockade and invisible upper collision stop parkour onto the roof and the train.
        for (int z : new int[]{-41,41}) {
            fill(-71,64,z,29,65,z,SPRUCE_LOG);
            fill(-71,66,z,29,66,z,SNOW);
            fill(-71,67,z,29,76,z,BARRIER);
            for (int x=-68; x<=30; x+=7) spruce(x,z+Integer.signum(z)*4,7+Math.floorMod(x,5));
        }
        for (int x : new int[]{-71,29}) {
            fill(x,64,-40,x,65,40,SPRUCE_LOG);
            fill(x,66,-40,x,66,40,SNOW);
            fill(x,67,-40,x,76,40,BARRIER);
            for (int z=-39; z<=39; z+=7) spruce(x+Integer.signum(x)*4,z,8+Math.floorMod(z,4));
        }
        spruce(-25,29,10);
        spruce(-14,21,8);
        spruce(16,28,10);
        spruce(12,-26,9);
        spruce(-30,-31,10);
        spruce(-25,-22,7);
    }

    private void square() {
        for (int z=-40; z<=36; z++) for (int x=-5; x<=5; x++) {
            int wear = Math.floorMod(29*x+17*z+x*z,19);
            if (Math.abs(x)==5 && wear<10) continue;
            Tile tile = switch (Math.abs(x)) {
                case 2 -> wear<14 ? COARSE_DIRT : GRAVEL;
                case 5 -> ANDESITE;
                default -> wear<3 ? MOSSY_COBBLESTONE : wear<11 ? COBBLESTONE : ANDESITE;
            };
            set(x,63,z,tile);
        }
        fill(-38,63,10,19,63,15,SPRUCE_PLANKS);
        fill(-38,63,-20,6,63,-17,GRAVEL);
        for (int x : new int[]{-6,6})
            for (int z : new int[]{-27,-15,-4,6,16,25}) lamp(x,z);
        fill(-21,63,8,-12,63,9,SPRUCE_PLANKS);
        fill(8,63,8,14,63,9,SPRUCE_PLANKS);
        // Continue the blue coat and red seal from the façades into the flush plank borders.
        // Wide crossing, with the two sets of wheel ruts running right through the square.
        for (int z=10; z<=15; z++) for (int x : new int[]{-2,2})
            set(x,63,z,STRIPPED_DARK_OAK_LOG);
        for (int z : new int[]{10,15}) {
            fill(-38,63,z,-25,63,z,DARK_OAK_PLANKS);
            fill(-20,63,z,-9,63,z,BLUE_TERRACOTTA);
            fill(7,63,z,14,63,z,RED_TERRACOTTA);
        }
        for (int side : new int[]{-1,1}) {
            fill(-17+side*2,63,7,-17+side*2,63,11,BLUE_TERRACOTTA);
            fill(11+side*2,63,7,11+side*2,63,11,RED_TERRACOTTA);
        }
        // Keep shovelled banks below the sight lines from the platform.
        for (int z=17; z<=24; z++) {
            for (int side : new int[]{-1,1}) {
                int width = 1+Math.floorMod(z*z+side*z,3);
                for (int i=0; i<width; i++)
                    set(side*(6+i),64,z,i==0 || z%3==0 ? SNOW : SNOW_BLOCK);
            }
        }
        post(-21,14);
        post(-27,-19);
        post(-39,14);
        post(-39,-18);
        // An open pair of runners across the snow, up to the loading bay.
        for (int x : new int[]{11,13}) fill(x,63,-24,x,63,-15,ANDESITE);
        fill(12,64,-20,12,64,-18,SPRUCE_SLAB);
    }

    /** A shallow covered platform frames the view out without putting posts in the spawn lanes. */
    private void waitingPlatform() {
        fill(-10,63,27,10,63,39,SPRUCE_PLANKS);
        fill(-10,63,27,10,63,27,STRIPPED_DARK_OAK_LOG);
        for (int x : new int[]{-9,9}) {
            for (int z : new int[]{28,34,38}) {
                set(x,64,z,STONE_BRICKS);
                fill(x,65,z,x,69,z,SPRUCE_LOG);
                set(x,68,z,WAXED_CUT_COPPER);
                fill(x-1,69,z,x+1,69,z,DARK_OAK_PLANKS);
            }
            fill(x,64,30,x,64,32,OAK_SLAB);
            fill(x+Integer.signum(x),64,30,x+Integer.signum(x),65,32,SPRUCE_PLANKS);
        }
        for (int z=27; z<=39; z++) {
            int roof = 70+Math.min(z-27,39-z)/3;
            fill(-10,roof,z,10,roof,z,DEEPSLATE_TILES);
            fill(-10,roof+1,z,10,roof+1,z,SNOW);
        }
        for (int x : new int[]{-6,0,6}) {
            // Recessed lights, with six clear blocks above the travellers' feet.
            set(x,70,29,OCHRE_FROGLIGHT);
            set(x,71,35,OCHRE_FROGLIGHT);
        }
        // Ticket bays and parcels. No storage block can receive a player's temporary kit.
        fill(-10,64,38,10,70,38,SPRUCE_PLANKS);
        for (int x : new int[]{-7,7}) {
            fill(x-1,65,38,x+1,66,38,YELLOW_STAINED_GLASS);
            fill(x-1,65,39,x+1,66,39,SHROOMLIGHT);
            fill(x-1,64,37,x+1,64,37,STRIPPED_DARK_OAK_LOG);
            set(x,67,38,WAXED_COPPER_GRATE);
        }
        for (int x : new int[]{-9,-8,-7,8,9}) {
            set(x,64,36,STRIPPED_SPRUCE_LOG);
            if (x%2==0) set(x,65,36,PACKED_MUD);
        }
        // Clock face looks north along the return path from the square.
        fill(-3,64,36,3,78,37,BRICKS);
        for (int x=-2; x<=2; x++) for (int dy=-2; dy<=2; dy++) {
            if (Math.abs(x)+Math.abs(dy)>3) continue;
            boolean hand = x==0 && dy>0 || dy==0 && x>0;
            set(x,76+dy,35,hand ? BLACKSTONE : x==0 && dy==0 ? GOLD_BLOCK : OCHRE_FROGLIGHT);
        }
        for (int i=0; i<=3; i++) {
            fill(-4+i,79+i,34+i,4-i,79+i,40-i,WAXED_OXIDIZED_CUT_COPPER);
            fill(-4+i,80+i,34+i,4-i,80+i,40-i,SNOW);
        }
        set(0,83,37,COBBLESTONE_WALL);
        set(0,84,37,LANTERN);
    }

    /** The gate leaves themselves belong to the server. Keep nine by six clear underneath. */
    private void gate() {
        fill(-30,64,-32,-8,65,-32,SPRUCE_LOG);
        fill(8,64,-32,28,65,-32,SPRUCE_LOG);
        for (int x : new int[]{-6,6}) {
            fill(x-1,64,-33,x+1,65,-31,STONE_BRICKS);
            fill(x-1,66,-32,x+1,69,-32,STRIPPED_DARK_OAK_LOG);
            fill(x,66,-31,x,69,-31,RED_WOOL);
            set(x,67,-31,GOLD_BLOCK);
            for (int side : new int[]{-1,1}) {
                set(x+side,66,-31,STONE_BRICKS);
                set(x+side,67,-31,LANTERN);
            }
        }
        fill(-8,70,-33,8,70,-32,DARK_OAK_PLANKS);
        fill(-8,71,-33,8,71,-32,SNOW);
        set(0,71,-32,SPRUCE_LOG);
        set(0,72,-32,BELL);
        for (int x : new int[]{-2,2}) fill(x,71,-32,x,73,-32,SPRUCE_LOG);
        fill(-3,74,-33,3,74,-31,WAXED_OXIDIZED_CUT_COPPER);
        fill(-3,75,-33,3,75,-31,SNOW);
        fill(-1,75,-33,1,75,-31,DEEPSLATE_TILES);
        fill(-1,76,-33,1,76,-31,SNOW);
    }

    private void post(int x, int z) {
        fill(x,64,z,x,65,z,SPRUCE_FENCE);
        fill(x-1,66,z,x+1,66,z,DARK_OAK_PLANKS);
        set(x,67,z,LANTERN);
    }

    private void range() {
        for (int z=-36; z<=36; z++) {
            if (z>=10 && z<=15 || z>=-20 && z<=-17) continue;
            for (int x=-37; x<=-31; x++) {
                int top=67-Math.abs(x+34);
                fill(x,64,z,x,top,z,COARSE_DIRT);
                set(x,top+1,z,SNOW_BLOCK);
            }
            if (z%6==0) {
                set(-31,64,z,SPRUCE_LOG);
                fill(-31,65,z,-31,66,z,SPRUCE_FENCE);
                set(-31,67,z,LANTERN);
            }
        }
        fill(-44,63,-35,-38,63,35,GRAVEL);
        fill(-70,64,-36,-68,68,36,COARSE_DIRT);
        fill(-70,69,-36,-68,69,36,SNOW_BLOCK);
        // Covered viewing walk. Only the dividers carry posts, leaving the instructor's
        // approach and all seven sight lines under open sky beyond the firing line.
        for (int x=-44; x<=-39; x++) {
            int roof = x==-44 || x==-39 ? 69 : 70;
            fill(x,roof,-36,x,roof,36,DARK_OAK_PLANKS);
            fill(x,roof+1,-36,x,roof+1,36,SNOW);
        }
        for (int z=-35; z<=35; z+=10) {
            fill(-67,64,z,-45,66,z,SPRUCE_PLANKS);
            fill(-67,67,z,-45,67,z,SNOW);
            for (int x : new int[]{-66,-56,-46}) lamp(x,z);
            for (int x : new int[]{-44,-39}) {
                fill(x,64,z,x,68,z,SPRUCE_LOG);
                set(x,64,z,STONE_BRICKS);
                set(x,67,z,SHROOMLIGHT);
            }
            fill(-43,69,z,-40,69,z,SPRUCE_LOG);
            for (int x=-64; x<=-49; x+=5) {
                fill(x,64,z,x,66,z,STRIPPED_DARK_OAK_LOG);
                set(x,65,z,PACKED_MUD);
            }
        }
        for (String id : StationPlan.DRILLS) {
            int z=StationPlan.drill(id).z();
            set(-42,70,z,OCHRE_FROGLIGHT);
            if (id.equals("bow") || id.equals("cannon")) {
                int x=id.equals("bow") ? -60 : -65;
                set(x,64,z,HAY_BLOCK);
                set(x,65,z,TARGET);
            }
            if (id.equals("grenade"))
                for (int dx=-2; dx<=2; dx++) for (int dz=-2; dz<=2; dz++)
                    if (Math.abs(dx*dx+dz*dz-4)<=1) set(-56+dx,63,z+dz,RED_WOOL);
            fill(-45,63,z-3,-45,63,z+3,YELLOW_WOOL);
            fill(-44,63,z-2,-39,63,z+2,SPRUCE_PLANKS);
        }
    }

    /** South-facing arch, glazed bays, ridge beam and snow-covered pitched roof. */
    private void lodge(int west, int east, int north, int south) {
        int mid=(west+east)/2;
        Tile trim = west<0 ? BLUE_TERRACOTTA : RED_TERRACOTTA;
        fill(west,63,north,east,63,south,SPRUCE_PLANKS);
        for (int x : new int[]{west,east}) {
            for (int z=north; z<=south; z++) {
                boolean beam=(z-north)%4==0 || z==south;
                fill(x,64,z,x,68,z,beam ? SPRUCE_LOG : STRIPPED_SPRUCE_LOG);
                set(x,64,z,beam ? CRACKED_STONE_BRICKS : STONE_BRICKS);
                if (!beam) {
                    if ((z-north)%4!=3) fill(x,65,z,x,66,z,YELLOW_STAINED_GLASS);
                    set(x,67,z,trim);
                }
            }
        }
        for (int z : new int[]{north,south})
            for (int x=west+1; x<east; x++) {
                int d=Math.abs(mid-x);
                if (z==south && d<=1) continue;
                boolean beam = d==2 || d==5 || d==8;
                fill(x,64,z,x,68,z,beam ? SPRUCE_LOG : STRIPPED_SPRUCE_LOG);
                set(x,64,z,STONE_BRICKS);
                if (!beam && d>=3) {
                    fill(x,65,z,x,66,z,YELLOW_STAINED_GLASS);
                    set(x,67,z,trim);
                    if (z==south) set(x,64,z+1,SPRUCE_SLAB);
                }
            }
        fill(mid-1,67,south,mid+1,68,south,DARK_OAK_PLANKS);
        for (int x=west-1; x<=east+1; x++) {
            int top=69+(Math.min(x-west,east-x)+1)/2;
            if (x>=west && x<=east) for (int z : new int[]{south,north})
                fill(x,69,z,x,top-1,z,Math.abs(x-mid)%3==0 ? SPRUCE_LOG : OAK_PLANKS);
            fill(x,top,north-1,x,top,south+1,west<0 ? DEEPSLATE_TILES : WAXED_OXIDIZED_CUT_COPPER);
            fill(x,top+1,north-1,x,top+1,south+1,SNOW);
            set(x,top,south+1,DARK_OAK_PLANKS);
        }
        // Tie-beams support both pairs of ceiling lamps.
        for (int z=north+2; z<south; z+=5) fill(west+1,68,z,east-1,68,z,DARK_OAK_PLANKS);
        for (int x : new int[]{mid-2,mid+2}) {
            fill(x,64,south+1,x,66,south+1,STRIPPED_DARK_OAK_LOG);
            set(x,67,south+1,SHROOMLIGHT);
            for (int z=north+2; z<south; z+=5) set(x,68,z,OCHRE_FROGLIGHT);
        }
    }

    private void quarters() {
        // Separate entrances let the party reach the map without squeezing past the clerk.
        for (int z=-8; z<=-6; z++) for (int y=64; y<=66; y++) blocks.remove(new Cell(8,y,z));
        fill(5,63,-8,8,63,-6,SPRUCE_PLANKS);
        set(8,67,-7,GLOWSTONE);
        // Brass epaulettes, white collar and double lapels over the uniform room.
        for (int x=-20; x<=-14; x++) set(x,69,8,BLUE_TERRACOTTA);
        for (int x=-19; x<=-15; x++) {
            set(x,68,8,Math.abs(x+17)==2 ? GOLD_BLOCK : CYAN_WOOL);
            if (Math.abs(x+17)<2) set(x,67,8,x==-17 ? WAXED_CUT_COPPER : CYAN_WOOL);
        }
        set(-17,68,8,WHITE_WOOL);
        set(-16,69,8,WHITE_WOOL);
        set(-18,69,8,WHITE_WOOL);
        // Light feather tapering into an ink pot. Its profile faces south next to the coat.
        fill(10,67,8,12,69,8,RED_TERRACOTTA);
        set(9,67,8,POLISHED_BLACKSTONE);
        set(9,66,8,SHROOMLIGHT);
        set(11,68,8,WHITE_WOOL);
        set(10,67,8,WHITE_WOOL);
        set(11,69,8,WHITE_TERRACOTTA);
        set(12,68,8,WHITE_TERRACOTTA);
        set(12,69,8,WHITE_WOOL);
        set(13,70,8,WHITE_WOOL);
        set(13,67,8,SHROOMLIGHT);
        // Recessed racks along the west wall, central aisle free for the quartermaster.
        fill(-24,64,-13,-24,66,5,DARK_OAK_PLANKS);
        for (int z=-12; z<=6; z+=2) {
            fill(-24,64,z,-24,67,z,SPRUCE_LOG);
            set(-23,64,z,SPRUCE_SLAB);
        }
        fill(-23,68,-13,-23,68,6,DARK_OAK_PLANKS);
        for (int z=-11; z<=5; z+=4) {
            fill(-12,64,z,-11,64,z+1,SPRUCE_SLAB);
            set(-9,64,z,SMITHING_TABLE);
            set(-23,68,z,OCHRE_FROGLIGHT);
            set(-10,64,z,STRIPPED_SPRUCE_LOG);
            set(-10,65,z,z%3==0 ? LANTERN : CYAN_WOOL);
        }
        // Colour inlaid into the floor, no trip step in the circulation aisle.
        fill(-20,63,-12,-20,63,5,BLUE_TERRACOTTA);
        fill(-15,63,-12,-15,63,5,BLUE_TERRACOTTA);
        fill(-19,64,-14,-15,64,-14,OAK_SLAB);
        set(-18,65,-15,SHROOMLIGHT);
        set(-16,65,-15,SHROOMLIGHT);
        fill(13,64,-12,13,66,-5,BOOKSHELF);
        fill(10,64,-12,12,65,-12,BOOKSHELF);
        fill(9,64,-2,9,72,-2,BRICKS);
        set(9,64,-1,GLOWSTONE);
        set(9,65,-1,IRON_BARS);
        set(9,66,-1,STONE_BRICK_SLAB);
        // The narrow office has a stove, a paper cupboard and two benches for waiting recruits.
        fill(13,64,3,13,64,5,SPRUCE_SLAB);
        fill(9,64,3,9,64,5,SPRUCE_SLAB);
        fill(13,64,-3,13,65,-2,STRIPPED_SPRUCE_LOG);
        set(13,66,-2,LANTERN);
        set(13,66,-3,WHITE_WOOL);
        fill(10,64,1,12,64,6,RED_CARPET);
    }

    private void stables() {
        fill(-20,63,-31,-8,63,-23,SPRUCE_PLANKS);
        fill(-20,64,-31,-9,67,-31,STRIPPED_SPRUCE_LOG);
        for (int z=-32; z<=-22; z++) {
            int roof = 68+Math.min(z+32,-22-z)/2;
            fill(-21,roof,z,-8,roof,z,DARK_OAK_PLANKS);
            fill(-21,roof+1,z,-8,roof+1,z,SNOW);
        }
        fill(-20,67,-23,-9,67,-23,STRIPPED_DARK_OAK_LOG);
        fill(-20,67,-31,-9,67,-31,STRIPPED_DARK_OAK_LOG);
        for (int x : new int[]{-20,-16,-12,-9}) {
            // The bay nearest the gate has no divider. Keep the groom's route on level boards.
            if (x!=-9) fill(x,64,-30,x,64,-24,SPRUCE_FENCE);
            fill(x,64,-23,x,67,-23,SPRUCE_LOG);
            fill(x,64,-31,x,67,-31,SPRUCE_LOG);
            fill(x,68,-31,x,68,-23,SPRUCE_LOG);
            set(x,67,-24,SHROOMLIGHT);
            set(x,68,-24,WAXED_CUT_COPPER);
            if (x<-12) {
                fill(x+1,64,-30,x+2,64,-30,HAY_BLOCK);
                fill(x+1,63,-29,x+3,63,-24,PACKED_MUD);
            }
        }
        fill(-19,64,-23,-13,64,-23,SPRUCE_FENCE);
        fill(-22,64,-29,-21,64,-26,HAY_BLOCK);
        fill(-21,65,-29,-21,65,-27,HAY_BLOCK);
        fill(-22,65,-29,-22,65,-26,SNOW);
        fill(-21,66,-29,-21,66,-27,SNOW);
        // A trough and tether rail facing the northern approach.
        fill(-19,64,-22,-17,64,-22,SPRUCE_SLAB);
        fill(-15,64,-22,-13,64,-22,SPRUCE_SLAB);
        fill(-11,64,-30,-10,64,-30,MUD_BRICKS);
        set(-11,65,-30,LANTERN);
        for (int x : new int[]{-20,-16,-12,-9}) {
            set(x,66,-22,DARK_OAK_FENCE);
            set(x,67,-22,LANTERN);
        }
    }

    private void furniture() {
        for (var point : StationPlan.POINTS) {
            int x=point.x(), y=point.y(), z=point.z();
            switch (point.kind()) {
                case KIT -> set(x,y,z,SMITHING_TABLE);
                case DRILL -> set(x,y,z,FLETCHING_TABLE);
                case BOARD -> {
                    // The roll is fixed just off this face. A continuous dark panel keeps a
                    // column of names legible while the single top light illuminates the papers.
                    fill(x-1,y-1,z,x+1,y+1,z,STRIPPED_DARK_OAK_LOG);
                    fill(x-1,y,z,x+1,y,z,DARK_OAK_PLANKS);
                    fill(x-1,y+2,z,x+1,y+2,z,DEEPSLATE_TILE_SLAB);
                    set(x,y+1,z,OCHRE_FROGLIGHT);
                }
                case CONTRACT -> {
                    fill(x-1,y,z,x+1,y,z,SPRUCE_PLANKS);
                    set(x,y,z,LECTERN);
                }
                case TABLE -> fill(x-1,y,z-1,x+1,y,z+1,CARTOGRAPHY_TABLE);
                case HOME -> set(x,y,z,LODESTONE);
            }
        }
    }
}

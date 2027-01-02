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
        RED_WOOL, WHITE_WOOL, GREEN_WOOL, YELLOW_WOOL, CYAN_WOOL, BLACK_WOOL, RED_CARPET,
        IRON_BLOCK, IRON_BARS, POLISHED_BLACKSTONE, POLISHED_BLACKSTONE_SLAB, COPPER_BLOCK,
        POLISHED_DEEPSLATE, POLISHED_DEEPSLATE_WALL, COAL_BLOCK, HAY_BLOCK, TARGET,
        CARTOGRAPHY_TABLE, SMITHING_TABLE, FLETCHING_TABLE, BOOKSHELF, LODESTONE,
        LECTERN, BELL, BRICKS, BARRIER
    }

    private final Map<Cell,Tile> blocks = new LinkedHashMap<>();
    private StationYard() {}

    public static Map<Cell,Tile> build() {
        var yard = new StationYard();
        yard.perimeter();
        yard.square();
        yard.range();
        yard.lodge(-26, -8, -15, 7);
        yard.lodge(8, 14, -13, 7);
        yard.quarters();
        yard.stables();
        yard.train();
        yard.furniture();
        return yard.blocks;
    }

    private void set(int x, int y, int z, Tile tile) {
        blocks.put(new Cell(x,y,z), tile);
    }

    private void fill(int x, int y, int z, int endX, int endY, int endZ, Tile tile) {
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
            for (int z : new int[]{-27,-15,-4,6,16,25,36}) lamp(x,z);
        fill(-21,63,8,-12,63,9,SPRUCE_PLANKS);
        fill(8,63,8,14,63,9,SPRUCE_PLANKS);
        fill(-7,64,-32,-5,69,-32,SPRUCE_LOG);
        fill(5,64,-32,7,69,-32,SPRUCE_LOG);
        fill(-8,70,-32,8,70,-32,DARK_OAK_PLANKS);
        fill(-8,71,-32,8,71,-32,SNOW);
        for (int x : new int[]{-6,6}) {
            set(x,67,-31,GLOWSTONE);
            set(x,68,-31,RED_WOOL);
        }
        set(0,71,-32,SPRUCE_LOG);
        set(0,72,-32,BELL);
        fill(-30,64,-32,-8,65,-32,SPRUCE_LOG);
        fill(8,64,-32,28,65,-32,SPRUCE_LOG);
        post(-21,14);
        post(-27,-19);
        post(-39,14);
        post(-39,-18);
        // An open pair of runners across the snow, up to the loading bay.
        for (int x : new int[]{11,13}) fill(x,63,-24,x,63,-15,ANDESITE);
        fill(12,64,-20,12,64,-18,SPRUCE_SLAB);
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
        }
        fill(-44,63,-35,-38,63,35,GRAVEL);
        fill(-70,64,-36,-68,68,36,COARSE_DIRT);
        fill(-70,69,-36,-68,69,36,SNOW_BLOCK);
        for (int z=-35; z<=35; z+=10) {
            fill(-67,64,z,-45,66,z,SPRUCE_PLANKS);
            fill(-67,67,z,-45,67,z,SNOW);
            for (int x : new int[]{-66,-56,-46,-39}) lamp(x,z);
        }
        for (String id : StationPlan.DRILLS) {
            int z=StationPlan.drill(id).z();
            if (id.equals("bow") || id.equals("cannon")) {
                int x=id.equals("bow") ? -60 : -65;
                set(x,64,z,HAY_BLOCK);
                set(x,65,z,TARGET);
            }
            if (id.equals("grenade"))
                for (int dx=-2; dx<=2; dx++) for (int dz=-2; dz<=2; dz++)
                    if (Math.abs(dx*dx+dz*dz-4)<=1) set(-56+dx,63,z+dz,RED_WOOL);
            fill(-45,63,z-3,-45,63,z+3,YELLOW_WOOL);
        }
    }

    /** South-facing arch, glazed bays, ridge beam and snow-covered pitched roof. */
    private void lodge(int west, int east, int north, int south) {
        int mid=(west+east)/2;
        fill(west,63,north,east,63,south,SPRUCE_PLANKS);
        for (int x : new int[]{west,east}) {
            for (int z=north; z<=south; z++) {
                boolean beam=(z-north)%4==0 || z==south;
                fill(x,64,z,x,68,z,beam ? SPRUCE_LOG : STRIPPED_SPRUCE_LOG);
                if (!beam && (z-north)%4!=3) fill(x,65,z,x,66,z,YELLOW_STAINED_GLASS);
            }
        }
        for (int z : new int[]{north,south})
            for (int x=west+1; x<east; x++) {
                int d=Math.abs(mid-x);
                if (z==south && d<=1) continue;
                fill(x,64,z,x,68,z,d==2 ? SPRUCE_LOG : STRIPPED_SPRUCE_LOG);
                if (d>=3) fill(x,65,z,x,66,z,YELLOW_STAINED_GLASS);
            }
        fill(mid-1,67,south,mid+1,68,south,DARK_OAK_PLANKS);
        for (int x=west-1; x<=east+1; x++) {
            int top=69+(Math.min(x-west,east-x)+1)/2;
            if (x>=west && x<=east) for (int z : new int[]{south,north})
                fill(x,69,z,x,top-1,z,SPRUCE_PLANKS);
            fill(x,top,north-1,x,top,south+1,DARK_OAK_PLANKS);
            fill(x,top+1,north-1,x,top+1,south+1,SNOW);
        }
        for (int x : new int[]{mid-2,mid+2}) {
            set(x,67,south+1,GLOWSTONE);
            for (int z=north+2; z<south; z+=5) set(x,68,z,GLOWSTONE);
        }
    }

    private void quarters() {
        // Separate entrances let the party reach the map without squeezing past the clerk.
        for (int z=-8; z<=-6; z++) for (int y=64; y<=66; y++) blocks.remove(new Cell(8,y,z));
        fill(5,63,-8,8,63,-6,SPRUCE_PLANKS);
        set(8,67,-7,GLOWSTONE);
        // Cloth insignia and a diagonal goose quill are visible from the arrival platform.
        for (int x=-19; x<=-15; x++) {
            set(x,68,8,CYAN_WOOL);
            if (Math.abs(x+17)<2) set(x,67,8,CYAN_WOOL);
        }
        set(-17,68,8,WHITE_WOOL);
        set(11,68,8,WHITE_WOOL);
        set(10,67,8,WHITE_WOOL);
        set(12,69,8,WHITE_WOOL);
        fill(-24,64,-13,-24,66,5,DARK_OAK_PLANKS);
        for (int z=-11; z<=5; z+=4) {
            fill(-12,64,z,-11,64,z+1,SPRUCE_SLAB);
            set(-9,64,z,SMITHING_TABLE);
            set(-24,67,z,GLOWSTONE);
        }
        fill(13,64,-12,13,66,-5,BOOKSHELF);
        fill(10,64,-12,12,65,-12,BOOKSHELF);
        fill(9,64,-2,9,72,-2,BRICKS);
        set(9,64,-1,GLOWSTONE);
        set(9,65,-1,IRON_BARS);
        fill(10,64,1,12,64,6,RED_CARPET);
    }

    private void stables() {
        fill(-20,63,-31,-9,63,-23,SPRUCE_PLANKS);
        fill(-21,68,-32,-8,68,-22,DARK_OAK_PLANKS);
        fill(-21,69,-32,-8,69,-22,SNOW);
        for (int x : new int[]{-20,-16,-12,-9}) {
            fill(x,64,-31,x,64,-23,SPRUCE_FENCE);
            fill(x,64,-23,x,67,-23,SPRUCE_LOG);
            fill(x,64,-31,x,67,-31,SPRUCE_LOG);
            set(x,67,-24,GLOWSTONE);
            set(x+1,64,-30,HAY_BLOCK);
        }
        fill(-19,64,-23,-13,64,-23,SPRUCE_FENCE);
        fill(-8,64,-29,-8,64,-27,HAY_BLOCK);
    }

    private void train() {
        for (int z=-40; z<=19; z++) {
            fill(16,63,z,22,63,z,z%2==0 ? DARK_OAK_PLANKS : GRAVEL);
            for (int x : new int[]{18,20}) set(x,63,z,IRON_BLOCK);
        }
        for (int z=-38; z<=18; z+=14) {
            fill(25,64,z,25,71,z,SPRUCE_LOG);
            fill(23,70,z,27,70,z,DARK_OAK_PLANKS);
            set(23,71,z,LANTERN);
            set(27,71,z,LANTERN);
        }
        fill(17,64,18,21,64,18,SPRUCE_LOG);
        fill(17,65,18,21,65,18,RED_WOOL);
        // Coal tender, glazed cab, smokebox, brass bands and a raised funnel.
        fill(17,65,-14,21,67,-9,DARK_OAK_PLANKS);
        fill(18,68,-13,20,68,-10,COAL_BLOCK);
        fill(17,65,-7,21,66,8,POLISHED_DEEPSLATE);
        fill(17,66,-7,21,67,-4,GREEN_WOOL);
        fill(18,68,-6,20,69,-5,GLOWSTONE);
        for (int x : new int[]{17,21}) {
            fill(x,68,-7,x,69,-4,GLASS);
            for (int z : new int[]{-7,-4}) fill(x,68,z,x,69,z,GREEN_WOOL);
        }
        fill(16,70,-8,22,70,-3,POLISHED_BLACKSTONE_SLAB);
        for (int z=-3; z<=7; z++) {
            Tile shell = (z==-2 || z==3 || z==6) ? COPPER_BLOCK : POLISHED_BLACKSTONE;
            fill(18,67,z,20,68,z,shell);
            set(19,69,z,shell);
        }
        fill(19,69,5,19,72,5,POLISHED_DEEPSLATE_WALL);
        fill(18,73,4,20,73,6,POLISHED_BLACKSTONE_SLAB);
        fill(17,65,9,21,65,9,RED_WOOL);
        set(19,68,8,GLOWSTONE);
        for (int x : new int[]{17,21}) {
            for (int z : new int[]{-13,-10,-6,-2,2,6}) {
                set(x,64,z,BLACK_WOOL);
                set(x,65,z,IRON_BLOCK);
                set(x,64,z+1,BLACK_WOOL);
                set(x,65,z+1,BLACK_WOOL);
            }
            fill(x,66,-6,x,66,7,IRON_BARS);
        }
    }

    private void furniture() {
        for (var point : StationPlan.POINTS) {
            int x=point.x(), y=point.y(), z=point.z();
            switch (point.kind()) {
                case KIT -> set(x,y,z,SMITHING_TABLE);
                case DRILL -> set(x,y,z,FLETCHING_TABLE);
                case BOARD -> {
                    fill(x-1,y-1,z,x+1,y+1,z,DARK_OAK_PLANKS);
                    fill(x-1,y+2,z,x+1,y+2,z,SPRUCE_SLAB);
                    set(x,y,z,LECTERN);
                    set(x,y+1,z,GLOWSTONE);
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

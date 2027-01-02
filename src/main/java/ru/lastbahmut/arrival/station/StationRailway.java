package ru.lastbahmut.arrival.station;

import static ru.lastbahmut.arrival.station.StationYard.Tile.*;
import ru.lastbahmut.arrival.station.StationYard.Tile;

/** The engine faces the arriving recruits. No real rails, containers, fuel or moving entities. */
final class StationRailway {
    private final StationYard yard;

    StationRailway(StationYard yard) {
        this.yard = yard;
    }

    void build() {
        siding();
        freightCar();
        tender();
        locomotive();
        waterTower();
    }

    private void siding() {
        for (int z=-40; z<=19; z++) {
            yard.fill(16,63,z,22,63,z,z%2==0 ? DARK_OAK_PLANKS : GRAVEL);
            for (int x : new int[]{18,20}) yard.set(x,63,z,IRON_BLOCK);
        }
        // Telegraph crossarms along the far bank and a mechanical signal above the buffer stop.
        for (int z : new int[]{-36,-22,5}) {
            yard.fill(25,64,z,25,71,z,SPRUCE_LOG);
            yard.fill(23,70,z,27,70,z,DARK_OAK_PLANKS);
            yard.set(23,71,z,LANTERN);
            yard.set(27,71,z,LANTERN);
        }
        yard.fill(17,64,18,21,64,18,SPRUCE_LOG);
        for (int x=17; x<=21; x++) yard.set(x,65,18,x%2==0 ? WHITE_WOOL : RED_WOOL);
        yard.fill(23,64,17,23,71,17,POLISHED_DEEPSLATE_WALL);
        yard.set(23,69,17,SHROOMLIGHT);
        yard.set(23,69,18,RED_WOOL);
        yard.set(23,71,17,IRON_BLOCK);
        yard.fill(24,71,17,27,71,17,RED_WOOL);
        yard.set(26,71,17,WHITE_WOOL);
        yard.set(23,72,17,LANTERN);

        // Train side of the platform. Keep the centre of the transverse plank walk clear.
        yard.fill(15,63,-29,15,63,14,STONE_BRICKS);
        yard.fill(16,63,10,22,63,15,SPRUCE_PLANKS);
        for (int z : new int[]{10,15}) yard.fill(16,63,z,22,63,z,STRIPPED_DARK_OAK_LOG);
    }

    private void axle(int z) {
        yard.fill(18,64,z,20,64,z,POLISHED_DEEPSLATE);
        for (int x : new int[]{17,21}) {
            yard.set(x,64,z,BLACKSTONE);
            yard.set(x,65,z,POLISHED_ANDESITE);
        }
    }

    private void freightCar() {
        for (int z : new int[]{-28,-26,-19,-17}) axle(z);
        yard.fill(18,65,-29,20,65,-16,DARK_OAK_PLANKS);
        yard.fill(17,66,-29,21,66,-16,SPRUCE_PLANKS);
        for (int z : new int[]{-29,-16}) yard.fill(17,67,z,21,69,z,SPRUCE_PLANKS);
        for (int x : new int[]{17,21}) {
            for (int z=-29; z<=-16; z++) {
                if (z>=-23 && z<=-21) continue;
                boolean post = z==-29 || z==-24 || z==-20 || z==-16;
                yard.fill(x,67,z,x,69,z,post ? STRIPPED_DARK_OAK_LOG : RED_TERRACOTTA);
                if (z==-27 || z==-18) yard.set(x,69,z,IRON_BARS);
            }
            yard.fill(x,67,-26,x,69,-25,SPRUCE_PLANKS);
            yard.fill(x,70,-29,x,70,-16,POLISHED_DEEPSLATE);
        }
        // A partly slid door, two bundled bales and a lamp inside the opening.
        yard.fill(18,67,-26,20,68,-23,HAY_BLOCK);
        yard.fill(18,67,-20,20,67,-18,STRIPPED_SPRUCE_LOG);
        yard.set(19,68,-20,LANTERN);
        yard.fill(18,70,-29,20,70,-16,DARK_OAK_PLANKS);
        yard.fill(18,71,-29,20,71,-16,SNOW);
        yard.set(19,65,-15,POLISHED_DEEPSLATE);
    }

    private void tender() {
        axle(-13);
        axle(-10);
        yard.fill(18,65,-14,20,65,-9,POLISHED_DEEPSLATE);
        yard.fill(17,66,-14,21,67,-9,GREEN_WOOL);
        yard.fill(17,68,-14,21,68,-9,DARK_OAK_SLAB);
        yard.fill(18,68,-13,20,68,-10,COAL_BLOCK);
        yard.fill(19,69,-12,19,69,-11,BLACKSTONE);
        for (int x : new int[]{17,21}) {
            yard.set(x,67,-12,WAXED_CUT_COPPER);
            for (int z : new int[]{-14,-9}) yard.fill(x,66,z,x,67,z,POLISHED_BLACKSTONE);
        }
        yard.set(19,65,-8,POLISHED_DEEPSLATE);
    }

    private void locomotive() {
        // Drivers run under a red frame. The outside coupling rod stops before the steam ports.
        yard.fill(18,65,-7,20,66,8,POLISHED_DEEPSLATE);
        for (int z : new int[]{-5,-1,3}) {
            axle(z);
            for (int x : new int[]{17,21}) {
                for (int side : new int[]{-1,1}) {
                    yard.set(x,64,z+side,POLISHED_BLACKSTONE_SLAB);
                    yard.set(x,65,z+side,BLACKSTONE);
                }
                yard.set(x,65,z,RED_TERRACOTTA);
                yard.set(x,66,z,BLACKSTONE);
            }
        }
        axle(7);
        for (int x : new int[]{16,22}) {
            yard.fill(x,65,-5,x,65,4,STONE_BRICK_SLAB);
            for (int z : new int[]{-5,-1,3}) yard.set(x,65,z,WAXED_COPPER_BLOCK);
        }
        for (int x : new int[]{17,21}) {
            yard.fill(x,66,-7,x,66,8,RED_TERRACOTTA);
            // Steam puffs originate just outside these cylinders at x=16.9 and 22.1.
            yard.fill(x,64,5,x,65,6,POLISHED_DEEPSLATE);
            yard.set(x,65,6,WAXED_CUT_COPPER);
            yard.fill(x,67,-3,x,67,7,POLISHED_BLACKSTONE_SLAB);
        }
        // Cab. Yellow glass on the rear, clear sides around a warm firebox.
        yard.fill(17,67,-7,21,69,-4,GREEN_WOOL);
        yard.fill(18,68,-6,20,69,-5,SHROOMLIGHT);
        yard.fill(18,68,-7,20,69,-7,YELLOW_STAINED_GLASS);
        for (int x : new int[]{17,21}) {
            yard.fill(x,68,-6,x,69,-5,GLASS);
            yard.set(x,69,-4,WAXED_CUT_COPPER);
            yard.set(x,68,-4,YELLOW_STAINED_GLASS);
        }
        yard.fill(16,70,-8,22,70,-3,POLISHED_BLACKSTONE_SLAB);
        yard.fill(18,70,-7,20,70,-4,POLISHED_BLACKSTONE);
        yard.fill(18,71,-7,20,71,-5,SNOW);
        // Boiler hoops, regulator dome, whistle and flared stack centred on the live exhaust.
        for (int z=-3; z<=7; z++) {
            Tile shell = (z==-2 || z==3 || z==6) ? WAXED_COPPER_BLOCK : POLISHED_BLACKSTONE;
            yard.fill(18,67,z,20,68,z,shell);
            yard.set(19,69,z,shell);
        }
        yard.set(19,70,0,WAXED_CUT_COPPER);
        yard.set(19,71,0,WAXED_CUT_COPPER_SLAB);
        yard.set(19,70,-2,COBBLESTONE_WALL);
        yard.set(19,71,-2,GOLD_BLOCK);
        yard.fill(19,69,5,19,72,5,POLISHED_DEEPSLATE_WALL);
        yard.set(19,72,5,POLISHED_BLACKSTONE);
        yard.fill(18,73,4,20,73,6,POLISHED_BLACKSTONE_SLAB);
        // Smokebox door, headlight, buffer beam and projecting coupling.
        yard.fill(18,67,8,20,67,8,POLISHED_DEEPSLATE);
        yard.set(19,68,8,OCHRE_FROGLIGHT);
        yard.set(19,69,8,WAXED_CUT_COPPER_SLAB);
        yard.fill(17,65,9,21,65,9,RED_WOOL);
        yard.set(19,64,9,COBBLESTONE_WALL);
        for (int x : new int[]{17,21}) {
            yard.set(x,65,10,POLISHED_BLACKSTONE);
            yard.set(x,66,9,LANTERN);
        }
    }

    private void waterTower() {
        // A riveted tank on a wooden trestle, its fill pipe turned clear of the tracks.
        for (int x : new int[]{24,27}) for (int z : new int[]{-12,-9}) {
            yard.set(x,64,z,STONE_BRICKS);
            yard.fill(x,65,z,x,69,z,SPRUCE_LOG);
            yard.set(x,66,z,IRON_BLOCK);
        }
        yard.fill(23,70,-13,28,70,-8,DARK_OAK_PLANKS);
        for (int y=71; y<=74; y++) {
            Tile tile = y==72 || y==74 ? POLISHED_DEEPSLATE : WAXED_EXPOSED_CUT_COPPER;
            yard.fill(24,y,-13,27,y,-8,tile);
            yard.fill(23,y,-12,28,y,-9,tile);
        }
        yard.fill(24,75,-12,27,75,-9,WAXED_OXIDIZED_CUT_COPPER);
        yard.fill(24,76,-12,27,76,-9,SNOW);
        yard.fill(23,69,-10,23,69,-6,POLISHED_DEEPSLATE_WALL);
        yard.set(23,68,-6,IRON_BARS);
        yard.set(23,71,-8,LANTERN);
    }
}

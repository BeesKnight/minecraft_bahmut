package ru.lastbahmut.maps;

import ru.lastbahmut.maps.BattleMap.Site;
import ru.lastbahmut.maps.MapPlan.Tile;

import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** Original structures built on local coordinates. The front of a template faces local +Z. */
final class Structures extends SiteTemplate {

    Structures(MapPlan plan, Site site) {
        super(plan,site);
    }

    private void shell(Tile tile,int x,int y1,int z,int y2) {
        for(int s : new int[]{-1,1}) {
            box(tile,-x,y1,s*z,x,y2,s*z);
            box(tile,s*x,y1,1-z,s*x,y2,z-1);
        }
    }

    void build() { build(false); }

    void build(boolean gunRemoved) {
        switch(site.kind()) {
            case "spawn", "loading", "unloading", "junction", "bridge", "pad" -> { }
            case "mill" -> mill();
            case "flag" -> flag();
            case "mob","human" -> magnet();
            case "bunker" -> bunker();
            case "hospital","house","store","smith" -> hall();
            case "fort" -> new Fortress(plan,site).build();
            case "tower" -> tower(0,0,9,site.id().equals("necropolis"));
            case "farm" -> farm();
            case "battery" -> gun(gunRemoved);
            case "tent" -> tent();
            case "ruin" -> ruin();
            case "quarry" -> pit();
            default -> throw BattleMap.error(site.id(),site.at(),"unknown structure " + site.kind());
        }
        if (plan.winter()) winterDetails();
        if (SiteAccess.sawmill(site)) loadingRamp();
        if(site.id().equals("fort")) {
            p(YELLOW_CONCRETE,6,-1,-3);
            p(BARREL,6,0,-3);
            p(LANTERN,6,1,-3);
        }
    }

    // Shared local coordinates keep every work surface and entrance in the same position
    // in the mirrored citadel. Snow on a bunker is part of the damage / repair template.
    private void winterDetails() {
        switch(site.kind()) {
            case "fort" -> commandPost(site.id().equals("fort") ? BLUE_WOOL : RED_WOOL);
            case "hospital","house","store","smith" -> winterHall();
            case "bunker" -> {
                for(int s : new int[]{-1,1}) {
                    box(SNOW_BLOCK,2*s,4,3,5*s,4,4);
                    box(WHITE_CARPET,2*s,5,4,4*s,5,4);
                    p(SNOW_BLOCK,5*s,4,-2);
                }
                p(AIR,5,1,-4);
                box(AIR,4,0,-3,5,1,-3);
                p(LIT_CANDLES,4,1,-4);
                p(YELLOW_CONCRETE,5,-1,-4);
            }
            case "mill" -> {
                for(int s : new int[]{-1,1}) {
                    box(WHITE_CARPET,5*s,9,-4,5*s,9,4);
                    box(SNOW_BLOCK,-3,17,4*s,3,17,4*s);
                    box(WHITE_CARPET,-2,18,4*s,2,18,4*s);
                }
                p(LANTERN,-4,1,2);
                box(BOOKSHELF,-4,0,0,-4,1,0);
                p(YELLOW_CONCRETE,-4,-1,1);
            }
            case "tower" -> {
                p(AIR,2,1,1);
                p(BOOKSHELF,2,0,2);
                p(LANTERN,2,1,2);
                for (int s : new int[]{-1,1}) box(WHITE_CARPET,2*s,10,-1,2*s,10,1);
            }
            case "quarry" -> headframe();
            case "farm" -> {
                for(int z : new int[]{-7,-3,3,7}) box(SNOW_BLOCK,-8,-1,z,8,-1,z);
                box(SNOW_BLOCK,-9,6,-6,-5,6,-6);
                p(LANTERN,9,1,6);
                p(SPRUCE_LOG,9,0,6);
            }
            case "battery" -> {
                box(SPRUCE_LOG,-5,0,-5,-5,3,-5);
                box(STRIPPED_BEAM_X,-5,3,-5,-3,3,-5);
                p(HANGING_LIGHT,-4,2,-5);
                p(YELLOW_CONCRETE,-4,-1,-5);
                box(WHITE_CARPET,-5,4,-5,-3,4,-5);
            }
            case "tent" -> box(WHITE_CARPET,-1,5,-3,-1,5,3);
            case "ruin" -> {
                box(SNOW_BLOCK,2,-1,-5,5,-1,-4);
                box(SNOW_BLOCK,-4,-1,1,-2,-1,3);
                box(BRICKS,6,0,-5,6,5,-5);
                p(LANTERN,6,6,-5);
                if(site.id().equals("hamlet")) casualtyYard();
            }
        }
    }

    /** The ruined east wall opens behind the field dressing station. The actual
     * patients and cargo belong to HamletScene and never become scenery blocks. */
    private void casualtyYard() {
        box(AIR,7,0,-1,7,2,1);
        box(STRIPPED_BEAM_Z,7,3,-2,7,3,2);
        box(COARSE_DIRT,3,-1,-1,8,-1,1);
        box(SPRUCE_PLANKS,-5,-1,7,-2,-1,11);
        box(SPRUCE_PLANKS,3,-1,7,5,-1,11);
        for(int x:new int[]{-5,-2}) {
            box(STRIPPED_SPRUCE_LOG,x,0,6,x,4,6);
            box(WHITE_WOOL,x,2,6,x,4,6);
        }
        box(WHITE_WOOL,-4,2,6,-3,4,6);
        box(RED_WOOL,-4,2,6,-4,4,6);
        box(RED_WOOL,-5,3,6,-3,3,6);
        box(SPRUCE_BEAM_X,-5,5,6,-2,5,6);
        box(STRIPPED_BEAM_Z,-5,5,6,-5,5,8);
        p(HANGING_LIGHT,-5,4,8);
        box(BASALT,5,0,6,5,3,6);
        p(LANTERN,5,4,6);
    }

    private void commandPost(Tile colour) {
        // Open to the parade road. The large wall chart shows a river, a bridge
        // and opposing positions, with the actual map table directly underneath.
        box(SPRUCE_PLANKS,6,-1,-4,12,-1,4);
        box(colour,6,-1,-1,8,-1,1);
        box(DARK_OAK_PLANKS,11,0,-4,11,5,4);
        box(WHITE_TERRACOTTA,10,1,-2,10,3,2);
        box(WEATHERED_COPPER,10,2,-2,10,2,2);
        p(OAK_PLANKS,10,2,0);
        p(BLUE_WOOL,10,1,-1);
        p(RED_WOOL,10,3,1);
        box(STRIPPED_BEAM_Z,10,4,-3,10,4,3);
        box(SPRUCE_BEAM_Z,10,0,-3,10,0,3);
        for (int s : new int[]{-1,1}) {
            box(BOOKSHELF,10,0,s*3,10,3,s*4);
            for (int x : new int[]{6,11}) {
                box(STRIPPED_SPRUCE_LOG,x,0,s*4,x,4,s*4);
                p(CHISELED_TUFF,x,0,s*4);
            }
            box(STRIPPED_BEAM_X,6,4,s*4,11,4,s*4);
            box(colour,6,2,s*4,6,4,s*4);
            p(WHITE_WOOL,6,3,s*4);
            box(SPRUCE_TOP,8,0,s,9,0,s);
            p(LIT_CANDLES,8,1,s);
            p(LECTERN,9,0,2*s);
            p(HANGING_LIGHT,7,4,3*s);
            for(int j=0;j<=2;j++) {
                box(j==0?DARK_OAK_PLANKS:SPRUCE_PLANKS,5,5+j,(5-2*j)*s,12,5+j,(4-2*j)*s);
                box(WHITE_CARPET,5,6+j,(5-2*j)*s,12,6+j,(4-2*j)*s);
            }
        }
        box(SPRUCE_BEAM_X,5,7,0,12,7,0);
        box(SNOW_BLOCK,5,8,0,12,8,0);
        box(STRIPPED_BEAM_Z,6,5,-4,6,5,4);
        p(CARTOGRAPHY_TABLE,8,0,0);
        p(OAK_PLANKS,9,0,0);
        p(IRON_BLOCK,6,5,0);
        p(LANTERN,6,6,0);
        box(SPRUCE_BEAM_Z,7,5,-4,7,5,4);
    }

    private void winterHall() {
        boolean hospital=site.kind().equals("hospital");
        int a=hospital?8:6,d=hospital?7:5;
        // Snow rests on the full-block courses, leaving the stair eaves visible.
        for (int s : new int[]{-1,1}) for(int z=d;z>=1;z-=2) {
            int y=7+(d-z)/2;
            int end=(site.kind().equals("smith") || site.id().equals("bakery")) && z==3 && s<0 ? 2:a;
            box(WHITE_CARPET,-a,y,s*z,end,y,s*z);
        }
        switch(site.kind()) {
            case "store" -> {
                box(BOOKSHELF,3,0,4,4,1,4);
                p(LIT_CANDLES,3,2,4);
                p(YELLOW_CONCRETE,2,-1,4);
            }
            case "smith" -> {
                box(BRICKS,3,11,-4,4,14,-3);
                box(CHISELED_STONE_BRICKS,3,15,-4,4,15,-3);
                box(BRICK_SLAB,3,16,-4,4,16,-3);
                box(SHROOMLIGHT,3,2,-3,4,2,-3);
                box(COPPER_GRATE,3,2,-2,4,2,-2);
                box(POLISHED_DEEPSLATE,3,3,-2,4,3,-2);
            }
            case "hospital" -> {
                p(BOOKSHELF,6,0,-6);
                p(LIT_CANDLES,6,1,-6);
                box(RED_WOOL,7,2,-7,7,3,-7);
                box(RED_WOOL,6,2,-7,7,2,-7);
            }
            case "house" -> {
                p(AIR,-3,1,0);
                p(LIT_CANDLES,-4,1,0);
                p(BOOKSHELF,-4,0,-1);
                p(LECTERN,-3,0,-1);
            }
        }
    }

    /** Grade-separated dock. A two-wide stair meets the approach track, with another
     * stair facing the warehouse so timber can be carried through the passage. */
    private void loadingRamp() {
        box(STRIPPED_BEAM_Z,8,0,-4,11,0,6);
        box(WOOD_STAIRS_NORTH,9,0,7,10,0,7);
        box(WOOD_STAIRS_EAST,8,0,5,8,0,6);
        box(YELLOW_CONCRETE,9,0,6,10,0,6);
        box(SPRUCE_LOG,12,0,-4,12,4,-4);
        box(SPRUCE_LOG,12,0,5,12,4,5);
        box(SPRUCE_BEAM_Z,12,4,-4,12,4,5);
        box(STRIPPED_BEAM_X,9,4,5,12,4,5);
        p(CHAIN,10,3,5);
        p(HANGING_LIGHT,11,3,5);
        for(int z=-4;z<=2;z+=3) {
            box(SPRUCE_BEAM_Z,10,1,z,11,2,z+2);
            box(STRIPPED_BEAM_Z,10,3,z,10,3,z+2);
            if(plan.winter())box(WHITE_CARPET,10,4,z,10,4,z+2);
        }
    }

    private void headframe() {
        for(int s : new int[]{-1,1}) {
            box(STRIPPED_SPRUCE_LOG,4*s,5,3,4*s,12,3);
            box(STRIPPED_SPRUCE_LOG,4*s,5,6,4*s,12,6);
            box(SPRUCE_BEAM_Z,s*4,10,2,s*4,10,7);
            box(CHISELED_TUFF,4*s,6,3,4*s,6,3);
            p(HANGING_LIGHT,s*4,9,2);
        }
        box(SPRUCE_PLANKS,-5,12,2,5,12,7);
        box(WHITE_CARPET,-5,13,2,5,13,7);
        box(STRIPPED_BEAM_X,-5,10,3,5,10,3);
        box(CHAIN,-2,5,3,-2,9,3);
        box(POLISHED_DEEPSLATE,-3,9,3,-1,11,3);
        p(WEATHERED_COPPER,-2,10,2);
        box(IRON_GRILLE_X,-4,8,6,4,8,6);
        box(STRIPPED_BEAM_X,-4,7,6,4,7,6);
        box(SPRUCE_PLANKS,-3,-1,3,-1,-1,5);
        p(STONE_STAIRS_SOUTH,-6,-1,5);
        p(YELLOW_CONCRETE,-2,-1,3);
    }

    private void flag() {
        box(POLISHED_ANDESITE,-3,-1,-3,3,-1,3);
        shell(DEEPSLATE_BRICKS,3,-1,3,-1);
        box(ANDESITE,-2,-1,-2,2,-1,2);
        box(STRIPPED_BEAM_Z,0,-1,-2,0,-1,2);
        box(STRIPPED_BEAM_X,-2,-1,0,2,-1,0);
        p(CHISELED_TUFF,0,-1,0);
        for(int s : new int[]{-1,1}) {
            p(SEA_LANTERN,s*2,-1,-2);
            p(SEA_LANTERN,s*2,-1,2);
            for (int z : new int[]{-3,3}) {
                p(CHISELED_DEEPSLATE,s*3,-1,z);
                if (z<0) p(TUFF_SLAB,s*3,0,z);
                else {
                    p(CHISELED_TUFF,s*3,0,z);
                    box(SPRUCE_FENCE,s*3,1,z,s*3,3,z);
                    p(WHITE_BANNER,s*3,4,z);
                }
            }
        }
        p(WHITE_BANNER,0,0,0);
    }

    private void magnet() {
        Tile color=site.kind().equals("mob")?RED_CONCRETE:BLUE_CONCRETE;
        shell(COBBLED_DEEPSLATE,4,-2,4,-2);
        box(POLISHED_DEEPSLATE,-4,-1,-4,4,-1,4);
        shell(color,3,-1,3,-1);
        for (int x : new int[]{-3,3}) for (int z : new int[]{-3,3}) {
            p(CHISELED_DEEPSLATE,x,0,z);
            p(CHISELED_TUFF,x,1,z);
            p(SEA_LANTERN,x,2,z);
            p(color,x,3,z);
            p(DEEPSLATE_SLAB,x,4,z);
            p(STONE_SLAB,x+Integer.signum(x),0,z);
            p(STONE_SLAB,x,0,z+Integer.signum(z));
        }
        box(IRON_BLOCK,-1,-1,-1,1,-1,1);
        for (int s : new int[]{-1,1}) {
            p(COPPER_GRATE,s*2,-1,0);
            p(COPPER_GRATE,0,-1,s*2);
            p(CHISELED_TUFF,s,-1,s);
            p(CHISELED_TUFF,s,-1,-s);
        }
        p(LODESTONE,0,0,0);
        // Keep the parade road through the central courtyard clear.
        var room=MagnetRoom.of(site.id());
        int front=site.kind().equals("mob")?-1:1;
        if(room==MagnetRoom.COURT) {
            for(int s:new int[]{-1,1}) {
                box(TUFF_BRICKS,s*4,0,-3,s*4,2,3);
                box(POLISHED_TUFF,s*4,3,-3,s*4,3,3);
                box(color,s*4,1,-1,s*4,1,1);
            }
        } else {
            var wall=room==MagnetRoom.ARSENAL?STONE_BRICKS:DEEPSLATE_BRICKS;
            shell(wall,4,0,4,4);
            box(room==MagnetRoom.ARSENAL?SPRUCE_PLANKS:POLISHED_DEEPSLATE,-4,5,-4,4,5,4);
            if(room==MagnetRoom.ARSENAL) {
                box(AIR,4,0,-1,4,2,1);
                box(STRIPPED_BEAM_Z,4,3,-2,4,3,2);
                for(int s:new int[]{-1,1})box(COPPER_GRATE,-1,2,4*s,1,3,4*s);
            } else {
                box(AIR,-1,0,4*front,1,2,4*front);
                box(CHISELED_DEEPSLATE,-2,3,4*front,2,3,4*front);
                shell(DEEPSLATE_BRICKS,4,6,4,6);
                for(int s:new int[]{-1,1})for(int i=-4;i<=4;i+=2) {
                    p(DEEPSLATE_BRICKS,i,7,4*s);
                    p(DEEPSLATE_BRICKS,4*s,7,i);
                }
                towerApproach(front);
            }
            p(color,0,4,4*front);
        }
        markRoom(room,front,color);
    }

    /** The same number of light strips as the numeral on the map. All signs are
     * inset or above the lintels. Keep the floor and the rays to the stone clear. */
    private void markRoom(MagnetRoom room,int front,Tile color) {
        switch(room) {
            case ARSENAL -> {
                // A single brass-framed light over the east entrance. A weapons
                // rack is recessed in the opposite wall beneath the roof joists.
                box(color,4,4,-2,4,4,2);
                box(WEATHERED_COPPER,4,3,0,4,5,0);
                p(SEA_LANTERN,4,4,0);
                box(STRIPPED_BEAM_Z,-4,3,-2,-4,3,2);
                for(int s:new int[]{-1,1}) {
                    box(IRON_BLOCK,-4,1,2*s,-4,2,2*s);
                    box(COPPER_GRATE,-4,1,s,-4,2,s);
                    box(STRIPPED_BEAM_X,-3,4,s*2,3,4,s*2);
                }
            }
            case COURT -> {
                // The two lit piers frame the open passage in both directions.
                for(int s:new int[]{-1,1})for(int end:new int[]{-3,3}) {
                    box(color,4*s,3,end,4*s,5,end);
                    p(SEA_LANTERN,4*s,4,end);
                    p(TUFF_SLAB,4*s,6,end);
                }
            }
            case TOWER -> {
                box(color,-2,4,4*front,2,4,4*front);
                for(int x:new int[]{-2,0,2}) {
                    box(WEATHERED_COPPER,x,3,4*front,x,5,4*front);
                    p(SEA_LANTERN,x,4,4*front);
                }
                // Visible from the desk, this inset marks the first stair without
                // narrowing the turn for the opposite orientation of the tower.
                box(WEATHERED_COPPER,4,1,3*front,4,3,3*front);
                p(SEA_LANTERN,4,2,3*front);
            }
        }
    }

    private void towerApproach(int front) {
        int x=MagnetRoom.STAIR_X;
        // Six half-step pairs from the lit entry landing to the fighting platform.
        box(AIR,x,0,3*front,x,4,3*front);
        p(SEA_LANTERN,x,-1,3*front);
        for(int i=0;i<6;i++) {
            int z=(2-i)*front;
            if(i>0)box(DEEPSLATE_BRICKS,x,0,z,x,i-1,z);
            p(front==1?SLATE_STAIRS_NORTH:SLATE_STAIRS_SOUTH,x,i,z);
            box(AIR,x,i+1,z,x,i+3,z);
        }
        p(SEA_LANTERN,4,4,0);
        // From Y=70 the last step joins the existing Y=71 wall walk. Neither the
        // timber parapets nor the deck reach the ground-level patrol route.
        int rear=-front;
        int gap=Math.abs(plan.galleryZ(front==1)-site.at().z());
        box(AIR,0,6,4*rear,1,7,4*rear);
        box(AIR,0,7,gap*rear,1,8,gap*rear);
        box(STRIPPED_BEAM_Z,-1,6,5*rear,2,6,(gap-1)*rear);
        box(front==1?WOOD_STAIRS_NORTH:WOOD_STAIRS_SOUTH,0,6,5*rear,1,6,5*rear);
        for(int side:new int[]{-1,2}) {
            box(WOOD_RAIL_Z,side,7,6*rear,side,7,(gap-1)*rear);
            p(STRIPPED_SPRUCE_LOG,side,7,5*rear);
            p(front==1?LANTERN:SOUL_LANTERN,side,8,5*rear);
        }
    }

    private void mill() {
        // Tapered shaft, ring balcony, service door and a double-depth pinwheel.
        box(ANDESITE,-7,-1,-7,7,-1,7);
        shell(COBBLESTONE,5,-2,5,-2);
        shell(STONE_BRICKS,5,0,5,3);
        shell(WHITE_TERRACOTTA,5,4,5,7);
        box(DARK_OAK_PLANKS,-6,8,-6,6,8,6);
        shell(WHITE_CONCRETE,4,9,4,15);
        for (int s : new int[]{-1,1}) {
            for (int z : new int[]{-5,0,5}) box(STRIPPED_SPRUCE_LOG,5*s,0,z,5*s,7,z);
            for (int z : new int[]{-4,4}) box(SPRUCE_LOG,4*s,9,z,4*s,15,z);
            for (int y : new int[]{2,5,11,14}) {
                int r=y>=9?4:5;
                box(GLASS,r*s,y,-1,r*s,y+1,1);
                box(GLASS,-1,y,-r,1,y+1,-r);
            }
            box(DARK_OAK_LOG,s*5,0,5,s*5,7,5);
            box(SPRUCE_PLANKS,s*2,0,5,s*2,5,5);
            p(LANTERN,s*3,0,6);
            box(HAY_BLOCK,7*s,0,-1,7*s,1,1);
        }
        box(AIR,-1,0,5,1,3,5);
        box(DARK_OAK_PLANKS,-3,4,5,3,4,6);
        box(OAK_PLANKS,-4,-1,-4,4,-1,4);
        box(HAY_BLOCK,2,0,-4,4,2,-2);
        p(CRAFTING_TABLE,-4,0,1);
        p(BARREL,-4,0,2);
        p(SHROOMLIGHT,0,8,0);
        shell(RED_TERRACOTTA,4,12,4,12);
        for (int y=0;y<=5;y++) {
            int r=5-y;
            box(y==0?DARK_OAK_PLANKS:RED_TERRACOTTA,-r,16+y,-r,r,16+y,r);
        }
        p(LANTERN,0,22,0);
        // Diagonal sails leave the main entrance unblocked and identify the objective from afar.
        for(int sx : new int[]{-1,1}) for(int sy : new int[]{-1,1}) {
            for(int i=1;i<=10;i++) {
                int x=sx*i, y=13+sy*i;
                p(DARK_OAK_LOG,x,y,8);
                p(SPRUCE_PLANKS,x-sx,y,8);
                if (i>=3) {
                    box(i==10?RED_WOOL:WHITE_WOOL,x,y+sy,8,x+sx,y+sy*2,8);
                    p(OAK_PLANKS,x+sx,y+sy*3,8);
                }
            }
        }
        box(STRIPPED_SPRUCE_LOG,-1,12,4,1,14,7);
        box(DARK_OAK_LOG,-1,12,8,1,14,8);
        p(IRON_BLOCK,0,13,9);
        // Timber galleries, winding gear and three accessible milling floors.
        for (int s : new int[]{-1,1}) {
            box(WOOD_RAIL_X,-5,9,s*6,5,9,s*6);
            box(WOOD_RAIL_Z,s*6,9,-5,s*6,9,5);
            box(STRIPPED_BEAM_X,-4,7,s*5,4,7,s*5);
            box(STRIPPED_BEAM_Z,s*5,7,-4,s*5,7,4);
            for (int i : new int[]{-5,-2,2,5}) {
                p(s>0?CORBEL_NORTH:CORBEL_SOUTH,i,7,s*6);
                p(s>0?CORBEL_WEST:CORBEL_EAST,s*6,7,i);
            }
            for (int f : new int[]{-1,1}) {
                p(SPRUCE_LOG,s*6,9,f*6);
                p(LANTERN,s*6,10,f*6);
                box(SPRUCE_LOG,s*5,1,f*5,s*5,7,f*5);
                box(MOSSY_STONE_BRICKS,s*5,0,f*6,s*5,1,f*6);
                p(s>0?STONE_STAIRS_WEST:STONE_STAIRS_EAST,s*6,0,f*5);
                box(SPRUCE_BEAM_X,s*2,15,f*4,s*3,15,f*4);
                p(WEATHERED_COPPER,s*4,16,f*4);
                p(CHISELED_TUFF,s*2,13+f*2,8);
            }
            box(SPRUCE_LOG,s*2,0,6,s*2,3,6);
            p(WOOD_STAIRS_NORTH,s*2,4,7);
            box(SPRUCE_FENCE,s*2,0,-6,s*2,2,-6);
            p(LANTERN,s*2,3,-6);
            box(AIR,4*s,9,0,4*s,11,0);
            box(STRIPPED_BEAM_X,s*3,13,0,s,13,0);
            box(IRON_BLOCK,s*3,13,-1,s*3,13,1);
        }
        box(WOOD_STAIRS_NORTH,-1,4,7,1,4,7);
        box(SPRUCE_PLANKS,-4,4,-4,4,4,4);
        box(SPRUCE_PLANKS,-3,12,-3,3,12,3);
        box(STRIPPED_SPRUCE_LOG,0,1,0,0,13,0);
        box(STRIPPED_BEAM_Z,0,13,-3,0,13,4);
        box(POLISHED_ANDESITE,-1,0,-1,1,0,1);
        for (int y : new int[]{1,5,9}) {
            for(int s : new int[]{-1,1}) {
                p(STONE_SLAB,s,y,0);
                p(STONE_SLAB,0,y,s);
            }
            p(BARREL_X,2,y,-2);
            p(LANTERN,2,y+1,-2);
        }
        box(SPRUCE_LOG,-4,0,-2,-4,12,-2);
        box(LADDER_EAST,-3,0,-2,-3,12,-2);
        box(SPRUCE_BEAM_X,-4,3,-1,4,3,-1);
        p(CHAIN,3,2,-1);
        p(HANGING_LIGHT,3,1,-1);
        if(plan.winter()) p(GRINDSTONE,-4,0,-1);
        else p(GRINDSTONE,-2,0,2);
        p(COMPOSTER,-3,0,3);
        p(BARREL_Z,-4,0,3);
        p(WEATHERED_COPPER,0,21,0);
        p(IRON_BARS,0,22,0);
        p(LANTERN,0,23,0);
    }

    private void bunker() {
        box(POLISHED_DEEPSLATE,-6,-1,-5,6,-1,5);
        shell(POLISHED_TUFF,6,0,5,2);
        box(COBBLED_DEEPSLATE,-7,3,-6,7,3,6);
        box(MOSS_BLOCK,-6,4,-5,6,4,5);
        box(AIR,-1,0,-5,1,2,-5);
        for (int s : new int[]{-1,1}) {
            box(AIR,6*s,1,-2,6*s,1,2);
            box(AIR,2*s,1,5,4*s,1,5);
            box(TUFF_BRICKS,6*s,0,-5,6*s,3,-5);
            box(TUFF_BRICKS,6*s,0,5,6*s,3,5);
            box(PACKED_MUD,s*4,0,6,s*2,0,6);
            p(LANTERN,s*2,0,-6);
            p(SEA_LANTERN,s*3,3,0);
        }
        box(AIR,-1,0,5,1,2,5);
        p(BARREL,-5,0,-4);
        p(BARREL,-4,0,-4);
        p(CARTOGRAPHY_TABLE,5,0,-4);
        p(CRAFTING_TABLE,4,0,-4);
        // A clear three-block spine runs between the two doors. Side ports are kept open
        // for the standing riflemen, including the evacuation scenario's western guard.
        box(SPRUCE_PLANKS,-1,-1,-5,1,-1,5);
        box(STRIPPED_BEAM_Z,0,-1,-5,0,-1,5);
        for (int s : new int[]{-1,1}) {
            box(POLISHED_ANDESITE,2*s,-1,-4,2*s,-1,4);
            for (int z : new int[]{-3,3}) {
                box(CHISELED_TUFF,s*5,0,z,s*5,2,z);
                p(COPPER_GRATE,s*4,2,z);
                p(TUFF_SLAB,s*4,0,z);
                box(TUFF_BRICKS,s*7,0,z,s*7,2,z);
                p(CHISELED_TUFF,s*7,1,z);
            }
            // Stagger the outer concrete skirt and the two ranks of sandbags.
            box(PACKED_MUD,s*7,0,-2,s*7,0,2);
            box(DEEPSLATE_TOP,s*7,2,-2,s*7,2,2);
            for (int z : new int[]{-5,-4,4,5}) {
                p(z*s>0 ? MUD_BRICKS : PACKED_MUD,s*7,0,z);
                p(z%2==0 ? MUD_SLAB : TUFF_SLAB,s*7,1,z);
            }
            for(int f : new int[]{-1,1}) {
                // Deep jambs with a striped warning sill and an overhead cap.
                box(TUFF_BRICKS,2*s,0,5*f,2*s,2,5*f);
                if (f>0) p(AIR,2*s,1,5);
                p(CHISELED_TUFF,2*s,2,5*f);
                p(YELLOW_CONCRETE,s,-1,5*f);
                p(STONE_SLAB,s*2,3,6*f);
                p(STRIPPED_BEAM_X,s*3,2,5*f);
                p(STRIPPED_BEAM_X,s*4,2,5*f);
            }
            box(PACKED_MUD,3*s,0,-6,6*s,0,-6);
            p(MUD_SLAB,4*s,1,-6);
            p(CUT_SANDSTONE_SLAB,6*s,1,-6);
            box(PACKED_MUD,5*s,0,6,6*s,0,6);
            p(CUT_SANDSTONE_SLAB,6*s,1,6);
            box(STRIPPED_BEAM_Z,s*3,3,-4,s*3,3,4);
            p(SEA_LANTERN,s*3,3,0);
            p(IRON_GRILLE_Z,s*3,3,1);
            p(IRON_GRILLE_Z,s*3,3,-1);
            p(BARREL_X,s*5,0,4);
            p(BARREL_Z,s*4,0,4);
            p(LANTERN,s*5,1,4);
        }
        box(STRIPPED_BEAM_X,-2,3,-5,2,3,-5);
        box(STRIPPED_BEAM_X,-2,3,5,2,3,5);
        // Moss and stone blend into a broken roofline around a shielded observation hatch.
        for(int x=-6;x<=6;x++) for(int z=-5;z<=5;z++) {
            int pattern = Math.floorMod(7*x + 5*z + x*z,17);
            if (Math.abs(x)==6 || Math.abs(z)==5)
                p(pattern<7 ? MUD_SLAB : pattern<12 ? TUFF_SLAB : MOSS_BLOCK,x,4,z);
            else if (pattern < 4) p(pattern==0 && x!=0 ? MUD_BRICKS : GREEN_WOOL,x,4,z);
            else if (pattern == 7) p(MOSS_CARPET,x,5,z);
        }
        box(AIR,-3,3,-4,-3,5,-4);
        box(POLISHED_TUFF,-3,2,-5,-3,4,-5);
        box(LADDER_SOUTH,-3,0,-4,-3,4,-4);
        box(DEEPSLATE_SLAB,-5,5,-3,-3,5,-3);
        box(TUFF_BRICKS,-5,5,-5,-5,5,-4);
        p(IRON_BARS,-5,6,-5);
        p(IRON_BARS,-5,7,-5);
        p(SOUL_LANTERN,-5,8,-5);
        box(POLISHED_ANDESITE,3,5,0,5,5,1);
        box(COPPER_GRATE,3,6,0,5,6,1);
        box(DEEPSLATE_SLAB,3,7,0,5,7,1);
        p(LECTERN,3,0,-4);
        p(LIT_CANDLES,5,1,-4);
        p(BARREL_X,-4,1,-4);
        p(COMPOSTER,-5,0,3);
    }

    private void hall() {
        boolean hospital=site.kind().equals("hospital");
        boolean store=site.kind().equals("store");
        boolean smith=site.kind().equals("smith");
        int a=hospital?8:6,d=hospital?7:5;
        shell(COBBLESTONE,a,-2,d,-2);
        box(SPRUCE_PLANKS,-a,-1,-d,a,-1,d);
        shell(COBBLESTONE,a,0,d,0);
        shell(hospital?WHITE_CONCRETE:smith?BRICKS:store?SPRUCE_PLANKS:WHITE_TERRACOTTA,a,1,d,4);
        for (int s : new int[]{-1,1}) {
            for(int z : new int[]{-d,0,d}) box(DARK_OAK_LOG,s*a,0,z,s*a,4,z);
            for(int z : new int[]{2,-3}) box(GLASS,s*a,1,z,s*a,2,z+1);
            for(int z : new int[]{-d,d}) {
                box(GLASS,s*(a-2),1,z,s*(a-3),2,z);
                box(DARK_OAK_LOG,s*2,0,z,s*2,4,z);
            }
            p(LANTERN,s*3,0,d+1);
            p(SHROOMLIGHT,s*3,5,0);
        }
        box(AIR,-1,0,d,1,2,d);
        box(DARK_OAK_PLANKS,-a-1,5,-d-1,a+1,5,d+1);
        box(OAK_PLANKS,-a+1,5,-d+1,a-1,5,d-1);
        p(SHROOMLIGHT,0,5,0);
        Tile roof=hospital?RED_TERRACOTTA:smith?DEEPSLATE_BRICKS:SPRUCE_PLANKS;
        Tile slope=hospital?RED_STAIRS_NORTH:smith?SLATE_STAIRS_NORTH:WOOD_STAIRS_NORTH;
        Tile ridge=hospital?RED_SANDSTONE_SLAB:smith?DEEPSLATE_SLAB:DARK_OAK_SLAB;
        Tile plaster=hospital?WHITE_CONCRETE:smith?BRICKS:store?SPRUCE_PLANKS:WHITE_TERRACOTTA;
        for(int s : new int[]{-1,1}) {
            // Alternating stair and half-tile courses on a hollow, timber-framed gable.
            for (int r=d+1;r>=1;r--) {
                int y=6+(d+1-r)/2;
                boolean lower=(d+1-r)%2==0;
                box(lower?slope.rotated(s<0?2:0):roof,-a-1,y,s*r,a+1,y,s*r);
                if (y>6) {
                    for (int f : new int[]{-1,1})
                        box(plaster,f*a,6,s*r,f*a,y-1,s*r);
                }
                p(lower?WOOD_STAIRS_NORTH.rotated(s<0?2:0):DARK_OAK_PLANKS,-a-1,y,s*r);
                p(lower?WOOD_STAIRS_NORTH.rotated(s<0?2:0):DARK_OAK_PLANKS,a+1,y,s*r);
            }
            // Exterior wall plates, projecting sills and hinged wooden shutters.
            box(STRIPPED_BEAM_X,-a,4,s*d,a,4,s*d);
            box(STRIPPED_BEAM_Z,s*a,4,-d,s*a,4,d);
            box(STRIPPED_BEAM_X,-a,0,s*d,a,0,s*d);
            for (int i : new int[]{-3,2}) {
                box(SPRUCE_TOP,s*(a+1),0,i,s*(a+1),0,i+1);
                box(SPRUCE_SLAB,s*(a+1),3,i,s*(a+1),3,i+1);
                Tile panel=s>0 ? SHUTTER_EAST : SHUTTER_WEST;
                box(panel,s*(a+1),1,i-1,s*(a+1),2,i-1);
                box(panel,s*(a+1),1,i+2,s*(a+1),2,i+2);
                if (!smith && !store) p(FLOWERS,s*(a+1),1,i);
            }
            for (int f : new int[]{-1,1}) {
                p(CHISELED_STONE_BRICKS,s*a,0,f*d);
                box(SPRUCE_TOP,s*(a-2),0,f*(d+1),s*(a-3),0,f*(d+1));
                box(SPRUCE_SLAB,s*(a-2),3,f*(d+1),s*(a-3),3,f*(d+1));
                box(STRIPPED_SPRUCE_LOG,s*a,6,0,s*a,8,0);
                p(GLASS,s*a,6,f);
                p(GLASS,s*a,7,f);
                p(OAK_PLANKS,s*a,6,f*2);
                box(STRIPPED_BEAM_Z,s*2,5,-d+1,s*2,5,d-1);
                p(CHAIN,s*2,4,f*3);
                p(HANGING_LIGHT,s*2,3,f*3);
            }
            box(SPRUCE_LOG,s*2,0,d+1,s*2,3,d+1);
            p(LANTERN,s*3,1,d+1);
            p(TUFF_BRICKS,s*3,0,d+1);
            box(CORBEL_NORTH,s*2,3,d+2,s*2,3,d+2);
        }
        box(AIR,-1,0,d,1,2,d);
        int peak=6+(d+1)/2;
        box(roof,-a-1,peak,0,a+1,peak,0);
        box(ridge,-a-1,peak+1,0,a+1,peak+1,0);
        box(STRIPPED_BEAM_X,-2,3,d+1,2,3,d+1);
        box(WOOD_STAIRS_NORTH,-3,4,d+2,3,4,d+2);
        box(DARK_OAK_PLANKS,-3,4,d+1,3,4,d+1);
        box(POLISHED_ANDESITE,-1,-1,d,1,-1,d+2);
        box(STRIPPED_BEAM_X,-a+1,-1,0,a-1,-1,0);
        box(STRIPPED_BEAM_Z,-1,-1,-d+1,1,-1,d-1);
        // Attic opening and ladder backed by the rear wall, clear of the ward aisles.
        box(LADDER_SOUTH,-2,0,-d+1,-2,5,-d+1);
        p(LANTERN,0,6,0);
        if (hospital) {
            box(RED_CONCRETE,-1,3,d,1,3,d);
            box(RED_CONCRETE,0,3,d,0,4,d);
            box(RED_CONCRETE,-1,4,d+1,1,4,d+1);
            box(RED_CONCRETE,0,3,d+1,0,5,d+1);
            box(WHITE_CONCRETE,-2,4,d+2,2,7,d+2);
            box(RED_CONCRETE,0,4,d+2,0,6,d+2);
            box(RED_CONCRETE,-1,5,d+2,1,5,d+2);
            box(SPRUCE_SLAB,-2,8,d+2,2,8,d+2);
            for(int s : new int[]{-1,1}) {
                box(SMOOTH_STONE,3*s,0,-6,5*s,0,-6);
                p(FLOWERS,3*s,1,-6);
                p(LANTERN,5*s,1,-6);
                for(int z : new int[]{-2,2}) {
                    box(WHITE_WOOL,5*s,2,z,7*s,3,z);
                    box(CHAIN,5*s,4,z,7*s,4,z);
                    p(COLD_CAULDRON,7*s,0,z);
                }
            }
            for(int z : new int[]{-4,0,4}) for(int s : new int[]{-1,1}) {
                int dir=(site.rotation()+(s<0?2:0))%4;
                Tile foot=switch(dir) {
                    case 0 -> BED_FOOT_EAST;
                    case 1 -> BED_FOOT_SOUTH;
                    case 2 -> BED_FOOT_WEST;
                    default -> BED_FOOT_NORTH;
                };
                Tile head=switch(dir) {
                    case 0 -> BED_HEAD_EAST;
                    case 1 -> BED_HEAD_SOUTH;
                    case 2 -> BED_HEAD_WEST;
                    default -> BED_HEAD_NORTH;
                };
                box(WHITE_WOOL,s*5,-1,z,s*6,-1,z);
                p(foot,s*5,0,z);
                p(head,s*6,0,z);
                p(BARREL,s*6,0,z+1);
            }
            p(COLD_CAULDRON,-a+1,0,-d+1);
            p(CRAFTING_TABLE,a-1,0,-d+1);
        } else if (store) {
            for(int z=-d+1;z<=d-1;z+=3) {
                box(SPRUCE_PLANKS,3,0,z,5,1,z+1);
                p(BARREL,3,2,z);
                box(HAY_BLOCK,-5,0,z,-3,1,z+1);
                p(BARREL,-3,2,z+1);
                p(BARREL_X,4,2,z);
                p(BARREL_Z,4,3,z);
                p(COMPOSTER,-4,2,z+1);
                for (int s : new int[]{-1,1})
                    box(STRIPPED_BEAM_X,3*s,4,z,5*s,4,z);
            }
            p(CRAFTING_TABLE,-5,0,4);
            p(LECTERN,2,0,4);
        } else if (smith) {
            box(BRICKS,3,0,-4,4,10,-3);
            box(FURNACE,3,0,-2,4,1,-2);
            p(ANVIL,1,0,-2);
            p(SMITHING_TABLE,-4,0,-2);
            p(COLD_CAULDRON,-3,0,-2);
            box(CHISELED_STONE_BRICKS,3,10,-4,4,10,-3);
            box(BRICK_SLAB,3,11,-4,4,11,-3);
            p(BLAST_FURNACE,3,0,-2);
            p(COPPER_GRATE,4,1,-2);
            p(SHROOMLIGHT,4,1,-3);
            p(GRINDSTONE,-4,0,2);
            p(IRON_BLOCK,-5,0,2);
            box(COAL_BLOCK,4,0,2,5,0,3);
            p(BARREL_X,4,1,3);
            p(CHAIN,1,3,-2);
            p(CHAIN,1,4,-2);
            p(HANGING_SOUL,1,2,-2);
        } else {
            box(BOOKSHELF,-4,0,-4,1,1,-4);
            p(CARTOGRAPHY_TABLE,-3,0,0);
            p(CRAFTING_TABLE,3,0,-4);
            box(OAK_PLANKS,3,0,0,4,0,2);
            p(LIT_CANDLES,3,1,1);
            p(WOOD_STAIRS_EAST,2,0,1);
            p(WOOD_STAIRS_WEST,5,0,1);
            p(FLOWERS,-3,1,0);
            box(BROWN_WOOL,-5,0,2,-3,0,3);
            box(WHITE_CARPET,-5,1,2,-5,1,3);
            box(BROWN_CARPET,-4,1,2,-3,1,3);
            p(BARREL,-4,0,0);
            if(site.id().equals("bakery")) {
                box(BRICKS,3,0,-4,4,10,-3);
                box(SMOKER,3,0,-2,4,0,-2);
                p(COMPOSTER,2,0,-3);
            }
        }
    }

    private void tower(int x,int z,int h,boolean enemy) {
        Tile stone=enemy?DEEPSLATE_BRICKS:STONE_BRICKS;
        for (int s : new int[]{-1,1}) {
            box(stone,x-3,0,z+s*3,x+3,h,z+s*3);
            box(stone,x+s*3,0,z-2,x+s*3,h,z+2);
            box(COBBLESTONE,x-3,0,z+s*3,x+3,1,z+s*3);
            box(AIR,x,h-3,z+s*3,x,h-2,z+s*3);
            box(AIR,x+3*s,h-3,z,x+3*s,h-2,z);
            for(int i=-3;i<=3;i+=2) {
                p(stone,x+i,h+1,z+s*3);
                p(stone,x+s*3,h+1,z+i);
            }
        }
        box(COBBLESTONE,x-3,-2,z-3,x+3,-1,z+3);
        box(POLISHED_ANDESITE,x-2,-1,z-2,x+2,-1,z+2);
        box(SPRUCE_PLANKS,x-2,h-4,z-2,x+2,h-4,z+2);
        box(stone,x-2,h,z-2,x+2,h,z+2);
        for (int s : new int[]{-1,1}) {
            for (int f : new int[]{-1,1}) {
                int cx=x+s*3, cz=z+f*3;
                box(TUFF_BRICKS,cx,1,cz,cx,h-1,cz);
                p(CHISELED_DEEPSLATE,cx,2,cz);
                p(CHISELED_TUFF,cx,h-4,cz);
                p(enemy?DEEPSLATE_SLAB:STONE_SLAB,cx,h+2,cz);
            }
            box(STRIPPED_BEAM_X,x-2,h-4,z+3*s,x+2,h-4,z+3*s);
            box(STRIPPED_BEAM_Z,x+3*s,h-4,z-2,x+3*s,h-4,z+2);
            box(AIR,x,0,z+3*s,x,2,z+3*s);
            p(CHISELED_TUFF,x,3,z+3*s);
            for(int i=-2; i<=2; i++) {
                p(s>0?CORBEL_WEST:CORBEL_EAST,x+4*s,h-1,z+i);
                p(s>0?CORBEL_NORTH:CORBEL_SOUTH,x+i,h-1,z+4*s);
                p(DEEPSLATE_SLAB,x+4*s,h,z+i);
                p(DEEPSLATE_SLAB,x+i,h,z+4*s);
            }
        }
        // The ladder has a full-height backing post. Its top opens directly onto the roof.
        box(SPRUCE_LOG,x-2,0,z-2,x-2,h,z-2);
        box(LADDER_EAST,x-1,0,z-2,x-1,h,z-2);
        p(BARREL,x+2,0,z-2);
        p(BARREL_Z,x+2,1,z-2);
        p(CARTOGRAPHY_TABLE,x+2,0,z+1);
        p(LANTERN,x+2,1,z+1);
        p(LANTERN,x-2,6,z+2);
        p(SHROOMLIGHT,x,h-1,z);
        box(STRIPPED_SPRUCE_LOG,x,h+1,z,x,h+5,z);
        box(enemy?RED_WOOL:BLUE_WOOL,x+1,h+4,z,x+3,h+5,z);
        p(WHITE_WOOL,x+2,h+4,z);
        p(enemy?RED_WOOL:BLUE_WOOL,x+3,h+3,z);
        p(enemy?SOUL_LANTERN:LANTERN,x,h+6,z);
    }

    private void farm() {
        box(PODZOL,-10,-1,-9,10,-1,9);
        for(int z=-8;z<=8;z+=4) {
            if (z==0) continue;
            box(COARSE_DIRT,-10,-1,z,10,-1,z);
            for(int x=-9;x<=9;x+=5) {
                box(HAY_BLOCK,x,0,z,x+1,0,z);
                if (Math.floorMod(x+z,3)==0) p(HAY_BLOCK,x,1,z);
            }
        }
        box(PACKED_MUD,-10,-1,-1,10,-1,1);
        for(int s : new int[]{-1,1}) {
            box(WOOD_RAIL_X,-9,0,s*10,9,0,s*10);
            for(int f : new int[]{-1,1}) {
                box(WOOD_RAIL_Z,s*10,0,f*4,s*10,0,f*9);
                p(SPRUCE_LOG,s*10,0,f*10);
                p(SPRUCE_LOG,s*10,0,f*3);
                p(LANTERN,s*10,1,f*3);
            }
            box(COARSE_DIRT,-9,-1,s*6,10,-1,s*6);
        }
        // Gabled hay shelter and an open water trough without flowing fluid updates.
        for(int x : new int[]{-9,-5}) for(int z : new int[]{-8,-4})
            box(STRIPPED_SPRUCE_LOG,x,0,z,x,3,z);
        for (int i=0;i<3;i++) {
            box(WOOD_STAIRS_NORTH,-10,4+i,-4-i,-4,4+i,-4-i);
            box(WOOD_STAIRS_SOUTH,-10,4+i,-8+i,-4,4+i,-8+i);
        }
        box(SPRUCE_BEAM_X,-10,6,-6,-4,6,-6);
        box(DARK_OAK_SLAB,-10,7,-6,-4,7,-6);
        box(HAY_BLOCK,-9,0,-6,-7,1,-5);
        box(HAY_BLOCK,-8,2,-6,-8,2,-5);
        box(COLD_CAULDRON,6,0,5,8,0,5);
        p(BARREL,9,0,5);
        p(COMPOSTER,9,0,-6);
        // A straw figure with a crooked hat and outstretched wooden arms.
        box(OAK_FENCE,4,0,-6,4,2,-6);
        box(STRIPPED_BEAM_X,3,2,-6,5,2,-6);
        p(GREEN_WOOL,4,2,-6);
        p(HAY_BLOCK,4,3,-6);
        p(DARK_OAK_SLAB,4,4,-6);
    }

    private void gun(boolean removed) {
        box(COARSE_DIRT,-5,-1,-5,5,-1,6);
        box(ANDESITE,-3,-1,-4,3,-1,5);
        box(SPRUCE_PLANKS,-2,-1,-4,2,-1,3);
        for (int s : new int[]{-1,1}) {
            // Alternating full and half sacks; leave an open slot down the line of fire.
            box(PACKED_MUD,4*s,0,-2,4*s,0,5);
            box(MUD_BRICKS,2*s,0,5,4*s,0,5);
            for (int z=-2; z<=5; z++) p(z%2==0?CUT_SANDSTONE_SLAB:MUD_SLAB,4*s,1,z);
            box(CUT_SANDSTONE_SLAB,2*s,1,5,3*s,1,5);
            p(BARREL_Z,s*4,0,-4);
            p(BARREL_X,s*4,0,-3);
            p(BARREL_X,s*4,1,-4);
            p(LANTERN,s*4,2,-4);
            p(CHISELED_DEEPSLATE,3*s,0,4);
            p(BASALT,3*s,1,4);
            p(POLISHED_BLACKSTONE_SLAB,3*s,2,4);
        }
        p(CARTOGRAPHY_TABLE,-4,0,-5);
        if(removed) {
            // The tread runs between the wheel hubs and the rear of the wooden platform.
            for(int s:new int[]{-1,1}) {
                box(BROWN_CARPET,2*s,0,-4,2*s,0,0);
                p(DARK_OAK_SLAB,s,0,-3);
            }
            p(CHAIN_X,0,0,-3);
            return;
        }
        // Field carriage with a split trail, iron tyres, hub caps and raised trunnions.
        for (int s : new int[]{-1,1}) {
            box(STRIPPED_BEAM_Z,s,0,-3,s,0,1);
            box(SPRUCE_BEAM_Z,2*s,0,-4,2*s,0,-3);
            p(POLISHED_BLACKSTONE_SLAB,2*s,1,-4);
            box(DARK_OAK_LOG,s,1,-1,s,1,1);
            for (int z : new int[]{-1,1}) {
                p(DEEPSLATE_SLAB,2*s,0,z);
                p(DEEPSLATE_BRICKS,2*s,1,z);
                p(DEEPSLATE_SLAB,2*s,2,z);
            }
            p(POLISHED_DEEPSLATE,2*s,0,0);
            p(STRIPPED_BEAM_X,2*s,1,0);
            p(POLISHED_DEEPSLATE,2*s,2,0);
            p(s>0?SHUTTER_EAST:SHUTTER_WEST,s*3,1,0);
            p(WEATHERED_COPPER,s,2,0);
            p(IRON_GRILLE_Z,s,2,1);
        }
        box(STRIPPED_BEAM_X,-1,0,0,1,0,0);
        p(ANVIL,0,1,-1);
        p(POLISHED_DEEPSLATE,0,1,0);
        box(BASALT_Z,0,2,-1,0,2,5);
        p(CHISELED_DEEPSLATE,0,2,-2);
        p(IRON_BLOCK,0,2,0);
        p(POLISHED_DEEPSLATE,0,2,2);
        p(POLISHED_DEEPSLATE,0,2,5);
        p(COAL_BLOCK,0,2,6);
        p(POLISHED_BLACKSTONE_SLAB,0,3,5);
        p(GRINDSTONE,0,3,-1);
        p(CHAIN_Z,0,1,-2);
    }

    private void tent() {
        box(OAK_PLANKS,-4,-1,-4,4,-1,4);
        for(int s : new int[]{-1,1}) {
            for(int i=0;i<5;i++) box(i==0?SPRUCE_PLANKS:GREEN_WOOL,s*(4-i),i,-4,s*(4-i),i+1,4);
            box(SPRUCE_LOG,0,0,s*4,0,4,s*4);
            p(BARREL,s*2,0,-3);
        }
        box(STRIPPED_BEAM_Z,0,4,-5,0,4,5);
        for (int s : new int[]{-1,1}) {
            for (int z : new int[]{-4,0,4}) for(int i=1;i<=3;i++)
                p(BROWN_WOOL,s*(4-i),i+1,z);
            box(BROWN_WOOL,s*2,0,3,s*3,1,3);
            p(BARREL_Z,s*3,0,-4);
            p(OAK_SLAB,s*2,0,1);
            box(WHITE_WOOL,s*2,0,-1,s*2,0,0);
            p(GREEN_CARPET,s*2,1,-1);
            p(SPRUCE_LOG,s*4,0,-4);
            p(SPRUCE_LOG,s*4,0,4);
            p(LANTERN,s*4,1,4);
        }
        box(CHAIN,0,3,0,0,3,0);
        p(HANGING_LIGHT,0,2,0);
        p(CARTOGRAPHY_TABLE,-1,0,-3);
        p(CRAFTING_TABLE,1,0,-3);
        p(LIT_CANDLES,1,1,-3);
        box(AIR,0,0,4,0,2,4);
        for(int s : new int[]{-1,1}) box(SPRUCE_FENCE,2*s,0,4,2*s,2,4);
    }

    private void ruin() {
        box(COBBLESTONE,-7,-1,-6,7,-1,6);
        for(int x=-7;x<=7;x++) {
            int h = Math.floorMod(x*x+2*x,6);
            box(BRICKS,x,0,-6,x,h,-6);
            if (x%2==0) p(MOSSY_STONE_BRICKS,x,0,x/2);
        }
        box(BRICKS,-7,0,-6,-7,2,4);
        box(CRACKED_STONE_BRICKS,7,0,-6,7,4,1);
        box(BASALT,-6,0,-5,-6,9,-5);
        box(BRICKS,6,0,2,6,1,5);
        for(int s : new int[]{-1,1}) {
            box(STRIPPED_SPRUCE_LOG,s*6,0,-4,s*6,3,-4);
            box(CRACKED_STONE_BRICKS,s*7,0,4,s*7,1,5);
            p(DEEPSLATE_SLAB,s*7,2,5);
            box(SPRUCE_BEAM_Z,s*6,4,-5,s*6,4,-2);
            p(COBWEB,s*6,3,-3);
            box(MOSSY_STONE_BRICKS,s*3,0,5,s*5,0,5);
            p(TUFF_SLAB,s*4,1,5);
            p(STONE_SLAB,s*3,0,4);
            p(MOSS_BLOCK,s*4,0,3);
            p(OAK_LEAVES,s*4,1,3);
        }
        box(STRIPPED_BEAM_X,-6,4,-4,-1,4,-4);
        box(SPRUCE_SLAB,-6,5,-5,-3,5,-3);
        box(IRON_GRILLE_X,-5,1,-6,-3,2,-6);
        box(COAL_BLOCK,-6,0,-5,-6,1,-5);
        p(BARREL_X,5,0,-3);
        p(SOUL_LANTERN,5,1,-3);
        p(COBWEB,2,1,-5);
        p(COAL_BLOCK,-2,0,1);
        p(DEEPSLATE_SLAB,2,0,0);
    }

    private void pit() {
        box(ANDESITE,-10,-1,-8,10,-1,8);
        box(AIR,-8,-1,-6,8,-1,5);
        box(AIR,-5,-2,-4,5,-2,2);
        box(COBBLESTONE,-5,-3,-4,5,-3,2);
        box(STRIPPED_SPRUCE_LOG,-4,0,6,-4,4,6);
        box(STRIPPED_SPRUCE_LOG,4,0,6,4,4,6);
        box(SPRUCE_PLANKS,-5,4,6,5,4,6);
        for(int x=-4;x<=4;x+=2) p(site.id().equals("coal")?COAL_ORE:IRON_ORE,x,-3,x/2);
        p(BARREL,6,-1,1);
        p(BARREL,6,-1,2);
        for(int s : new int[]{-1,1}) {
            box(WOOD_RAIL_Z,s*9,0,-6,s*9,0,5);
            box(WOOD_RAIL_X,s*3,0,-7,s*8,0,-7);
            for (int dz : new int[]{-7,6}) {
                p(SPRUCE_LOG,s*9,0,dz);
                p(LANTERN,s*9,1,dz);
            }
            box(STRIPPED_BEAM_Z,s*4,4,3,s*4,4,6);
            box(SPRUCE_LOG,s*4,-1,3,s*4,3,3);
            p(BARREL_X,s*4,5,6);
            p(POLISHED_BLACKSTONE_SLAB,s*4,6,6);
            p(LANTERN,s*4,5,3);
            p(s>0 ? STONE_STAIRS_WEST : STONE_STAIRS_EAST,s*8,-1,4);
            p(COBBLED_DEEPSLATE,s*6,-1,-5);
            p(site.id().equals("coal")?COAL_ORE:IRON_ORE,s*7,-1,-5);
            p(BARREL,s*7,-1,3);
        }
        box(SPRUCE_BEAM_X,-4,4,3,4,4,3);
        box(DARK_OAK_SLAB,-5,5,3,5,5,3);
        box(CHAIN,-2,1,3,-2,3,3);
        p(BARREL,-2,0,3);
        p(GRINDSTONE,3,5,3);
        p(CRAFTING_TABLE,-6,-1,4);
        box(LADDER_SOUTH,-1,-2,-4,-1,-2,-4);
        // The hoist flanks the broad south descent. A second flight continues out
        // through the gap in the north parapet, with a landing at the ore seam.
        box(STONE_STAIRS_SOUTH,-1,-1,5,1,-1,5);
        box(STONE_STAIRS_SOUTH,-1,-2,2,1,-2,2);
        box(STONE_STAIRS_NORTH,0,-2,-4,1,-2,-4);
        box(STONE_STAIRS_NORTH,0,-1,-6,1,-1,-6);
        for(int sign:new int[]{-1,1}) {
            p(STRIPPED_SPRUCE_LOG,sign*2,0,-7);
            p(LANTERN,sign*2,1,-7);
            box(STRIPPED_BEAM_Z,sign*3,-2,-4,sign*3,-2,-3);
            p(SEA_LANTERN,sign*2,-3,0);
        }
    }
}

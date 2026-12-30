package ru.lastbahmut.maps;

import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.BattleMap.Site;
import ru.lastbahmut.maps.MapPlan.Tile;

import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** Original structures built on local coordinates. The front of a template faces local +Z. */
final class Structures {
    private final MapPlan plan;
    private final Site site;

    Structures(MapPlan plan, Site site) {
        this.plan = plan;
        this.site = site;
    }

    private Point world(int x,int y,int z) {
        return switch (site.rotation()) {
            case 0 -> site.at().offset(x,y,z);
            case 1 -> site.at().offset(-z,y,x);
            case 2 -> site.at().offset(-x,y,-z);
            case 3 -> site.at().offset(z,y,-x);
            default -> throw BattleMap.error(site.id(),site.at(),"invalid rotation");
        };
    }

    private void p(Tile tile,int x,int y,int z) { box(tile,x,y,z,x,y,z); }

    private void box(Tile tile,int x1,int y1,int z1,int x2,int y2,int z2) {
        Point a=world(x1,y1,z1), b=world(x2,y2,z2);
        plan.box(tile,Math.min(a.x(),b.x()),Math.min(a.y(),b.y()),Math.min(a.z(),b.z()),
                Math.max(a.x(),b.x()),Math.max(a.y(),b.y()),Math.max(a.z(),b.z()));
    }

    private void shell(Tile tile,int x,int y1,int z,int y2) {
        for(int s : new int[]{-1,1}) {
            box(tile,-x,y1,s*z,x,y2,s*z);
            box(tile,s*x,y1,1-z,s*x,y2,z-1);
        }
    }

    void build() {
        switch(site.kind()) {
            case "spawn", "loading", "unloading", "junction", "bridge", "pad" -> { }
            case "mill" -> mill();
            case "flag" -> flag();
            case "mob","human" -> magnet();
            case "bunker" -> bunker();
            case "hospital","house","store","smith" -> hall();
            case "fort" -> fortress();
            case "tower" -> tower(0,0,9,site.id().equals("necropolis"));
            case "farm" -> farm();
            case "battery" -> gun();
            case "tent" -> tent();
            case "ruin" -> ruin();
            case "quarry" -> pit();
            default -> throw BattleMap.error(site.id(),site.at(),"unknown structure " + site.kind());
        }
    }

    private void flag() {
        box(ANDESITE,-2,-1,-2,2,-1,2);
        for(int s : new int[]{-1,1}) {
            p(SEA_LANTERN,s*2,-1,-2);
            p(SEA_LANTERN,s*2,-1,2);
        }
        p(WHITE_BANNER,0,0,0);
    }

    private void magnet() {
        Tile color=site.kind().equals("mob")?RED_CONCRETE:BLUE_CONCRETE;
        box(POLISHED_DEEPSLATE,-4,-1,-4,4,-1,4);
        shell(color,3,-1,3,-1);
        for (int x : new int[]{-3,3}) for (int z : new int[]{-3,3}) {
            box(CHISELED_STONE_BRICKS,x,0,z,x,1,z);
            p(SEA_LANTERN,x,2,z);
            p(color,x,3,z);
        }
        box(IRON_BLOCK,-1,-1,-1,1,-1,1);
        p(LODESTONE,0,0,0);
    }

    private void mill() {
        // Tapered shaft, ring balcony, service door and a double-depth pinwheel.
        box(ANDESITE,-7,-1,-7,7,-1,7);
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
    }

    private void hall() {
        boolean hospital=site.kind().equals("hospital");
        boolean store=site.kind().equals("store");
        boolean smith=site.kind().equals("smith");
        int a=hospital?8:6,d=hospital?7:5;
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
        for(int y=1;y<=4;y++) {
            int r=d+1-2*y;
            Tile roof=hospital?RED_TERRACOTTA:smith?DEEPSLATE_BRICKS:SPRUCE_PLANKS;
            if (r<0) {box(roof,-a-1,5+y,0,a+1,5+y,0);break;}
            box(roof,-a-1,5+y,-r,a+1,5+y,r);
        }
        if (hospital) {
            box(RED_CONCRETE,-1,3,d,1,3,d);
            box(RED_CONCRETE,0,3,d,0,4,d);
            box(RED_CONCRETE,-1,4,d+1,1,4,d+1);
            box(RED_CONCRETE,0,3,d+1,0,5,d+1);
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
            }
        } else if (smith) {
            box(BRICKS,3,0,-4,4,10,-3);
            box(FURNACE,3,0,-2,4,1,-2);
            p(ANVIL,1,0,-2);
            p(SMITHING_TABLE,-4,0,-2);
            p(COLD_CAULDRON,-3,0,-2);
        } else {
            box(BOOKSHELF,-4,0,-4,1,1,-4);
            p(CARTOGRAPHY_TABLE,-3,0,0);
            p(CRAFTING_TABLE,3,0,-4);
            box(OAK_PLANKS,3,0,0,4,0,2);
        }
    }

    private void fortress() {
        boolean enemy = !site.id().equals("fort");
        Tile wall = enemy ? DEEPSLATE_BRICKS : STONE_BRICKS;
        Tile trim = enemy ? RED_WOOL : BLUE_WOOL;
        for (int s : new int[]{-1,1}) {
            box(wall,s*40,0,-34,s*40,6,34);
            box(COBBLED_DEEPSLATE,s*40,0,-34,s*40,1,34);
            for (int z=-33;z<=33;z+=3) box(wall,s*40,7,z,s*40,7,z+1);
            for (int sz : new int[]{-1,1}) {
                int z=sz*34;
                box(wall,6*s,0,z,40*s,6,z);
                box(COBBLED_DEEPSLATE,6*s,0,z,40*s,1,z);
                box(POLISHED_DEEPSLATE,6*s,6,z,40*s,6,z);
                for (int i=6;i<40;i+=3) box(wall,s*i,7,z,s*(i+1),7,z);
                tower(40*s,z,10,enemy);
                tower(9*s,z,11,enemy);
                box(trim,s*16,3,z+sz,s*17,6,z+sz);
                p(SHROOMLIGHT,6*s,3,z+sz);
            }
            box(wall,-6,6,s*34,6,7,s*34);
            box(IRON_BARS,-5,5,s*34,5,5,s*34);
            box(trim,-3,7,s*35,3,7,s*35);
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
        box(SPRUCE_PLANKS,x-2,h-4,z-2,x+2,h-4,z+2);
        box(stone,x-2,h,z-2,x+2,h,z+2);
        box(AIR,x,0,z+3,x,2,z+3);
        p(SHROOMLIGHT,x,h-1,z);
        box(STRIPPED_SPRUCE_LOG,x,h+1,z,x,h+5,z);
        box(enemy?RED_WOOL:BLUE_WOOL,x+1,h+4,z,x+3,h+5,z);
        p(enemy?SOUL_LANTERN:LANTERN,x,h+6,z);
    }

    private void farm() {
        box(PODZOL,-10,-1,-9,10,-1,9);
        for(int z=-8;z<=8;z+=4) {
            box(COARSE_DIRT,-10,-1,z,10,-1,z);
            for(int x=-9;x<=9;x+=5) box(HAY_BLOCK,x,0,z,x+1,0,z);
        }
        box(HAY_BLOCK,-9,0,-6,-7,1,-5);
        box(HAY_BLOCK,-8,2,-6,-8,2,-5);
    }

    private void gun() {
        box(ANDESITE,-3,-1,-4,3,-1,5);
        for (int s : new int[]{-1,1}) {
            box(DARK_OAK_LOG,s*2,0,-1,s*2,1,1);
            p(IRON_BLOCK,s*2,1,0);
            box(PACKED_MUD,3*s,0,3,3*s,1,5);
        }
        box(OAK_PLANKS,-1,0,-3,1,0,1);
        box(POLISHED_DEEPSLATE,-1,1,-1,1,2,1);
        box(BASALT,0,2,2,0,2,4);
        p(COAL_BLOCK,0,2,5);
    }

    private void tent() {
        box(OAK_PLANKS,-4,-1,-4,4,-1,4);
        for(int s : new int[]{-1,1}) {
            for(int i=0;i<5;i++) box(i==0?SPRUCE_PLANKS:GREEN_WOOL,s*(4-i),i,-4,s*(4-i),i+1,4);
            box(SPRUCE_LOG,0,0,s*4,0,4,s*4);
            p(BARREL,s*2,0,-3);
        }
        p(LANTERN,0,0,0);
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
    }
}

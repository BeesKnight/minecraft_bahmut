package ru.lastbahmut.maps;

import java.util.Random;

import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** Winter dressing of the five-kilometre front. All solid terrain uses the same
 * chunk-local instructions as buildings, so the atlas and navigation see it too. */
final class WinterTerrain {
    private final MapPlan plan;
    private final BattleMap map;
    private final Random rng;
    private final int centre,west,east,depth;
    private final WinterTrails trails;

    WinterTerrain(MapPlan plan, BattleMap map) {
        this.plan=plan;
        this.map=map;
        centre=map.spawn(true).x();
        west=map.point("westA").x();
        east=map.width()-west;
        depth=Grid.depth(map.length());
        trails=new WinterTrails(plan);
        rng=new Random(map.seed() ^ 0x7d13e3a9L);
    }

    void ground() {
        // A clear strip for the first earthworks, including both shoulders.
        var start=map.point("hollowWest");
        var finish=map.point("hollowEast");
        plan.reserveRoute(start.x()-3,start.z()-5,finish.x()+3,finish.z()+5);
        for (var site : map.sites()) {
            int end=map.approach(site);
            if(end<0)continue;
            int x=site.at().x(),z=site.at().z();
            track(x,z,x,end);
            track(x,end,map.lane(x),end);
        }
        for(var id:java.util.List.of("hollowBypass","timberLink","switchbacks")) {
            var path=map.route(id);
            for(int i=1;i<path.size();i++) {
                var a=path.get(i-1);
                var b=path.get(i);
                track(a.x(),a.z(),b.x(),b.z(),map.rules().roadRadius());
            }
        }
        var a=map.point("passKnee");
        var b=map.point("passBend");
        plan.reserveRoute(a.x()-2,a.z(),b.x()+2,b.z());
        plan.cover(COARSE_DIRT,a.x()-1,a.z()+4,b.x()+1,b.z()-4);
        // The narrow notch on the summit admits one pedestrian. Wheeled traffic
        // has a wider, graded alternative around the eastern face.
        var saddle=map.point("passSaddle");
        for(int side:new int[]{-1,1})for(int step=-3;step<=3;step++) {
            int x=saddle.x()+side,z=saddle.z()+step,y=map.feet(x,z);
            int peak=y+2+(3-Math.abs(step))/2;
            plan.box(COBBLED_DEEPSLATE,x,y,z,x,peak-1,z);
            plan.set(SNOW_BLOCK,x,peak,z);
        }
        // A village lane and two offset city streets with open, buildable courtyards.
        track(395,506,395,750);
        track(621,518,621,750);
        track(300,603,776,603);
        track(352,694,647,694);
        track(413,3010,413,3356);
        track(578,3010,578,3356);
        for(int z : new int[]{3010,3094,3215,3356}) track(341,z,659,z);
        trails.lay();
    }

    private void track(int x,int z,int endX,int endZ) {
        track(x,z,endX,endZ,1);
    }

    private void track(int x,int z,int endX,int endZ,int r) {
        if(x!=endX && z!=endZ) {
            // A 45-degree timber road avoids a second square corner on the laden climb.
            int dx=Integer.signum(endX-x),dz=Integer.signum(endZ-z);
            for(;x!=endX;x+=dx,z+=dz) {
                plan.reserve(x,z,r+1);
                plan.cover(PACKED_MUD,x-r,z-r,x+r,z+r);
                int xx=x+rng.nextInt(-r,r+1),zz=z+rng.nextInt(-r,r+1);
                plan.set(rng.nextBoolean()?COARSE_DIRT:ANDESITE,xx,plan.feet(xx,zz)-1,zz);
            }
            return;
        }
        int a=Math.min(x,endX)-r,b=Math.max(x,endX)+r;
        int c=Math.min(z,endZ)-r,d=Math.max(z,endZ)+r;
        plan.reserveRoute(a-1,c-1,b+1,d+1);
        plan.cover(PACKED_MUD,a,c,b,d);
        for (int i=0;i<((b-a)+(d-c))/2;i++) {
            int xx=rng.nextInt(a,b+1),zz=rng.nextInt(c,d+1);
            plan.set(rng.nextBoolean()?COARSE_DIRT:ANDESITE,xx,plan.feet(xx,zz)-1,zz);
        }
    }

    void populate() {
        // Extra clearance for the deployable hostile battery and its crew.
        var gun=map.point("enemyBunker").offset(10,0,0);
        plan.reserve(gun.x(),gun.z(),8);
        trails.landmarks();
        WinterBuildings.build(plan,map,rng);
        milestones();
        approach();
        for(int i=0;i<map.terrain().fieldCount();i++) {
            int x=rng.nextInt(22,map.width()-22),z=rng.nextInt(24,map.length()-24);
            if (!plan.free(x,z,12) || !plan.level(x,z,12)) continue;
            plan.reserve(x,z,12);
            for (int row=-9;row<=9;row+=3) {
                int start=x-10+rng.nextInt(6),end=x+10-rng.nextInt(5);
                plan.box(rng.nextBoolean()?PODZOL:COARSE_DIRT,start,63,z+row,end,63,z+row);
                if (row%2==0) {
                    plan.box(HAY_BLOCK,start,64,z+row,start+1,64,z+row);
                    plan.box(WHITE_CARPET,start,65,z+row,start+1,65,z+row);
                }
            }
        }
        forest();
        wayfinding();
        battlefield();
    }

    /** The gate road and its two shoulders are shared by the scene and the playable map.
     * Reserve them after the signal posts, before fields, woods and roadside signs. */
    private void approach() {
        int gate=map.point("fort").z()+34;
        plan.reserveRoute(centre-9,gate+11,centre+6,gate+231);
        plan.cover(PACKED_MUD,centre-6,gate+11,centre-4,gate+231);
        plan.cover(COARSE_DIRT,centre-9,gate+11,centre-8,gate+231);
        // Keep the crossing and both hospital and depot access tracks open.
        for(int z=gate+14;z<gate+230;z+=7) {
            if(Math.abs(z-depth/2)<=4 || Math.abs(z-185)<=4 || Math.abs(z-187)<=4)continue;
            plan.set(ANDESITE,centre-6,plan.feet(centre-6,z)-1,z);
            plan.set(MUD,centre-4,plan.feet(centre-4,z)-1,z+1);
        }

        burnedHouse(centre-20,gate+87);
        abandonedGun(centre+18,gate+146);
        for(int[] tree:new int[][]{
                {-18,206,12},{-25,215,10},{-16,221,9},{-29,197,14},
                {16,210,13},{22,201,11},{27,214,10},{31,199,12},
                {-17,157,11},{-24,149,14},{-17,141,10},{-29,160,9},
                {18,166,10},{26,159,13},{30,170,11},{24,178,9},
                {17,78,12},{24,85,10},{18,94,11},{29,76,13},
                {-17,64,10},{-23,72,13},{-16,51,9}
        }) {
            int x=centre+tree[0],z=gate+tree[1];
            if(!plan.free(x,z,3) || !plan.level(x,z,3))continue;
            plan.reserve(x,z,3);
            spruce(x,z,tree[2]);
        }
        // Split trunks and gouges in the snow frame the approach on both sides.
        for(int side:new int[]{-1,1}) {
            int x=centre+side*13;
            for(int z:new int[]{gate+67,gate+148,gate+187}) {
                if(!plan.free(x,z,2) || !plan.level(x,z,2))continue;
                plan.reserve(x,z,2);
                plan.cover(COARSE_DIRT,x-1,z-2,x+1,z+2);
                plan.box(BASALT,x,64,z,x,65,z);
                plan.set(STRIPPED_SPRUCE_LOG,x,66,z);
                plan.box(SPRUCE_BEAM_Z,x+side,64,z-2,x+side,64,z+1);
                plan.set(WHITE_CARPET,x+side,65,z-2);
            }
        }
    }

    private void abandonedGun(int x,int z) {
        if(!plan.free(x,z,4) || !plan.level(x,z,4))return;
        plan.reserve(x,z,4);
        plan.cover(GRAVEL,x-3,z-2,x+3,z+2);
        // Broken axle, one standing wheel and a fallen rim. The trail points away from the road.
        plan.box(SPRUCE_BEAM_Z,x,64,z-1,x,64,z+1);
        plan.box(STRIPPED_BEAM_X,x,64,z,x+3,64,z);
        plan.set(IRON_BLOCK,x+3,64,z);
        plan.box(POLISHED_DEEPSLATE,x,65,z-1,x,65,z+1);
        plan.box(BASALT_X,x-2,66,z,x+1,66,z);
        plan.set(IRON_BLOCK,x-2,66,z);
        plan.set(POLISHED_BLACKSTONE_SLAB,x-2,67,z);
        plan.set(WEATHERED_COPPER,x+1,66,z);
        plan.box(DARK_OAK_PLANKS,x-1,64,z-2,x+1,64,z-2);
        plan.box(DARK_OAK_PLANKS,x-1,66,z-2,x+1,66,z-2);
        for(int side:new int[]{-1,1}) {
            plan.set(DARK_OAK_PLANKS,x+side,65,z-2);
            plan.set(SPRUCE_BEAM_X,x+side,64,z+2);
            plan.set(DARK_OAK_PLANKS,x+side,64,z+3);
        }
        plan.set(IRON_BLOCK,x,65,z-2);
        plan.set(IRON_BARS,x,64,z+2);
        plan.set(IRON_GRILLE_Z,x,64,z+3);
        plan.set(WHITE_CARPET,x-1,67,z-2);
        plan.set(WEATHERED_COPPER,x+2,64,z+1);
    }

    private void burnedHouse(int x,int z) {
        if(!plan.free(x,z,6) || !plan.level(x,z,6))return;
        plan.reserve(x,z,6);
        plan.cover(COBBLESTONE,x-4,z-4,x+4,z+4);
        plan.cover(COARSE_DIRT,x-3,z-3,x+3,z+3);
        for(int side:new int[]{-1,1}) {
            plan.box(CRACKED_STONE_BRICKS,x-4,64,z+side*4,x+4,64,z+side*4);
            plan.box(DARK_OAK_PLANKS,x-3,65,z+side*4,x+3,65,z+side*4);
            plan.box(BASALT,x-4,64,z+side*4,x-4,68,z+side*4);
            plan.box(BASALT,x+4,64,z+side*4,x+4,66+side,z+side*4);
            plan.box(STRIPPED_BEAM_X,x-4,68,z+side*4,x+1,68,z+side*4);
        }
        plan.box(DARK_OAK_PLANKS,x-4,64,z-3,x-4,67,z+3);
        plan.box(AIR,x-4,65,z-1,x-4,66,z+1);
        plan.box(BASALT_Z,x-4,68,z-4,x-4,68,z+4);
        plan.box(BASALT_Z,x-2,69,z-4,x-2,69,z+1);
        plan.box(COAL_BLOCK,x-2,64,z+1,x+1,64,z+1);
        plan.set(COAL_BLOCK,x,63,z);
        plan.set(BASALT_X,x+1,64,z);
        plan.set(BASALT_Z,x-1,64,z);
        plan.box(BRICKS,x-3,64,z+2,x-2,70,z+3);
        plan.box(CRACKED_STONE_BRICKS,x-3,71,z+2,x-2,71,z+3);
        plan.set(COAL_BLOCK,x-2,72,z+2);
        plan.set(WHITE_CARPET,x-3,72,z+3);
        plan.box(CRACKED_STONE_BRICKS,x+4,64,z-3,x+4,64,z+3);
        plan.box(AIR,x+4,64,z-1,x+4,64,z+1);
        plan.box(BASALT_Z,x+3,64,z-4,x+3,64,z-2);
        plan.set(DARK_OAK_SLAB,x+2,64,z-3);
        plan.set(WHITE_CARPET,x+3,65,z-4);
        plan.set(COAL_BLOCK,x+2,64,z+3);
    }

    private void milestones() {
        int last=-100;
        int start=WinterBeacons.FIRST;
        for(int z=start;z<map.spawn(false).z();z+=WinterBeacons.STEP) for(int s : new int[]{-1,1}) {
            if(z>=depth/2 && z<=map.length()-depth/2 && Math.abs(z-map.point("bridge").z())>=20) {
                int flank=(s<0?west:east)+s*WinterBeacons.POST;
                if(plan.free(flank,z,2)) {
                    plan.reserve(flank,z,2);
                    plan.box(STRIPPED_SPRUCE_LOG,flank,64,z,flank,69,z);
                    plan.set(POLISHED_TUFF,flank,64,z);
                    plan.set(WHITE_CONCRETE,flank,65,z);
                    plan.set(RED_TERRACOTTA,flank,66,z);
                    lanterns(flank,z,s);
                }
            }
            int x=centre+s*WinterBeacons.POST;
            if(!plan.free(x,z,2)) continue;
            plan.reserve(x,z,2);
            boolean tall=s<0 || (z-start)%72==0;
            boolean hit=z>=1020 && z<=1350 || z>=3010 && z<=3340 || z>=4160 && z<=4380;
            if(hit && (z-start)%48==0) {
                plan.box(BASALT,x,64,z,x,65,z);
                plan.set(BASALT_Z,x,66,z);
                plan.box(BASALT_Z,x+s,64,z-2,x+s,64,z+2);
                plan.set(IRON_BARS,x+s,65,z-2);
                plan.set(WEATHERED_COPPER,x+s,65,z+2);
                continue;
            }
            int h=tall ? 69:66;
            plan.box(STRIPPED_SPRUCE_LOG,x,64,z,x,h,z);
            plan.set(POLISHED_TUFF,x,64,z);
            plan.set(WHITE_CONCRETE,x,65,z);
            plan.set(RED_TERRACOTTA,x,66,z);
            if(tall) {
                lanterns(x,z,s);
                plan.set(IRON_BARS,x+s,h+1,z);
                plan.set(WEATHERED_COPPER,x+s,h+2,z);
                if(s<0) {
                    if(z-last==WinterBeacons.STEP && !hit) wire(x+s,last,z);
                    last=z;
                }
            } else plan.set(DARK_OAK_SLAB,x,h+1,z);
        }
    }

    private void lanterns(int x,int z,int sign) {
        int h=WinterBeacons.HEIGHT,arm=WinterBeacons.ARM;
        plan.box(STRIPPED_BEAM_X,x-arm,h+1,z,x+arm,h+1,z);
        plan.set(HANGING_LIGHT,x-sign*arm,h,z);
        // The lower lantern always points back to the human fort, even on the opposite bank.
        plan.set(STRIPPED_BEAM_Z,x,h,z-1);
        plan.set(HANGING_LIGHT,x,h-1,z-1);
    }

    private void wire(int x,int a,int b) {
        // Never string a line through an eave, gate, crossing or an existing tree.
        for(int z=a+1;z<b;z++) if(!plan.free(x,z,3) && z>a+5 && z<b-5) return;
        for(int z=a+1;z<b;z++) for(int y=69;y<=71;y++) if(plan.tileAt(x,y,z)!=AIR) return;
        plan.reserveRoute(x,a,x,b);
        for(int sign : new int[]{-1,1}) {
            int end=sign>0 ? a:b;
            plan.box(CHAIN_Z,x,71,end+2*sign-1,x,71,end+2*sign+1);
            plan.set(CHAIN,x,70,end+3*sign);
        }
        plan.box(CHAIN_Z,x,70,a+4,x,70,b-4);
    }

    private void wayfinding() {
        for(int z=depth/2;z<map.length();z+=depth) for(int lane:new int[]{west,centre,east}) {
            int sign=lane==east?-1:1;
            int x=lane-sign*9;
            for(int side:new int[]{-1,1}) {
                int base=z+side*9;
                if(!plan.free(x,base,3)) continue;
                plan.reserve(x,base,3);
                plan.box(SPRUCE_LOG,x,64,base,x,69,base);
                plan.set(CHISELED_TUFF,x,64,base);
                plan.set(LANTERN,x,70,base);
                // Opposing painted arrow boards with stepped tips and an enamel boss.
                for(int s:new int[]{-1,1}) {
                    int y=s>0?68:66;
                    plan.box(s>0?WHITE_WOOL:BLUE_WOOL,x-1,y,base,x+1,y,base);
                    plan.set(s>0?WOOD_STAIRS_WEST:WOOD_STAIRS_EAST,x+s*2,y,base);
                    plan.set(WEATHERED_COPPER,x,y,base);
                }
                break;
            }
        }
        // Worn verges stay flush with the road and do not consume a buildable footprint.
        int cut=map.point("hollowWest").z();
        for(int z=map.spawn(true).z();z<map.spawn(false).z();z++) for(int sign:new int[]{-1,1}) {
            if(Math.abs(z-cut)<=5)continue;
            int x=centre+sign*4;
            if ((z+sign*3)%17<6 && plan.tileAt(x,63,z)==SNOW_BLOCK && plan.tileAt(x,64,z)==AIR)
                plan.set(z%3==0?PODZOL:COARSE_DIRT,x,63,z);
        }
    }

    private void battlefield() {
        // Separate seed keeps added dressing independent of the layout of pine groves.
        var battle=new Random(31*map.seed());
        // A timber signal mast on alternating flanks gives distant infantry a bearing.
        for(int n=0;n<map.sectors();n++) {
            for(int j=0;j<20;j++) {
                int x=(n%2==0?west+83:east-83)+battle.nextInt(-45,46);
                int z=depth*n+battle.nextInt(50,depth-50);
                if(!plan.free(x,z,5) || !plan.level(x,z,5)) continue;
                plan.reserve(x,z,5);
                plan.box(SPRUCE_LOG,x,64,z,x,78,z);
                plan.box(STRIPPED_BEAM_X,x-3,74,z,x+3,74,z);
                plan.box(WHITE_WOOL,x-1,77,z,x+3,77,z);
                plan.box(RED_WOOL,x+2,76,z,x+3,77,z);
                plan.set(LANTERN,x,79,z);
                for(int s:new int[]{-1,1}) {
                    plan.box(CHISELED_TUFF,x+s,64,z,x+s,65,z);
                    plan.box(STRIPPED_SPRUCE_LOG,x+s,66,z,x+s,68,z);
                    plan.set(HANGING_LIGHT,x+s*3,73,z);
                    plan.set(IRON_BARS,x+s*3,75,z);
                    plan.set(WEATHERED_COPPER,x+s*3,76,z);
                }
                break;
            }
        }
    }

    private void forest() {
        int remaining=map.terrain().trees();
        // Small irregular stands, larger on the flanks, with clear ground in between.
        for(int grove=0;grove<1300 && remaining>0;grove++) {
            int centreX=rng.nextInt(16,map.width()-16),centreZ=rng.nextInt(18,map.length()-18);
            int count=centreX<300 || centreX>700 ? 38:17;
            for(int i=0;i<count && remaining>0;i++) {
                int x=centreX+rng.nextInt(-24,25);
                int z=centreZ+rng.nextInt(-28,29);
                if (!plan.free(x,z,3) || !plan.level(x,z,3)) continue;
                plan.reserve(x,z,3);
                remaining--;
                if ((z>950 && z<1425 || z>4150 && z<4380) && rng.nextInt(3)!=0) {
                    int h=rng.nextInt(3,8);
                    plan.box(COARSE_DIRT,x-1,63,z-1,x+1,63,z+1);
                    plan.box(BASALT,x,64,z,x,63+h,z);
                    plan.set(BASALT_X,x+1,62+h,z);
                    plan.set(WHITE_CARPET,x,64+h,z);
                } else spruce(x,z,rng.nextInt(7,15));
            }
        }
    }

    private void spruce(int x,int z,int height) {
        int top=63+height;
        // Tapered cross-shaped whorls leave a walkable two-block clearance below.
        for (int y=top-1;y>=67;y-=2) {
            int r=Math.min(3,1+(top-y)/3);
            int narrow=Math.max(0,r-2);
            plan.box(SPRUCE_LEAVES,x-r,y,z-narrow,x+r,y,z+narrow);
            plan.box(SPRUCE_LEAVES,x-narrow,y,z-r,x+narrow,y,z+r);
            if(r>1) plan.box(SPRUCE_LEAVES,x-1,y,z-1,x+1,y,z+1);
            for (int s : new int[]{-1,1}) {
                plan.set(WHITE_CARPET,x+s*r,y+1,z);
                plan.set(WHITE_CARPET,x,y+1,z+s*r);
            }
        }
        plan.box(SPRUCE_LOG,x,64,z,x,top-1,z);
        plan.box(SPRUCE_LEAVES,x,top,z,x,top+1,z);
        plan.set(SNOW_BLOCK,x,top+2,z);
    }
}

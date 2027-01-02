package ru.lastbahmut.maps;

import java.util.Random;

import ru.lastbahmut.maps.MapPlan.Tile;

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
        // Exactly one cuboid per chunk. Keep y=64 clear even under blizzard conditions.
        plan.box(SNOW_BLOCK,0,63,0,map.width()-1,63,map.length()-1);
        // Access tracks are drawn below major roads, bridge, platforms and floors.
        for (var site : map.sites()) {
            int advance = switch(site.kind()) {
                case "mill","hospital","quarry" -> 11;
                case "house","store","smith","bunker","tent","ruin" -> 9;
                case "farm","battery" -> 0;
                case "tower" -> 6;
                default -> -1;
            };
            if (advance<0) continue;
            int x=site.at().x(),z=site.at().z();
            int end=z+(site.rotation()==2?-advance:advance);
            if(Math.abs(end-map.point("bridge").z())<=map.riverRadius()+2) continue;
            int lane=x<(west+centre)/2?west:x>(east+centre)/2?east:centre;
            track(x,z,x,end);
            track(x,end,lane,end);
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
        int a=Math.min(x,endX)-1,b=Math.max(x,endX)+1;
        int c=Math.min(z,endZ)-1,d=Math.max(z,endZ)+1;
        plan.reserveRoute(a-1,c-1,b+1,d+1);
        plan.box(PACKED_MUD,a,63,c,b,63,d);
        for (int i=0;i<((b-a)+(d-c))/2;i++)
            plan.set(rng.nextBoolean()?COARSE_DIRT:ANDESITE,rng.nextInt(a,b+1),63,rng.nextInt(c,d+1));
    }

    void populate() {
        // Extra clearance for the deployable hostile battery and its crew.
        var gun=map.point("enemyBunker").offset(10,0,0);
        plan.reserve(gun.x(),gun.z(),8);
        trails.landmarks();
        streets();
        CityCourtyard.build(plan);
        milestones();
        // Escarpments frame the pass. Peaks come in staggered groups, leaving lateral
        // tracks and an open approach to the observation towers on both sides.
        for(int sign : new int[]{-1,1}) {
            for(int z=3450;z<=3980;z+=34) {
                int x=centre+sign*(52+rng.nextInt(26));
                ridge(x,z,16,12+rng.nextInt(9));
                ridge(x+sign*41,z+7,14,9+rng.nextInt(8));
                ridge(x+sign*86,z+20,19,10+rng.nextInt(9));
            }
            flank(sign);
        }
        for(int i=0;i<705;i++) {
            int z=rng.nextInt(22,map.length()-22);
            int r=rng.nextInt(6,14);
            ridge(rng.nextInt(26,map.width()-26),z,r,z>=3470 && z<3980 ? r+3 : rng.nextInt(2,5));
        }
        for(int i=0;i<map.terrain().fieldCount();i++) {
            int x=rng.nextInt(22,map.width()-22),z=rng.nextInt(24,map.length()-24);
            if (!plan.free(x,z,12)) continue;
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
        for(int z=map.spawn(true).z();z<map.spawn(false).z();z++) for(int sign:new int[]{-1,1}) {
            int x=centre+sign*4;
            if ((z+sign*3)%17<6 && plan.tileAt(x,63,z)==SNOW_BLOCK && plan.tileAt(x,64,z)==AIR)
                plan.set(z%3==0?PODZOL:COARSE_DIRT,x,63,z);
        }
    }

    private void battlefield() {
        // Separate seed keeps added dressing independent of the layout of pine groves.
        var battle=new Random(31*map.seed());
        for (String id:new String[]{"ruin","mill","coal","stronghold","outworks","city","cityForge",
                "passEast","gunWest","gunEast","lineEast","foundry"}) {
            var p=map.point(id);
            for (int attempt=0,placed=0;attempt<36 && placed<7;attempt++) {
                int x=p.x()+battle.nextInt(-47,48),z=p.z()+battle.nextInt(-46,47);
                if (!plan.free(x,z,4)) continue;
                plan.reserve(x,z,4);
                if(placed++==0) wreck(x,z);
                else {
                    plan.box(COARSE_DIRT,x-3,63,z-1,x+3,63,z+1);
                    plan.box(PODZOL,x-1,63,z-2,x+1,63,z+2);
                    plan.box(COBBLED_DEEPSLATE,x-1,63,z,x+1,63,z);
                    plan.set(COAL_BLOCK,x,63,z);
                    plan.set(BASALT_X,x+2,64,z+1);
                    plan.set(DEEPSLATE_SLAB,x-1,64,z-2);
                    plan.set(MUD_SLAB,x-2,64,z);
                }
            }
        }
        // A timber signal mast on alternating flanks gives distant infantry a bearing.
        for(int n=0;n<map.sectors();n++) {
            for(int j=0;j<20;j++) {
                int x=(n%2==0?west+83:east-83)+battle.nextInt(-45,46);
                int z=depth*n+battle.nextInt(50,depth-50);
                if(!plan.free(x,z,5)) continue;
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

    private void wreck(int x,int z) {
        plan.box(COARSE_DIRT,x-3,63,z-2,x+2,63,z+2);
        plan.box(BASALT_Z,x-1,64,z-2,x-1,64,z+2);
        plan.box(SPRUCE_BEAM_X,x-2,64,z,x+2,64,z);
        plan.box(DARK_OAK_PLANKS,x-1,65,z-2,x+1,65,z+1);
        plan.box(STRIPPED_BEAM_Z,x-1,66,z-2,x-1,66,z+1);
        plan.box(SPRUCE_BEAM_Z,x+1,64,z+2,x+1,64,z+4);
        plan.box(HAY_BLOCK,x-3,64,z-2,x-2,64,z-1);
        plan.set(WHITE_CARPET,x-3,65,z-2);
        plan.set(IRON_BLOCK,x+2,65,z);
        plan.set(POLISHED_BLACKSTONE_SLAB,x+2,66,z);
        plan.set(DEEPSLATE_BRICKS,x+2,65,z-1);
        plan.set(DEEPSLATE_BRICKS,x+2,65,z+1);
        plan.set(COBWEB,x,66,z-2);
    }

    private void flank(int sign) {
        int river=map.point("bridge").z();
        int a=sign<0 ? 1:map.width()-53, b=a+51;
        plan.reserveRoute(a,1,b,map.length()-2);
        // The channel is left completely flat right up to the arena perimeter.
        for(int z=2;z<map.length()-2;z++) {
            double taper=Math.clamp((Math.abs(z-river)-map.riverRadius()-6)/24.,0,1);
            if(taper<=0) continue;
            double fold=z*.063+sign*3.2;
            int height=(int)((6.3+4*Math.sin(fold)+2.4*Math.sin(fold*.63)+1.4*Math.sin(fold*3))*taper);
            if(height<=0) continue;
            int centre=a+22+(int)(9*Math.sin(fold*.58)+5*Math.sin(fold*2.35));
            int width=7+(int)(5*Math.cos(fold*.81)+2*Math.sin(fold*2.1));
            int r=Math.clamp(width+height/2,4,Math.min(centre-a,b-centre));
            for(int y=0;y<height;y++) {
                int span=(int)(r*Math.sqrt(1.-(double)y/height));
                int lean=(r-span)*sign/2;
                int x=centre+lean;
                boolean rock=y>=2 && y<height-2 && Math.sin(fold*1.6+y*.17)>.05;
                Tile type=rock ? y%5==1?COBBLED_DEEPSLATE:ANDESITE : SNOW_BLOCK;
                plan.box(type,x-span,64+y,z,x+span,64+y,z);
            }
        }
    }

    private void ridge(int x,int z,int radius,int height) {
        if(!plan.free(x,z,radius)) return;
        plan.reserve(x,z,radius);
        // Distort one horizontal profile per row. Nested spans always have support.
        double phase=(x+z*.37);
        double length=.70+.24*Math.cos(phase);
        for(int j=-radius;j<=radius;j++) {
            double v=(double)j/radius;
            double width=.78+.15*Math.sin(phase+v*5)+.07*Math.cos(phase*.57-v*9);
            double crest=1.-v*v/(length*length)+.08*Math.sin(phase+v*6);
            int levels=Math.min((int)Math.ceil(height*crest),height);
            if(levels<=0) continue;
            int bias=(int)(radius*.22*Math.sin(v*4+phase));
            for(int y=0;y<levels;y++) {
                double f=Math.sqrt(crest-(double)y/height);
                int span=(int)(radius*width*f);
                int lean=(int)((radius-span)*.27*Math.cos(phase));
                int left=x+Math.max(-radius,bias+lean-span),right=x+Math.min(radius,bias+lean+span);
                boolean rock=height>=6 && y<levels-2 && Math.cos(phase+v*5+y*.3)>.12;
                Tile layer=rock ? y%4==0 ? COBBLED_DEEPSLATE : ANDESITE : SNOW_BLOCK;
                plan.box(layer,left,64+y,z+j,right,64+y,z+j);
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
                if (!plan.free(x,z,3)) continue;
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

    private void streets() {
        // Bombed tenements flank the city square. They are shells with multiple exits
        // and no duplicate workstations, store inventories or simulated occupants.
        for(int x : new int[]{364,392,433,461,528,558,598,628}) {
            for(int z : new int[]{3033,3064,3112,3148,3193,3235,3273,3307,3334}) {
                if(rng.nextInt(4)==0) continue;
                if(!plan.free(x,z,8)) continue;
                plan.reserve(x,z,8);
                tenement(x,z);
            }
        }
        for (int x : new int[]{349,379,413,456,535,594,643,690}) for(int z : new int[]{529,577,622,669,716}) {
            if(rng.nextInt(3)==0) continue;
            if(!plan.free(x,z,7)) continue;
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
}

package ru.lastbahmut.maps;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.BattleMap.Site;
import ru.lastbahmut.maps.MapPlan.Tile;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** Replay the shipped map program, including overwrites spanning chunk boundaries. No game classes. */
final class WinterAccessTest {
    // Relative layers follow each column's natural surface. The flood compares
    // absolute heights, so a cliff at a layer boundary cannot disappear.
    private static final int LOW = -3, HIGH = 3;

    /** Sixteenths of a block. Only accept surfaces a walker can reach without jumping.
     * Keep the ice off the graph so it cannot hide a severed ford or a missing deck. */
    private static final class Field {
        private static final Tile[] PALETTE=Tile.values();
        final BattleMap map;
        final int width,size;
        final byte[][] blocks;
        final byte[] natural;
        final short[] floor,ceiling;
        final int[] queue,directions;

        Field(String profile) {
            assertTrue(PALETTE.length<=256,"Block index requires more than one byte");
            map=BattleMap.load(profile);
            width=map.width();
            size=width*map.length();
            blocks=new byte[HIGH-LOW+1][size];
            natural=new byte[size];
            floor=new short[size];
            ceiling=new short[size];
            queue=new int[size];
            directions=new int[]{-1,1,-width,width};
            for(int i=0;i<size;i++) {
                int feet=map.feet(i%width,i/width);
                natural[i]=(byte)feet;
                for(int y=LOW;y<=HIGH;y++)blocks[y-LOW][i]=(byte)(feet+y<64?DIRT:AIR).ordinal();
            }
            var plan=new MapPlan(map);
            for (var site : map.sites()) if (site.kind().equals("fort")) new Ramparts(plan,site).check();
            apply(plan.fills());
        }

        Tile tile(int y,int i) { return PALETTE[Byte.toUnsignedInt(blocks[y-natural[i]-LOW][i])]; }

        void apply(List<MapPlan.Fill> program) {
            for(var f:program)for(int z=f.z();z<f.z()+f.dz();z++)
                for(int i=z*width+f.x();i<z*width+f.x()+f.dx();i++) {
                    int y0=f.y()-natural[i];
                    for(int y=Math.max(LOW,y0);y<=HIGH && y<y0+f.dy();y++)
                        blocks[y-LOW][i]=(byte)f.tile().ordinal();
                }
        }

        private boolean open(Tile t) {
            return t==AIR || t==WHITE_BANNER || t==BLUE_BANNER || t==RED_BANNER;
        }

        void scan() {
            Arrays.fill(floor,(short)-1);
            // Boundaries are deliberately excluded. No path may escape to the next row or the void.
            for (int z=1; z<map.length()-1; z++) for (int x=1; x<width-1; x++) {
                int i=z*width+x;
                int bottom=natural[i]+LOW,top=natural[i]+HIGH;
                int y=natural[i]-1;
                while(y>=bottom && open(tile(y,i)))y--;
                if(y<bottom)continue;
                Tile soil=tile(y,i);
                if (soil==WATER || soil==PACKED_ICE || soil==BARRIER) continue;
                int height=16*(y+1)-(soil==MUD ? 2 : 0);
                y++;
                var surface=tile(y,i);
                if (surface!=AIR && surface.name().endsWith("_CARPET")) { height++; y++; }
                if (surface!=AIR && surface.name().endsWith("_SLAB")) { height+=8; y++; }
                if(surface.name().contains("_STAIRS_")) { height+=16; y++; }
                while(y<=top && open(tile(y,i)))y++;
                floor[i]=(short)height;
                ceiling[i]=(short)(y*16);
            }
        }

        int index(Point p) { return p.x()+p.z()*width; }

        boolean step(int a,int b,double body) {
            if (floor[b]<0 || Math.min(ceiling[a],ceiling[b])-Math.max(floor[a],floor[b]) < body*16)
                return false;
            int rise=Math.abs(floor[a]-floor[b]);
            if (rise<=9) return true; // 0.6-block automatic step, rounded down.
            if (rise>16) return false;
            int direction=floor[a]>floor[b]?a-b:b-a;
            int high=floor[a]>floor[b]?a:b;
            // Down into a quarry, or up out of it. The high side of the stair must face uphill.
            var stair=tile(floor[high]/16-1,high);
            int facing=direction==1?1:direction==-1?3:direction==width?2:0;
            return stair==STONE_STAIRS_NORTH.rotated(facing) || stair==WOOD_STAIRS_NORTH.rotated(facing)
                    || stair==SLATE_STAIRS_NORTH.rotated(facing);
        }

        boolean[] walk(Point start, double body) {
            boolean[] seen=new boolean[size];
            queue[0]=index(start);
            assertTrue(floor[queue[0]]>=0 && step(queue[0],queue[0],body),"Blocked spawn "+start);
            seen[queue[0]]=true;
            int tail=1;
            for (int k=0;k<tail;k++) {
                int a=queue[k];
                for (int d : directions) {
                    int b=a+d;
                    if (!seen[b] && step(a,b,body)) {
                        seen[b]=true;
                        queue[tail++]=b;
                    }
                }
            }
            return seen;
        }

        void visit(boolean[] seen, String label, Point p) {
            int i=index(p);
            assertTrue(seen[i],()->label+" unreachable at "+p+" ("+tile(natural[i]-1,i)+", "
                    +tile(natural[i],i)+", "+tile(natural[i]+1,i)+")");
        }

        boolean beside(boolean[] seen, int i) {
            for (int d : directions) if (seen[i+d]) return true;
            return false;
        }

        void road(Point a,Point b,int radius) {
            int dx=Integer.signum(b.x()-a.x()), dz=Integer.signum(b.z()-a.z());
            for (int n=0;n<=a.distance(b);n++) for (int lane=-radius;lane<=radius;lane++) {
                int x=a.x()+dx*n+dz*lane,z=a.z()+dz*n+dx*lane;
                int i=x+z*width;
                int expected=natural[i]*16;
                if (floor[i]<expected-2 || floor[i]>expected || ceiling[i]<expected+48
                        || n>0 && !step(i-dx-dz*width,i,3))
                    fail("Missing ground or wagon clearance at "+x+", "+z+" on "+a+" to "+b);
            }
        }

        void route(String id) {
            var path=map.route(id);
            for (int i=1;i<path.size();i++) road(path.get(i-1),path.get(i),2);
        }

        void checkBuildings(boolean[] seen,boolean intact) {
            for (Site s : map.sites()) {
                Point p=s.at();
                switch(s.kind()) {
                    case "bridge" -> {
                        int r=map.bridgeRadius();
                        for (int x=-r;x<=r;x++) for (int z=-r;z<=r;z++) {
                            int i=index(p.offset(x,0,z));
                            assertEquals(intact ? SPRUCE_PLANKS : AIR,tile(natural[i]-1,i),
                                    "Bridge deck at "+(p.x()+x)+"/"+(p.z()+z));
                            if (Math.abs(x)<r) assertEquals(intact,seen[i],s.id());
                        }
                    }
                    case "human","mob" -> {
                        assertEquals(LODESTONE,tile(p.y(),index(p)),s::id);
                        assertTrue(beside(seen,index(p)),s::id);
                    }
                    case "fort" -> {
                        for (int sign : new int[]{-1,1}) {
                            for (int z=31;z<=37;z++) visit(seen,s.id(),local(s,0,z*sign));
                            for (int x : new int[]{-40,-9,9,40}) {
                                visit(seen,s.id(),local(s,x,34*sign));
                                visit(seen,s.id()+" ladder",local(s,x-1,36*sign));
                            }
                            for (int x : new int[]{-35,-34,34,35})
                                visit(seen,s.id()+" stair",local(s,x,19*sign));
                        }
                        visit(seen,s.id(),local(s,7,0));
                        assertEquals(CARTOGRAPHY_TABLE,tile(p.y(),index(local(s,8,0))),s::id);
                    }
                    case "tower","bunker","house","store","smith","mill","hospital","tent" -> {
                        int d=switch(s.kind()) {
                            case "tower" -> 3;
                            case "tent" -> 4;
                            case "hospital" -> 7;
                            default -> 5;
                        };
                        for (int z=d-1;z<=d+2;z++) {
                            visit(seen,s.id(),local(s,0,z));
                            if (s.kind().equals("bunker") || s.kind().equals("tower"))
                                visit(seen,s.id(),local(s,0,-z));
                        }
                        if (d>=5) for (int x : new int[]{-1,1}) {
                            visit(seen,s.id(),local(s,x,d));
                            if (s.kind().equals("bunker")) visit(seen,s.id(),local(s,x,-d));
                        }
                        if (s.id().equals("enemyBunker")) {
                            visit(seen,"Enemy battery",p.offset(10,0,0));
                            visit(seen,"Enemy gunner",p.offset(10,0,2));
                            visit(seen,"Enemy gunner",p.offset(11,0,2));
                        }
                        if (!s.kind().equals("mill")) visit(seen,s.id(),p);
                        if (s.kind().equals("hospital")) beds(s,seen);
                    }
                    case "farm" -> {
                        for (int x=-11;x<=11;x++) visit(seen,s.id(),local(s,x,0));
                    }
                    case "quarry" -> {
                        visit(seen,s.id(),p);
                        assertEquals((p.y()-2)*16,floor[index(p)],s::id);
                    }
                    case "battery" -> visit(seen,s.id(),local(s,0,-4));
                    case "ruin" -> visit(seen,s.id(),local(s,0,2));
                    case "flag" -> {
                        assertEquals(WHITE_BANNER,tile(p.y(),index(p)),s::id);
                        visit(seen,s.id(),p);
                    }
                    case "spawn","junction","pad" -> visit(seen,s.id(),p);
                    default -> fail("No access check for site "+s);
                }
            }
        }

        void beds(Site s,boolean[] seen) {
            for(int x : new int[]{-5,5}) for(int z : new int[]{-4,0,4}) {
                int i=index(local(s,x,z)), j=index(local(s,x+Integer.signum(x),z));
                String dir=switch(j-i) {
                    case -1 -> "WEST";
                    case 1 -> "EAST";
                    default -> j>i?"SOUTH":"NORTH";
                };
                assertEquals("BED_FOOT_"+dir,tile(natural[i],i).name(),s::id);
                assertEquals("BED_HEAD_"+dir,tile(natural[j],j).name(),s::id);
                assertTrue(beside(seen,i),s+" bed "+x+"/"+z);
            }
        }

        void stations(boolean[] seen) {
            var working=new HashSet<String>();
            for(var stop : Workstations.all(map)) {
                int i=stop.x()+stop.z()*width;
                assertEquals(stop.tile(),tile(stop.y(),i),stop::toString);
                assertEquals(stop,Workstations.at(map,stop.x(),stop.y(),stop.z()),stop::toString);
                assertTrue(beside(seen,i),"No free cell beside "+stop);
                working.add(stop.id());
            }
            for(var s : map.sites()) switch(s.kind()) {
                case "flag","spawn","junction","bridge","human","mob","pad" -> { }
                default -> {
                    if (!s.id().equals("fort")) assertTrue(working.contains(s.id()),"No usable workstation in "+s);
                }
            }
        }
    }

    /** Query high blocks only inside the actual fort footprints. No second 5M-cell height map. */
    private record Ramparts(MapPlan plan,Site site) {
        Tile at(int x,int y,int z) {
            var p=local(site,x,z);
            return plan.tileAt(p.x(),p.y()+y,p.z());
        }

        void floor(int x,int h,int z) {
            Tile base=at(x,h-1,z);
            boolean supported=switch(base) {
                case STONE_BRICKS, DEEPSLATE_BRICKS, STRIPPED_BEAM_Z, STRIPPED_BEAM_X,
                        SPRUCE_PLANKS, POLISHED_DEEPSLATE, WEATHERED_COPPER, COPPER_GRATE,
                        COBBLESTONE, TUFF_BRICKS -> true;
                default -> false;
            };
            if (!supported || at(x,h,z)!=AIR || at(x,h+1,z)!=AIR)
                fail(site.id()+" blocked walk at "+local(site,x,z).offset(0,h,0)
                        +" floor="+base+" legs="+at(x,h,z)+" head="+at(x,h+1,z));
        }

        void check() {
            for (int side : new int[]{-1,1}) {
                // Both complete rectangular loops include the eight tower interiors and both gates.
                for (int lane=1;lane<=2;lane++) {
                    for (int z=-34+lane;z<=34-lane;z++) floor(side*(40-lane),7,z);
                    for (int x=-40+lane;x<=40-lane;x++) floor(x,7,side*(34-lane));
                }
                for (int sign : new int[]{-1,1}) {
                    flight(sign,side);
                    tower(9*sign,side,12);
                    tower(40*sign,side,11);
                }
                // The embrasure must clear a standing shot, the next merlon must stop one.
                assertNotEquals(AIR,at(40*side,7,0));
                assertEquals(AIR,at(40*side,8,0));
                assertNotEquals(AIR,at(40*side,8,2));
            }
        }

        void flight(int sx,int sz) {
            var stair=(sz>0?STONE_STAIRS_SOUTH:STONE_STAIRS_NORTH).rotated(site.rotation());
            for(int x=34;x<=35;x++) for (int n=0;n<7;n++) {
                int z=(20+n)*sz;
                assertEquals(stair,at(x*sx,n,z),site.id()+" uphill at "+local(site,x*sx,z));
                for (int dy=1;dy<=3;dy++) assertEquals(AIR,at(x*sx,n+dy,z),site::id);
            }
            for (int x=34;x<=39;x++) for (int z=27;z<=28;z++) floor(x*sx,7,z*sz);
        }

        void tower(int x,int sz,int roof) {
            int z=36*sz;
            var ladder=(sz>0?LADDER_NORTH:LADDER_SOUTH).rotated(site.rotation());
            for (int h=0;h<=roof;h++) {
                assertEquals(ladder,at(x-2,h,z),site.id()+" ladder at "+local(site,x-2,z));
                assertNotEquals(AIR,at(x-2,h,z+sz),site.id()+" missing backing");
            }
            for (int h : new int[]{7,roof+1}) {
                floor(x-1,h,z);
                floor(x-1,h,z-sz);
                if (h==7) {
                    floor(x-1,h,z-2*sz);
                    floor(x-1,h,z-3*sz);
                }
            }
            assertEquals(AIR,at(x-2,roof+1,z));
            assertEquals(AIR,at(x-2,roof+2,z));
        }
    }

    private static Point local(Site site,int x,int z) {
        return switch (site.rotation()) {
            case 0 -> site.at().offset(x,0,z);
            case 1 -> site.at().offset(-z,0,x);
            case 2 -> site.at().offset(-x,0,-z);
            default -> site.at().offset(z,0,-x);
        };
    }

    @Test void lateOverwritesCanReduceHeadroomOrSealAnEntrance() {
        var grid=new Field("blitz");
        var p=grid.map.spawn(true);
        var hall=grid.map.point("hospital");
        grid.apply(List.of(new MapPlan.Fill(WHITE_CARPET,p.x(),64,p.z(),1,1,1),
                new MapPlan.Fill(SPRUCE_PLANKS,p.x(),66,p.z(),1,1,1),
                new MapPlan.Fill(STONE_BRICKS,hall.x()-1,64,hall.z()-7,3,3,1)));
        grid.scan();
        int i=grid.index(p);
        assertTrue(grid.step(i,i+1,1.8));
        assertFalse(grid.step(i,i+1,1.99));
        assertFalse(grid.walk(p,1.8)[grid.index(hall)],"The walk cannot cross the sealed doorway");
    }

    @Test void bothArmiesReachEveryObjectiveEvenAfterLosingTheBridge() {
        var grid=new Field("long");
        var map=grid.map;
        assertEquals(1000,map.width());
        assertEquals(5000,map.length());
        assertEquals(30,map.flags().size());
        for (boolean intact : new boolean[]{true,false}) {
            if (!intact) grid.apply(MapPlan.bridge(map,false));
            grid.scan();
            if (intact) grid.route("main");
            grid.route("detour");
            // The skeleton is taller than players, villagers, zombies and pillagers.
            for (boolean human : new boolean[]{true,false}) {
                var seen=grid.walk(map.spawn(human),human ? 1.80 : 1.99);
                grid.checkBuildings(seen,intact);
                grid.stations(seen);
            }
        }
        grid.apply(MapPlan.bridge(map,true));
        grid.scan();
        grid.route("main");
        for (int z=250;z<map.length();z+=500)
            grid.road(new Point(138,64,z),new Point(862,64,z),1);
        for (int x : new int[]{140,860}) {
            int z=map.point("bridge").z();
            grid.road(new Point(x,64,250),new Point(x,64,z-18),1);
            grid.road(new Point(x,64,z+18),new Point(x,64,map.length()-250),1);
        }
    }
}

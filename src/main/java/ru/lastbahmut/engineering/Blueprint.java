package ru.lastbahmut.engineering;

import static ru.lastbahmut.maps.TerrainText.ru;

import java.util.List;
import java.util.Locale;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan.Tile;
import ru.lastbahmut.maps.SiteAccess;
import static ru.lastbahmut.maps.relief.Relief.DATUM;

/** Local footprint transformed to world coordinates once per projection. All timing is in campaign ticks. */
public record Blueprint(Kind kind, int x, int z, int forwardX, int forwardZ, int length, Grade grade) {
    public Blueprint(Kind kind,int x,int z,int forwardX,int forwardZ,int length) {
        this(kind,x,z,forwardX,forwardZ,length,null);
    }
    /** A compact cut/fill survey is saved with each accepted plan. */
    public record Grade(int minX,int minZ,int width,List<Integer> levels,int deck) {
        public Grade {
            levels=List.copyOf(levels);
            if(width<1 || width>11 || levels.isEmpty() || levels.size()%width!=0 || levels.size()>121
                    || minX<0 || minZ<0 || levels.stream().anyMatch(y->y<1 || y>300)
                    || deck!=java.util.Collections.max(levels))throw new IllegalArgumentException("grade");
        }
        int feet(int x,int z){
            if(x<minX || z<minZ || x>=minX+width || z>=minZ+levels.size()/width)return deck;
            return levels.get((z-minZ)*width+x-minX);
        }
    }
    public Blueprint at(BattleMap map){
        if(minX()<0 || minZ()<0 || maxX()>=map.width() || maxZ()>=map.length())return this;
        // The rear rank of a wall stands one block outside the structure's footprint.
        int left=minX(),right=maxX(),north=minZ(),south=maxZ();
        if(kind==Kind.WALL){
            left=Math.max(0,Math.min(left,x-forwardX));
            right=Math.min(map.width()-1,Math.max(right,x-forwardX));
            north=Math.max(0,Math.min(north,z-forwardZ));
            south=Math.min(map.length()-1,Math.max(south,z-forwardZ));
        }
        var levels=new java.util.ArrayList<Integer>();
        boolean flat=true;
        for(int v=north;v<=south;v++)for(int u=left;u<=right;u++){
            int y=map.feet(u,v);
            flat &= y==DATUM;
            levels.add(y);
        }
        // Avoid transmitting a redundant array of identical heights for every flat plot.
        Grade survey=flat?null:new Grade(left,north,right-left+1,levels,java.util.Collections.max(levels));
        return new Blueprint(kind,x,z,forwardX,forwardZ,length,survey);
    }
    /** Ground at the specified column. Rigid works stand on the highest point of their footprint. */
    public int feet(int u,int v){return grade==null?DATUM:grade.feet(u,v);}
    public int feet(){return grade==null?DATUM:terraced()?grade.deck:feet(x,z);}
    public boolean terraced(){return !kind.line() && kind!=Kind.WALL;}
    public String titleKey(){return "lastbahmut.01.plan."+kind.name().toLowerCase(Locale.ROOT);}
    public boolean steep(BattleMap map){
        if(minX()<0 || minZ()<0 || maxX()>=map.width() || maxZ()>=map.length())return true;
        int min=Integer.MAX_VALUE,max=Integer.MIN_VALUE;
        for(int u=minX();u<=maxX();u++)for(int v=minZ();v<=maxZ();v++){
            int y=map.feet(u,v);
            if(kind==Kind.WALL && !withinStep(map,u-forwardX,v-forwardZ,y))return true;
            min=Math.min(min,y);
            max=Math.max(max,y);
            if(max-min>(terraced() && kind!=Kind.GUN?1:2) || u>minX() && Math.abs(y-map.feet(u-1,v))>1
                    || v>minZ() && Math.abs(y-map.feet(u,v-1))>1)return true;
        }
        // The middle aisle is the only unobstructed loading position behind the gun.
        return terraced() && (!accessible(map,-1,max) || kind==Kind.STORE && !accessible(map,1,max));
    }
    private static boolean withinStep(BattleMap map,int u,int v,int height) {
        return u>=0 && v>=0 && u<map.width() && v<map.length() && Math.abs(map.feet(u,v)-height)<=1;
    }
    private boolean accessible(BattleMap map,int sign,int deck) {
        int u=x+sign*(kind.radius+1)*forwardX,v=z+sign*(kind.radius+1)*forwardZ;
        return withinStep(map,u,v,deck) && withinStep(map,u+sign*forwardX,v+sign*forwardZ,map.feet(u,v));
    }

    public Blueprint(Kind kind,int x,int z,int forwardX,int forwardZ) {
        this(kind,x,z,forwardX,forwardZ,0);
    }
    public enum Kind {
        TRENCH(ru("lastbahmut.01.plan.trench"),0,160,100,2),
        WALL(ru("lastbahmut.01.plan.wall"),4,240,200,3),
        BUNKER(ru("lastbahmut.01.plan.bunker"),30,800,600,3),
        GUN(ru("lastbahmut.01.plan.gun"),16,480,300,2),
        DITCH(ru("lastbahmut.01.plan.ditch"),4,400,240,2),
        ROOF(ru("lastbahmut.01.plan.roof"),0,200,180,2),
        FORT(ru("lastbahmut.01.plan.fort"),60,1800,1000,5),
        STORE(ru("lastbahmut.01.plan.store"),20,600,400,3);

        public boolean line() {return this==TRENCH || this==DITCH || this==ROOF;}
        public boolean cut() {return this==TRENCH || this==DITCH;}
        public int reinforced() {
            return switch(this) {
                case ROOF -> 3;
                case BUNKER -> 8;
                case FORT -> 20;
                case STORE -> 5;
                default -> 0;
            };
        }

        public final String title;
        public final int cost, duration, maxHealth, radius;
        Kind(String title,int cost,int duration,int maxHealth,int radius) {
            this.title=title;
            this.cost=cost;
            this.duration=duration;
            this.maxHealth=maxHealth;
            this.radius=radius;
        }
        public boolean canBuild(String kit) {
            return switch (this) {
                case TRENCH, WALL, DITCH, ROOF -> true;
                case BUNKER, FORT, STORE -> kit.equals("engineer");
                case GUN -> kit.equals("engineer") || kit.equals("sapper");
            };
        }
    }

    public enum Material {
        EMPTY, DIRT, PATH, CONCRETE, BRICK, CRACKED, STEEL, TIMBER, BARREL, LAMP, DARK,
        PLANK, LOG, SKIN, COPPER, LADDER, TILE, LANTERN,
        BAG, FIRE_STEP, BAGS_LOW, SHORE, SHORE_LIT, SHORE_POST, WALK, BEAM, TOP,
        PLATE, VENT, SILL, CRATE, DESK, SHELF, RADIO, SIGN, STRUT, ROOF_EDGE, RIDGE,
        WHEEL, TRAIL, BED, BREECH, TUBE, MUZZLE, SHIELD, SHELLS, JACK, CASE;
        /** Collision approximation in the sparse tile layer. Detailed shapes stay in the block registry. */
        public Tile tile(){
            return switch(this){
                case EMPTY,SHORE,SHORE_LIT,SHORE_POST,SIGN -> Tile.AIR;
                case LADDER -> Tile.LADDER_SOUTH;
                case DIRT -> Tile.DIRT;
                case PATH -> Tile.COARSE_DIRT;
                case PLANK,TIMBER,BEAM,WALK,TOP -> Tile.SPRUCE_PLANKS;
                case LANTERN -> Tile.LANTERN;
                case LAMP -> Tile.SEA_LANTERN;
                case BAGS_LOW,FIRE_STEP -> Tile.MUD_SLAB;
                case BAG -> Tile.PACKED_MUD;
                case BRICK -> Tile.STONE_BRICKS;
                case CRACKED -> Tile.CRACKED_STONE_BRICKS;
                case STEEL,PLATE -> Tile.IRON_BLOCK;
                default -> Tile.COBBLESTONE;
            };
        }
        public boolean custom() {return ordinal()>=BAG.ordinal();}
        public boolean passable() {
            return switch(this) {
                case EMPTY, LADDER, SHORE, SHORE_LIT, SHORE_POST, SIGN -> true;
                default -> false;
            };
        }
        public boolean footing() {
            return !passable() && switch(this) {
                case SHIELD, WHEEL, TUBE, MUZZLE, STRUT, LANTERN, RADIO, SHELLS, BREECH -> false;
                default -> true;
            };
        }
    }
    /** Quarter turns clockwise from south, the model's longitudinal +Z axis. */
    public record Cell(int x,int y,int z, Material tile,int turns) {
        public Cell with(Material next){return new Cell(x,y,z,next,turns);}
    }

    public Blueprint {
        if(length<0 || length>4)throw new IllegalArgumentException(ru("lastbahmut.01.plan.length"));
        if (kind==null || !((forwardX == 0 && (forwardZ == -1 || forwardZ == 1))
                || (forwardZ == 0 && (forwardX == -1 || forwardX == 1))))
            throw new IllegalArgumentException(ru("lastbahmut.01.plan.heading"));
    }
    public static Blueprint ahead(String type, int playerX,int playerZ, int dx, int dz) {
        Kind kind;
        try { kind=Kind.valueOf(type.toUpperCase(Locale.ROOT)); }
        catch(IllegalArgumentException ex) { throw new IllegalArgumentException(ru("lastbahmut.01.plan.unknown")); }
        int distance=switch(kind) {
            case BUNKER,FORT,STORE -> kind.radius+2;
            default -> 3;
        };
        return new Blueprint(kind,playerX+distance*dx,playerZ+distance*dz,dx,dz);
    }

    // The local side axis follows the line. Zero length preserves 0.2 field blueprints.
    public int size() {return length==0?4:length;}
    /** Side offset of the raised bay. Kept in one place for the map, world and floor planner. */
    public int firingSide() {return Math.min(2,size()-1)-size()/2;}
    public int depth() {return kind==Kind.DITCH || kind==Kind.ROOF?2:1;}
    private int edge(int forward,int side) {
        if(!kind.line())return forward!=0 && kind==Kind.WALL?0:kind.radius;
        return side>0?size()-size()/2-1:side<0?size()/2:forward>0?depth()-1:0;
    }
    public int minX() {return x-edge(-forwardX,-forwardZ);}
    public int maxX() {return x+edge(forwardX,forwardZ);}
    public int minZ() {return z-edge(-forwardZ,forwardX);}
    public int maxZ() {return z+edge(forwardZ,-forwardX);}
    public boolean covers(int u,int v) {return u>=minX() && u<=maxX() && v>=minZ() && v<=maxZ();}
    public Blueprint section(int index) {
        if(index<0 || index>=8 || (index>0 && kind!=Kind.TRENCH))
            throw new IllegalArgumentException(ru("lastbahmut.01.plan.limit"));
        return new Blueprint(kind,x+forwardZ*index*4,z-forwardX*index*4,forwardX,forwardZ);
    }


    public boolean intersects(Blueprint other) {
        return minX()<=other.maxX() && maxX()>=other.minX() && minZ()<=other.maxZ() && maxZ()>=other.minZ();
    }

    public boolean protects(BattleMap map) {
        if(minX()<=1 || minZ()<=1 || maxX()>=map.width()-2 || maxZ()>=map.length()-2) return true;
        if(steep(map) || Planner.blocksRoute(this,map))return true;
        for(int u=minX();u<=maxX();u++)for(int v=minZ();v<=maxZ();v++)
            if(SiteAccess.protectedCell(map,u,v))return true;
        for(var site:map.points().entrySet()) {
            if(map.landmark(site.getKey()))continue;
            int radius=site.getKey().startsWith("flag")?5:site.getKey().equals("bridge")
                    || site.getKey().endsWith("Hospital") || site.getKey().equals("hospital")?12:8;
            var at=site.getValue();
            if (at.x()>=minX()-radius && at.x()<=maxX()+radius &&
                    at.z()>=minZ()-radius && at.z()<=maxZ()+radius) return true;
        }
        // Keep both transport corridors open even if the primary crossing has been destroyed.
        for(String route: List.of("main","detour")) {
            var path=map.route(route);
            for (int i=1;i<path.size();i++) {
                var a=path.get(i-1);
                var b=path.get(i);
                if (Math.min(a.x(),b.x())<=maxX()+4 && Math.max(a.x(),b.x())>=minX()-4
                        && Math.min(a.z(),b.z())<=maxZ()+4 && Math.max(a.z(),b.z())>=minZ()-4) return true;
            }
        }
        return false;
    }

    /** 100%, 60%, 30% for the first three workers. Units are tenths of one worker-tick. */
    public static int labor(int workers,int engineers) {
        if(workers<0 || engineers<0 || engineers>workers) throw new IllegalArgumentException("Invalid workers");
        return (workers>0?10:0)+(workers>1?6:0)+(workers>2?3:0)+Math.min(3,engineers)*3;
    }

    Cell cell(int side,int y,int front, Material material,int rotation) {
        int base=forwardZ==1?0:forwardX==-1?1:forwardZ==-1?2:3;
        int u=x+front*forwardX+side*forwardZ, v=z+front*forwardZ-side*forwardX;
        return new Cell(u,(terraced()?feet():feet(u,v))+y,v,material,(base+rotation)&3);
    }

    /** Stable footprint across damage states. Coordinates are unique within each plan. */
    public List<Cell> cells(int health) {return FieldLayout.cells(this,health);}
}

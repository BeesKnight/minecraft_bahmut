package ru.lastbahmut.engineering;

import java.util.List;
import java.util.Locale;
import ru.lastbahmut.maps.BattleMap;

/** Local footprint transformed to world coordinates once per projection. All timing is in campaign ticks. */
public record Blueprint(Kind kind, int x, int z, int forwardX, int forwardZ, int length) {
    public Blueprint(Kind kind,int x,int z,int forwardX,int forwardZ) {
        this(kind,x,z,forwardX,forwardZ,0);
    }
    public enum Kind {
        TRENCH("Окоп",0,160,100,2),
        WALL("Бруствер",4,240,200,3),
        BUNKER("Бункер",30,800,600,3),
        GUN("Орудие",16,480,300,2),
        DITCH("Траншея",4,400,240,2),
        ROOF("Перекрытие",0,200,180,2),
        FORT("Большой бункер",60,1800,1000,5),
        STORE("Полевой склад",20,600,400,3);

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
        if(length<0 || length>4)throw new IllegalArgumentException("Секция длиной до четырёх блоков.");
        if (kind==null || !((forwardX == 0 && (forwardZ == -1 || forwardZ == 1))
                || (forwardZ == 0 && (forwardX == -1 || forwardX == 1))))
            throw new IllegalArgumentException("Неверное направление чертежа.");
    }
    public static Blueprint ahead(String type, int playerX,int playerZ, int dx, int dz) {
        Kind kind;
        try { kind=Kind.valueOf(type.toUpperCase(Locale.ROOT)); }
        catch(IllegalArgumentException ex) { throw new IllegalArgumentException("Неизвестный тип сооружения."); }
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
            throw new IllegalArgumentException("Линия окопов содержит от 1 до 8 секций.");
        return new Blueprint(kind,x+forwardZ*index*4,z-forwardX*index*4,forwardX,forwardZ);
    }


    public boolean intersects(Blueprint other) {
        return minX()<=other.maxX() && maxX()>=other.minX() && minZ()<=other.maxZ() && maxZ()>=other.minZ();
    }

    public boolean protects(BattleMap map) {
        if(minX()<=1 || minZ()<=1 || maxX()>=map.width()-2 || maxZ()>=map.length()-2) return true;
        for(var site:map.points().entrySet()) {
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
        return new Cell(x+front*forwardX+side*forwardZ,64+y,z+front*forwardZ-side*forwardX,material,(base+rotation)&3);
    }

    /** Stable footprint across damage states. Coordinates are unique within each plan. */
    public List<Cell> cells(int health) {return FieldLayout.cells(this,health);}
}

package ru.lastbahmut.engineering;

import java.util.ArrayList;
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

    public enum Material { EMPTY, BAG, CONCRETE, BRICK, CRACKED, STEEL, TIMBER, BARREL, LAMP }
    public record Cell(int x,int y,int z, Material tile) {}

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
            int radius=site.getKey().startsWith("flag")?5:site.getKey().equals("bridge")?12:8;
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

    private Cell cell(int side,int y,int front, Material material) {
        return new Cell(x+front*forwardX+side*forwardZ,64+y,z+front*forwardZ-side*forwardX,material);
    }

    /** Each cell occurs once. A hit can change only cells owned by the blueprint. */
    public List<Cell> cells(int health) {
        int ratio=health*100/kind.maxHealth;
        var cells=new ArrayList<Cell>();
        switch(kind) {
            case TRENCH -> {
                for(int s=-size()/2;s<size()-size()/2;s++) {
                    cells.add(cell(s,-1,0,ratio<=0?Material.BAG:Material.EMPTY));
                    if(length>0 || s==-1 || s==0) cells.add(cell(s,-2,0,ratio<=0?Material.BAG:Material.EMPTY));
                }
            }
            case WALL -> {
                for(int s=-3;s<=3;s++) {
                    cells.add(cell(s,0,0,ratio<=0?Material.EMPTY:Material.BAG));
                    if(Math.abs(s)!=2) cells.add(cell(s,1,0,ratio<=50?Material.EMPTY:Material.BAG));
                }
            }
            case DITCH, ROOF -> {
                for(int s=-size()/2;s<size()-size()/2;s++) for(int f=0;f<2;f++) {
                    if(kind==Kind.ROOF) {
                        cells.add(cell(s,1,f,ratio>0?Material.TIMBER:Material.EMPTY));
                    } else {
                        cells.add(cell(s,-1,f,ratio>0?Material.EMPTY:Material.BAG));
                        cells.add(cell(s,-2,f,ratio>0?Material.EMPTY:Material.BAG));
                        if(f==1)cells.add(cell(s,0,f,ratio>0?Material.BAG:Material.EMPTY));
                    }
                }
            }
            case BUNKER, FORT, STORE -> {
                int r=kind.radius;
                boolean store=kind==Kind.STORE;
                for(int s=-r;s<=r;s++) for(int f=-r;f<=r;f++) {
                    if(Math.abs(s)==r || Math.abs(f)==r) {
                        for(int h=0;h<3;h++) {
                            boolean door=(f==-r || store && f==r) && Math.abs(s)<=1 && h<2;
                            boolean port=!store && h==1 && ((f==r && Math.abs(s)<=1) || (Math.abs(s)==r && f==0)
                                    || kind==Kind.FORT && (f==r && Math.abs(s)==3 || Math.abs(s)==r && Math.abs(f)==3));
                            if(door || port) continue;
                            Material wall=ratio<=75?Material.CRACKED:store?Material.TIMBER:h==0?Material.BRICK:Material.CONCRETE;
                            if(ratio<=0)wall=kind==Kind.FORT && h==0 && (s+f)%3==0?Material.BAG:Material.EMPTY;
                            else if(ratio<=25 && f==r && Math.abs(s)<=1)wall=Material.EMPTY;
                            cells.add(cell(s,h,f,wall));
                        }
                    } else if(store && Math.abs(s)==2)cells.add(cell(s,0,f,ratio>0?Material.BARREL:Material.EMPTY));
                    Material roof=s==0 && f==0?Material.LAMP:store?Material.TIMBER:Material.BRICK;
                    if(ratio<=0 || (ratio<=50 && s>0)) roof=Material.EMPTY;
                    cells.add(cell(s,3,f,roof));
                }
            }
            case GUN -> {
                for (int s=-1;s<=1;s++) {
                    cells.add(cell(s,0,0,ratio<=0?Material.EMPTY:s==0?Material.TIMBER:Material.STEEL));
                    cells.add(cell(0,1,s,ratio<=0?Material.EMPTY:Material.BARREL));
                }
                cells.add(cell(0,0,-1,ratio<=0?Material.EMPTY:Material.TIMBER));
                cells.add(cell(0,1,2,ratio<=0?Material.EMPTY:Material.BARREL));
            }
        }
        return List.copyOf(cells);
    }
}

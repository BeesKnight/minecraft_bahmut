package ru.lastbahmut.engineering;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.engineering.Blueprint.Cell;
import ru.lastbahmut.engineering.Blueprint.Material;

import static ru.lastbahmut.engineering.Blueprint.Kind.*;
import static ru.lastbahmut.engineering.Blueprint.Material.*;

/** Local coordinates: s runs along the firing line, f toward the enemy, y above grade. */
final class FieldLayout {
    private final Blueprint plan;
    private final int percent;
    private final List<Cell> out = new ArrayList<>();

    private FieldLayout(Blueprint plan,int hp) {
        this.plan=plan;
        percent=hp<=0?0:Math.max(1,100*hp/plan.kind().maxHealth);
    }

    static List<Cell> cells(Blueprint b,int hp) {
        FieldLayout l=new FieldLayout(b,hp);
        // Lift the entire battery or building to one level. Every raised tile has a real support.
        if(b.terraced() && b.grade()!=null)for(int z=b.minZ();z<=b.maxZ();z++)for(int x=b.minX();x<=b.maxX();x++){
            int from=b.feet(x,z)-(b.kind()==GUN?0:1);
            int to=b.feet()-(b.kind()==GUN?0:1);
            for(int y=from;y<to;y++) {
                Material support=hp>0?BRICK:y<b.feet(x,z)?DIRT:EMPTY;
                l.out.add(new Cell(x,y,z,support,0));
            }
        }
        switch(b.kind()) {
            case TRENCH, DITCH -> l.cut();
            case ROOF -> l.roof();
            case WALL -> l.wall();
            case BUNKER, FORT, STORE -> l.house();
            case GUN -> l.battery();
        }
        return List.copyOf(l.out);
    }

    private void put(int s,int y,int f,Material material) {put(s,y,f,material,0);}
    private void put(int s,int y,int f,Material material,int rotation) {
        Cell cell=plan.cell(s,y,f,material,rotation);
        if(percent==0) {
            // Ruins refill excavated soil only. No floating plinth or rubble over the low side.
            int ground=plan.feet(cell.x(),cell.z());
            cell=cell.with(cell.y()<ground?DIRT:
                    plan.kind()==FORT && cell.y()==ground && y==0 && (s+f)%3==0?BAG:EMPTY);
        }
        out.add(cell);
    }

    private int level(int s,int f) {
        return plan.feet(plan.x()+f*plan.forwardX()+s*plan.forwardZ(),
                plan.z()+f*plan.forwardZ()-s*plan.forwardX());
    }

    private void cut() {
        for(int i=0;i<plan.size();i++) {
            int s=i-plan.size()/2;
            if(plan.kind()==TRENCH && plan.length()==0) {
                // Short cuts already saved before map planning had shallow end steps.
                put(s,-1,0,EMPTY);
                if(s==-1 || s==0)put(s,-2,0,EMPTY);
                continue;
            }
            for(int f=0;f<plan.depth();f++) {
                int turn=f*2;
                boolean firing=s==plan.firingSide() && f==0;
                boolean exit=f==0 && i==0 && !firing;
                put(s,-3,f,WALK,turn);
                put(s,-2,f,firing?FIRE_STEP:exit?LADDER:i%2==0?SHORE_POST:SHORE,firing?0:turn);
                // Keep the firing lip below the eye of a defender standing on the raised step.
                int rise=f==1 && s==plan.firingSide()?level(s,1)-level(s,0):0;
                put(s,-1,f,rise>0?BAGS_LOW:exit?LADDER:firing?EMPTY:i==1 && f==plan.depth()-1?SHORE_LIT:
                        i%2==0?SHORE_POST:SHORE,turn);
                if(f==1) {
                    boolean low=percent<=50 || s==plan.firingSide() && rise==0;
                    put(s,0,f,rise>0?EMPTY:low?BAGS_LOW:BAG,i%2*2);
                }
            }
        }
    }

    private void roof() {
        for(int i=0;i<plan.size();i++) for(int f=0;f<2;f++) {
            int s=i-plan.size()/2;
            int beam=1+Math.max(level(s,0),level(s,1))-level(s,f);
            put(s,beam,f,percent<=50 && i%2==1?EMPTY:i%3==0?BEAM:TOP,2*f);
            if(f==1)put(s,beam+1,f,percent>50?BAGS_LOW:EMPTY);
        }
    }

    private void wall() {
        for(int s=-3;s<=3;s++) {
            // The defenders stand a column behind the wall, sometimes one step above or below it.
            int rear=level(s,-1)-level(s,0);
            boolean slit=Math.abs(s)==2;
            if(rear>0)put(s,0,0,BAG,Math.abs(s)%2*2);
            int base=rear>0?1:0;
            put(s,base,0,rear<0 && (slit || percent<=50)?BAGS_LOW:BAG,Math.abs(s)%2*2);
            put(s,base+1,0,slit || rear<0 || percent<=50?EMPTY:Math.abs(s)==3?BAG:BAGS_LOW);
        }
    }

    private void house() {
        int r=plan.kind().radius;
        boolean store=plan.kind()==STORE,fort=plan.kind()==FORT;
        for(int f=-r;f<=r;f++) for(int s=-r;s<=r;s++) {
            boolean front=f==r, rear=f==-r, side=Math.abs(s)==r, corner=side && (front || rear);
            int face=front?0:rear?2:s<0?1:3;
            boolean door=(rear || store && front) && Math.abs(s)<=1;
            boolean port=!store && (front && (Math.abs(s)<=1 || fort && Math.abs(s)==3)
                    || side && (f==0 || fort && Math.abs(f)==3));
            boolean edge=front || rear || side;
            put(s,-1,f,store?TIMBER:edge?DARK:Math.abs(s)<=1?TILE:PLANK);
            if(edge) {
                for(int h=0;h<3;h++) {
                    if(door && h<2 || port && h==1)continue;
                    Material m;
                    if(corner) m=store?LOG:DARK;
                    else if(door)m=store?STRUT:SIGN;
                    else if(store)m=Math.abs(s)==2 && !side || side && f==0?LOG:
                            side && h==1 && Math.abs(f)==1?VENT:TIMBER;
                    else if(port && h==0)m=SILL;
                    else if(port)m=PLATE;
                    else if(h==0)m=BRICK;
                    else if(h==1 && rear && Math.abs(s)==r-1)m=VENT;
                    else if(Math.abs(s)==2 && !side || side && Math.abs(f)==2)m=PLATE;
                    else m=h==2?SKIN:CONCRETE;
                    if(percent<=75 && ((s+f+h)&2)==0)m=CRACKED;
                    if(percent<=25 && front && Math.abs(s)<=1)m=EMPTY;
                    put(s,h,f,m,face);
                }
            } else if(store) {
                if(Math.abs(s)==r-1) {
                    put(s,0,f,Math.abs(f)==1?CASE:CRATE);
                    if(f%2==0)put(s,1,f,f==0?SHELF:CRATE,s<0?3:1);
                }
            } else if(s==-r+1 && f==-r+1) {
                put(s,0,f,DESK,3);
                put(s,1,f,RADIO,3);
            } else if(s==r-1 && f==-r+1 || s==1-r && f==r-1) {
                put(s,0,f,CRATE);
                if(fort)put(s,1,f,SHELLS);
            } else if(fort && s==r-1 && f==-2) {
                put(s,0,f,CASE);
                put(s,1,f,SHELF,1);
            }
            boolean gone=percent<=50 && s>0;
            boolean lamp=f==0 && s==0 || fort && Math.abs(s)==3 && Math.abs(f)==3;
            put(s,3,f,gone?EMPTY:lamp?LAMP:edge?store?LOG:DARK:store?TIMBER:TILE,face);
            if(store) {
                put(s,4,f,gone?EMPTY:Math.abs(s)==r?ROOF_EDGE:s==0?RIDGE:TOP,s<0?1:3);
            } else if(edge) {
                boolean low=rear && Math.abs(s)<=1 || side && f==0;
                put(s,4,f,gone?EMPTY:corner?PLATE:low?BAGS_LOW:BAG,face);
            } else if(s==r-1 && f==-r+1) {
                put(s,4,f,gone?EMPTY:VENT,3);
            }
        }
    }

    private void battery() {
        // A 5 × 5 carriage. Keep the centre above the breech clear for shell launch.
        for(int sign:new int[]{-1,1}) {
            put(sign,0,-2,JACK,sign==1?0:2);
            put(sign,0,-1,TRAIL);
            put(sign,0,0,WHEEL,sign==1?0:2);
            put(sign,1,0,SHIELD);
            put(sign*2,0,1,BAGS_LOW);
            put(sign*2,0,2,BAG);
        }
        put(-2,0,-2,CASE);
        put(-2,1,-2,SHELLS);
        put(0,0,0,BED);
        put(0,0,-1,TRAIL);
        put(0,1,-1,BREECH);
        put(0,1,0,TUBE);
        put(0,1,1,TUBE);
        put(0,1,2,MUZZLE);
    }
}

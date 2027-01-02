package ru.lastbahmut.simulation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;
import ru.lastbahmut.military.CommandPlan.Post;
import ru.lastbahmut.siege.FixedFort;
import ru.lastbahmut.maps.TerrainText;

/** Assign actual floor cells, in order of tactical need. A slot is shared by all squads at this work. */
final class Garrison {
    private record Fort(int x,int z,int dx,int dz,int wing,int depth,int capacity,boolean cut,boolean wall) {
        int u(int side,int front) {return x+dz*side+dx*front;}
        int v(int side,int front) {return z-dx*side+dz*front;}
    }
    private record Place(int x,int z,int side,int front,boolean port,boolean door) {}

    private final Navigation nav;
    private final BattleMap map;
    private long previous;
    private int revision=-1;

    Garrison(Navigation nav,BattleMap map) {this.nav=nav;this.map=map;}

    private Fort fort(Squad s) {
        int x=(int)s.x,z=(int)s.z;
        var grid=nav.terrain();
        for (var entry:grid.works().entrySet()) {
            var b=entry.getKey();
            if (!b.covers(x,z) || entry.getValue()<=0 || !nav.complete(b)) continue;
            boolean cut=b.kind().cut(),wall=b.kind()==Blueprint.Kind.WALL;
            int capacity=switch(b.kind()) {
                case BUNKER -> 4;
                case FORT -> 16;
                case WALL -> 7;
                case TRENCH,DITCH -> b.size();
                default -> 0;
            };
            if (capacity>0) return new Fort(b.x(),b.z(),b.forwardX(),b.forwardZ(),cut?b.size()/2:b.kind().radius,
                    b.kind().radius,capacity,cut,wall);
        }
        String id=FixedFort.nearest(map,s.x,s.z);
        if (id==null || !grid.standing(id)) return null;
        var at=map.point(id);
        return new Fort(at.x(),at.z(),0,id.equals("bunker")?1:-1,6,5,16,false,false);
    }

    /** Cheap check on ordinary ticks. Re-evaluate only after orders, casualties, a rebuild or a blocked slot. */
    void update(Army army) {
        var grid=nav.terrain();
        long signature=1;
        boolean changed=false;
        for(var s:army.squads()) if (s.human && !s.guard() && s.pinned()) {
            if (s.plan!=null && !s.plan.assigned) changed=true;
            signature=signature*31+s.id;
            signature=signature*31+s.members.size();
            signature=signature*31+(int)s.x;
            signature=signature*31+(int)s.z;
            for(long id:s.members) {
                var f=army.fighter(id);
                // Only an empty or refilled quiver changes the assignment, never an ordinary shot.
                if(f.archer() && f.arrows==0)signature=signature*31+id;
                var old=f.post;
                if(grid.tick()%20==0 && old!=null && !nav.free(old.x()+.5,old.z()+.5)) changed=true;
            }
        }
        if (!changed && previous==signature && revision==nav.workVersion()) return;
        previous=signature;
        revision=nav.workVersion();
        Map<Fort,Integer> filled=new HashMap<>();
        Map<Fort,List<Place>> posts=new HashMap<>();
        Set<Integer> taken=new HashSet<>();
        for (var s:army.squads()) {
            if (!s.human || s.guard()) continue;
            for (long id:s.members) army.fighter(id).post=null;
            if (!s.pinned() || s.action.equals("shelter")) continue;
            Fort b=fort(s);
            if (b==null) continue;
            s.plan();
            List<Place> seats=posts.computeIfAbsent(b,this::seats);
            var team=new ArrayList<Fighter>();
            for (long id:s.members) team.add(army.fighter(id));
            // Allocate one of each specialty before giving extra slots to duplicate roles.
            var roles=new HashSet<String>();
            var first=new HashSet<Long>();
            for (var f:team) if (roles.add(job(f))) first.add(f.id);
            team.sort(Comparator.comparingInt(f->(first.contains(f.id)?0:10)+switch(job(f)) {
                case "Бойница" -> 0;
                case "Вход" -> 1;
                case "Медик" -> 2;
                case "Ремонт" -> 3;
                default -> 4;
            }));
            int count=filled.getOrDefault(b,0);
            for (var f:team) {
                String role=job(f);
                Place best=null;
                int score=Integer.MIN_VALUE;
                if (count<b.capacity) for (var place:seats) {
                    if (taken.contains(key(place.x,place.z))) continue;
                    int rating=score(place,role);
                    if (rating>score) {score=rating;best=place;}
                }
                if (best==null) {
                    // The rear corridor remains open to the next relief. Excess personnel screen the perimeter.
                    best=perimeter(b,taken);
                    role=TerrainText.ru("lastbahmut.01.plan.patrol");
                } else {
                    if (count>=12) role="Резерв";
                    else if (role.equals("Бойница") && !best.port) role="Стрелок";
                    else if (role.equals("Вход") && !best.door) role="Щит";
                    if (b.cut || b.wall) role=f.archer()?"Стрелок":"Укрытие";
                    count++;
                }
                if (best==null) continue;
                taken.add(key(best.x,best.z));
                f.post=new Post(f.id,role,best.x,best.z);
                f.postY=(int)nav.floor(best.x+.5,best.z+.5);
                f.dutyX=b.x;f.dutyZ=b.z;
            }
            filled.put(b,count);
        }
    }

    private int key(int x,int z) { return x+z*map.width(); }

    private static String job(Fighter f) {
        if(f.archer() && f.arrows>0) return "Бойница";
        if(f.heavy()) return "Вход";
        if("medic".equals(f.duty)) return "Медик";
        if("engineer".equals(f.duty)) return "Ремонт";
        return "Прикрытие";
    }

    private int score(Place p,String role) {
        int side=Math.abs(p.side);
        return switch(role) {
            case "Бойница" -> (p.port?1000:0)+10*p.front-side;
            case "Вход" -> (p.door?1000:0)-5*Math.abs(side-1)-p.front;
            case "Медик" -> (p.door||p.port?-100:0)-p.front*4-2*Math.abs(side-2);
            case "Ремонт" -> (p.door||p.port?-100:0)-p.front*3+p.side;
            default -> (p.side==0?-15:0)+side*2-Math.abs(p.front);
        };
    }

    /** A port is a line of fire through an actual obstruction at feet level. A breach is a doorway. */
    private List<Place> seats(Fort b) {
        List<Place> result=new ArrayList<>();
        int first=b.cut?0:b.wall?-1:1-b.depth;
        int last=b.wall||b.cut?first:b.depth-1;
        int width=b.wall||b.cut?b.wing:b.wing-1;
        for (int front=first;front<=last;front++) for (int side=-width;side<=width;side++) {
            if(b.cut && side>=b.capacity-b.wing) continue;
            int x=b.u(side,front),z=b.v(side,front);
            if(!nav.free(x+.5,z+.5))continue;
            boolean port=false, door=false;
            if (b.cut) port=nav.floor(x+.5,z+.5)<map.feet(x,z);
            else if (b.wall || Math.abs(front)==last || Math.abs(side)==width) {
                int dx=b.dx,dz=b.dz;
                if(!b.wall && front==-last) { dx=-dx;dz=-dz; }
                else if(!b.wall && Math.abs(side)==width) { dx=b.dz*Integer.signum(side);dz=-b.dx*Integer.signum(side); }
                door=!b.wall && nav.clear(x+.5,z+.5,x+.5+dx,z+.5+dz);
                port=!door && nav.visible(x+.5,z+.5,x+.5+dx*3,z+.5+dz*3);
            }
            result.add(new Place(x,z,side,front,port,door));
        }
        return result;
    }

    private Place perimeter(Fort b,Set<Integer> taken) {
        for(int ring=1;ring<=5;ring++) for(int front=-b.depth;front<=b.depth;front++)
            for (int sign=-1;sign<=1;sign+=2) {
                int side=sign*(b.wing+ring);
                int x=b.u(side,front),z=b.v(side,front);
                if (!taken.contains(key(x,z)) && nav.free(x+.5,z+.5))
                    return new Place(x,z,side,front,false,false);
            }
        return null;
    }
}

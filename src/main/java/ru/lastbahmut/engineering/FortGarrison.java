package ru.lastbahmut.engineering;

import static ru.lastbahmut.maps.TerrainText.ru;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The caller supplies allied defenders and participating players only. A reserved post is not an arrival. */
public final class FortGarrison {
    public record Guard(long fighter,long squad,int dutyX,int dutyZ,int postX,int postZ,
                        String role,double x,double z) {
        boolean arrived() {
            return !role.equals(ru("lastbahmut.01.plan.patrol")) && Math.hypot(postX+.5-x,postZ+.5-z)<=1.5;
        }
    }
    public record Ally(String name,double x,double y,double z) {}
    private record Centre(int x,int z) {}
    private final Map<Centre,List<Guard>> posts=new HashMap<>();
    private final List<Ally> players;

    public FortGarrison(List<Guard> guards,List<Ally> players) {
        this.players=List.copyOf(players);
        for(var g:guards)if(g.arrived())
            posts.computeIfAbsent(new Centre(g.dutyX,g.dutyZ),key->new ArrayList<>()).add(g);
    }

    /** Walls are occupied on the protected side. The outer wall, roof and second row
     * of sandbags on a trench are not occupied floor cells. */
    private static boolean inside(Blueprint b,int x,int z) {
        int front=(x-b.x())*b.forwardX()+(z-b.z())*b.forwardZ();
        return switch(b.kind()) {
            case TRENCH,DITCH -> front==0 && b.covers(x,z);
            case WALL -> front==-1 && b.covers(x+b.forwardX(),z+b.forwardZ());
            case BUNKER,FORT -> Math.abs(x-b.x())<b.kind().radius && Math.abs(z-b.z())<b.kind().radius;
            default -> false;
        };
    }

    public String describe(Blueprint b) {
        if(!b.kind().cut() && b.kind()!=Blueprint.Kind.WALL && b.kind()!=Blueprint.Kind.BUNKER
                && b.kind()!=Blueprint.Kind.FORT)return "";
        var counts=new TreeMap<Long,Integer>();
        for(var g:posts.getOrDefault(new Centre(b.x(),b.z()),List.of()))
            if(inside(b,g.postX,g.postZ) && inside(b,(int)Math.floor(g.x),(int)Math.floor(g.z)))
                counts.merge(g.squad,1,Integer::sum);
        var names=new ArrayList<String>();
        counts.forEach((squad,count)->names.add(ru("lastbahmut.01.plan.squad",squad,count)));
        for(var p:players) {
            int y=b.terraced()?b.feet():b.feet((int)Math.floor(p.x),(int)Math.floor(p.z));
            boolean floor=b.kind().cut()?p.y>=y-2.1 && p.y<y-.5:Math.abs(p.y-y)<.5;
            if(floor && inside(b,(int)Math.floor(p.x),(int)Math.floor(p.z)))names.add(p.name);
        }
        if(names.isEmpty())return ru("lastbahmut.01.plan.empty_post");
        String visible=String.join(" · ",names.subList(0,Math.min(3,names.size())));
        return names.size()<=3?visible:ru("lastbahmut.01.plan.extra",visible,names.size()-3);
    }
}

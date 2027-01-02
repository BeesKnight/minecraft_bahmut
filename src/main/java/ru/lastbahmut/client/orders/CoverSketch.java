package ru.lastbahmut.client.orders;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import ru.lastbahmut.client.cartography.MapSurvey;
import ru.lastbahmut.client.orders.FormationSketch.Dot;
import ru.lastbahmut.engineering.Planner.Plot;

/**
 * Top-down preview relative to the aim point. Restrict candidates to surveyed ground beside
 * known structures. Navigation, visibility and occupied posts are resolved only on the server.
 */
public record CoverSketch(Set<Dot> walls,List<Dot> places) {
    private static final CoverSketch EMPTY=new CoverSketch(Set.of(),List.of());

    public static CoverSketch around(int x,int feet,int z,MapSurvey survey,List<Plot> plots) {
        if(feet==0 || survey==null)return EMPTY;
        var walls=new HashSet<Dot>();
        var blocked=new HashSet<Dot>();
        for(var plot:plots) {
            var plan=plot.plan();
            if(!plot.ready() || plot.health()<=0 || plan.minX()>x+7 || plan.maxX()<x-7
                    || plan.minZ()>z+7 || plan.maxZ()<z-7)continue;
            for(var cell:plan.cells(plot.health())) {
                if(cell.tile().passable() || cell.y()<feet || cell.y()>feet+1)continue;
                var point=new Dot(cell.x()-x,cell.z()-z);
                if(Math.abs(point.x())>7 || Math.abs(point.y())>7)continue;
                blocked.add(point);
                if(cell.y()==feet+1)walls.add(point);
            }
        }
        if(walls.isEmpty())return EMPTY;
        var places=new ArrayList<Dot>();
        for(int dz=-6;dz<=6;dz++)for(int dx=-6;dx<=6;dx++) {
            var point=new Dot(dx,dz);
            if(blocked.contains(point))continue;
            var ground=survey.at(x+dx,z+dz,0);
            if(ground==null || ground.y()!=feet)continue;
            switch(ground.feature()) {
                case BLOCKED,WORK,IMPASSABLE,DAMAGED -> {continue;}
            }
            if(walls.contains(new Dot(dx-1,dz)) || walls.contains(new Dot(dx+1,dz))
                    || walls.contains(new Dot(dx,dz-1)) || walls.contains(new Dot(dx,dz+1)))places.add(point);
        }
        places.sort(Comparator.comparingInt(p->p.x()*p.x()+p.y()*p.y()));
        return new CoverSketch(Set.copyOf(walls),List.copyOf(places));
    }
}

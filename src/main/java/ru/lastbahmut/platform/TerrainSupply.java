package ru.lastbahmut.platform;

import java.util.ArrayDeque;
import java.util.BitSet;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.simulation.Navigation;

/** Recheck only disrupted road connections. The campaign owns the graph and its saved prohibitions. */
final class TerrainSupply {
    private static final int APPROACH=12, CORRIDOR=32;
    private static final Routing.Profile WAGON=Routing.Profile.wagon(.3,.15);

    private record Link(int first,int second,Point a,Point b) implements Routing.Conditions {
        @Override public boolean allows(int x,int y,int z) {
            return x>=Math.min(a.x(),b.x())-CORRIDOR && x<=Math.max(a.x(),b.x())+CORRIDOR
                    && z>=Math.min(a.z(),b.z())-CORRIDOR && z<=Math.max(a.z(),b.z())+CORRIDOR;
        }

        boolean intersects(BitSet columns,int width) {
            int left=Math.max(0,Math.min(a.x(),b.x())-CORRIDOR);
            int right=Math.min(width-1,Math.max(a.x(),b.x())+CORRIDOR);
            int bottom=Math.max(0,Math.min(a.z(),b.z())-CORRIDOR);
            int top=Math.max(a.z(),b.z())+CORRIDOR;
            for(int z=bottom;z<=top;z++) {
                int next=columns.nextSetBit(z*width+left);
                if(next<0)return false;
                if(next<=z*width+right)return true;
            }
            return false;
        }
    }

    private final ArrayDeque<Link> queue=new ArrayDeque<>();
    private Routing.Search search;
    private int revision;
    private boolean initial=true;

    private void schedule(Campaign campaign,Navigation nav) {
        var columns=nav.takeChangedColumns();
        if(!initial && columns.isEmpty())return;
        var flags=nav.map().flags();
        for(var edge:campaign.supplyLinks()) {
            if(edge.bridge())continue;
            var link=new Link(edge.first(),edge.second(),flags.get(edge.first()),flags.get(edge.second()));
            if((initial && !edge.open() || link.intersects(columns,nav.map().width())) && !queue.contains(link))
                queue.addLast(link);
        }
        initial=false;
    }

    private static Routing.Position approach(Navigation nav,Point flag) {
        int best=APPROACH*APPROACH+1;
        Routing.Position chosen=null;
        for(int dz=-APPROACH;dz<=APPROACH;dz++)for(int dx=-APPROACH;dx<=APPROACH;dx++) {
            int distance=dx*dx+dz*dz;
            if(distance>=best)continue;
            double x=flag.x()+dx+.5,z=flag.z()+dz+.5;
            double y=nav.floor(x,z);
            if(y>0 && nav.fits(x,y,z,WAGON.width()/2,WAGON.height())) {
                chosen=new Routing.Position(x,y,z);
                best=distance;
            }
        }
        return chosen;
    }

    boolean tick(Campaign campaign) {
        var nav=campaign.navigation();
        if(!nav.map().id().equals("long") || campaign.paused())return false;
        schedule(campaign,nav);
        var link=queue.peekFirst();
        if(link==null)return false;
        if(search==null || revision!=nav.revision()) {
            revision=nav.revision();
            var start=approach(nav,link.a());
            var end=approach(nav,link.b());
            if(start==null || end==null)return publish(campaign,link,false);
            search=nav.routing().search(start,end,0,WAGON,link);
        }
        var result=search.advance(1024,1_000_000L);
        if(result.status()==Routing.Status.CALCULATING || revision!=nav.revision())return false;
        return publish(campaign,link,result.status()!=Routing.Status.NO_PATH);
    }

    private boolean publish(Campaign campaign,Link link,boolean open) {
        search=null;
        queue.removeFirst();
        return campaign.supplyLink(link.first(),link.second(),revision,open);
    }
}

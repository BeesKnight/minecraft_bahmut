package ru.lastbahmut.client;

import static ru.lastbahmut.client.ui.Texts.get;
import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.api.TransportView;
import ru.lastbahmut.evacuation.Hamlet;
import ru.lastbahmut.maps.FarmTrail;
import ru.lastbahmut.maps.FarmTrail.Point;

/** Temporary, local wayfinding. A preview never changes a squad order or the shared target. */
final class HamletGuide {
    enum Choice { AUTO, OFF, CART, TRAIL }

    static boolean standby(boolean solo,boolean preparing,int total,List<String> owners) {
        return solo || preparing && total>=3 && total<=6 && owners.size()>=2 && owners.get(1).isEmpty();
    }

    /** Input preference is local. The selected loads and seats always come from the server. */
    static final class Loader {
        private String match="";
        private Boolean assist;
        void choose(String campaign,boolean help) {
            match=campaign;
            assist=help;
        }
        boolean assisted(String campaign,Hamlet.View cart,boolean defaultHelp) {
            if(!campaign.equals(match)) {
                match=campaign;
                assist=null;
            }
            if(cart.marked()!=0 || cart.phase()==Hamlet.Phase.LOADING)return true;
            if(assist!=null)return assist;
            return defaultHelp && cart.aboard()==0;
        }
    }
    private static final List<Point> ROUTE;
    static {
        var path=new ArrayList<Point>();
        path.add(new Point(500,100));
        path.add(new Point(500,419));
        path.addAll(FarmTrail.WALK);
        ROUTE=List.copyOf(path);
    }

    record Guide(Choice choice,String titleKey,String actionKey,Point next,List<Point> path) {
        String title() { return get(titleKey); }
        String action() { return get(actionKey); }
    }
    private String match="";
    private Choice choice=Choice.AUTO;

    static TransportView.Option carriage(TransportView ride) {
        if(ride.available() && !ride.aboard())
            for(var option:ride.options())if(option.action().equals("ride front -1"))return option;
        return null;
    }

    void choose(String campaign,Choice next) {match=campaign;choice=next;}

    Guide current(String campaign,Hamlet.View cart,boolean preparing,long tick,boolean assigned,int x,int z) {
        if(!campaign.equals(match))choose(campaign,Choice.AUTO);
        if(cart==null || choice==Choice.OFF)return null;
        if(choice==Choice.TRAIL) {
            var path=preparing?ROUTE.subList(0,5):ROUTE;
            var end=path.getLast();
            boolean arrived=Math.hypot(end.x()-x,end.z()-z)<6;
            if(!preparing && arrived) {
                choice=Choice.OFF;
                return null;
            }
            String action=preparing?(arrived?"hud.trail.wait":"hud.trail.border")
                    :"hud.trail.gate";
            return new Guide(Choice.TRAIL,"hud.trail.title",action,next(path,x,z),path);
        }
        if(cart.near() || cart.phase()!=Hamlet.Phase.FARM) {
            choice=Choice.OFF;
            return null;
        }
        if(choice==Choice.AUTO) {
            if(!preparing || cart.version()!=0 || assigned) {
                choice=Choice.OFF;
                return null;
            }
            // Let a player already on foot finish the approach after the initial invitation.
            if(tick>=45*20 && (x<420 || x>526 || z<160 || z>450)) {
                choice=Choice.OFF;
                return null;
            }
        }
        var path=ROUTE.subList(0,3);
        var next=next(path,x,z);
        boolean turned=next.equals(path.getLast());
        String action=turned?"hud.trail.rescue":"hud.trail.turn";
        return new Guide(Choice.CART,turned?"hud.trail.cart":"hud.trail.bend",action,next,path);
    }

    /** Follow the nearest leg to its next bend, skipping a bend already underfoot. */
    private static Point next(List<Point> path,int x,int z) {
        double nearest=Double.POSITIVE_INFINITY;
        int target=1;
        for(int i=1;i<path.size();i++) {
            var a=path.get(i-1);
            var b=path.get(i);
            double dx=b.x()-a.x(),dz=b.z()-a.z();
            double t=Math.clamp(((x-a.x())*dx+(z-a.z())*dz)/(dx*dx+dz*dz),0,1);
            double distance=Math.hypot(a.x()+t*dx-x,a.z()+t*dz-z);
            if(distance<nearest) {
                nearest=distance;
                target=i;
            }
        }
        var point=path.get(target);
        return target+1<path.size() && Math.hypot(point.x()-x,point.z()-z)<=3?path.get(target+1):point;
    }
}

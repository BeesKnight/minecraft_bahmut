package ru.lastbahmut.client;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.api.TransportView.Option;

/** Paginated projection of actual server offers. The first page favours the selected squad. */
final class RideChoices {
    private static final int SIZE=3;
    private List<Option> routes=List.of();
    private Option selected;
    private long revision;
    private boolean sent;
    private int page;

    void update(List<Option> offers,long squad,long version) {
        var choices=new ArrayList<Option>();
        // Medical stops are already ranked by the server. Never mix them with civilian rides.
        for(var o:offers)if(o.action().startsWith("ride aid "))choices.add(o);
        if(choices.isEmpty()) {
            add(choices,offers,"ride squad "+squad+" ");
            add(choices,offers,"ride front ");
            add(choices,offers,"ride return "+squad);
            add(choices,offers,"ride home");
            for(var o:offers)if(o.enabled() && !choices.contains(o))choices.add(o);
            for(var o:offers)if(!o.enabled() && !choices.contains(o))choices.add(o);
        }
        routes=List.copyOf(choices);
        if(version!=revision)selected=null;
        if(selected!=null) {
            var match=routes.stream().filter(o->same(o,selected)).toList();
            selected=match.size()==1?match.getFirst():null;
            if(selected!=null)page=routes.indexOf(selected)/SIZE;
        }
        page=Math.min(page,pages()-1);
        // Only a receipt or closing the screen may end a pending booking.
        revision=version;
    }

    private static void add(List<Option> choices,List<Option> offers,String prefix) {
        if(choices.size()>=SIZE)return;
        for(var offer:offers) {
            if(!(prefix.endsWith(" ")?offer.action().startsWith(prefix):offer.action().equals(prefix)))continue;
            if(choices.stream().noneMatch(o->o.destinationX()==offer.destinationX()
                    && o.destinationZ()==offer.destinationZ() && (o.enabled() || !offer.enabled())))choices.add(offer);
            return;
        }
    }

    private static boolean same(Option a,Option b) {
        return a.enabled() && a.sameTrip(b);
    }

    int pages() {return Math.max(1,Math.ceilDiv(routes.size(),SIZE));}
    int page() {return page;}
    void turn(int step) {
        if(sent || pages()==1)return;
        selected=null;
        page=Math.floorMod(page+step,pages());
    }
    List<Option> shown() {return routes.subList(page*SIZE,Math.min(routes.size(),(page+1)*SIZE));}
    long revision() {return revision;}
    boolean selected(Option o) {return selected!=null && same(o,selected);}
    boolean ready() {return !sent && selected!=null;}
    boolean pending() {return sent;}
    void choose(int index) {
        if(!sent)selected=index>=0 && index<shown().size() && shown().get(index).enabled()?shown().get(index):null;
    }

    /** Reject a pointer/key press on a row replaced between drawing and input. */
    boolean chooseSeen(int index,List<Option> visible,long version) {
        if(sent)return false;
        selected=null;
        if(version!=revision || index<0 || index>=visible.size() || index>=shown().size()
                || !same(shown().get(index),visible.get(index)))return false;
        choose(index);
        return true;
    }

    void cycle(int step) {
        if(sent)return;
        var rows=shown();
        int i=selected==null?(step>0?-1:0):rows.indexOf(selected);
        for(int n=0;n<rows.size();n++) {
            i=Math.floorMod(i+step,rows.size());
            if(rows.get(i).enabled()) {choose(i);return;}
        }
    }
    String confirm() {
        if(!ready())return "";
        sent=true;
        return selected.booking();
    }
    void rejected() {sent=false;selected=null;}
}

package ru.lastbahmut.client;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.api.TransportView.Option;

/** The quick menu is a projection of server offers. It never manufactures destinations. */
final class RideChoices {
    private List<Option> shown=List.of();
    private Option selected;
    private long revision;
    private boolean sent;

    void update(List<Option> offers,long squad,long version) {
        var choices=new ArrayList<Option>(3);
        // The server sorts evacuation stops by eligibility and travel time.
        for(var o:offers)if(o.action().startsWith("ride aid ") && choices.size()<3)choices.add(o);
        if(choices.isEmpty()) {
            add(choices,offers,"ride squad "+squad+" ");
            add(choices,offers,"ride front ");
            add(choices,offers,"ride return "+squad);
            add(choices,offers,"ride home");
            for(var o:offers)if(o.enabled() && choices.size()<3 && !choices.contains(o))choices.add(o);
        }
        shown=List.copyOf(choices);
        // A server refresh may have reassigned a route or an occupied place, even at the same revision.
        if(version!=revision || selected!=null && shown.stream().noneMatch(o->same(o,selected)))selected=null;
        if(version!=revision)sent=false;
        revision=version;
    }

    private static void add(List<Option> choices,List<Option> offers,String prefix) {
        if(choices.size()>=3)return;
        for(var offer:offers) {
            if(!(prefix.endsWith(" ")?offer.action().startsWith(prefix):offer.action().equals(prefix)))continue;
            if(choices.stream().noneMatch(o->o.destinationX()==offer.destinationX()
                    && o.destinationZ()==offer.destinationZ() && (o.enabled() || !offer.enabled())))choices.add(offer);
            return;
        }
    }

    private static boolean same(Option a,Option b) {
        return a.enabled() && a.action().equals(b.action()) && a.destinationX()==b.destinationX()
                && a.destinationZ()==b.destinationZ();
    }

    List<Option> shown() {return shown;}
    long revision() {return revision;}
    boolean selected(Option o) {return selected!=null && same(o,selected);}
    boolean ready() {return !sent && selected!=null;}
    void choose(int index) {
        if(!sent)selected=index>=0 && index<shown.size() && shown.get(index).enabled()?shown.get(index):null;
    }
    void cycle(int step) {
        int i=0;
        while(i<shown.size() && !selected(shown.get(i)))i++;
        if(i==shown.size())i=step>0?-1:0;
        for(int n=0;n<shown.size();n++) {
            i=Math.floorMod(i+step,shown.size());
            if(shown.get(i).enabled()) {choose(i);return;}
        }
    }
    String confirm() {
        if(!ready())return "";
        sent=true;
        return selected.action();
    }
    void rejected() {sent=false;selected=null;}
}

package ru.lastbahmut.client;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import ru.lastbahmut.api.FieldExchange.Offer;
import ru.lastbahmut.api.FieldExchange.Reply;
import ru.lastbahmut.api.TransportView.Option;
import ru.lastbahmut.client.interactions.Boarding;

/** Paginated projection of actual server offers. The first page favours the selected squad. */
final class RideChoices {
    record Row(Option option,Offer offer) {
        boolean enabled() {return option.enabled() && (offer!=null || Boarding.planned(option) || control(option));}

        boolean same(Row other) {
            // Moving wagons may change cells while retaining the same booking and opaque id.
            return other!=null && enabled() && other.enabled() && option.sameTrip(other.option)
                    && (offer==null?other.offer==null:other.offer!=null && offer.id().equals(other.offer.id()));
        }
    }

    private static final int SIZE=3;
    private List<Row> routes=List.of();
    private Row selected;
    private String campaign="";
    private long revision;
    private boolean sent;
    private UUID request;
    private long sentRevision;
    private int page;

    static boolean control(Option option) {
        return !option.terms().isEmpty() && (option.action().equals("ride leave") || option.action().startsWith("ride drive "));
    }

    void update(List<Option> options,long squad,long version) {
        update(options,squad,version,List.of(),"",0);
    }

    void update(List<Option> options,long squad,long version,List<Offer> offers,String match,long tick) {
        update(options,squad,version,offers,match,tick,false);
    }

    void update(List<Option> input,long squad,long version,List<Offer> offers,String match,long tick,boolean aboard) {
        var options=input.stream().filter(o->control(o)==aboard).toList();
        var choices=new ArrayList<Option>();
        // Medical stops are already ranked by the server. Never mix them with civilian rides.
        for(var o:options)if(o.action().startsWith("ride aid "))choices.add(o);
        if(aboard)choices.addAll(options);
        else if(choices.isEmpty()) {
            add(choices,options,"ride squad "+squad+" ");
            add(choices,options,"ride front ");
            add(choices,options,"ride return "+squad);
            add(choices,options,"ride home");
            for(var o:options)if(o.enabled() && !choices.contains(o))choices.add(o);
            for(var o:options)if(!o.enabled() && !choices.contains(o))choices.add(o);
        }
        routes=choices.stream().map(o->new Row(o,aboard || Boarding.planned(o)?null:
                Boarding.find(o,offers,match,version,tick).orElse(null))).toList();
        if(!campaign.equals(match))cancelSession();
        if(version!=revision)selected=null;
        if(selected!=null)select(selected);
        page=Math.min(page,pages()-1);
        // Only a matching receipt or closing the screen may end a pending booking.
        campaign=match;
        revision=version;
    }

    private static void add(List<Option> choices,List<Option> options,String prefix) {
        if(choices.size()>=SIZE)return;
        for(var option:options) {
            if(!(prefix.endsWith(" ")?option.action().startsWith(prefix):option.action().equals(prefix)))continue;
            if(choices.stream().noneMatch(o->o.destinationX()==option.destinationX()
                    && o.destinationZ()==option.destinationZ() && (o.enabled() || !option.enabled())))choices.add(option);
            return;
        }
    }

    boolean select(Row seen) {
        var matches=routes.stream().filter(r->r.same(seen)).toList();
        selected=matches.size()==1?matches.getFirst():null;
        if(selected!=null)page=routes.indexOf(selected)/SIZE;
        return selected!=null;
    }

    int pages() {return Math.max(1,Math.ceilDiv(routes.size(),SIZE));}
    int page() {return page;}
    void turn(int step) {
        if(sent || pages()==1)return;
        selected=null;
        page=Math.floorMod(page+step,pages());
    }
    List<Row> rows() {return routes.subList(page*SIZE,Math.min(routes.size(),(page+1)*SIZE));}
    List<Option> shown() {return rows().stream().map(Row::option).toList();}
    long revision() {return revision;}
    boolean selected(Option o) {return selected!=null && selected.option().sameTrip(o);}
    boolean selected(Row row) {return selected!=null && selected.same(row);}
    boolean ready() {return !sent && selected!=null;}
    boolean pending() {return sent;}
    void clearSelection() {selected=null;}
    void choose(int index) {
        if(!sent)selected=index>=0 && index<rows().size() && rows().get(index).enabled()?rows().get(index):null;
    }

    /** Reject a pointer/key press on a row replaced between drawing and input. */
    boolean chooseSeen(int index,List<Row> visible,long version) {
        if(sent)return false;
        selected=null;
        if(version!=revision || index<0 || index>=visible.size() || index>=rows().size()
                || !rows().get(index).same(visible.get(index)))return false;
        choose(index);
        return true;
    }

    void cycle(int step) {
        if(sent)return;
        var rows=rows();
        int i=selected==null?(step>0?-1:0):rows.indexOf(selected);
        for(int n=0;n<rows.size();n++) {
            i=Math.floorMod(i+step,rows.size());
            if(rows.get(i).enabled()) {choose(i);return;}
        }
    }
    String confirm() {
        if(!ready())return "";
        sent=true;
        sentRevision=revision;
        return selected.offer()!=null?selected.offer().command():selected.option().booking();
    }
    void requested(UUID id) {
        if(sent && request==null)request=id;
    }
    boolean reply(Reply reply) {
        if(request==null || !request.equals(reply.requestId()) || !campaign.equals(reply.campaignId())
                || reply.revision()<sentRevision)return false;
        cancelSession();
        return true;
    }
    private void cancelSession() {sent=false;request=null;selected=null;}
}

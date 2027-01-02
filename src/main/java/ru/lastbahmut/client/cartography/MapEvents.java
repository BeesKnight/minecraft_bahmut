package ru.lastbahmut.client.cartography;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import ru.lastbahmut.api.Board.Mark;

/** Recipient data only. Do not retain old reports or a moving unit's position. */
public final class MapEvents {
    public record Event(int x,int z,boolean danger) {}
    private record Contact(String kind,int x,int z,int color) {}
    private Set<Contact> known=Set.of();
    private boolean started,blocked;
    private Contact last;
    private long until;

    public void observe(List<Mark> marks,boolean closed,int bridgeX,int bridgeZ,long now) {
        var next=new HashSet<Contact>();
        Contact event=null;
        for(var m:marks) {
            boolean danger=m.kind().equals("intel") && m.published();
            if(!danger && !m.kind().equals("flag") && !m.kind().equals("priority"))continue;
            Contact point=new Contact(m.kind(),m.x(),m.z(),m.color());
            next.add(point);
            if(started && !known.contains(point) && (event==null || danger))event=point;
        }
        if(started && blocked!=closed)event=new Contact("bridge",bridgeX,bridgeZ,0);
        if(event!=null) {
            last=event;
            until=now+100;
        } else if(last!=null && !last.kind.equals("bridge") && !next.contains(last))last=null;
        blocked=closed;
        known=next;
        started=true;
    }

    public Event last(){
        if(last==null)return null;
        return new Event(last.x,last.z,last.kind.equals("intel") || last.kind.equals("bridge") && blocked);
    }
    /** A changed objective need not be a success or a reopening. */
    public boolean reopened(){return last!=null && last.kind.equals("bridge") && !blocked;}
    public Event flash(long tick){return tick<until?last():null;}
}

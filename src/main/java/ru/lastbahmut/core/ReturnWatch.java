package ru.lastbahmut.core;

import java.util.Locale;

/** Campaign ticks exclude pauses. One arrival can have at most one first action. */
public final class ReturnWatch {
    public enum Site { POST, HOME, REAR }
    public enum Action { ORDER, HIT, CARE, CAPTURE, BUILD }
    private final long wounded;
    private Site site;
    private long landed;
    private int fall,care;
    private boolean ended;

    public ReturnWatch(long wounded){this.wounded=wounded;}
    public boolean observing(){return !ended && site!=null;}
    public boolean helped(int completed){return completed>care;}

    public String arrived(Playtest.Participant who,int fall,Site where,long now,int completed) {
        if(ended || site!=null || fall<=0 || now<wounded || where==null)return "";
        this.fall=fall;
        site=where;
        landed=now;
        care=completed;
        return event(who,now,"arrived","-");
    }
    public String stop(Playtest.Participant who,long now,Action action) {
        if(!observing() || now<landed)return "";
        ended=true;
        return event(who,now,action==null?"interrupted":"active",
                action==null?"wound":action.name().toLowerCase(Locale.ROOT));
    }
    private String event(Playtest.Participant who,long now,String answer,String reason) {
        return who.prefix(now)+" event=return target="+fall+"/"+site.name().toLowerCase(Locale.ROOT)
                +" answer="+answer+" reason="+reason+" ms="+((now-wounded)*50);
    }
}

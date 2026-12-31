package ru.lastbahmut.military;

/** Saved separately from the march target. Replacing an order revokes its calls for support. */
public final class BreachRequest {
    public double anchorX,anchorZ,approachX,approachZ;
    public int x,z,calls;
    public boolean callBattery;
    public long still,helper,until,seen,due,retry;

    public void release() {
        x=z=0;
        helper=until=seen=due=0;
        callBattery=false;
    }

    /** The sergeant uses the same link, courier distance and radio delays as for enemy sightings. */
    public void send(long now,int delay) {
        if(x==0 || helper!=0 || now<retry || calls>=3 || delay<1 || delay>=2400)return;
        seen=now;
        callBattery=false;
        due=now+delay;
        retry=due+600;
        calls++;
    }

    public void validate(int width,int length,long now) {
        if(!(anchorX>=0 && anchorX<width && anchorZ>=0 && anchorZ<length
                && approachX>=0 && approachX<width && approachZ>=0 && approachZ<length)
                || x<0 || x>=width || z<0 || z>=length || (x==0)!=(z==0)
                || x!=0 && Math.hypot(approachX-x-.5,approachZ-z-.5)>2.5
                || still<0 || still>now || helper<0 || (until==0)!=(helper==0)
                || until<0 || until>now+300 || seen<0 || seen>now || due<seen || due>=seen+2400
                || (seen==0)!=(due==0) || retry<0 || retry>now+3000 || calls<0 || calls>3
                || seen!=0 && (calls==0 || retry!=due+600 || helper!=0) || x==0 && (helper!=0 || seen!=0))
            throw new IllegalArgumentException("Повреждён запрос поддержки штурма");
    }
}

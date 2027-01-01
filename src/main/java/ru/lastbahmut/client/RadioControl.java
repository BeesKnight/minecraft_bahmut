package ru.lastbahmut.client;

import java.util.ArrayDeque;
import java.util.Deque;

/** The client's routing key. No audio or Minecraft classes are required to exercise it. */
final class RadioControl {
    enum Action { NONE, SIGNALS, PRESS, RELEASE, INTERRUPT }
    private record Pending(long pulse,long expires) {}
    private final long lease;
    private final Deque<Pending> pending=new ArrayDeque<>();
    private boolean pressed;
    private long pulse,session,readyUntil,lastSend;
    private String match="",channel="";

    RadioControl(long serverTimeout) {lease=serverTimeout*2/3;}
    boolean ready(long now) {return pressed && readyUntil!=0 && now-readyUntil<0;}
    long readyUntil() {return readyUntil;}
    boolean pressed() {return pressed;}
    long pulse() {return pulse;}

    Action tick(boolean permitted,boolean voice,boolean click,boolean held,String match,String channel,long session,long now) {
        if(pressed) {
            if(!permitted || !voice || !this.match.equals(match) || !this.channel.equals(channel)
                    || this.session!=session)return end(true);
            if(!held)return end(false);
            if(now-lastSend<lease/2)return Action.NONE;
        } else {
            // Merely closing the map, reconnecting or regaining focus must never start a transmission.
            if(!click || !permitted)return Action.NONE;
            if(!voice)return Action.SIGNALS;
            if(!held || channel.isEmpty())return Action.NONE;
            this.match=match;
            this.channel=channel;
            this.session=session;
            pressed=true;
        }
        lastSend=now;
        while(!pending.isEmpty() && now-pending.getFirst().expires>=0)pending.removeFirst();
        pending.addLast(new Pending(++pulse,now+lease));
        return Action.PRESS;
    }

    /** A slow reply cannot authorize speech after the server's own route has expired. */
    boolean acknowledge(long sequence,String frequency,long now) {
        if(!pressed || sequence>pulse)return false;
        while(!pending.isEmpty() && pending.getFirst().pulse<sequence)pending.removeFirst();
        if(pending.isEmpty() || pending.getFirst().pulse!=sequence)return false;
        long expires=pending.removeFirst().expires;
        readyUntil=channel.equals(frequency) && now-expires<0?expires:0;
        return true;
    }

    Action end(boolean interrupted) {
        if(!pressed)return Action.NONE;
        pressed=false;
        readyUntil=0;
        pending.clear();
        pulse++;
        return interrupted?Action.INTERRUPT:Action.RELEASE;
    }
}

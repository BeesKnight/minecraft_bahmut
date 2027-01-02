package ru.lastbahmut.client;

import java.util.ArrayDeque;
import java.util.Deque;

/** The client's routing key. No audio or Minecraft classes are required to exercise it. */
final class RadioControl {
    enum Action { NONE, SIGNALS, PRESS, RELEASE, INTERRUPT }
    enum Reply { STALE, READY, INTERRUPTED }
    private record Pending(long pulse,long expires) {}
    private final long lease,timeout;
    private final Deque<Pending> pending=new ArrayDeque<>();
    private boolean pressed,releaseRequired;
    private long pulse,session,readyUntil,lastSend;
    private String match="",channel="";

    RadioControl(long serverTimeout) {timeout=serverTimeout;lease=serverTimeout*2/3;}
    static boolean inField(boolean focused,boolean screen,boolean overlay,boolean wheel,boolean mapRequested) {
        return focused && !screen && !overlay && !wheel && !mapRequested;
    }
    boolean ready(long now) {return pressed && readyUntil!=0 && now-readyUntil<0;}
    long readyUntil() {return readyUntil;}
    String channel() {return channel;}
    boolean pressed() {return pressed;}
    private boolean expired(long now) {
        // Sending another heartbeat is not evidence that the route is still authorized.
        return now-lastSend>=timeout || readyUntil!=0 && now-readyUntil>=timeout-lease;
    }
    boolean releaseRequired() {return releaseRequired;}
    long pulse() {return pulse;}

    Action tick(boolean permitted,boolean voice,boolean click,boolean held,String match,String channel,long session,long now) {
        if(pressed) {
            if(!permitted || !voice || !this.match.equals(match) || !this.channel.equals(channel)
                    || this.session!=session || expired(now))return end(true);
            if(!held)return end(false);
            if(now-lastSend<lease/2)return Action.NONE;
        } else {
            // Ignore key repeats. A screen or focus change can synthesize a key-up.
            // Observe an actual idle tick back in the field before accepting another click.
            if(!permitted) {
                if(held)releaseRequired=true;
                return Action.NONE;
            }
            if(releaseRequired) {
                if(!held)releaseRequired=false;
                return Action.NONE;
            }
            if(!click)return Action.NONE;
            if(!voice) {
                releaseRequired=held;
                return Action.SIGNALS;
            }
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
    Reply acknowledge(long sequence,String frequency,long voiceSession,long now) {
        if(!pressed || sequence>pulse)return Reply.STALE;
        while(!pending.isEmpty() && pending.getFirst().pulse<sequence)pending.removeFirst();
        if(pending.isEmpty() || pending.getFirst().pulse!=sequence)return Reply.STALE;
        long expires=pending.removeFirst().expires;
        if(session!=voiceSession || !channel.equals(frequency) || expired(now)) {
            end(true);
            return Reply.INTERRUPTED;
        }
        if(now-expires>=0)return Reply.STALE;
        readyUntil=expires;
        return Reply.READY;
    }

    Action end(boolean interrupted) {
        if(!pressed)return Action.NONE;
        pressed=false;
        releaseRequired=interrupted;
        readyUntil=0;
        pending.clear();
        pulse++;
        return interrupted?Action.INTERRUPT:Action.RELEASE;
    }
}

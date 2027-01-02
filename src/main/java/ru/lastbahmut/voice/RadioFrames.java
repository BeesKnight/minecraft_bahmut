package ru.lastbahmut.voice;

/** Cross-thread decisions only. Neither audio nor a voice client is kept here. */
final class RadioFrames {
    private boolean routing,waitForKeyUp;
    private long readyUntil,releaseUntil;

    synchronized void reset(boolean keyHeld) {
        routing=false;
        waitForKeyUp=keyHeld;
        readyUntil=releaseUntil=0;
    }

    synchronized void press() {
        routing=true;
        releaseUntil=0;
    }

    synchronized void acknowledge(long expires) {
        if(routing)readyUntil=expires;
    }

    synchronized void release(boolean keyHeld,long now) {
        if(!routing)return;
        routing=false;
        readyUntil=0;
        releaseUntil=now+RadioState.TIMEOUT;
        // An interrupted sentence must not continue as proximity speech after the server replies.
        waitForKeyUp=keyHeld;
    }

    synchronized void released() {releaseUntil=0;}
    synchronized void observeInput(boolean inField,boolean keyHeld) {
        if(inField && !keyHeld)waitForKeyUp=false;
    }
    synchronized boolean waiting() {return waitForKeyUp;}

    synchronized boolean allow(long now,boolean ptt,boolean disabled,boolean inGroup,boolean whispering) {
        if(waitForKeyUp)return false;
        if(!routing)return releaseUntil==0 || now-releaseUntil>=0;
        return readyUntil!=0 && now-readyUntil<0 && ptt && !disabled && !inGroup && !whispering;
    }
}

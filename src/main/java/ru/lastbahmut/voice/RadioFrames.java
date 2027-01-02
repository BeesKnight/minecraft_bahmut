package ru.lastbahmut.voice;

/** The microphone callback and game thread share one gate. No audio buffers are retained. */
final class RadioFrames {
    private static final long PHRASE_GAP = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(120);
    private final RadioFilter filter = new RadioFilter();
    private long lastFrame;
    private boolean routing,waitForKeyUp;
    private long readyUntil,releaseUntil;

    synchronized void reset(boolean keyHeld) {
        filter.reset();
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
        filter.reset();
        routing=false;
        readyUntil=0;
        releaseUntil=now+RadioState.TIMEOUT;
        // An interrupted sentence must not continue as proximity speech after the server replies.
        waitForKeyUp=keyHeld;
    }

    synchronized void released() {releaseUntil=0;}
    synchronized void observeInput(boolean inField,boolean keyHeld) {
        // Close the gate before the client tick submits the release to the server.
        if(routing && !inField)waitForKeyUp=true;
        if(routing && (!inField || !keyHeld))filter.reset();
        if(inField && !keyHeld)waitForKeyUp=false;
    }
    synchronized boolean waiting() {return waitForKeyUp;}

    synchronized boolean allow(long now,boolean ptt,boolean disabled,boolean inGroup,boolean whispering) {
        if(waitForKeyUp)return false;
        if(!routing)return releaseUntil==0 || now-releaseUntil>=0;
        return readyUntil!=0 && now-readyUntil<0 && ptt && !disabled && !inGroup && !whispering;
    }

    /** Null cancels the frame. Only a confirmed radio frame gets a replacement buffer. */
    synchronized short[] process(short[] input,long now,boolean ptt,boolean disabled,boolean inGroup,boolean whispering) {
        if(!allow(now,ptt,disabled,inGroup,whispering)) {
            filter.reset();
            return null;
        }
        if(!routing)return input;
        if(input==null || input.length==0 || now-lastFrame>=PHRASE_GAP)filter.reset();
        lastFrame=now;
        return input==null || input.length==0 ? input : filter.apply(input);
    }
}

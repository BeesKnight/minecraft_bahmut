package ru.lastbahmut.voice;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RadioFramesTest {
    private final RadioFrames frames=new RadioFrames();

    @Test void onlyConfirmedExplicitSpeechCanUseTheRadio() {
        frames.press();
        assertFalse(frames.allow(0,true,false,false,false));
        frames.acknowledge(100);
        assertTrue(frames.allow(1,true,false,false,false));
        assertFalse(frames.allow(2,false,false,false,false));
        assertFalse(frames.allow(3,true,true,false,false));
        assertFalse(frames.allow(4,true,false,true,false));
        assertFalse(frames.allow(5,true,false,false,true));
        assertFalse(frames.allow(100,true,false,false,false));
    }

    @Test void openMapWithSpeechHeldCannotLeakTheTailOfTheSentenceAsProximityChat() {
        frames.press();
        frames.acknowledge(100);
        frames.release(true,20);
        frames.released();
        frames.acknowledge(90);
        assertFalse(frames.allow(30,true,false,false,false));
        assertTrue(frames.waiting());
        assertFalse(frames.allow(30+RadioState.TIMEOUT,true,false,false,false));
        frames.observeInput(true,false);
        assertFalse(frames.waiting());
        assertTrue(frames.allow(31+RadioState.TIMEOUT,true,false,false,false));
    }

    @Test void syntheticKeyUpDuringMapOrAltTabDoesNotUnlockSpeech() {
        frames.press();
        frames.acknowledge(100);
        frames.release(true,30);
        frames.released();
        frames.observeInput(false,false);
        assertTrue(frames.waiting());
        assertFalse(frames.allow(40,false,false,false,false));
        frames.observeInput(true,true);
        assertTrue(frames.waiting());
        assertFalse(frames.allow(42+RadioState.TIMEOUT,true,false,false,false));
        frames.observeInput(true,false);
        assertFalse(frames.waiting());
        assertTrue(frames.allow(43+RadioState.TIMEOUT,true,false,false,false));
    }

    @Test void localRouteResumesAfterAReleaseReplyOrTimeout() {
        assertTrue(frames.allow(0,false,false,true,true));
        frames.press();
        frames.release(false,10);
        assertFalse(frames.allow(9+RadioState.TIMEOUT,true,false,false,false));
        assertTrue(frames.allow(10+RadioState.TIMEOUT,true,false,false,false));
        frames.press();
        frames.release(false,20+RadioState.TIMEOUT);
        frames.released();
        assertTrue(frames.allow(21+RadioState.TIMEOUT,true,false,false,false));
    }

    @Test void reconnectWithHeldPushToTalkDoesNotResumeOldRoute() {
        frames.press();
        frames.acknowledge(100);
        frames.reset(true);
        assertFalse(frames.allow(10,true,false,false,false));
        frames.observeInput(true,false);
        frames.press();
        assertFalse(frames.allow(11,true,false,false,false));
    }
}

package ru.lastbahmut.voice;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RadioStateTest {
    private final UUID sender = UUID.randomUUID(), peer = UUID.randomUUID(), other = UUID.randomUUID();
    private final RadioState state = new RadioState();
    private final Map<UUID,String> squad = Map.of(sender,"west",peer,"west",other,"east");

    private long sequence;
    private String press(UUID id,boolean held,String channel,long now) {
        return state.press(id,held,channel,++sequence,now);
    }

    @Test void staleReleaseCannotCutTheNextSentenceAndStalePressCannotReopenIt() {
        state.join(sender);
        assertEquals("west",state.press(sender,true,"west",1,100));
        assertEquals("",state.press(sender,false,"west",2,101));
        assertEquals("",state.press(sender,true,"west",1,102));
        assertNull(state.transmission(sender,103));
        assertEquals("west",state.press(sender,true,"west",3,104));
        state.press(sender,false,"west",2,105);
        state.press(sender,true,"west",3,106);
        assertEquals(104,state.transmission(sender,107).pulse());
        state.leave(sender);
        state.join(sender);
        assertNull(state.transmission(sender,108));
        assertEquals("east",state.press(sender,true,"east",1,109));
    }

    @Test void stationAddsNearbyListenersWithoutEcho() {
        squad.keySet().forEach(state::join);
        press(sender,true,"west",1);
        var tx=state.transmission(sender,1);
        assertEquals(Set.of(peer,other),state.recipients(sender,tx,squad::get,(id,freq)->freq.equals("west")));
        assertEquals(Set.of(peer),state.recipients(sender,tx,squad::get,(id,freq)->false));
    }

    @Test void disconnectedAndOutsidePlayersCannotTransmit() {
        assertEquals("",press(sender,true,"west",1));
        state.join(sender);
        assertEquals("",press(sender,true,"",2));
        assertNull(state.transmission(sender,3));
    }

    @Test void relayIsScopedAndHasNoLoopback() {
        for (var id : squad.keySet()) state.join(id);
        state.join(UUID.randomUUID());
        assertEquals("west",press(sender,true,"west",1));
        var tx = state.transmission(sender,1);
        assertEquals(Set.of(peer),state.recipients(sender,tx,squad::get));
        state.leave(peer);
        assertTrue(state.recipients(sender,tx,squad::get).isEmpty());
        state.clear();
        assertNull(state.transmission(sender,1));
    }

    @Test void emergencyOnlyReachesConnectedPlayersInTheMatch() {
        for (var id : squad.keySet()) state.join(id);
        state.join(UUID.randomUUID());
        press(sender,true,"sos",1);
        var tx = state.transmission(sender,1);
        assertEquals(Set.of(peer,other),state.recipients(sender,tx,
                id -> sender.equals(id) ? "sos" : squad.getOrDefault(id,"")));
    }

    @Test void changingFrequencyDoesNotLeakSpeechAndDisconnectReleasesTheKey() {
        for (var id : squad.keySet()) state.join(id);
        press(sender,true,"west",1);
        var tx = state.transmission(sender,1);
        assertEquals("",press(sender,true,"east",2));
        assertTrue(state.recipients(sender,tx,id -> "east").isEmpty());
        state.leave(sender);
        assertNull(state.transmission(sender,2));
    }

    @Test void pulseExtendsTheSameStreamUntilReleaseOrTimeout() {
        state.join(sender);
        press(sender,true,"west",0);
        UUID stream = state.transmission(sender,1).stream();
        press(sender,true,"west",10);
        assertEquals(stream,state.transmission(sender,RadioState.TIMEOUT).stream());
        assertNull(state.transmission(sender,10 + RadioState.TIMEOUT));
        press(sender,true,"west",11 + RadioState.TIMEOUT);
        assertNotEquals(stream,state.transmission(sender,11 + RadioState.TIMEOUT).stream());
        press(sender,false,"west",12 + RadioState.TIMEOUT);
        assertNull(state.transmission(sender,12 + RadioState.TIMEOUT));
    }
}

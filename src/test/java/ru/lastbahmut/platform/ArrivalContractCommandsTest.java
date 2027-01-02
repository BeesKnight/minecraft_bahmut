package ru.lastbahmut.platform;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.contract.Contract.Action;
import ru.lastbahmut.arrival.contract.Contract.Request;
import ru.lastbahmut.arrival.contract.Contract.Result;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ArrivalContractCommandsTest {
    private final UUID host = UUID.randomUUID(), guest = UUID.randomUUID();
    private final Contract register = new Contract(41, Contract.Rules.defaults());

    private Optional<Request> parse(String text, UUID player) {
        return ArrivalContractCommands.parse(text, UUID.randomUUID(), register.view(player), player);
    }

    private Result command(String text, UUID player) {
        return register.apply(player, parse(text, player).orElseThrow(), true).result();
    }

    @Test void noLegacyStartPathOrArgumentSmuggling() {
        register.join(host, "Chief");
        for (String line : List.of("start", "start now", "create long 4", "create mill no", "create long 1 mobs",
                "create blitz 2 3", "create\tmill", "create normal -1", "ready yes Bob", "ready yes\nstart",
                "ready 1", "ready " + "x".repeat(155), "replay campaign", "join", "leave", "cancel now",
                "kit", "kit sniper medic", "kit sapper\n", "lead Alice", "deputy Bob")) {
            assertTrue(ArrivalContractCommands.handles(line), line);
            assertTrue(parse(line, host).isEmpty(), line);
        }
        assertFalse(ArrivalContractCommands.handles("startled"));
        assertFalse(ArrivalContractCommands.handles("order 1 hold"));
        assertTrue(parse("kit medic", guest).isEmpty());
    }

    @Test void commandsUseTheSamePerPlayerCopyAndStampAsThePhysicalBook() {
        register.join(host, "Chief");
        register.join(guest, "Second");
        assertEquals(Result.KIT_SELECTED, command("kit medic", host));
        Request old = parse("ready yes", host).orElseThrow();
        assertEquals(Result.KIT_SELECTED, command("kit scout", host));
        assertEquals(Result.STALE, register.apply(host, old, true).result());
        assertEquals(Result.SIGNED, command("ready", host));
        assertEquals(Result.UNCHANGED, command("ready yes", host));
        assertEquals(Result.REVOKED, command("ready no", host));
        assertEquals(Result.LEADER_ONLY, command("create mill raid", guest));
        assertEquals(Result.CONFIGURED, command("create mill raid", host));
        assertEquals("raid", register.view(guest).rules().variant());
        assertEquals(Result.CONFIGURED, command("create normal 3", host));
        assertEquals(3, register.view(guest).rules().difficulty());
        assertEquals(Action.CANCEL, parse("cancel", host).orElseThrow().action());
    }

    @Test void duplicateNamesAreNeverUsedAsKeys() {
        register.join(host, "Chief");
        register.join(guest, "Second");
        assertEquals(Result.CONFIGURED, command("deputy second", host));
        assertEquals(guest, register.view(host).rules().deputy());
        assertEquals(Result.CONFIGURED, command("lead Second", host));
        assertEquals(guest, register.view(host).rules().commander());
        assertNull(register.view(host).rules().deputy());
        assertEquals(host, register.view(host).leader());
        register.join(UUID.randomUUID(), "second");
        assertTrue(parse("lead SECOND", host).isEmpty());
    }

    @Test void confirmingTheSameCommanderDoesNotRevokeThePartyOrRestartTheBell() {
        register.join(host, "Chief");
        command("kit medic", host);
        command("ready yes", host);
        assertTrue(register.lockProfile(1));
        register.ready(1, new Contract.Ready(true, true, true, true));
        register.tick();
        register.tick();
        var before = register.view(host);
        assertEquals(Result.UNCHANGED, command("lead Chief", host));
        assertEquals(before, register.view(host));
        assertTrue(ArrivalContractCommands.parse("cancel", new UUID(0, 0), before, host).isEmpty());
    }

    @Test void aLateRecruitNeedsAnActualDestinationBeforeSigning() {
        register.join(host, "Chief");
        command("kit medic", host);
        command("ready yes", host);
        register.ready(1, new Contract.Ready(true, true, true, true));
        for (int i = 0; i <= Contract.COUNTDOWN; i++) register.tick();
        var paper = register.reinforcement(42);
        paper.join(guest, "Second");
        var kit = ArrivalContractCommands.parse("kit scout", UUID.randomUUID(), paper.view(guest), guest);
        assertEquals(Result.KIT_SELECTED, paper.apply(guest, kit.orElseThrow(), true).result());
        for (String line : List.of("ready", "ready yes", "ready no"))
            assertTrue(ArrivalContractCommands.parse(line, UUID.randomUUID(), paper.view(guest), guest).isEmpty());
        assertFalse(paper.view(guest).member(guest).orElseThrow().signed());
    }
}

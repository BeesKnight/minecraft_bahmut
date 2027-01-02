package ru.lastbahmut.platform;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayer;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.FieldCare;

/** Disposable, server-side fixture. The acceptance test chooses the order of the two commands. */
public final class AssistDesk implements AutoCloseable {
    private final ServerLevel level;
    private final Match match = new Match();
    private final List<ServerPlayer> players = new ArrayList<>(3);
    private final List<ServerPlayer> helpers;
    private final Match.Member patient;

    public AssistDesk(GameTestHelper test) {
        level = test.getLevel();
        match.s.profile = "blitz";
        match.map = BattleMap.load(match.s.profile);
        match.s.mapVersion = match.map.version();
        match.s.phase = Match.Phase.LOBBY;
        var spawn = match.map.spawn(true);
        try {
            for (String name : List.of("MedicA", "MedicB", "Patient")) {
                var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), name));
                if (players.isEmpty()) match.s.leader = Match.id(player);
                player.setPos(spawn.x() + .5, spawn.y(), spawn.z() + .5);
                level.addNewPlayer(player);
                players.add(player);
                Orders.execute(level, player, match, "join");
            }
            helpers = List.copyOf(players.subList(0, 2));
            for (var player : helpers) Orders.execute(level, player, match, "kit medic");
            for (var player : players) Orders.execute(level, player, match, "ready yes");
            Orders.execute(level, helpers.getFirst(), match, "start");
            test.assertTrue(match.active(), "AssistDesk could not start Blitz");
            for (var player : helpers) {
                var inventory = player.getInventory();
                for (int i = 0; i < inventory.getContainerSize(); i++) {
                    if (inventory.getItem(i).is(Items.PAPER)) inventory.setItem(i, ItemStack.EMPTY);
                }
                inventory.add(new ItemStack(Items.PAPER, 1));
            }
            var wounded = players.getLast();
            patient = match.s.team.get(Match.id(wounded));
            Medics.wound(level, wounded, match, patient);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    public String offer(int helper) {
        return Medics.prompt(level, helpers.get(helper), match).aidCommand();
    }

    public void issue(int helper, String command) {
        Orders.execute(level, helpers.get(helper), match, command);
    }

    public void advance(int ticks) {
        if (ticks < 0) throw new IllegalArgumentException("Negative tick count");
        for (int i = 0; i < ticks; i++) Medics.tick(level, match, players);
    }

    public int papers(int helper) {
        return helpers.get(helper).getInventory().countItem(Items.PAPER);
    }

    public int owner() {
        var care = patient.injury.care;
        if (care == null || care.helper() == null) return -1;
        for (int i = 0; i < helpers.size(); i++) {
            if (Match.id(helpers.get(i)).equals(care.helper())) return i;
        }
        return -1;
    }

    public boolean bandaged() {
        var care = patient.injury.care;
        return care != null && care.phase() == FieldCare.Phase.STABLE;
    }

    @Override public void close() {
        Medics.clear(level, match);
        for (var player : players) {
            Participants.leave(player);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
        players.clear();
    }
}

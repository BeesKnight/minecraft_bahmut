package ru.lastbahmut.acceptance.recovery;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.core.Requests;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.persistence.Checkpoint;
import ru.lastbahmut.persistence.CommandLog;

import static org.junit.jupiter.api.Assertions.*;

class RecoveryTest {
    private static final Gson JSON = new Gson();
    private static final UUID FIRST = new UUID(0, 1);
    private static final UUID SECOND = new UUID(0, 2);
    private static final UUID REQUEST = new UUID(1, 1);
    private static final String RECRUIT = "recruit 4";

    // Model fixture. Keep the receipt and the post-action campaign in one image.
    private record Image(long revision, Requests requests, String campaign) {
        byte[] bytes() {
            return JSON.toJson(this).getBytes(StandardCharsets.UTF_8);
        }
    }

    private static Image recover(Path directory) throws IOException {
        var saved = new Checkpoint(directory).read();
        var latest = new CommandLog(directory).replay(saved);
        return JSON.fromJson(new String(latest.payload(), StandardCharsets.UTF_8), Image.class);
    }

    @Test
    void lostReplyAfterRecruitmentCannotSpendAgainOrTransferControl(@TempDir Path directory) throws IOException {
        var campaign = Campaign.start("blitz", 1, 2, 4107);
        campaign.roster(List.of(FIRST.toString(), SECOND.toString()));
        var requests = new Requests();
        var checkpoint = new Checkpoint(directory);
        checkpoint.write(1, new Image(7, requests, campaign.save()).bytes());
        var log = new CommandLog(directory);
        log.replay(checkpoint.read());

        int reserve = campaign.reserve();
        int kits = campaign.kits();
        int arrows = campaign.arrows();
        var accepted = requests.receipt(FIRST, REQUEST, 7, 7, RECRUIT,
                () -> campaign.recruit(FIRST.toString(), 4));
        var squad = campaign.squads(FIRST.toString()).getFirst();
        assertEquals(reserve - 4, campaign.reserve());
        assertEquals(kits - 4, campaign.kits());
        assertEquals(arrows - 24, campaign.arrows());
        log.append(REQUEST, 2, new Image(8, requests, campaign.save()).bytes());

        // The second actor has the same request number but an obsolete board.
        var restored = recover(directory);
        var resumed = Campaign.load(restored.campaign());
        var receipts = restored.requests();
        assertEquals(8, restored.revision());
        assertEquals(accepted, receipts.receipt(FIRST, REQUEST, 7, restored.revision(), RECRUIT,
                () -> fail("Replayed recruitment")));
        assertEquals(Requests.Status.CHANGED, receipts.receipt(FIRST, REQUEST, 8, 8, "recruit 8",
                () -> fail("Changed body executed")).status());
        assertEquals(Requests.Status.STALE, receipts.receipt(SECOND, REQUEST, 7, 8, RECRUIT,
                () -> fail("Stale recruitment")).status());
        assertEquals(List.of(squad), resumed.squads(FIRST.toString()));
        assertTrue(resumed.squads(SECOND.toString()).isEmpty());
        assertEquals(campaign.units(), resumed.units());
        assertEquals(campaign.logistics().stores(), resumed.logistics().stores());
        assertEquals(reserve - 4, resumed.reserve());

        var before = resumed.assignments(FIRST.toString());
        resumed.order(SECOND.toString(), squad, "hold", 250, 65);
        assertEquals(before, resumed.assignments(FIRST.toString()));
        resumed.order(FIRST.toString(), squad, "hold", 250, 65);
        assertNotEquals(before, resumed.assignments(FIRST.toString()));

        // A torn final frame must not undo the preceding acknowledged command.
        var file = directory.resolve("commands.bin");
        int complete = Math.toIntExact(Files.size(file));
        log.append(new UUID(1, 2), 3, new Image(9, receipts, resumed.save()).bytes());
        byte[] bytes = Files.readAllBytes(file);
        for (int length : List.of(complete + 1, complete + 36, bytes.length - 1)) {
            Files.write(file, Arrays.copyOf(bytes, length));
            var previous = recover(directory);
            assertEquals(8, previous.revision());
            assertEquals(campaign.units(), Campaign.load(previous.campaign()).units());
            assertEquals(accepted, previous.requests().receipt(FIRST, REQUEST, 7, 8, RECRUIT,
                    () -> fail("Lost receipt after truncated frame")));
        }
    }

    @Test
    void competingAdmissionsCannotSpendTheLastBandageTwiceAcrossReload() {
        var campaign = Campaign.start("blitz", 1, 2, 4107);
        var ward = BattleMap.load("blitz").point("hospital");
        var stores = campaign.logistics();
        int bandages = stores.available(0).get(Item.BANDAGE);
        assertTrue(stores.withdraw(0, Map.of(Item.BANDAGE, bandages, Item.MATERIAL, campaign.materials())));
        int store = stores.create(ward.x() - 12, ward.z(), 30);
        assertTrue(store > 0);
        assertTrue(stores.deposit(store, Map.of(Item.BANDAGE, 1)));
        assertTrue(Rescue.stocked(ward, stores));
        assertEquals(Rescue.Supply.BANDAGE, Rescue.payForBed(ward, stores));

        var resumed = Campaign.load(campaign.save());
        var restored = resumed.logistics();
        assertEquals(0, restored.store(store).goods().get(Item.BANDAGE));
        assertFalse(Rescue.stocked(ward, restored));
        assertEquals(Rescue.Supply.MISSING, Rescue.payForBed(ward, restored));
        assertEquals(stores.stores(), restored.stores());
        assertEquals(0, resumed.materials());
    }
}

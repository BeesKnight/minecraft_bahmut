package ru.lastbahmut.network;

import com.google.gson.Gson;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.arrival.contract.Contract;

import static org.junit.jupiter.api.Assertions.*;

final class ArrivalLinkTest {
    private static byte[] encode(Contract.Request request) {
        return new Gson().toJson(request).getBytes(StandardCharsets.UTF_8);
    }

    @Test void preservesOperationVersionAndTheOriginalRetryId() {
        var request = new Contract.Request(UUID.randomUUID(), 3, 5, Contract.Action.CONFIGURE,
                "", Contract.Rules.defaults());
        assertEquals(request, ArrivalLink.RequestCodec.read(encode(request)));
        var late = new Contract.Request(UUID.randomUUID(), 3, 7, Contract.Action.SIGN, "route:12", null);
        assertEquals(late, ArrivalLink.RequestCodec.read(encode(late)));
    }

    @Test void rejectsInvalidEnvelopeBeforeContractDispatch() {
        assertNull(ArrivalLink.RequestCodec.read(new byte[0]));
        assertNull(ArrivalLink.RequestCodec.read(new byte[]{(byte)0xc3, 0x28}));
        assertNull(ArrivalLink.RequestCodec.read("{}".getBytes(StandardCharsets.UTF_8)));
        assertNull(ArrivalLink.RequestCodec.read(encode(new Contract.Request(
                new UUID(0, 0), 1, 0, Contract.Action.RECOVER, "", null))));
        var valid = encode(new Contract.Request(UUID.randomUUID(), 1, 0, Contract.Action.RECOVER, "", null));
        String padded = new String(valid, StandardCharsets.UTF_8) + " ".repeat(2048 - valid.length);
        assertNotNull(ArrivalLink.RequestCodec.read(padded.getBytes(StandardCharsets.UTF_8)));
        assertNull(ArrivalLink.RequestCodec.read((padded + " ").getBytes(StandardCharsets.UTF_8)));
    }
}

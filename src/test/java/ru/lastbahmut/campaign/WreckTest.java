package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WreckTest {
    private static void run(Campaign c,int ticks) {
        var players=List.of(new Campaign.Player("a",250,50,true));
        for (int i=0;i<ticks;i++) c.tick(players,List.of());
    }

    private static int arrows(Campaign c) {
        return JsonParser.parseString(c.save()).getAsJsonObject().getAsJsonObject("depot")
            .getAsJsonObject("items").get("ARROWS").getAsInt();
    }

    private static Campaign stranded() {
        var c=Campaign.start("blitz",1,6,6);
        c.recruit("a",4);
        long team=c.squads("a").getFirst();
        long archer=c.units().stream().filter(u -> u.squad()==team && u.role().equals("archer"))
            .findFirst().orElseThrow().id();
        for (int i=0;i<24;i++) assertTrue(c.shoot(archer));
        run(c,300);
        long trip=c.convoys().getFirst().id();
        c.destroyConvoy(trip);
        c.destroyConvoy(trip);
        c.demobilize("a",team);
        for(int i=0;i<600 && !c.squads("a").isEmpty();i++)run(c,1);
        assertTrue(c.squads("a").isEmpty());
        assertEquals(1,c.wrecks().size());
        assertEquals(trip,c.wrecks().getFirst().id());
        return Campaign.load(c.save());
    }

    @Test void eitherPlayerCanBookButOnlyOneWagonAndOneWarehouseCreditSurviveReload() {
        var c=stranded();
        int reserve=c.reserve(),before=arrows(c);
        assertTrue(c.wreckAt(250,50).contains("стрелы × 12"));
        c.salvage("a",100,100);
        assertTrue(c.convoys().isEmpty());
        c.salvage("a",250,50);
        c.salvage("b",250,50);
        assertEquals(1,c.convoys().size());
        assertEquals(reserve-1,c.reserve());
        assertEquals(0,c.convoys().getFirst().boxes());
        run(c,20);
        c=Campaign.load(c.save());
        run(c,100);
        assertEquals(before+12,arrows(c));
        assertEquals(reserve,c.reserve());
        assertTrue(c.wrecks().isEmpty());
        c=Campaign.load(c.save());
        c.salvage("b",250,50);
        run(c,100);
        assertEquals(before+12,arrows(c));
        assertTrue(c.convoys().isEmpty());
    }

    @Test void losingAnEmptyRecoveryWagonOnlyCancelsItsBooking() {
        var c=stranded();
        var original=c.wrecks();
        c.salvage("a",250,50);
        run(c,20);
        c.destroyConvoy(c.convoys().getFirst().id());
        assertEquals(original,c.wrecks());
        var invalid=JsonParser.parseString(c.save()).getAsJsonObject();
        var id=String.valueOf(original.getFirst().id());
        invalid.getAsJsonObject("traffic").getAsJsonObject("debris")
                .getAsJsonObject(id).addProperty("booking",999);
        assertThrows(IllegalArgumentException.class, () -> Campaign.load(invalid.toString()));
    }
}

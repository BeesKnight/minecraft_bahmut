package ru.lastbahmut.campaign.opening;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Profile;

import static org.junit.jupiter.api.Assertions.*;

class OpeningBattleTest {
    @ParameterizedTest
    @CsvSource({"0,HELD,human", "3,LOST,mob"})
    void anUnattendedYardCanBeHeldOrLostAcrossCheckpoints(int difficulty, OpeningBattle.Phase result, String owner) {
        var c = Campaign.reserveWinter(432,List.of("player"),difficulty,4107,true);
        assertTrue(c.land(432));
        var player = new Campaign.Player("player",496.5,113.5,true);
        var yard = c.openingBattle();
        long firstContact = 0;
        while (c.openingBattle().active() && c.ticks() < 8 * Profile.MINUTE) {
            c.tick(List.of(player),List.of());
            long time = c.ticks();
            if (time == Profile.MINUTE) {
                assertEquals(OpeningBattle.Phase.PATROL,c.openingBattle().phase());
                assertEquals(1,c.openingBattle().squads().size());
            }
            if (time == 5 * Profile.MINUTE) {
                assertEquals(OpeningBattle.Phase.ASSAULT,c.openingBattle().phase());
                assertEquals(2,c.openingBattle().squads().size());
            }
            if (firstContact == 0 && time % 10 == 0 && c.units().stream().anyMatch(u -> !u.human()
                    && Math.hypot(u.x()-yard.x(),u.z()-yard.z()) < 24)) firstContact = time;
            if (time == Profile.MINUTE || time == 3 * Profile.MINUTE || time == 6 * Profile.MINUTE) {
                var old = c;
                c = Campaign.load(c.save());
                assertEquals(old.openingBattle(),c.openingBattle());
                assertEquals(old.enemyReserve(),c.enemyReserve());
                assertEquals(old.settlement().staff(),c.settlement().staff());
                assertEquals(old.settlement().lastSignal(),c.settlement().lastSignal());
                assertEquals(old.losses(true),c.losses(true));
                assertEquals(old.losses(false),c.losses(false));
            }
        }
        assertTrue(firstContact > Profile.MINUTE && firstContact <= 3 * Profile.MINUTE);
        assertEquals(result,c.openingBattle().phase());
        assertTrue(c.respite());
        assertEquals(owner,c.objectives().stream().filter(o -> o.x()==yard.x() && o.z()==yard.z())
                .findFirst().orElseThrow().owner());
        assertTrue(c.losses(false)>0);
        assertEquals(c.openingBattle(),Campaign.load(c.save()).openingBattle());
    }
}

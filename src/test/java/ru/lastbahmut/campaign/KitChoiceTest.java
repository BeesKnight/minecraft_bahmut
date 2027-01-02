package ru.lastbahmut.campaign;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KitChoiceTest {
    @Test void soloAndPairsCanFightOrTreatACompanionWithoutATutorial() {
        assertEquals("knight",KitChoice.suggest(List.of()));
        assertEquals("medic",KitChoice.suggest(List.of("knight")));
        assertEquals("knight",KitChoice.suggest(List.of("medic")));
    }

    @Test void coverMissingSpecialtiesWithoutReservingAnyRole() {
        assertEquals("engineer",KitChoice.suggest(List.of("knight","medic","scout")));
        assertEquals("scout",KitChoice.suggest(List.of("medic","knight","engineer","knight")));
        assertEquals("medic",KitChoice.suggest(List.of("medic","knight","engineer","archer","sniper",
                "viking","officer","scout","sapper","knight","scout")));
    }
}

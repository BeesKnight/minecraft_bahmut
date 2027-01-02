package ru.lastbahmut.platform;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.acceptance.recovery.Helpers;

@GameTestHolder(LastBahmut.ID)
@PrefixGameTestTemplate(false)
public final class AcceptanceGameTests {
    @GameTest(template="stand", batch="helpers")
    public static void competingHelpers(GameTestHelper test) {
        Helpers.verify(test);
    }
}

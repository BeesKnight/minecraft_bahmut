package ru.lastbahmut.acceptance.recovery;

import net.minecraft.gametest.framework.GameTestHelper;
import ru.lastbahmut.platform.AssistDesk;

/** Both helpers see the same offer before either request reaches the server. */
public final class Helpers {
    private Helpers() {}

    public static void verify(GameTestHelper test) {
        for (int first = 0; first < 2; first++) {
            int second = 1 - first;
            try (var desk = new AssistDesk(test)) {
                String offer = desk.offer(first);
                test.assertTrue(offer.startsWith("aid ") && !offer.equals("aid request")
                        && offer.equals(desk.offer(second)), "Expected the same patient for both medics");
                test.assertTrue(desk.owner() == -1 && !desk.bandaged(), "Patient already treated");
                test.assertTrue(desk.papers(first) == 1 && desk.papers(second) == 1, "Expected one bandage each");

                desk.issue(first, offer);
                desk.issue(second, offer);
                desk.issue(first, offer);
                test.assertTrue(desk.owner() == first, "A competing or repeated request changed the helper");
                desk.advance(59);
                test.assertTrue(!desk.bandaged() && desk.papers(first) == 1 && desk.papers(second) == 1,
                        "Premature bandage or payment");
                desk.advance(1);
                test.assertTrue(desk.bandaged() && desk.papers(first) == 0 && desk.papers(second) == 1,
                        "Expected one completed treatment and one payment");
                desk.issue(second, offer);
                desk.advance(1);
                test.assertTrue(desk.owner() == -1 && desk.bandaged() && desk.papers(second) == 1,
                        "Stale treatment request changed the patient");
                System.out.println("LB-QA-HELPERS PASS first=" + first);
            }
        }
        test.succeed();
    }
}

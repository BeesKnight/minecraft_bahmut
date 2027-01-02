package ru.lastbahmut.client.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.client.desk.DeskPage;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.Workstations;
import ru.lastbahmut.military.CommandPlan;
import static org.junit.jupiter.api.Assertions.*;

/** The merger checks dictionary parity. These keys are composed dynamically by different screens. */
class TextsTest {
    private static void label(JsonObject dictionary, String key) {
        String id = "lastbahmut.03." + key.toLowerCase(Locale.ROOT);
        assertTrue(dictionary.has(id), id);
        String value = dictionary.get(id).getAsString();
        assertFalse(value.isBlank() || value.startsWith("lastbahmut.") || value.contains("/lb "), id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ru_ru", "en_us"})
    void everyActiveScreenHasItsRuntimeLabels(String locale) throws IOException {
        String file = "/assets/lastbahmut/lang/" + locale + ".json";
        JsonObject dictionary;
        try (var stream = getClass().getResourceAsStream(file)) {
            assertNotNull(stream, file);
            dictionary = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        for (String id : List.of("map.magnet", "map.flag.west", "map.flag.center", "map.flag.east"))
            label(dictionary, id);
        for (var mode : HudSettings.Mode.values()) label(dictionary, "settings.mode." + mode.name());
        for (var page : DeskPage.values()) label(dictionary, page.key);
        for (var kit : Board.KITS) label(dictionary, "desk.role." + kit);
        for (var weather : Winter.Weather.values()) {
            label(dictionary, "hud.weather." + weather.name());
            label(dictionary, "desk.weather." + weather.name());
        }
        for (var action : ru.lastbahmut.client.orders.OrderCatalog.known()) {
            if (action.equals("shelter") || action.equals("gather"))
                assertTrue(dictionary.has("lastbahmut.04.order."+action+"Action"));
            else label(dictionary,"orders."+action);
        }
        for (var action : List.of("hold","retreat","shelter","gather"))label(dictionary,"orders.short."+action);
        label(dictionary,"orders.progress");
        for (var value : CommandPlan.Progress.values())
            assertTrue(dictionary.has("lastbahmut.04.order."+value.name().toLowerCase(java.util.Locale.ROOT)));
        for (var kind : ru.lastbahmut.api.WorkOffer.Kind.values())
            label(dictionary,"plan.works."+kind.name());
        for (var stage : ru.lastbahmut.api.WorkOffer.Stage.values())
            label(dictionary,"plan.works."+stage.name());
        for (var issue : ru.lastbahmut.engineering.roads.RoadNetwork.Issue.values())
            assertTrue(dictionary.has("lastbahmut.01.road."+issue.name().toLowerCase(java.util.Locale.ROOT)));
        for (var status : ru.lastbahmut.engineering.clearance.Clearance.Status.values())
            assertTrue(dictionary.has("lastbahmut.01.clearance."+status.name().toLowerCase(java.util.Locale.ROOT)));
        assertTrue(dictionary.has("lastbahmut.01.work.crew"));
        for (var mode : ru.lastbahmut.economy.RearPlanner.Mode.values()) {
            label(dictionary,"rear."+mode.name());
            assertTrue(dictionary.has("lastbahmut.03.rear."+mode.name().toLowerCase(Locale.ROOT)+"Hint"));
        }
        for (var goal : ru.lastbahmut.economy.RearPlanner.Goal.values())
            label(dictionary,"rear."+goal.name());
        for (var status : ru.lastbahmut.economy.RearPlanner.Status.values())
            assertTrue(dictionary.has(status.key()));
        for (var signal : ru.lastbahmut.campaign.TeamSignals.Kind.values())
            assertTrue(dictionary.has(signal.key()));
        for (var status : ru.lastbahmut.campaign.TeamSignals.Status.values()) {
            assertTrue(dictionary.has(status.key()));
            if(status!=ru.lastbahmut.campaign.TeamSignals.Status.SENT)
                label(dictionary,"orders.signal."+status.name());
        }
        for (var gate : CommandPlan.Gate.values()) {
            label(dictionary, "desk.gate." + gate.name());
            label(dictionary, "map.gate." + gate.name());
            label(dictionary, "orders.next." + gate.name());
        }
        for (var form : CommandPlan.Formation.values()) {
            label(dictionary, "desk.formation." + form.name());
            label(dictionary, "orders." + form.name());
        }
        for (String id : List.of("mill", "blitz", "normal", "long")) {
            label(dictionary, "desk.profile." + id);
            for (var station : Workstations.all(BattleMap.load(id))) label(dictionary, "use.site." + station.id());
        }
    }
}

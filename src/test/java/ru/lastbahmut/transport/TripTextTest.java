package ru.lastbahmut.transport;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TripTextTest {
    @Test void sharedRouteUsesEachReadersLanguageAfterReload() {
        var trip = PassengerTrip.board(new PassengerTrip.Vehicle(0,"К цели · Деревня","",
                500.5,64, 100.5, 500.5, 695.5, 0, 0, .83), List.of(), -8_000_000L);
        trip.service("ride front 4");
        var json = new Gson();
        var copy = json.fromJson(json.toJson(trip), PassengerTrip.class);
        assertEquals("К цели · Деревня",TripText.forLanguage("ru_ru").title(copy));
        assertEquals("To objective · Village",TripText.forLanguage("en_us").title(copy));
        assertEquals("To objective · Village",TripText.forLanguage("de_de").title(copy));
        assertEquals("ride front 4",copy.service());
        assertEquals("К цели · Деревня",TripText.forLanguage("ru_ru").title(copy));
        assertThrows(IllegalArgumentException.class, () -> copy.service("ride fake player"));
    }
}

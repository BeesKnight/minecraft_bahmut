package ru.lastbahmut.api;

import java.util.List;
import ru.lastbahmut.api.FieldExchange.Cell;

/** A personal, time-limited estimate. The server owns the price, the route and the work ID. */
public record WorkOffer(long offerId, long workId, long validUntilTick, TerrainWindow.Versions versions,
                        String reasonKey, List<String> reasonArgs, Cell blockedAt, Kind kind,
                        List<Cell> points, String debrisId, Stage stage, List<Section> sections,
                        int objects, int cost, int available, int reserved, int crew, long ticks,
                        int progress, Materials expected, Materials credited, Trip trip,
                        boolean canAccept, boolean canCancel) {
    public enum Kind { ROAD, REPAIR, DEBRIS, AREA, SECTOR }
    public enum Stage { QUOTE, QUEUED, WORKING, DANGER, BLOCKED, FINISHED, CANCELLED }
    public record Section(Cell at, boolean blocked, boolean junction, boolean bridge) {}
    public record Materials(int wood, int stone, int iron) {}
    public record Trip(int length, long before, long after, long detour) {}

    public WorkOffer {
        reasonArgs = List.copyOf(reasonArgs);
        points = List.copyOf(points);
        sections = List.copyOf(sections);
    }
}

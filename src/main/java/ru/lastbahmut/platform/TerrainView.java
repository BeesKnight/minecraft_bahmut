package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.function.BiPredicate;
import ru.lastbahmut.engineering.clearance.Clearance;
import ru.lastbahmut.engineering.roads.RoadNetwork;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.debris.Debris;
import ru.lastbahmut.simulation.Navigation;

/** A single map window for one observer. Only the server supplies the visibility predicate. */
public record TerrainView(int revision, long roadRevision, long clearanceRevision, List<Column> columns) {
    public enum Road { NONE, ORIGINAL, RESERVED, PAVED, DAMAGED }

    /** A zero feet value means that there is no walkable surface. The original ground
     * is still useful to draw the relief behind a prop or a blocked passage. */
    public record Column(int x, int z, int ground, int feet, MapPlan.Tile surface, Road road,
                         String debrisId, Debris.Kind debrisKind) {}

    static TerrainView sample(Match match, int x, int z, int width, int length,
                              BiPredicate<Integer,Integer> visible) {
        var works = match.s.works.terrain;
        return sample(match.campaign.navigation(), works.roads, works.clearance, x, z, width, length, visible);
    }

    static TerrainView sample(Navigation nav, RoadNetwork roads, Clearance clearance, int x, int z,
                              int width, int length, BiPredicate<Integer,Integer> visible) {
        var map = nav.map();
        if (width < 1 || width > 32 || length < 1 || length > 32 || x < 0 || z < 0
                || x > map.width() - width || z > map.length() - length)
            throw new IllegalArgumentException("terrain.window");
        var plan = MapPlan.forMap(map);
        var debris = new HashMap<Integer,Debris>();
        for (var object : clearance.remaining()) {
            for (var block : object.blocks()) {
                int dx = block.x() - x, dz = block.z() - z;
                if (dx >= 0 && dx < width && dz >= 0 && dz < length)
                    debris.put(dz * width + dx, object);
            }
        }
        var result = new ArrayList<Column>();
        for (int dz = 0; dz < length; dz++) {
            for (int dx = 0; dx < width; dx++) {
                int u = x + dx, v = z + dz;
                if (!visible.test(u,v)) continue;
                int ground = map.feet(u,v);
                int feet = (int)nav.floor(u+.5,v+.5);
                var tile = nav.tileAt(u,(feet == 0 ? ground : feet)-1,v);
                var object = debris.get(dz * width + dx);
                Road road = roads.blocked(u,v) ? Road.DAMAGED : roads.paved(u,v) ? Road.PAVED
                        : roads.reserved(u,v) ? Road.RESERVED : plan.road(u,v) ? Road.ORIGINAL : Road.NONE;
                result.add(new Column(u,v,ground,feet,tile,road,
                        object == null ? "" : object.id(), object == null ? null : object.kind()));
            }
        }
        return new TerrainView(nav.revision(),roads.revision(),clearance.revision(),List.copyOf(result));
    }
}

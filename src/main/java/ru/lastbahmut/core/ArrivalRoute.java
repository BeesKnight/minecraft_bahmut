package ru.lastbahmut.core;

import java.util.Optional;
import ru.lastbahmut.arrival.scene.ConvoyRoute;
import ru.lastbahmut.maps.ConvoyApproach;
import ru.lastbahmut.maps.SiteAccess;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.simulation.Navigation;

/** Prepare once per departure geometry. A blocked road must leave the party at the station. */
public final class ArrivalRoute {
    private ArrivalRoute() {}

    private static ConvoyRoute.Point point(Routing.Position p) {
        return new ConvoyRoute.Point(p.x(),p.y(),p.z());
    }

    public static Optional<ConvoyRoute> winter(Navigation nav) {
        try {
            var approach=ConvoyApproach.winter(nav);
            var entrance=SiteAccess.entrances(nav.map(),"fort").getFirst();
            return Optional.of(new ConvoyRoute(approach.road().stream().map(ArrivalRoute::point).toList(),
                    approach.yard().stream().map(ArrivalRoute::point).toList(),point(Routing.Position.centre(entrance))));
        } catch (IllegalStateException unavailable) {
            if (!unavailable.getMessage().startsWith("convoy.")) throw unavailable;
            return Optional.empty();
        }
    }
}

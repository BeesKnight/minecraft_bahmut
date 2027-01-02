package ru.lastbahmut.maps;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.maps.routing.Routing.Position;
import ru.lastbahmut.simulation.Navigation;

/** The opening column runs along the winter fortress approach. Its axle line and
 * the independently reserved dismount positions use world-space feet coordinates. */
public record ConvoyApproach(List<Position> road, List<Position> yard) {
    public ConvoyApproach {
        road = List.copyOf(road);
        yard = List.copyOf(yard);
    }

    public static ConvoyApproach winter(Navigation nav) {
        var map = nav.map();
        if (!map.id().equals("long")) throw new IllegalArgumentException("convoy.profile");
        var gate = SiteAccess.entrances(map,"fort").getFirst();
        int centre = gate.x();
        int stop = gate.z()-23;
        int start = stop+240;
        var road = new ArrayList<Position>();
        for (int z=start;z>=stop;z--) {
            int feet = map.feet(centre,z);
            // The coach faces north. A full step under even one wheel is unsafe for the scene.
            for (int x=centre-1;x<=centre+1;x++) {
                if (nav.floor(x+.5,feet,z+.5)!=feet || !nav.fits(x+.5,feet,z+.5,.49,4))
                    throw new IllegalStateException("convoy.clearance "+x+","+z);
            }
            road.add(new Position(centre+.5,feet,z+.5));
        }
        var yard = new ArrayList<Position>();
        // Keep the entire centre corridor and the first five blocks in front of the horses clear.
        for (int z=stop+2;z<=gate.z()-6;z++) {
            for (int offset=4;offset<=10;offset++) {
                for (int side : new int[]{-1,1}) {
                    int x = centre+side*offset, feet = map.feet(x,z);
                    if (nav.floor(x+.5,feet,z+.5)==feet && nav.fits(x+.5,feet,z+.5,.35,2))
                        yard.add(new Position(x+.5,feet,z+.5));
                }
            }
        }
        if (yard.size()<76) throw new IllegalStateException("convoy.yard");
        return new ConvoyApproach(road,yard.subList(0,Math.min(256,yard.size())));
    }
}

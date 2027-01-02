package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.engineering.clearance.Clearance.Area;
import ru.lastbahmut.engineering.roads.RoadNetwork;
import ru.lastbahmut.engineering.roads.RoadNetwork.Node;
import ru.lastbahmut.maps.BattleMap;

/** Small, bounded wire format after the existing "works" command. No client prices or yields. */
record TerrainRequest(boolean road, boolean preview, boolean repair, long revision, int priority,
                      int cancel, List<Node> line, Area area) {
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("terrain.request");
    }
    private static int number(String value, int limit) {
        int n = Integer.parseInt(value);
        require(n >= 0 && n < limit);
        return n;
    }
    static TerrainRequest parse(BattleMap map, String[] a) {
        require(a.length >= 4 && a.length <= 4 + 2 * RoadNetwork.MAX_NODES);
        boolean road = a[0].equals("road");
        require(road || a[0].equals("clearance"));
        boolean preview = a[1].equals("quote") || a[1].equals("estimate-repair");
        boolean repair = a[1].equals("repair") || a[1].equals("estimate-repair");
        require(road || !repair);
        long version = preview ? 0 : Long.parseLong(a[2]);
        require(version >= 0);
        if (a[1].equals("cancel")) {
            int id = number(a[3], Integer.MAX_VALUE);
            require(id > 0 && a.length == 4);
            return new TerrainRequest(road, false, false, version, 0, id, List.of(), null);
        }
        require(preview || repair || a[1].equals("order"));
        int i = preview ? 2 : 4;
        int priority = preview ? 3 : number(a[3], 6);
        require(priority > 0 && i < a.length);
        if (road) {
            require((a.length-i)%2 == 0 && a.length-i >= (repair ? 2 : 4)
                    && a.length-i <= 2 * RoadNetwork.MAX_NODES);
            var nodes = new ArrayList<Node>();
            for (; i < a.length; i += 2)
                nodes.add(new Node(number(a[i], map.width()), number(a[i+1], map.length())));
            return new TerrainRequest(true, preview, repair, version, priority, 0, List.copyOf(nodes), null);
        }
        String shape = a[i++];
        Area area = switch (shape) {
            case "sector" -> {
                require(a.length == i+1);
                yield Area.sector(number(a[i], map.sectors()));
            }
            case "object" -> {
                require(a.length == i+1 && a[i].length() <= 96 && !a[i].isBlank());
                yield Area.object(a[i]);
            }
            case "box", "strip" -> {
                boolean strip = shape.equals("strip");
                require(a.length == i + (strip ? 5 : 4));
                int x1 = number(a[i], map.width()), z1 = number(a[i+1], map.length());
                int x2 = number(a[i+2], map.width()), z2 = number(a[i+3], map.length());
                yield strip ? Area.strip(x1,z1,x2,z2,number(a[i+4],33)) : Area.box(x1,z1,x2,z2);
            }
            default -> throw new IllegalArgumentException("terrain.area");
        };
        return new TerrainRequest(false, preview, false, version, priority, 0, List.of(), area);
    }
}

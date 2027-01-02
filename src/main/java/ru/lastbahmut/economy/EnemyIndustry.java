package ru.lastbahmut.economy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import ru.lastbahmut.maps.BattleMap;

/** Damage is attached to one site. Neither adjacent industries nor cargo already on the road disappear. */
public final class EnemyIndustry {
    private static final List<String> SITES = List.of("foundry","necropolis","camp","siege",
        "enemyStore","enemyBarracks","crossingTower2","largeSawmill");
    private final Map<String,Integer> repairs = new LinkedHashMap<>();

    public void hit(BattleMap map,double x,double z,double damage,double radius) {
        hit(map,x,z,damage,radius,true);
    }
    public void hit(BattleMap map,double x,double z,double damage,double radius,boolean humanGun) {
        if (!Double.isFinite(x) || !Double.isFinite(z) || !Double.isFinite(damage)
                || !Double.isFinite(radius) || damage <= 0 || radius <= 0) return;
        for (String id : SITES) {
            if(!humanGun && !id.equals("largeSawmill"))continue;
            var p = map.points().get(id);
            if (p == null) continue;
            double distance = Math.max(0,Math.hypot(p.x()-x,p.z()-z)-4);
            if (distance >= radius) continue;
            double impact = damage*(1-distance/radius);
            if (impact < 3) continue;
            // Each hit restarts the repair only up to the damage it actually inflicted.
            repairs.merge(id,Math.clamp((int)Math.ceil(impact*6),30,180),Math::max);
        }
    }

    public boolean running(String site) { return !repairs.containsKey(site); }
    public static boolean convertible(String site) {
        return switch(site) {case "foundry","siege","camp","necropolis" -> true;default -> false;};
    }
    public int repairSeconds(String site) { return repairs.getOrDefault(site,0); }
    public void second(Predicate<String> supplied) {
        repairs.entrySet().removeIf(entry -> {
            if (!supplied.test(entry.getKey())) return false;
            if (entry.getValue() <= 1) return true;
            entry.setValue(entry.getValue()-1);
            return false;
        });
    }

    public String report() {
        var line = new StringBuilder();
        repairs.forEach((site,left) -> {
            String name = switch (site) {
                case "largeSawmill" -> "большая лесопилка";
                case "foundry" -> "кузница";
                case "necropolis" -> "некрополь";
                case "camp" -> "лагерь";
                case "siege" -> "осадная мастерская";
                case "enemyStore" -> "склад";
                case "enemyBarracks" -> "казарма";
                default -> "башня связи";
            };
            line.append(" • ").append(name).append(" на ремонте ").append(left).append(" с");
        });
        return line.toString();
    }

    public void validate(BattleMap map) {
        repairs.forEach((site,left) -> {
            if (!SITES.contains(site) || !map.points().containsKey(site) || left < 1 || left > 180)
                throw new IllegalArgumentException("Повреждён ремонт вражеского узла");
        });
    }
}

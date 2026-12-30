package ru.lastbahmut.simulation;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;

/** Road waypoints are shared between live entities and the remote march. */
public final class March {
    private final int bridge, ford, road, width, length, radius;
    private BiPredicate<Double,Double> crater, smoke;

    public void terrain(BiPredicate<Double,Double> crater, BiPredicate<Double,Double> smoke) {
        this.crater = crater;
        this.smoke = smoke;
    }

    public double movement(double x,double z) {
        return crater != null && crater.test(x,z) ? .6 : 1;
    }

    /** Smoke can screen a unit anywhere along the ray. Adjacent fighters can still engage. */
    public boolean visible(double x,double z,double tx,double tz) {
        if (smoke == null) return true;
        double d = Math.hypot(tx-x,tz-z);
        if (d <= 3) return true;
        int n = (int)Math.ceil(d/2);
        for (int i=0;i<=n;i++) if (smoke.test(x+(tx-x)*i/n,z+(tz-z)*i/n)) return false;
        return true;
    }

    public March(BattleMap map) {
        bridge = map.point("bridge").z();
        ford = map.point("westA").x();
        road = map.point("bridge").x();
        width = map.width();
        length = map.length();
        radius = map.riverRadius();
    }

    public void move(Army army, boolean open, boolean hungry) {
        for (Squad s : army.squads()) {
            if (s.action.equals("patrol") && army.lead(s).distance2(s.patrolBack ? s.originX : s.x,
                    s.patrolBack ? s.originZ : s.z) < 9) s.patrolBack = !s.patrolBack;
            int slot = 0;
            for (long id : s.members) {
                Fighter f = army.fighter(id);
                if (s.leader == 0) {
                    f.targetX = f.x;
                    f.targetZ = f.z;
                    continue;
                }
                double tx = s.patrolBack ? s.originX : s.x, tz = s.patrolBack ? s.originZ : s.z;
                // Stagger the formation, leaving all assault positions within capture distance.
                double offsetX = slot % 5 - 2, offsetZ = (slot / 5 - 1) * (s.human ? -1 : 1);
                slot++;
                double side = Math.signum(f.z - bridge);
                boolean cross = (tz - bridge) * side <= 0 || Math.abs(f.z - bridge) <= radius + 1;
                if (cross && Math.abs(tz - bridge) > radius + 1) {
                    double pathX = open ? road : ford;
                    if (Math.abs(f.x - pathX) > 2.8 && Math.abs(f.z - bridge) > radius) {
                        tx = pathX;
                        tz = f.z;
                        offsetZ = 0;
                    } else {
                        tx = pathX;
                        tz = bridge + Math.signum(tz - bridge)*(radius + 8);
                    }
                } else if (Math.abs(f.z - tz) > 65) {
                    // Follow the arterial road rather than cutting diagonally through the fortress wall.
                    if (Math.abs(f.x - road) > 3.5) {
                        tx = road;
                        tz = f.z;
                        offsetZ = 0;
                    } else {
                        tx = road;
                        tz += Math.signum(f.z-tz) * 55;
                    }
                } else if (f.role.equals("spider") && Math.abs(f.z-tz) > 16) {
                    // Fan out once clear of bridges and gates, then converge on the objective.
                    offsetX += (f.id%2 == 0 ? 1 : -1)*14;
                } else if (f.archer() && f.arrows > 0 && s.assault() && Math.abs(f.z-tz) > 24) {
                    offsetZ += s.human ? -5 : 5;
                }
                f.targetX = Math.clamp(tx + offsetX, 1, width - 1);
                f.targetZ = Math.clamp(tz + offsetZ, 1, length - 1);
                if (f.local) continue; // the platform alone moves an active entity
                double distance = Math.sqrt(f.distance2(f.targetX, f.targetZ));
                if (distance == 0) continue;
                double pace = f.role.equals("spider") ? .16 : f.heavy() ? .126 : .139;
                double speed = pace * (f.human && hungry ? .7 : 1) * movement(f.x,f.z);
                double portion = Math.min(1, speed / distance);
                f.x += (f.targetX - f.x) * portion;
                f.z += (f.targetZ - f.z) * portion;
            }
        }
    }

    /** One simultaneous exchange per second. Never applies remote combat to a live entity. */
    public static void combat(Army army, long time, boolean hungry, Consumer<String> message) {
        combat(army,time,hungry,message,null);
    }

    public static void combat(Army army, long time, boolean hungry, Consumer<String> message, March terrain) {
        Map<Long,Double> hits = new HashMap<>();
        for (Fighter f : army.fighters()) {
            if (f.local) continue;
            boolean shoot = f.archer() && f.arrows > 0;
            double range = shoot ? 24 * 24 : 4 * 4;
            Fighter target = null;
            for (Fighter other : army.fighters()) {
                if (other.local || other.human == f.human || Math.abs(other.z - f.z) > 24) continue;
                double d = f.distance2(other.x, other.z);
                if (d < range && (terrain == null || terrain.visible(f.x,f.z,other.x,other.z))) {
                    range = d;
                    target = other;
                }
            }
            if (target == null) continue;
            if (shoot) f.arrows--;
            double damage = shoot ? 3 : switch (f.role) {
                case "ravager" -> 7;
                case "heavy", "vindicator" -> 4.5;
                case "gunner", "witch", "sapper" -> 2;
                default -> 3.5;
            };
            if (target.heavy()) damage *= .7;
            if (f.human && hungry) damage *= .8;
            if (army.squad(target.squad).pinned()) damage *= .85;
            hits.merge(target.id, damage, Double::sum);
        }
        hits.forEach((id, damage) -> {
            Fighter f = army.fighter(id);
            if ((f.health -= damage) <= 0) army.kill(id, time, message);
        });
    }
}

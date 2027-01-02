package ru.lastbahmut.simulation;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;

/** Road waypoints are shared between live entities and the remote march. */
public final class March {
    private final int width, length;
    private final boolean winter;
    private Winter.Forecast sky;
    private long tick;

    public void weather(long ticks) {
        weather(ticks,Winter.Mode.DYNAMIC);
    }

    public void weather(long ticks,Winter.Mode mode) {
        tick=ticks;
        if(!winter)return;
        navigation.weather(mode);
        sky=Winter.at(ticks,mode);
    }

    public int sight(int clearRange) { return sky==null ? clearRange : sky.sight(clearRange); }
    private final Navigation navigation;
    public final Tactics tactics;
    public final AssaultSupport support;
    private final Drill drill;
    private final Garrison garrison;
    public Navigation navigation() { return navigation; }
    private BiPredicate<Double,Double> crater, smoke;

    public void terrain(BiPredicate<Double,Double> crater, BiPredicate<Double,Double> smoke) {
        this.crater = crater;
        this.smoke = smoke;
    }

    public double movement(double x,double z) {
        return crater != null && crater.test(x,z) ? .6 : 1;
    }

    public boolean visible(double x,double z,double tx,double tz) {
        double y=navigation.floor(x,z),ty=navigation.floor(tx,tz);
        return y>0 && ty>0 && visible(x,y+1.5,z,tx,ty+1.5,tz);
    }

    /** Explicit ray endpoints in world coordinates, e.g. eyes on a gallery and a target in a trench. */
    public boolean visible(double x,double y,double z,double tx,double ty,double tz) {
        return clearAir(x,y,z,tx,ty,tz) && navigation.visible(x,y,z,tx,ty,tz);
    }

    /** For a ray already clipped to the first solid surface. Smoke and snow still limit sight. */
    public boolean clearAir(double x,double z,double tx,double tz) {
        return clearAir(x,navigation.floor(x,z)+1.5,z,tx,navigation.floor(tx,tz)+1.5,tz);
    }
    public boolean clearAir(double x,double y,double z,double tx,double ty,double tz) {
        double dx=tx-x,dy=ty-y,dz=tz-z;
        double distance2=dx*dx+dy*dy+dz*dz;
        int range=sight(96);
        if(!Double.isFinite(distance2) || sky!=null && distance2>range*range)return false;
        if(distance2<=9)return true;
        var clouds=navigation.clouds();
        if(clouds!=null) {
            // Closest point on the finite ray to each cloud, including both endpoints.
            for(var c:clouds) {
                double u=c.x()-x,v=c.y()-y,w=c.z()-z;
                double t=Math.clamp((u*dx+v*dy+w*dz)/distance2,0,1);
                u-=t*dx;v-=t*dy;w-=t*dz;
                if(u*u+v*v+w*w<=64)return false;
            }
        } else if(smoke!=null) {
            int steps=(int)Math.ceil(Math.sqrt(distance2)/2);
            for(int i=0;i<=steps;i++)if(smoke.test(x+dx*i/steps,z+dz*i/steps))return false;
        }
        return true;
    }

    public March(BattleMap map) {
        winter=map.id().equals("long");
        navigation=new Navigation(map);
        weather(0);
        drill=new Drill(navigation);
        garrison=new Garrison(navigation,map);
        tactics=new Tactics(map,navigation);
        support=new AssaultSupport(this,map);
        width = map.width();
        length = map.length();
    }

    public void move(Army army, boolean open, boolean hungry) {
        move(army,open,hungry,null);
    }

    public void move(Army army, boolean open, boolean hungry,ru.lastbahmut.solo.Solo solo) {
        navigation.bridge(open);
        navigation.advance();
        garrison.update(army);
        for (Squad s : army.squads()) {
            if (s.leader!=0 && s.action.equals("patrol") && army.lead(s).distance2(s.patrolBack ? s.originX : s.x,
                    s.patrolBack ? s.originZ : s.z) < 9) s.patrolBack = !s.patrolBack;
            double tx = s.patrolBack ? s.originX : s.x, tz = s.patrolBack ? s.originZ : s.z;
            boolean controlled=s.leader!=0 && s.human && !s.guard();
            if (controlled) drill.begin(army,s,tx,tz);
            int slot = 0;
            for (long id : s.members) {
                Fighter f = army.fighter(id);
                // Stagger the formation, leaving all assault positions within capture distance.
                double offsetX = slot % 5 - 2, offsetZ = (slot / 5 - 1) * (s.human ? -1 : 1);
                if (controlled) {
                    drill.offset(f,slot);
                    offsetX=drill.x;
                    offsetZ=drill.z;
                }
                slot++;
                if (f.role.equals("spider") && Math.abs(f.z-tz) > 16 && Math.abs(f.z-tz) <= 65) {
                    // Fan out once clear of bridges and gates, then converge on the objective.
                    offsetX += (f.id%2 == 0 ? 1 : -1)*14;
                } else if (f.archer() && f.arrows > 0 && s.assault() && Math.abs(f.z-tz)>24 && Math.abs(f.z-tz)<=65) {
                    offsetZ += s.human ? -5 : 5;
                }
                f.targetX = tx+offsetX;
                f.targetZ = tz+offsetZ;
                if (controlled) drill.assign(s.plan,f,tx,tz);
                tactics.position(s,f,offsetX,offsetZ);
                support.direct(f,s);
                // A long column must not leave the last ranks outside the barracks.
                if(s.demobilizing) {
                    f.targetX=tx+(slot-1)%4-1.5;
                    f.targetZ=tz+(slot-1)/4-1.5;
                }
                // Apply the medic's XYZ destination and formation hold after tactical orders.
                army.adjustTarget(s,f);
                f.targetX = Math.clamp(f.targetX, 1, width - 1);
                f.targetZ = Math.clamp(f.targetZ, 1, length - 1);
                if(controlled) navigation.observe(f);
                if (f.local) continue; // the platform alone moves an active entity
                double ty=navigation.target(f);
                if (f.distance2(f.targetX,f.targetZ)==0 && (ty==0 || navigation.feet(f)==ty)) {
                    navigation.settle(f);
                    continue;
                }
                double pace = f.role.equals("spider") ? .16 : f.heavy() ? .126 : .139;
                if(solo!=null && s.action.equals("follow"))pace*=solo.pace(s.id,f.x,f.z);
                double speed = pace * (f.human && hungry ? .7 : 1) * movement(f.x,f.z);
                if(f.targetX==f.engagement.moveX() && f.targetZ==f.engagement.moveZ())
                    speed=Math.max(speed,f.engagement.recoilSpeed(tick));
                var next=navigation.step(f.id,f.x,navigation.feet(f),f.z,f.targetX,ty,f.targetZ,speed,f.role);
                f.x=next.x();
                f.z=next.z();
                navigation.moved(f,next.y());
            }
            if (controlled) s.plan.assigned=true;
        }
    }

    /** One simultaneous exchange per second. Never applies remote combat to a live entity. */
    public static void combat(Army army, long time, boolean hungry, Consumer<String> message) {
        combat(army,time,hungry,message,null);
    }

    public static void combat(Army army, long time, boolean hungry, Consumer<String> message, March terrain) {
        Map<Long,Double> hits = new HashMap<>();
        for (Fighter f : army.fighters()) {
            if (f.local || f.shelterUntil>time) continue;
            boolean shoot = f.archer() && f.arrows > 0;
            int radius=shoot ? (terrain==null ? 24 : terrain.sight(24)) : 4;
            double range = radius*radius;
            Fighter target = null;
            double y=terrain==null?0:terrain.navigation.feet(f);
            for (Fighter other : army.fighters()) {
                if (other.local || other.human == f.human || Math.abs(other.z - f.z) > 24) continue;
                double d = f.distance2(other.x, other.z);
                if(d>=range)continue;
                double ty=terrain==null?0:terrain.navigation.feet(other);
                d+=(ty-y)*(ty-y);
                if (d < range && (terrain == null || y>0 && ty>0 && terrain.visible(f.x,y+1.5,f.z,other.x,ty+1.5,other.z))) {
                    range = d;
                    target = other;
                }
            }
            if (target == null) continue;
            f.service++;
            if (terrain!=null) terrain.tactics.contact(army.squad(f.squad),time);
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

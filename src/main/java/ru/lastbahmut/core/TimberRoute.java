package ru.lastbahmut.core;

import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.SiteAccess;
import ru.lastbahmut.maps.routing.Routing;

/** First winter timber run. The dispatcher owns cargo, authorisation and accounting.
 * Only the physical position and the remaining travel estimate survive a reload.
 * Never persist a search frontier or a terrain revision from the previous world. */
public final class TimberRoute {
    public static final Routing.Profile CART = Routing.Profile.wagon(.3, .15);
    private double y, remaining = -1;
    private float yaw;
    private Routing.Status state = Routing.Status.CALCULATING;

    public TimberRoute(BattleMap map) { y = store(map).y(); }

    public static Routing.Position store(BattleMap map) {
        return Routing.Position.centre(map.spawn(true));
    }

    public static Routing.Position gate(BattleMap map) {
        return Routing.Position.centre(SiteAccess.entrances(map,"fort").getFirst());
    }

    public static Routing.Position loading(BattleMap map) {
        return Routing.Position.centre(map.point("sawmill").offset(0,0,9));
    }

    private static long key(long id) { return Long.MIN_VALUE / 2 + id; }

    public void forget(Routing routes,long id) {
        routes.forget(key(id));
    }

    public void turnaround() {
        remaining = -1;
        state = Routing.Status.CALCULATING;
    }

    public Routing.Position advance(Routing routes,long id,double x,double z,Routing.Position goal) {
        var from = new Routing.Position(x,y,z);
        var next = routes.step(key(id),from,goal,0,CART,Routing.Conditions.OPEN);
        state = routes.status(key(id));
        double ticks = routes.cartTicks(key(id));
        remaining = Double.isFinite(ticks) ? ticks : -1;
        if (next.x()!=x || next.z()!=z)
            yaw = (float)Math.toDegrees(Math.atan2(x-next.x(),next.z()-z));
        y = next.y();
        return next;
    }

    public record View(Routing.Position position, Routing.Status status, double remainingTicks, float yaw) {}
    public View view(double x,double z) {
        return new View(new Routing.Position(x,y,z),state,remaining,yaw);
    }

    public void validate() {
        if (state==null || !Double.isFinite(y) || y<=0 || y>320 || !Float.isFinite(yaw)
                || !Double.isFinite(remaining) || !(switch (state) {
                    case CALCULATING, NO_PATH -> remaining==-1;
                    case READY -> remaining>0;
                    case ARRIVED -> remaining==0;
                })) throw new IllegalArgumentException("Invalid timber route");
    }
}

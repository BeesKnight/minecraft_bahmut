package ru.lastbahmut.platform;

import java.util.Map;
import java.util.function.ToIntBiFunction;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.evacuation.Hamlet;
import ru.lastbahmut.maps.routing.Routing;

/** Campaign bindings used by the server, including when the wagon is outside loaded chunks. */
record HamletRoute(Campaign campaign, ToIntBiFunction<Double,Double> escorts) implements Hamlet.Services {
    private static final long JOURNEY = Long.MIN_VALUE / 8;
    private static final Routing.Profile WAGON = Routing.Profile.wagon(.4, .2);
    @Override public boolean crew(boolean hire) {return campaign.hamletCrew(hire);}
    @Override public boolean deliver(Hamlet.Cargo cargo) {
        return switch(cargo) {
            case FIRST,SECOND -> campaign.ready("hospital") && campaign.hamletPatient(cargo.ordinal());
            case GRAIN -> campaign.ready("store") && campaign.logistics().open(0)
                    && campaign.logistics().deposit(0,Map.of(Depot.Item.GRAIN,80));
            case TOOLS -> campaign.ready("store") && campaign.logistics().open(0);
        };
    }
    @Override public boolean clear(double x,double z,double toX,double toZ) {
        return campaign.navigation().clear(x,z,toX,toZ);
    }
    @Override public Routing.Position step(Routing.Position from, double tx, double tz) {
        var navigation = campaign.navigation();
        var routing = navigation.routing();
        if (from.y() == 0) from = new Routing.Position(from.x(), navigation.floor(from.x(),from.z()), from.z());
        var target = new Routing.Position(tx, navigation.floor(tx,tz), tz);
        var next = routing.step(JOURNEY, from, target, 0, WAGON, Routing.Conditions.OPEN);
        return routing.status(JOURNEY) == Routing.Status.NO_PATH ? null : next;
    }
    @Override public boolean exposed(double x,double z) {
        if(campaign.preparationLeft()>0)return false;
        int force=0;
        int feet=campaign.navigation().floor(x, campaign.navigation().map().feet((int)x,(int)z), z);
        if (feet == 0) return false;
        for(var unit:campaign.units()) {
            if(Math.hypot(unit.x()-x,unit.z()-z)>20 || unit.health()<=0
                    || !campaign.navigation().visible(unit.x(),unit.y()+1.5,unit.z(),x,feet+1.4,z))continue;
            force+=unit.human()?-1:1;
        }
        return force>0 && force>escorts.applyAsInt(x,z);
    }
}

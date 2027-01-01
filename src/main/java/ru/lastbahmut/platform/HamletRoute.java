package ru.lastbahmut.platform;

import java.util.Map;
import java.util.function.ToIntBiFunction;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.evacuation.Hamlet;

/** Campaign bindings used by the server, including when the wagon is outside loaded chunks. */
record HamletRoute(Campaign campaign, ToIntBiFunction<Double,Double> escorts) implements Hamlet.Services {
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
    @Override public boolean exposed(double x,double z) {
        if(campaign.preparationLeft()>0)return false;
        int force=0;
        for(var unit:campaign.units()) {
            if(Math.hypot(unit.x()-x,unit.z()-z)>20 || unit.health()<=0
                    || !campaign.navigation().visible(unit.x(),unit.z(),x,z))continue;
            force+=unit.human()?-1:1;
        }
        return force>0 && force>escorts.applyAsInt(x,z);
    }
}

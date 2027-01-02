package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.FirstDelivery;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.medical.Rescue.Leg;
import ru.lastbahmut.transport.PassengerTrip;
import ru.lastbahmut.transport.TripText;

/** One entry per friendly vehicle, including those that cannot take a passenger. */
final class TripBriefing {
    private TripBriefing() {}
    static List<String> lines(Campaign campaign,Map<String,PassengerTrip> rides,
                              Function<String,String> name,PassengerTrip.Vehicle works) {
        return lines(campaign,rides,name,works,TripText.forLanguage("ru_ru"));
    }
    static List<String> lines(Campaign campaign,Map<String,PassengerTrip> rides,
                              Function<String,String> name,PassengerTrip.Vehicle works,TripText locale) {
        var lines=new ArrayList<String>();
        var riders=new HashMap<Long,String>();
        for(var entry:rides.entrySet()) {
            var r=entry.getValue();
            var names=r.seats().riders().stream().map(id->name.apply(id.toString())).toList();
            var player=names.isEmpty()?name.apply(entry.getKey()):String.join(", ",names);
            if(r.ambulance())player=locale.text("pair",player,name.apply(r.seats().patient().toString()));
            if(r.vehicle()!=0)riders.merge(r.vehicle(),player,(a,b)->a+", "+b);
            else {
                int seconds=r.seconds(campaign.ticks());
                String state=r.leaving()?locale.text("brief.unloading"):seconds<0?
                        locale.text(r.status(campaign.navigation().map(),campaign.bridgeOpen())):locale.text("brief.seconds",seconds);
                lines.add(player+" → "+locale.title(r)+" · "+state);
            }
        }
        var addresses=new HashMap<Long,String>();
        for(var t:campaign.logistics().trips())addresses.put(t.id()," → "+locale.text("brief.store",t.target()));
        for(var t:campaign.logistics().firstDeliveries(campaign::ready))
            if(t.phase()==FirstDelivery.Phase.PICKUP || t.phase()==FirstDelivery.Phase.HAUL)
                addresses.put(t.trip()," · "+locale.text("brief.first",Logistics.name(t.type().product))+" → "+locale.text("brief.store",t.destination()));
        // The shipment register already includes ordinary freight and manual dispatches.
        // A first delivery and a spare seat both refer to that same vehicle ID.
        for(var t:campaign.convoys())if(t.human())
            lines.add(locale.text("brief.freight",t.id())+" · "+t.cargo()+at(t.x(),t.z())+addresses.getOrDefault(t.id(),"")
                    +passenger(locale,riders,t.id()));
        for(var t:campaign.rescue().wagons())
            lines.add(locale.text("brief.ambulance",t.id())+" · "+stage(locale,t.leg())+at(t.x(),t.z())
                    +" · "+locale.text("brief.casualties",t.aboard(),t.reserved()));
        for(var t:campaign.withdrawal().wagons())
            lines.add(locale.withdrawal(t.labelKey(),t.labelArgs())+(t.staging()?"":at(t.x(),t.z()))
                    +(t.relief()?"":" · "+locale.text("brief.load",t.boxes(),t.passengers())));
        if(works!=null)lines.add(works.title()+" · "+works.status()+at(works.x(),works.z())
                +" → "+(int)works.endX()+" / "+(int)works.endZ()+passenger(locale,riders,works.id()));
        riders.forEach((id,player)->lines.add(locale.text("brief.ended",player,Math.abs(id))));
        return List.copyOf(lines);
    }

    private static String at(double x,double z) { return " · "+(int)x+" / "+(int)z; }
    static String stage(Leg stage) {
        return stage(TripText.forLanguage("ru_ru"),stage);
    }
    static String stage(TripText locale,Leg stage) {
        return locale.text("leg."+stage.name().toLowerCase(java.util.Locale.ROOT));
    }
    private static String passenger(TripText locale,Map<Long,String> riders,long id) {
        var player=riders.remove(id);
        return player==null?"":" · "+locale.text("brief.rider",player);
    }
}

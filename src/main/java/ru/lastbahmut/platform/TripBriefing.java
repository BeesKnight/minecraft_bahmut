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

/** One entry per friendly vehicle, including those that cannot take a passenger. */
final class TripBriefing {
    private TripBriefing() {}
    static List<String> lines(Campaign campaign,Map<String,PassengerTrip> rides,
                              Function<String,String> name,PassengerTrip.Vehicle works) {
        var lines=new ArrayList<String>();
        var riders=new HashMap<Long,String>();
        for(var entry:rides.entrySet()) {
            var r=entry.getValue();
            var player=name.apply(entry.getKey());
            if(r.vehicle()!=0)riders.put(r.vehicle(),player);
            else lines.add(player+" → "+r.title()+" · "+(r.leaving()?"высадка":r.seconds(campaign.ticks())+" с"));
        }
        var addresses=new HashMap<Long,String>();
        for(var t:campaign.logistics().trips())addresses.put(t.id()," → склад №"+t.target());
        for(var t:campaign.logistics().firstDeliveries(campaign::ready))
            if(t.phase()==FirstDelivery.Phase.PICKUP || t.phase()==FirstDelivery.Phase.HAUL)
                addresses.put(t.trip()," · первая партия "+Logistics.name(t.type().product)+" → склад №"+t.destination());
        // The shipment register already includes ordinary freight and manual dispatches.
        // A first delivery and a spare seat both refer to that same vehicle ID.
        for(var t:campaign.convoys())if(t.human())
            lines.add("Обоз №"+t.id()+" · "+t.cargo()+at(t.x(),t.z())+addresses.getOrDefault(t.id(),"")
                    +passenger(riders,t.id()));
        for(var t:campaign.rescue().wagons())
            lines.add("Санитарный №"+t.id()+" · "+stage(t.leg())+at(t.x(),t.z())
                    +" · на борту "+t.aboard()+" · ждут "+t.reserved());
        for(var t:campaign.withdrawal().wagons())
            lines.add((t.relief()?"Помощь":"Отход")+" №"+t.id()%100+" · "+t.phase()+at(t.x(),t.z())
                    +(t.relief()?"":" · ящиков "+t.boxes()+" · раненых "+t.passengers()));
        if(works!=null)lines.add(works.title()+" · "+works.status()+at(works.x(),works.z())
                +" → "+(int)works.endX()+" / "+(int)works.endZ()+passenger(riders,works.id()));
        riders.forEach((id,player)->lines.add(player+" · ждёт высадки · рейс №"+Math.abs(id)+" завершён"));
        return List.copyOf(lines);
    }

    private static String at(double x,double z) { return " · "+(int)x+" / "+(int)z; }
    static String stage(Leg stage) {
        return switch(stage) {
            case OUT -> "на вызов";
            case FETCH -> "поиск";
            case CARRY -> "носилки";
            case LOAD -> "погрузка";
            case RETURN -> "к месту лечения";
            case UNLOAD -> "приёмка";
        };
    }
    private static String passenger(Map<Long,String> riders,long id) {
        var player=riders.remove(id);
        return player==null?"":" · пассажир "+player;
    }
}

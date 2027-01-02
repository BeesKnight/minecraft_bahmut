package ru.lastbahmut.platform;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.transport.PassengerTrip;
import ru.lastbahmut.transport.TripText;

import static org.junit.jupiter.api.Assertions.*;

class TripBriefingTest {
    private static Campaign party() {
        var c=Campaign.start("long",1,3,4107);
        c.roster(List.of("a","b","c"));
        c.commanders("a","");
        return c;
    }

    @Test void freightAndConstructionHitchhikersDoNotAddAnotherVehicleAndManualCartsStayVisible() {
        var c=party();
        // Keep the three dispatches on the actual road outside the fortress.
        int target=c.logistics().create(500,170,100);
        assertTrue(c.logistics().order(Logistics.Mode.ONCE,0,target,Item.FOOD,30,30,2,Transport.WAGON,0,
                Logistics.Path.AUTO,null,60,"a")>0);
        assertTrue(c.logistics().order(Logistics.Mode.ONCE,0,target,Item.ARROWS,64,64,2,Transport.HANDCART,0,
                Logistics.Path.AUTO,null,60,"")>0);
        assertTrue(c.logistics().order(Logistics.Mode.ONCE,0,target,Item.IRON,16,16,2,Transport.WAGON,0,
                Logistics.Path.AUTO,null,60,"")>0);
        var online=List.of(new Campaign.Player("a",500,100,true));
        for(int i=0;i<240 && c.logistics().trips().size()<3;i++)c.tick(online,List.of());
        assertEquals(3,c.logistics().trips().size(),c.logistics().orders().toString());
        assertEquals(1,c.passengerVehicles().size());
        var works=new PassengerTrip.Vehicle(-2,"Строители","За материалами",500,64,100,500,170,0,3,.49);
        var freight=c.passengerVehicles().getFirst();
        var rides=Map.of("b",PassengerTrip.board(freight,List.of(),-1),"c",PassengerTrip.board(works,List.of(),-2));
        assertTrue(c.logistics().control(freight.id(),"pause",-1));
        var lines=TripBriefing.lines(c,rides,id->id,works);
        assertEquals(4,lines.size(),lines.toString());
        assertEquals(3,lines.stream().filter(s->s.contains("склад №"+target)).count());
        assertEquals(1,lines.stream().filter(s->s.contains("пассажир b") && s.contains("Стоп")).count());
        assertEquals(1,lines.stream().filter(s->s.contains("пассажир c") && s.contains("Строители")).count());
        assertEquals(lines,TripBriefing.lines(Campaign.load(c.save()),rides,id->id,works));
    }

    @Test void independentMedicalAndWithdrawalVehicleNumbersMustNotMaskEachOther() {
        var c=party();
        assertTrue(c.skipPreparation());
        var online=List.of(new Campaign.Player("a",500,100,true));
        for(int i=0;i<20;i++)c.tick(online,List.of());
        int target=c.logistics().create(540,125,100);
        c.withdraw("a",("withdraw move 0 "+target+" 180 1 bridge 1 food").split(" "));
        for(int i=0;i<1200 && c.withdrawal().wagons().getFirst().staging();i++)c.tick(online,List.of());
        var wagon=c.withdrawal().wagons().getFirst();
        assertFalse(wagon.staging(),"The cart has not reached a physical position");
        c.withdrawal().impact(wagon.x(),wagon.z(),5,c.ticks(),t->{});
        c.withdraw("a","withdraw tow 1".split(" "));
        long casualty=c.units().stream().filter(Campaign.Unit::human).findFirst().orElseThrow().id();
        c.killed(casualty);
        c.rescue(casualty);
        var lines=TripBriefing.lines(c,Map.of(),id->id,null);
        assertTrue(lines.stream().anyMatch(s->s.contains("Санитарный №1")),lines.toString());
        assertTrue(lines.stream().anyMatch(s->s.contains("Отход №1")));
        assertTrue(lines.stream().anyMatch(s->s.contains("Помощь №1")));
        var english=TripBriefing.lines(c,Map.of(),id->id,null,TripText.forLanguage("en_us"));
        assertTrue(english.stream().anyMatch(s->s.contains("Withdrawal 1")),english.toString());
        assertTrue(english.stream().anyMatch(s->s.contains("Relief 1")),english.toString());
        assertEquals(lines,TripBriefing.lines(Campaign.load(c.save()),Map.of(),id->id,null));
    }

    @Test void firstShipmentIsAnnotatedOnce() {
        var c=party();
        assertTrue(c.skipPreparation());
        var squad=List.of(new Campaign.Player("a",508,750,true));
        for(int i=0;i<1910;i++) {
            if(i%20==0)for(var f:c.units())
                if(!f.human() && Math.hypot(f.x()-508,f.z()-750)<120)c.killed(f.id());
            c.tick(squad,List.of());
        }
        assertTrue(c.startShift("a",1));
        for(int i=0;i<13000 && c.logistics().firstDeliveries(c::ready).getFirst().trip()==0;i++) {
            if(i%100==0)for(var f:c.units())
                if(!f.human() && f.z()<1200)c.killed(f.id());
            c.tick(squad,List.of());
        }
        var shipment=c.logistics().firstDeliveries(c::ready).getFirst();
        assertTrue(shipment.trip()>0);
        var lines=TripBriefing.lines(c,Map.of(),id->id,null);
        assertEquals(c.convoys().stream().filter(Campaign.Convoy::human).count(),lines.size());
        assertEquals(1,lines.stream().filter(s->s.startsWith("Обоз №"+shipment.trip()+" · ")
                && s.contains("первая партия") && s.contains("склад №"+shipment.destination())).count());
    }
    @Test void enemyTrafficIsPrivate() {
        var c=party();
        var online=List.of(new Campaign.Player("a",500,100,true));
        for(int i=0;i<3600;i++)c.tick(online,List.of());
        var lines=TripBriefing.lines(c,Map.of(),id->id,null);
        assertTrue(c.convoys().stream().anyMatch(v->!v.human()));
        for(var t:c.convoys())if(!t.human())assertFalse(lines.stream().anyMatch(s->s.startsWith("Обоз №"+t.id()+" · ")));
    }

    @Test void aSharedCoachHasOneLineAndListsEveryRiderAcrossReload() {
        var campaign=party();
        var trip=PassengerTrip.board(new PassengerTrip.Vehicle(0,"Север","",500.5,64,100.5,500.5,410.5,0,0,.83),
                List.of(1L),-15);
        var first=java.util.UUID.randomUUID();
        var second=java.util.UUID.randomUUID();
        assertTrue(trip.seats().reserve(first,null,0));
        assertTrue(trip.seats().reserve(second,null,1));
        var gson=new com.google.gson.Gson();
        var restored=gson.fromJson(gson.toJson(trip),PassengerTrip.class);
        var labels=Map.of(first.toString(),"Ada",second.toString(),"Ben");
        var lines=TripBriefing.lines(campaign,Map.of("-15",restored),labels::get,null);
        assertEquals(1,lines.size());
        assertTrue(lines.getFirst().startsWith("Ada, Ben → Север"));
    }
}

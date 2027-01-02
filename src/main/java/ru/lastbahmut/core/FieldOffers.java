package ru.lastbahmut.core;

import java.util.*;
import ru.lastbahmut.api.FieldExchange.*;
import ru.lastbahmut.api.TransportView;

/** One transient book per member. The dispatcher must still validate the live target at execution. */
public final class FieldOffers {
    private record Entry(Offer offer,String booking) {}
    private final Map<UUID,Entry> entries=new LinkedHashMap<>();
    private static final long TTL=60;

    public List<Offer> publish(String campaign,long revision,long tick,List<TransportView.Option> options,
                               java.util.function.IntBinaryOperator feet) {
        var fresh=new LinkedHashMap<UUID,Entry>();
        for(var option:options) {
            if(!option.enabled() || fresh.size()>=16) continue;
            var parts=option.action().split(" ");
            if(parts.length!=3 || !parts[0].equals("ride"))continue;
            Action kind=switch(parts[1]) { case "board" -> Action.BOARD; case "join" -> Action.JOIN; default -> null; };
            if(kind==null || option.terms().isEmpty())continue;
            long target;
            try { target=Long.parseLong(parts[2]); } catch(NumberFormatException ignored) { continue; }
            var key=option.booking();
            int y=feet.applyAsInt(option.x(),option.z());
            if(y==0)continue;
            var old=entries.values().stream().filter(e->e.booking.equals(key) && valid(e.offer,campaign,revision,tick))
                    .findFirst().orElse(null);
            var offer=new Offer(old==null?UUID.randomUUID():old.offer.id(),campaign,revision,
                    old==null?tick+TTL:old.offer.validUntilTick(),kind,target,0,List.of(new Cell(option.x(),y,option.z())),
                    Hand.MAIN,0,1,"",true);
            fresh.put(offer.id(),new Entry(offer,key));
        }
        entries.clear();
        entries.putAll(fresh);
        return entries.values().stream().map(Entry::offer).toList();
    }

    private boolean valid(Offer o,String campaign,long revision,long tick) {
        return o.campaignId().equals(campaign) && o.revision()==revision
                && tick>=o.validUntilTick()-TTL && tick<o.validUntilTick();
    }

    public Optional<String> consume(UUID id,String campaign,long revision,long tick) {
        var e=entries.remove(id);
        return e!=null && valid(e.offer,campaign,revision,tick)?Optional.of(e.booking):Optional.empty();
    }
}

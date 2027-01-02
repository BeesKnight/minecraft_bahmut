package ru.lastbahmut.client.interactions;

import java.util.List;
import java.util.Optional;
import ru.lastbahmut.api.FieldExchange.Action;
import ru.lastbahmut.api.FieldExchange.Hand;
import ru.lastbahmut.api.FieldExchange.Offer;
import ru.lastbahmut.api.TransportView.Option;

/** Bind a transport row to one server-issued boarding action in the same snapshot. */
public final class Boarding {
    private Boarding() {}

    public static boolean planned(Option option) {
        String action=option.action();
        return action.equals("ride home") || action.startsWith("ride return ") || action.startsWith("ride squad ")
                || action.startsWith("ride front ") || action.startsWith("ride aid ");
    }

    public static Optional<Offer> find(Option option,List<Offer> offers,String campaign,long revision,long tick) {
        if(!option.enabled() || option.terms().isEmpty())return Optional.empty();
        Offer match=null;
        for(var offer:offers) {
            String prefix=switch(offer.action()) {
                case Action.BOARD -> "ride board ";
                case Action.JOIN -> "ride join ";
                default -> null;
            };
            if(prefix==null || !option.action().equals(prefix+offer.target())
                    || !campaign.equals(offer.campaignId()) || revision!=offer.revision() || tick>=offer.validUntilTick()
                    || offer.cells().stream().noneMatch(c->c.x()==option.x() && c.z()==option.z()))continue;
            if(match!=null || offer.id()==null || !offer.refusalKey().isEmpty() || offer.hand()!=Hand.MAIN
                    || offer.cost()!=0 || offer.seats()!=1)return Optional.empty();
            match=offer;
        }
        return Optional.ofNullable(match);
    }
}

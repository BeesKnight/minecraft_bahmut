package ru.lastbahmut.client.interactions;

import ru.lastbahmut.evacuation.Hamlet.Cargo;
import ru.lastbahmut.evacuation.Hamlet.Phase;
import ru.lastbahmut.evacuation.Hamlet.View;

/** A projection of one authoritative wagon arrangement. Never track a second cargo inventory. */
public record CartOffer(long revision, View cart) {
    public static boolean nearby(View cart) {
        return cart!=null && cart.near() && (cart.phase()==Phase.FARM || cart.phase()==Phase.LOADING);
    }

    public int free() {return 4-2*Integer.bitCount(cart.chosen());}
    public int left() {return cart.waiting() & ~cart.marked();}

    public enum Action { TAKE, REMOVE, MARK, UNMARK, FULL, ABSENT, LOADING }

    public Action action(Cargo cargo) {
        if(!nearby(cart) || !cargo.in(cart.waiting()|cart.aboard()))return Action.ABSENT;
        if(cart.phase()==Phase.LOADING)return Action.LOADING;
        if(cargo.in(cart.aboard()))return Action.REMOVE;
        if(cargo.in(cart.marked()))return Action.UNMARK;
        if(free()<2)return Action.FULL;
        return cart.marked()!=0?Action.MARK:Action.TAKE;
    }

    private String command(String action) {return "hamlet "+cart.version()+" "+action;}

    public String toggle(Cargo cargo) {
        return switch(action(cargo)) {
            case TAKE, REMOVE -> command(cargo.name());
            case MARK, UNMARK -> command(cargo.mark());
            default -> "";
        };
    }

    public String dispatch() {
        if(!nearby(cart) || cart.phase()!=Phase.FARM || cart.chosen()==0 || free()<0)return "";
        return command(cart.marked()==0?"send":"help");
    }

    public String stop() {
        return nearby(cart) && cart.phase()==Phase.LOADING?command("manual"):"";
    }

    /** The notice can change every second. Never confirm a different load, phase or revision. */
    public boolean sameLoad(CartOffer other) {
        return other!=null && nearby(cart) && nearby(other.cart)
                && revision==other.revision && cart.version()==other.cart.version()
                && cart.phase()==other.cart.phase() && cart.waiting()==other.cart.waiting()
                && cart.aboard()==other.cart.aboard() && cart.marked()==other.cart.marked();
    }
}

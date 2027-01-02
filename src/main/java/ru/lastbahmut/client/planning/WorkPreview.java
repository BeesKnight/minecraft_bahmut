package ru.lastbahmut.client.planning;

import java.util.List;
import java.util.Set;
import java.util.function.Function;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.cartography.MapSurvey.Point;

/**
 * Adapter for the recipient's engineering proposal. Points use feet Y (support block + 1).
 * Only the server enumerates removable objects, prices, traversability and actual salvage.
 */
public final class WorkPreview {
    public enum Kind { ROAD, REPAIR, DEBRIS, AREA, SECTOR }
    public enum Stage { QUOTE, QUEUED, WORKING, DANGER, BLOCKED, FINISHED, CANCELLED }
    public enum Action { INSPECT, ACCEPT, CANCEL }
    public record Selection(Kind kind,List<Point> points) {
        public Selection {points=List.copyOf(points);}
        public boolean complete() {
            return switch(kind) {
                case ROAD -> points.size()>=2;
                case AREA -> points.size()==2;
                default -> points.size()==1;
            };
        }
    }
    public record Section(Point at,boolean blocked,boolean junction,boolean bridge) {}
    public record Materials(int wood,int stone,int iron) {}
    public record Trip(int length,long before,long after,long detour) {
        public boolean savesTime(){return after>=0 && (before<0 || before>after);}
    }
    public record Offer(long id,long until,Selection selection,Stage stage,List<Section> sections,
                        int objects,int cost,int available,int reserved,int crew,long ticks,int progress,
                        Materials expected,Materials credited,Trip trip,boolean canAccept,boolean canCancel) {
        public Offer {sections=List.copyOf(sections);}
        public int firstBlocked() {
            for(int i=0;i<sections.size();i++)if(sections.get(i).blocked)return i+1;
            return 0;
        }
    }
    public record Request(Action action,Selection selection,long plan) {}

    private static WorkPreview bound;
    private final Board frame;
    private final Set<Kind> choices;
    private final Offer offer;
    private final Function<Request,String> encode;
    private boolean sent;

    private WorkPreview(Board frame,Set<Kind> choices,Offer offer,Function<Request,String> encode) {
        this.frame=frame;
        this.choices=Set.copyOf(choices);
        this.offer=offer;
        this.encode=encode;
    }

    /** Called on the client thread after receiving the matching board. Link 9 supplies no proposals. */
    public static void bind(Board frame,Set<Kind> choices,Offer offer,Function<Request,String> encode) {
        bound=frame==null?null:new WorkPreview(frame,choices,offer,encode);
    }

    public static WorkPreview current(Board frame) {
        return bound!=null && frame==bound.frame && frame.member() && frame.phase().equals("ACTIVE")
                && !frame.paused() && !frame.field().casualty() && !frame.field().stalled()?bound:null;
    }

    public boolean supports(Kind kind){return choices.contains(kind);}
    public Offer offer(Selection selection) {
        return offer!=null && frame.ticks()<=offer.until && offer.selection.equals(selection)?offer:null;
    }

    public static boolean allowed(Action action,Selection selection,Offer offer,long tick) {
        if(selection==null || !selection.complete())return false;
        if(action==Action.INSPECT)return true;
        if(offer==null || offer.id<=0 || !offer.selection.equals(selection) || tick>offer.until)return false;
        return action==Action.ACCEPT?offer.stage==Stage.QUOTE && offer.canAccept:
                offer.canCancel && offer.stage!=Stage.FINISHED && offer.stage!=Stage.CANCELLED && offer.stage!=Stage.QUOTE;
    }

    public String command(Board now,Selection selection,Action action) {
        if(sent || current(now)!=this || selection==null || !supports(selection.kind)
                || !allowed(action,selection,offer,now.ticks()))return null;
        String line=encode.apply(new Request(action,selection,action==Action.INSPECT?0:offer.id));
        if(line==null || line.isBlank() || line.length()>160 || line.chars().anyMatch(Character::isISOControl))return null;
        sent=true;
        return line;
    }
}

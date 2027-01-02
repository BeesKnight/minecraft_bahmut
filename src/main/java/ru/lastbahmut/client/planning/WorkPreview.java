package ru.lastbahmut.client.planning;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.FieldExchange.Cell;
import ru.lastbahmut.api.FieldExchange.Reply;
import ru.lastbahmut.api.WorkOffer;
import ru.lastbahmut.api.WorkOffer.Kind;
import ru.lastbahmut.api.WorkOffer.Stage;
import ru.lastbahmut.client.cartography.MapSurvey;
import ru.lastbahmut.engineering.roads.RoadNetwork;

/**
 * Adapter for the recipient's engineering proposal. Points use feet Y (support block + 1).
 * Only the server enumerates removable objects, prices, traversability and actual salvage.
 */
public final class WorkPreview {
    public enum Action { INSPECT, ACCEPT, CANCEL }
    public record Selection(Kind kind,List<Cell> points,String debrisId) {
        public Selection {points=List.copyOf(points);}
        public Selection(Kind kind,List<Cell> points) {this(kind,points,"");}
        public boolean complete() {
            return switch(kind) {
                case ROAD -> points.size()>=2 && points.size()<=RoadNetwork.MAX_NODES;
                case AREA -> points.size()==2 && !points.getFirst().equals(points.getLast());
                case DEBRIS -> points.size()==1 && !debrisId.isBlank();
                default -> points.size()==1;
            };
        }
    }
    public boolean visible(Selection selection) {
        var survey=MapSurvey.forMap(frame.campaignId(),frame.profile());
        if(survey==null || survey.versions()==null || survey.empty() || !selection.complete())return false;
        if(selection.kind()==Kind.SECTOR)return survey.seesSector(selection.points().getFirst().z());
        for(var point:selection.points()) {
            var column=survey.column(point.x(),point.z());
            if(column==null || column.feet()!=point.y())return false;
            if(selection.kind()==Kind.DEBRIS && !column.debrisId().equals(selection.debrisId()))return false;
        }
        return true;
    }

    public static int firstBlocked(WorkOffer offer) {
        for(int i=0;i<offer.sections().size();i++)if(offer.sections().get(i).blocked())return i+1;
        return 0;
    }

    public static boolean savesTime(WorkOffer.Trip trip) {
        return trip.after()>=0 && (trip.before()<0 || trip.before()>trip.after());
    }

    private static boolean matches(Selection selection,WorkOffer offer) {
        if(selection.kind()!=offer.kind())return false;
        if(selection.kind()==Kind.DEBRIS)return selection.debrisId().equals(offer.debrisId());
        return selection.points().equals(offer.points());
    }

    public record Request(Action action,Selection selection,long plan) {
        public String line() {
            if(action==Action.ACCEPT)return "works accept "+plan;
            if(action==Action.CANCEL)return "works cancel-offer "+plan;
            var text=new StringBuilder("works inspect ").append(selection.kind().name().toLowerCase(java.util.Locale.ROOT));
            if(selection.kind()==Kind.DEBRIS)return text.append(' ').append(selection.debrisId()).toString();
            if(selection.kind()==Kind.SECTOR)return text.append(' ').append(selection.points().getFirst().z()).toString();
            for(var p:selection.points())text.append(' ').append(p.x()).append(' ').append(p.z());
            return text.toString();
        }
    }

    public static boolean fits(Selection selection) {
        if(selection.points().isEmpty())return true;
        return selection.points().size()<=RoadNetwork.MAX_NODES
                && new Request(Action.INSPECT,selection,0).line().length()<=160;
    }

    private record Pending(UUID id,String campaign,long revision) {}
    private static Pending pending;
    private static WorkPreview bound;
    private final Board frame;
    private final Set<Kind> choices;
    private final WorkOffer offer;
    private final Function<Request,String> encode;
    private boolean sent;

    private WorkPreview(Board frame,Set<Kind> choices,WorkOffer offer,Function<Request,String> encode) {
        this.frame=frame;
        this.choices=Set.copyOf(choices);
        this.offer=offer;
        this.encode=encode;
    }

    /** Bind only the capabilities and proposal from this recipient’s board. */
    public static void bind(Board frame,Set<Kind> choices,WorkOffer offer,Function<Request,String> encode) {
        if(frame==null || pending!=null && !pending.campaign().equals(frame.campaignId()))pending=null;
        bound=frame==null?null:new WorkPreview(frame,choices,offer,encode);
    }

    public static WorkPreview current(Board frame) {
        return bound!=null && frame==bound.frame && frame.member() && frame.phase().equals("ACTIVE")
                && !frame.paused() && !frame.field().casualty() && !frame.field().stalled()?bound:null;
    }

    public boolean supports(Kind kind){return choices.contains(kind);}
    public boolean waiting(){return pending!=null;}

    public static boolean reply(Reply reply) {
        if(pending==null || !pending.id().equals(reply.requestId()) || !pending.campaign().equals(reply.campaignId())
                || reply.revision()<pending.revision())return false;
        pending=null;
        return true;
    }
    public WorkOffer offer() {
        var survey=MapSurvey.forMap(frame.campaignId(),frame.profile());
        return offer!=null && supports(offer.kind()) && survey!=null && !survey.empty()
                && offer.versions()!=null && offer.versions().equals(survey.versions())
                && frame.ticks()<=offer.validUntilTick()?offer:null;
    }

    public WorkOffer offer(Selection selection) {
        var current=offer();
        return current!=null && matches(selection,current)?current:null;
    }

    public static boolean allowed(Action action,Selection selection,WorkOffer offer,long tick) {
        if(action==null || selection==null || !selection.complete())return false;
        if(action==Action.INSPECT)return true;
        if(offer==null || offer.offerId()<=0 || !matches(selection,offer) || tick>offer.validUntilTick())return false;
        return action==Action.ACCEPT?offer.stage()==Stage.QUOTE && offer.workId()==0 && offer.canAccept()
                && offer.blockedAt()==null && firstBlocked(offer)==0:
                offer.workId()>0 && offer.canCancel() && offer.stage()!=Stage.FINISHED
                && offer.stage()!=Stage.CANCELLED && offer.stage()!=Stage.QUOTE;
    }

    public void request(Board now,Selection selection,Action action,BiFunction<Long,String,UUID> send) {
        String line=command(now,selection,action);
        if(line!=null)pending=new Pending(send.apply(now.revision(),line),now.campaignId(),now.revision());
    }

    String command(Board now,Selection selection,Action action) {
        if(sent || waiting() || current(now)!=this || selection==null || !supports(selection.kind)
                || !allowed(action,selection,offer(selection),now.ticks()))return null;
        if(action!=Action.CANCEL && !visible(selection))return null;
        if(action==Action.INSPECT && !fits(selection))return null;
        String line=encode.apply(new Request(action,selection,action==Action.INSPECT?0:offer.offerId()));
        if(line==null || line.isBlank() || line.length()>160 || line.chars().anyMatch(Character::isISOControl))return null;
        sent=true;
        return line;
    }
}

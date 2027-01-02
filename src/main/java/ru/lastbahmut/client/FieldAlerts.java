package ru.lastbahmut.client;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.TeamSignals;
import ru.lastbahmut.economy.FirstDelivery;
import ru.lastbahmut.client.ui.Texts;
import ru.lastbahmut.medical.Triage;

/** Brief local receipts. A danger or a nearby casualty always takes the only hint slot. */
final class FieldAlerts {
    enum Priority { ORDER, DELIVERY, SIGNAL, NEWS }
    enum Key { AID, CARRY, REPORT }

    /** A key cannot spend a bandage, honey or a pigeon on a different offer between frames. */
    record Offer(Key key,long revision,String command,String hint,Board.Report report,int destination) {
        Offer(Key key,long revision,String command,String hint) {
            this(key,revision,command,hint,null,0);
        }
        boolean present() { return key==Key.REPORT ? report!=null : !hint.isEmpty(); }

        static Offer care(Key key,Triage.Prompt care,long revision) {
            return key==Key.AID?new Offer(key,revision,care.aidCommand(),care.aidHint()):
                    new Offer(key,revision,care.carryCommand(),care.carryHint());
        }

        static Offer report(Board.Post mail,long revision) {
            String command=mail.latest()>0 && mail.destination()>0?
                    "reportmark "+mail.latest()+" "+mail.destination():"";
            return new Offer(Key.REPORT,revision,command,"",mail.report(),mail.destination());
        }
    }

    @FunctionalInterface interface Translation { String get(String key, Object... args); }
    private final Translation language;
    FieldAlerts() {
        this((key,args)->key.startsWith("lastbahmut.")?Component.translatable(key,args).getString():Texts.get(key,args));
    }
    FieldAlerts(Translation language) { this.language=language; }

    /** Keep receipt identity independent of language and never infer delivery from an ETA. */
    private record Receipt(long trip,String product,int quantity,int destination,boolean lost) {
        String render(Translation language) {
            String name=language.get(product);
            return lost ? language.get("hud.delivery.lost",trip,name)
                    : language.get("hud.delivery.arrived",trip,name,quantity,destination);
        }
    }
    private record Alert(Priority priority,Object identity,Supplier<String> text,long first,long last,int count) {}
    private record SignalId(long id, TeamSignals.Status status) {}
    private record EventId(long id) {}
    record Notice(Priority priority, String text) {}
    private final Deque<Alert> recent=new ArrayDeque<>();
    private Offer shown;
    private Key requested;
    private final long[] blockedUntil=new long[Key.values().length];
    private long until;
    private long submitted=-1;

    void clear() {
        recent.clear();
        cancel();
        submitted=-1;
        java.util.Arrays.fill(blockedUntil,0);
    }

    void cancel() {shown=null;requested=null;}

    void display(Offer offer) {shown=offer;}

    Offer shown() {return shown;}

    void request(Key key,long now) {
        requested=key;
        until=now+3500;
    }

    Offer prompt(Triage.Prompt care,Board.Post mail,long revision,boolean danger,long now) {
        if(now>=until)requested=null;
        if(requested==Key.REPORT)return Offer.report(mail,revision);
        if(requested!=null)return Offer.care(requested,care,revision);
        if(danger)return null;
        Key key=!care.aidCommand().isEmpty() || care.carryHint().isEmpty()?Key.AID:Key.CARRY;
        var offer=Offer.care(key,care,revision);
        return offer.hint().isEmpty()?null:offer;
    }

    /** Check both ends of a tap. A hidden or changed offer needs a fresh frame, then a new press. */
    boolean take(Offer current,Offer onPress,long now) {
        // Every accepted request advances the server revision. A second tap must neither
        // consume the next pigeon nor immediately undo picking up a stretcher.
        if(current.revision()<=submitted || now<blockedUntil[current.key().ordinal()])return false;
        if(!current.present() || current.command().isEmpty() || !current.equals(onPress)
                || !current.equals(shown)) {
            request(current.key(),now);
            return false;
        }
        cancel();
        submitted=current.revision();
        blockedUntil[current.key().ordinal()]=now+500;
        return true;
    }

    void deliveries(List<FirstDelivery.View> previous,List<FirstDelivery.View> current,long now) {
        for(var batch:current) {
            boolean lost=batch.phase()==FirstDelivery.Phase.LOST;
            if(!lost && batch.phase()!=FirstDelivery.Phase.RECEIVED)continue;
            if(previous.stream().noneMatch(p->p.type()==batch.type() && p.trip()==batch.trip()
                    && (p.phase()==FirstDelivery.Phase.HAUL || p.phase()==FirstDelivery.Phase.PICKUP)))continue;
            String product=switch(batch.type().product) {
                case GRAIN -> "hud.delivery.grain";
                case TIMBER -> "hud.delivery.timber";
                default -> "hud.delivery.goods";
            };
            var receipt=new Receipt(batch.trip(),product,batch.type().quantity,batch.destination(),lost);
            post(Priority.DELIVERY,receipt,()->receipt.render(language),now);
        }
    }

    void post(Priority priority,String text,long now) {
        if(text!=null && !text.isBlank())post(priority,text,()->text,now);
    }

    void postEvent(Priority priority,Board.Event event,long now) {
        if(!event.key().isBlank())post(priority,new EventId(event.id()),
                ()->language.get(event.key(),event.args().toArray()),now);
    }

    /** A reply replaces the earlier state, even if a more urgent hint occupied the slot. */
    void signals(List<TeamSignals.View> previous,List<TeamSignals.View> current,long previousTick,long tick,long now) {
        if(previous.isEmpty() && current.isEmpty())return;
        recent.removeIf(a->a.identity instanceof SignalId id && current.stream().noneMatch(
                s->s.id()==id.id && s.status()==id.status && s.expires()>tick));
        for(var signal:current) {
            if(signal.expires()<=tick || signal.tick()>tick)continue;
            var old=previous.stream().filter(s->s.id()==signal.id()).findFirst().orElse(null);
            if(old==null ? signal.tick()<previousTick || tick-signal.tick()>40 : old.status()==signal.status())continue;
            var id=new SignalId(signal.id(),signal.status());
            post(Priority.SIGNAL,id,()->signalLabel(signal),now);
        }
    }

    String signalLabel(TeamSignals.View signal) {
        String text=signal.sender()+" · "+language.get(signal.kind().key());
        if(signal.status()==TeamSignals.Status.SENT || signal.kind()==TeamSignals.Kind.DONE)return text;
        String state=language.get(signal.status().key());
        return text+" · "+state+(signal.helper().isBlank()?"":" · "+signal.helper());
    }

    private void post(Priority priority,Object identity,Supplier<String> text,long now) {
        recent.removeIf(a->now-a.first>=10000);
        var old=recent.stream().filter(a->a.priority==priority && a.identity.equals(identity)).findFirst().orElse(null);
        // Packet replays carry the same ID. Only unkeyed, independent notices use a repeat counter.
        if(old!=null && !(identity instanceof String))return;
        if(old!=null)recent.remove(old);
        if(recent.size()>=24)recent.removeLast();
        recent.addFirst(new Alert(priority,identity,text,old==null?now:old.first,now,old==null?1:old.count+1));
    }

    Notice notice(long now) {
        Alert best=null;
        for(var a:recent) {
            if(now-a.last>=2000)break;
            if(best==null || a.priority.compareTo(best.priority)<0)best=a;
        }
        if(best==null)return null;
        return new Notice(best.priority,best.text.get()+(best.count>1?" ×"+best.count:""));
    }

    String hint(String danger,String care,String obstacle,long now) {
        if(danger!=null)return danger;
        if(care!=null)return care;
        if(obstacle!=null)return obstacle;
        var active=notice(now);
        return active==null?null:active.text;
    }
}

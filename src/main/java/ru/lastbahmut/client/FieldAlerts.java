package ru.lastbahmut.client;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.economy.FirstDelivery;
import ru.lastbahmut.client.ui.Texts;
import ru.lastbahmut.medical.Triage;

/** Brief local receipts. A danger or a nearby casualty always takes the only hint slot. */
final class FieldAlerts {
    enum Priority { ORDER, DELIVERY, NEWS }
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
    FieldAlerts() { this(Texts::get); }
    FieldAlerts(Translation language) { this.language=language; }

    /** Keep receipt identity independent of language and never infer delivery from an ETA. */
    private record Receipt(long trip,String product,int quantity,int destination,boolean lost) {
        String render(Translation language) {
            String name=language.get(product);
            return lost ? language.get("hud.delivery.lost",trip,name)
                    : language.get("hud.delivery.arrived",trip,name,quantity,destination);
        }
    }
    private record Alert(Priority priority,String text,Receipt receipt,long first,long last,int count) {}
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
            post(Priority.DELIVERY,"",receipt,now);
        }
    }

    void post(Priority priority,String text,long now) {
        if(text==null || text.isBlank())return;
        post(priority,text,null,now);
    }

    private void post(Priority priority,String text,Receipt receipt,long now) {
        recent.removeIf(a->now-a.first>=10000);
        var old=recent.stream().filter(a->a.priority==priority && a.text.equals(text)
                && java.util.Objects.equals(a.receipt,receipt)).findFirst().orElse(null);
        if(old!=null && receipt!=null)return;
        if(old!=null)recent.remove(old);
        if(recent.size()>=24)recent.removeLast();
        recent.addFirst(new Alert(priority,text,receipt,old==null?now:old.first,now,old==null?1:old.count+1));
    }

    String hint(String danger,String care,String obstacle,long now) {
        if(danger!=null)return danger;
        if(care!=null)return care;
        if(obstacle!=null)return obstacle;
        Alert best=null;
        for(var a:recent) {
            if(now-a.last>=2000)break;
            if(best==null || a.priority.compareTo(best.priority)<0)best=a;
        }
        if(best==null)return null;
        return best.receipt==null ? best.text+(best.count>1?" ×"+best.count:"") : best.receipt.render(language);
    }
}

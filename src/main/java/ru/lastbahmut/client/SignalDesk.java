package ru.lastbahmut.client;

import java.util.List;
import ru.lastbahmut.api.Board;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.campaign.TeamSignals.Channel;
import ru.lastbahmut.campaign.TeamSignals.Kind;
import ru.lastbahmut.campaign.TeamSignals.Options;
import ru.lastbahmut.campaign.TeamSignals.Status;
import ru.lastbahmut.campaign.TeamSignals.Target;
import ru.lastbahmut.campaign.TeamSignals.View;
import static ru.lastbahmut.client.CommandPanel.*;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.ui.Texts.get;

/** The channel and the exact visible target are selected before an addressed call is sent. */
final class SignalDesk {
    private final CommandPanel panel;
    private Channel channel=Channel.FIELD;
    private Target target;

    SignalDesk(CommandPanel panel) {this.panel=panel;}

    void clear() {
        target=null;
        channel=Channel.FIELD;
    }

    private static String label(String key) {return Component.translatable(key).getString();}

    private static boolean positional(Kind kind) {
        return switch(kind) {
            case HELP, GO, HOLD, BACK, MARK -> true;
            default -> false;
        };
    }

    private static String command(Kind kind,Channel channel,long id) {
        return "signal "+kind.name().toLowerCase(Locale.ROOT)+" "+channel.name().toLowerCase(Locale.ROOT)+" "+id;
    }

    void draw() {
        var options=board.signalOptions();
        if(options==null && board.profile().equals("mill")) {
            panel.cmd(0,2,get("desk.label.help_2"),"signal help");
            panel.cmd(1,2,get("desk.label.on_my_way"),"signal go");
            panel.cmd(0,2,get("desk.label.holding"),"signal hold");
            panel.cmd(1,2,get("desk.label.falling_back"),"signal back");
            return;
        }
        if(options==null)clear();
        else {
            if(options.nextSignalTick()>board.ticks())
                panel.label(get("orders.signal.wait",Board.time(options.nextSignalTick()-board.ticks()+19)),SOFT);
            if(!options.channels().isEmpty())compose(options);
            else target=null;
        }
        var signals=board.signals().stream().filter(s->s.expires()>board.ticks()).toList();
        if(signals.isEmpty())return;
        panel.key(get("orders.signal.history"));
        for(var signal:signals)show(signal,options);
    }

    private void compose(Options options) {
        if(!options.channels().contains(channel)) {
            channel=options.channels().getFirst();
            target=null;
        }
        if(target!=null && (!options.targets().contains(target) || !options.kinds().contains(target.kind())))
            target=null;
        for(int i=0;i<options.channels().size();i++) {
            var choice=options.channels().get(i);
            panel.tile(i,options.channels().size(),label(choice.key()),channel==choice?ACTIVE:DEFAULT,()->{
                channel=choice;
                target=null;
            });
        }
        var kinds=options.kinds().stream().filter(SignalDesk::positional).toList();
        for(int i=0;i<kinds.size();i++) {
            var kind=kinds.get(i);
            int cols=i==kinds.size()-1 && i%2==0?1:2;
            Channel selected=channel;
            panel.tile(i%2,cols,label(kind.key()),DEFAULT,()->send(kind,selected,null));
        }
        var targets=options.targets().stream().filter(t->options.kinds().contains(t.kind())).toList();
        if(targets.isEmpty())return;
        if(!panel.fold(Fold.SIGNAL_TARGETS,get("orders.signal.targets")))return;
        for(var item:targets) {
            var point=item.point();
            String title=label(item.kind().key())+" · "+point.x()+" / "+point.y()+" / "+point.z();
            panel.tile(0,1,title,item.equals(target)?ACTIVE:DEFAULT,()->{
                target=item;
                panel.focus(point.x(),point.z());
            });
        }
        if(target!=null) {
            var selected=target;
            var route=channel;
            panel.tile(0,1,get("orders.signal.sendTo",label(selected.kind().key()),label(route.key())),
                    PRIMARY,()->send(selected.kind(),route,selected));
        }
    }

    private void send(Kind kind,Channel route,Target destination) {
        var options=board.signalOptions();
        if(options==null || !options.channels().contains(route) || !options.kinds().contains(kind)
                || options.nextSignalTick()>board.ticks() || route!=channel
                || destination!=null && (!destination.equals(target) || !options.targets().contains(destination))) {
            panel.screen.feedback(get("orders.changed"));
            return;
        }
        panel.send(command(kind,route,destination==null?0:destination.id()));
        target=null;
    }

    private void show(View signal,Options options) {
        var point=signal.point();
        String title=signal.sender()+" · "+label(signal.kind().key());
        panel.tile(0,1,title,DEFAULT,()->panel.focus(point.x(),point.z()));
        String state=label(signal.channel().key())+" · "+label(signal.status().key());
        if(!signal.helper().isBlank())state+=" · "+signal.helper();
        panel.line(state,Board.time(signal.expires()-board.ticks()+19),SEA);
        if(options==null)return;
        var answers=options.replies().getOrDefault(signal.id(),List.of());
        for(int i=0;i<answers.size();i++) {
            var answer=answers.get(i);
            panel.tile(i,answers.size(),get("orders.signal."+answer.name().toLowerCase(Locale.ROOT)),
                    answer==Status.CANCELLED?DANGER:DEFAULT,()->{
                var latest=board.signalOptions();
                if(latest!=null && board.ticks()<signal.expires()
                        && latest.replies().getOrDefault(signal.id(),List.of()).contains(answer))
                    panel.send("signal reply "+signal.id()+" "+answer.name().toLowerCase(Locale.ROOT));
            });
        }
    }
}

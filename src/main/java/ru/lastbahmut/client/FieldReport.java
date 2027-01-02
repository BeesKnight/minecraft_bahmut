package ru.lastbahmut.client;

import java.lang.ref.WeakReference;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.FieldExchange.Reply;
import ru.lastbahmut.client.interactions.FieldRequest;
import static ru.lastbahmut.client.FieldAlerts.*;
import static ru.lastbahmut.client.FrontClient.alerts;
import static ru.lastbahmut.client.ui.Texts.get;

/** Keep the mark and the revision shown on key-down, even if a newer report appears. */
final class FieldReport {
    private static Board pressed;
    private static ClientLevel level;
    private static Offer onPress;
    private static FieldRequest pending;
    private static WeakReference<ClientLevel> requestedFrom;
    private static long at;
    private FieldReport() {}
    static void cancel() { pressed=null;level=null;onPress=null; }

    static void reply(Reply reply) {
        if(pending==null || !pending.accepts(reply))return;
        pending=null;
        requestedFrom=null;
    }

    private static boolean ready(Offer offer) {
        return offer.present() && offer.report().available()>0 && offer.destination()>0 && !offer.command().isEmpty();
    }

    /** Keep the quick report explicit even if the player taps immediately after leaving the collection. */
    static boolean preview(OperationsScreen screen,GuiGraphics g,int width,int y) {
        var board=FrontClient.board;
        if(screen.tab!=3 || !board.member() || board.paused() || !board.phase().equals("ACTIVE")
                || board.profile().equals("mill") || board.field().casualty())return false;
        var offer=Offer.report(board.field().mail(),board.revision());
        if(!ready(offer) || pending!=null)return false;
        String label=get("use.report.after",FieldBindings.keyName(FrontClient.SPOT),ReportText.hint(offer.report(),offer.destination()));
        if(Ink.len(label)>width)return false;
        Ink.text(g,label,12,y,Ink.GOLD);
        alerts.display(offer);
        alerts.request(Key.REPORT,net.minecraft.Util.getMillis());
        return true;
    }

    static void tick(Minecraft mc,Board board,KeyMapping key) {
        boolean click=false;
        while(key.consumeClick())click=true;
        if(pending!=null && (requestedFrom.get()!=mc.level || !board.campaignId().equals(pending.campaign()))) {
            pending=null;
            requestedFrom=null;
        }
        if(!board.member() || !board.phase().equals("ACTIVE") || board.paused() || !mc.isWindowActive()
                || mc.screen!=null || mc.getOverlay()!=null || mc.level==null || mc.player==null
                || !mc.player.isAlive() || mc.player.isSpectator() || board.field().casualty()
                || (click || pressed!=null) && FieldBindings.blocked(key)
                || pressed!=null && (mc.level!=level || !pressed.campaignId().equals(board.campaignId())
                        || !pressed.kit().equals(board.kit()))) {
            cancel();
            return;
        }
        long now=net.minecraft.Util.getMillis();
        if(click && pressed==null) {
            pressed=board;
            level=mc.level;
            onPress=mc.options.hideGui?null:alerts.shown();
            at=now;
        }
        if(pressed==null)return;
        if(now-at>=250) {
            cancel();
            var menu=new OperationsScreen();
            menu.select(board.profile().equals("mill")?4:3);
            mc.setScreen(menu);
        } else if(!key.isDown()) {
            var view=pressed;
            var start=onPress;
            cancel();
            var post=board.field().mail();
            if(!view.kit().equals("scout") && !view.kit().equals("sniper")) {
                RadioKey.phrases(mc);
            } else if(pending==null && post.latest()>0 && post.destination()>0) {
                var offer=Offer.report(post,board.revision());
                boolean same=offer.equals(Offer.report(view.field().mail(),view.revision()));
                if(ready(offer) && alerts.take(offer,same && !mc.options.hideGui?start:null,now)) {
                    requestedFrom=new WeakReference<>(mc.level);
                    pending=FieldRequest.send(board.campaignId(),offer.revision(),offer.command());
                }
            } else alerts.request(Key.REPORT,now);
        }
    }
}

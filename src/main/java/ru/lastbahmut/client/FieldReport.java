package ru.lastbahmut.client;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.network.Link;
import static ru.lastbahmut.client.FieldAlerts.*;
import static ru.lastbahmut.client.FrontClient.alerts;

/** Keep the mark and the revision shown on key-down, even if a newer report appears. */
final class FieldReport {
    private static Board pressed;
    private static ClientLevel level;
    private static Offer onPress;
    private static long at;
    private FieldReport() {}
    static void cancel() { pressed=null;level=null;onPress=null; }

    /** Keep the quick report explicit even if the player taps immediately after leaving the collection. */
    static boolean preview(OperationsScreen screen,GuiGraphics g,int width,int y) {
        var board=FrontClient.board;
        if(screen.tab!=3 || !board.member() || board.paused() || !board.phase().equals("ACTIVE")
                || board.profile().equals("mill") || board.field().casualty())return false;
        var offer=Offer.report(board.field().mail(),board.revision());
        if(offer.command().isEmpty() || offer.hint().isEmpty())return false;
        String label="После выхода · "+FrontClient.SPOT.getTranslatedKeyMessage().getString()+" · "+offer.hint();
        if(Ink.len(label)>width)return false;
        Ink.text(g,label,12,y,Ink.GOLD);
        alerts.display(offer);
        alerts.request(Key.REPORT,net.minecraft.Util.getMillis());
        return true;
    }

    static void tick(Minecraft mc,Board board,KeyMapping key) {
        boolean click=false;
        while(key.consumeClick())click=true;
        if(!board.phase().equals("ACTIVE") || board.paused() || !mc.isWindowActive()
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
            } else if(post.latest()>0 && post.destination()>0) {
                var offer=Offer.report(post,board.revision());
                boolean same=offer.equals(Offer.report(view.field().mail(),view.revision()));
                if(alerts.take(offer,same && !mc.options.hideGui?start:null,now))
                    Link.command(offer.revision(),offer.command());
            } else if(post.hint().isEmpty() && view.field().mail().hint().isEmpty())Link.command(board.revision(),"spot");
            else alerts.request(Key.REPORT,now);
        }
    }
}

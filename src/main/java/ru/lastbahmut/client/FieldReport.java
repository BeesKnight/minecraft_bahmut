package ru.lastbahmut.client;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.network.Link;

/** Keep the mark and the revision shown on key-down, even if a newer report appears. */
final class FieldReport {
    private static Board pressed;
    private static long at;
    private FieldReport() {}
    static void cancel() { pressed=null; }
    static void tick(Minecraft mc,Board board,KeyMapping key) {
        boolean click=false;
        while(key.consumeClick())click=true;
        if(!board.phase().equals("ACTIVE") || board.paused() || !mc.isWindowActive()
                || mc.screen!=null || mc.player==null || !mc.player.isAlive() || mc.player.isSpectator()
                || pressed!=null && !pressed.campaignId().equals(board.campaignId())) {
            cancel();
            return;
        }
        long now=net.minecraft.Util.getMillis();
        if(click && pressed==null) {
            pressed=board;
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
            cancel();
            var post=view.field().mail();
            if(!view.kit().equals("scout") && !view.kit().equals("sniper")) {
                RadioKey.phrases(mc);
            } else if(post.latest()>0 && post.destination()>0) {
                Link.command(view.revision(),"reportmark "+post.latest()+" "+post.destination());
            } else if(post.hint().isEmpty())Link.command(view.revision(),"spot");
            else Link.notice.accept(post.hint());
        }
    }
}

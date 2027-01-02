package ru.lastbahmut.client;

import java.util.EnumMap;
import java.util.function.Supplier;
import ru.lastbahmut.client.ui.Texts;
import static ru.lastbahmut.client.ui.Texts.get;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import ru.lastbahmut.api.FieldCue;
import ru.lastbahmut.platform.MatchServer;
import static ru.lastbahmut.client.Ink.*;

/** Own line in the upper left, away from chat, action prices and scripted voice. */
final class FieldSubtitles {
    private static final Feed feed=new Feed();
    private FieldSubtitles() {}

    record Caption(String text,int color) {}
    record Bell(double x,double z) {
        String direction(double px,double pz,double yaw) {
            double dx=x-px,dz=z-pz;
            if(dx*dx+dz*dz<4)return "hud.bell.near";
            double a=Math.toRadians(yaw);
            double ahead=dz*Math.cos(a)-dx*Math.sin(a),right=-dx*Math.cos(a)-dz*Math.sin(a);
            return Math.abs(ahead)>=Math.abs(right)?ahead>0?"hud.bell.ahead":"hud.bell.back":right>0?"hud.bell.right":"hud.bell.left";
        }
    }

    /** A single caption at a time. Never queue stale combat events behind a road bell. */
    static final class Feed {
        private record Burst(long first,int count) {}
        private final EnumMap<FieldCue,Burst> bursts=new EnumMap<>(FieldCue.class);
        private final java.util.function.Function<String,String> translate;
        Feed() { this(Texts::get); }
        Feed(java.util.function.Function<String,String> translate) {this.translate=translate;}
        private int percent=100;
        private Supplier<Caption> combat;
        private Bell bell;
        private long until;

        int percent() {return percent;}
        void cycle() {
            percent(switch(percent) {case 175->0;case 0->100;default->percent+25;});
        }
        void percent(int size) {
            percent=switch(size){case 0,125,150,175 -> size; default -> 100;};
            clear();
        }
        void clear() {bursts.clear();combat=null;bell=null;until=0;}

        boolean receive(boolean overlay,String key,String text,long now) {
            return receive(overlay,key,()->text,now);
        }

        boolean receive(boolean overlay,String key,Supplier<String> text,long now) {
            if(!overlay || percent==0)return false;
            var cue=FieldCue.fromKey(key);
            if(cue==null || text.get().isBlank())return false;
            var old=bursts.get(cue);
            var burst=old==null || now-old.first>=10000?new Burst(now,1):new Burst(old.first,old.count+1);
            bursts.put(cue,burst);
            combat=()->new Caption(burst.count==1?text.get():text.get()+" ×"+burst.count,0xff000000|cue.rgb);
            until=now+2000;
            bell=null;
            return true;
        }

        void bell(double x,double z,long now) {
            if(percent==0 || combat!=null && now<until)return;
            combat=null;
            bell=new Bell(x,z);
            until=now+2500;
        }

        Caption current(long now,double px,double pz,double yaw) {
            if(now>=until || bell==null && combat==null)return null;
            return bell==null?combat.get():new Caption(translate.apply(bell.direction(px,pz,yaw)),0xffa5ddba);
        }
    }

    /** Center one line in the 16-pixel caption slot, measured in scaled GUI pixels. */
    record Layout(int width,int y,float scale) {
        static Layout fit(int percent,int textWidth,int available,int lineHeight) {
            float scale=Math.min(percent/100f,Math.min(16f/lineHeight,available/(float)Math.max(1,textWidth)));
            return new Layout((int)Math.ceil(textWidth*scale),(16-(int)Math.ceil(lineHeight*scale))/2,scale);
        }
    }

    static void clear() {feed.clear();}
    static int percent() {return feed.percent();}
    static void percent(int size) {feed.percent(size);}
    static String setting() {return feed.percent()==0?get("hud.subtitles.vanilla"):feed.percent()+"%";}
    static void cycle() {feed.cycle();}

    private static boolean inField(Minecraft mc) {
        var b=FrontClient.board;
        return !FrontClient.arriving() && b!=null && b.member() && b.phase().equals("ACTIVE") && !b.paused() && !b.field().casualty()
                && mc.player!=null && mc.player.isAlive() && !mc.player.isSpectator()
                && mc.level!=null && mc.level.dimension().equals(MatchServer.FRONT)
                && mc.screen==null && mc.getOverlay()==null && !mc.options.hideGui && !OrderWheel.showing();
    }

    static void message(ClientChatReceivedEvent.System event) {
        if(!event.isOverlay() || !(event.getMessage().getContents() instanceof TranslatableContents content))return;
        var mc=Minecraft.getInstance();
        if(!inField(mc))return;
        if(feed.receive(true,content.getKey(),event.getMessage()::getString,Util.getMillis())
                // Cancelling system chat also skips the user's built-in narrator.
                && !mc.options.narrator().get().shouldNarrateSystem())event.setCanceled(true);
    }

    static void bell(double x,double z) {
        if(inField(Minecraft.getInstance()))feed.bell(x,z,Util.getMillis());
    }

    static Caption current(Minecraft mc) {
        if(!inField(mc))return null;
        var camera=mc.gameRenderer.getMainCamera();
        var p=camera.getPosition();
        return feed.current(Util.getMillis(),p.x,p.z,camera.getYRot());
    }

    static int draw(GuiGraphics g, int y, int available) {
        var caption=current(Minecraft.getInstance());
        if(caption==null)return y;
        var layout=Layout.fit(feed.percent(),len(caption.text),available-14,FONT.lineHeight);
        box(g,7,y,layout.width+14,18,0xdc18241c);
        drawLine(g,14,y+1+layout.y,layout.scale,caption);
        return y+20;
    }

    static void preview(GuiGraphics g,int x,int y,int width) {
        if(feed.percent()==0) {
            text(g,fit(get("hud.subtitles.location"),width),x,y+5,SOFT);
            return;
        }
        var sample=new Caption(get("hud.subtitles.preview"),SEA);
        var layout=Layout.fit(feed.percent(),len(sample.text),width,FONT.lineHeight);
        drawLine(g,x,y+layout.y,layout.scale,sample);
    }

    private static void drawLine(GuiGraphics g,int x,int y,float scale,Caption caption) {
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.pose().scale(scale,scale,1);
        text(g,caption.text,0,0,caption.color);
        g.pose().popPose();
    }
}

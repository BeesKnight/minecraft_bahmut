package ru.lastbahmut.client;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.network.Link;

import static ru.lastbahmut.client.FrontClient.*;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.ui.Texts.get;

/** Read the user's actual bindings. Never rewrite another mod's keys. */
final class FieldBindings {
    private static final KeyMapping[] FIELD={OPEN,MAP,WHEEL,AID,CARRY,ROAD,SPOT,RadioKey.KEY,DETAILS};
    private static String lastStep;
    private static long showUntil;
    private FieldBindings() {}

    static void resetEntry() {
        lastStep=null;
        showUntil=0;
    }

    /** Outside the station, one hint points to HQ. Joining and starting still need explicit actions. */
    private static String step(Board frame) {
        return switch(frame.phase()) {
            case "EMPTY" -> frame.leader()?"entry.choose":"entry.wait";
            case "BUILDING" -> "entry.building";
            case "LOBBY" -> {
                if(!frame.member())yield frame.players()>=12?"entry.full":"entry.join";
                if(!frame.ready())yield "entry.equip";
                if(frame.leader() && frame.readyCount()==frame.players())yield "entry.start";
                yield "entry.ready";
            }
            case "ACTIVE" -> {
                if(frame.member())yield null;
                if(frame.players()>=12)yield "entry.full";
                yield frame.paused()?"entry.paused":"entry.late";
            }
            default -> null;
        };
    }

    /** No second prompt on every network revision. The first visible frame starts the reading time. */
    static void entry(GuiGraphics g,Board frame) {
        String step=step(frame);
        if(step==null)return;
        if((step.equals("entry.join") || step.equals("entry.late")) && Minecraft.getInstance().player.isPassenger())
            step="entry.dismount";
        long now=net.minecraft.Util.getMillis();
        if(!step.equals(lastStep)) {
            lastStep=step;
            showUntil=now+12000;
        }
        if(now>=showUntil && !detailed())return;
        if(OPEN.isUnbound()) {
            entryNote(g,actionName(OPEN),get("entry.bind"),textScale);
            return;
        }
        var other=conflict(OPEN);
        if(other!=null) {
            entryNote(g,label(OPEN),get("entry.conflict",actionName(other)),textScale);
            return;
        }
        String profile=switch(frame.profile()) {
            case "mill","blitz","normal","long" -> get("desk.profile."+frame.profile());
            default -> "";
        };
        String heading=label(OPEN)+(profile.isEmpty()?"":"  ·  "+profile);
        entryNote(g,heading,get(step),textScale);
    }

    static String keyName(KeyMapping key) {
        return key.isUnbound()?get("bind.none"):key.getTranslatedKeyMessage().getString();
    }

    private static String actionName(KeyMapping key) {
        return key==DETAILS?get("bind.details"):Component.translatable(key.getName()).getString();
    }

    private static String label(KeyMapping key) {
        return keyName(key)+" · "+actionName(key);
    }

    private static KeyMapping conflict(KeyMapping key) {
        if(key.isUnbound())return null;
        for(var other:Minecraft.getInstance().options.keyMappings) {
            if(other!=key && !other.isUnbound() && key.same(other))return other;
        }
        return null;
    }

    static boolean blocked(KeyMapping key) {
        if(key.isUnbound())return true;
        var other=conflict(key);
        if(other==null)return false;
        if(key==OPEN)resetEntry();
        Link.notice.accept(get("bind.blocked",label(key),actionName(other)));
        return true;
    }

    static void warning(CommandPanel panel) {
        for(var key:FIELD) {
            var other=conflict(key);
            if(other!=null)panel.wrap(get("bind.conflict",label(key),actionName(other)),GOLD);
        }
    }

    static void list(CommandPanel panel) {
        warning(panel);
        for(var key:FIELD)panel.wrap(label(key),key.isUnbound()?GOLD:SOFT);
        panel.wrap(get("bind.controls"),SOFT);
    }

    private static String state(boolean enabled) {
        return get(enabled?"settings.on":"settings.off");
    }

    static void settings(CommandPanel panel) {
        var settings=FrontClient.settings();
        String mode=get("settings.mode."+settings.mode().name().toLowerCase(java.util.Locale.ROOT));
        panel.tile(0,1,get("settings.mode",mode),CommandPanel.ACTIVE,FrontClient::cycleMode);
        panel.tile(0,1,get("settings.scale",textScale),CommandPanel.DEFAULT,FrontClient::cycleScale);
        panel.tile(0,1,get("settings.map",state(settings.minimap())),CommandPanel.DEFAULT,FrontClient::toggle);
        panel.tile(0,1,get("settings.hints",state(showHints)),CommandPanel.DEFAULT,FrontClient::toggleHints);
        panel.tile(0,1,get("settings.motion",settings.motion()),CommandPanel.DEFAULT,FrontClient::cycleMotion);
        panel.tile(0,1,get("settings.reset"),CommandPanel.DEFAULT,FrontClient::resetLayout);
    }
}

package ru.lastbahmut.client;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.network.Link;

import static ru.lastbahmut.client.FrontClient.*;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.ui.Texts.get;

/** Read the user's actual bindings. Never rewrite another mod's keys. */
final class FieldBindings {
    private static final KeyMapping[] FIELD={OPEN,MAP,WHEEL,AID,CARRY,ROAD,SPOT,RadioKey.KEY,DETAILS};
    private FieldBindings() {}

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

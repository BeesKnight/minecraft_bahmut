package ru.lastbahmut.client;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.network.Link;

import static ru.lastbahmut.client.FrontClient.*;
import static ru.lastbahmut.client.Ink.*;

/** Read the user's actual bindings. Never rewrite another mod's keys. */
final class FieldBindings {
    private static final KeyMapping[] FIELD={OPEN,MAP,WHEEL,AID,CARRY,ROAD,SPOT,RadioKey.KEY};
    private FieldBindings() {}

    private static String label(KeyMapping key) {
        return key.getTranslatedKeyMessage().getString()+" · "+Component.translatable(key.getName()).getString();
    }

    private static KeyMapping voiceConflict(KeyMapping key) {
        if(key.isUnbound())return null;
        for(var other:Minecraft.getInstance().options.keyMappings) {
            if(other==key || !key.same(other))continue;
            String name=(other.getCategory()+" "+other.getName()).toLowerCase(java.util.Locale.ROOT);
            if(name.contains("voicechat") || name.contains("voice_chat"))return other;
        }
        return null;
    }

    static boolean blocked(KeyMapping key) {
        if(voiceConflict(key)==null)return false;
        Link.notice.accept("Конфликт с голосом · "+label(key)+" · смените клавишу в настройках");
        return true;
    }

    static void warning(CommandPanel panel) {
        for(var key:FIELD) {
            var other=voiceConflict(key);
            if(other!=null)panel.wrap(label(key)+" и "+Component.translatable(other.getName()).getString()
                    +" используют одну клавишу. Разделите их в настройках управления.",GOLD);
        }
    }

    static void list(CommandPanel panel) {
        warning(panel);
        for(var key:FIELD)panel.wrap(label(key),key.isUnbound()?GOLD:SOFT);
        panel.wrap("Меняйте клавиши в настройках управления Minecraft.",SOFT);
    }
}

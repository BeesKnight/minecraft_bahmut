package ru.lastbahmut.client;

import ru.lastbahmut.voice.RadioSwitch;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/** The key changes routing only. The voice client exclusively manages push-to-talk and muting. */
public final class RadioKey {
    static final KeyMapping KEY = new KeyMapping("key.lastbahmut.radio", GLFW.GLFW_KEY_R, "key.categories.lastbahmut");
    private static final RadioControl control=new RadioControl(RadioSwitch.timeout());
    private static long interruptedUntil;

    private RadioKey() {}
    public static void register(IEventBus modBus) {
        modBus.addListener((RegisterKeyMappingsEvent event) -> event.register(KEY));
        RadioSwitch.onReply((pulse,frequency) -> {
            switch(control.acknowledge(pulse,frequency,RadioSwitch.session(),System.nanoTime())) {
                case READY -> RadioSwitch.acknowledged(control.readyUntil());
                case INTERRUPTED -> apply(Minecraft.getInstance(),RadioControl.Action.INTERRUPT);
                case STALE -> {
                    if(!control.pressed() && pulse==control.pulse() && frequency.isEmpty())RadioSwitch.endRelease();
                }
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> tick());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            RadioSwitch.disconnected();
            control.end(true);
            interruptedUntil=0;
        });
    }

    static String keyName(){return KEY.getTranslatedKeyMessage().getString();}
    static boolean interrupted(){return interruptedUntil>net.minecraft.Util.getMillis();}
    static boolean ready(){return control.ready(System.nanoTime());}
    static String channelName(String id) {
        return Component.translatableWithFallback("lastbahmut.06.radio.channel."+id,id).getString();
    }

    static String status() {
        if(RadioSwitch.waiting())return Component.translatable("lastbahmut.06.radio.release_voice").getString();
        if(interrupted())return Component.translatable("lastbahmut.06.radio.ended").getString();
        if(control.releaseRequired())return Component.translatable("lastbahmut.06.radio.release_key",keyName()).getString();
        if(!control.pressed())return null;
        // The HUD trims on the right, so both translations put the destination first.
        return Component.translatable(ready()?"lastbahmut.06.radio.ready":"lastbahmut.06.radio.waiting",
                channelName(control.channel())).getString();
    }

    static void phrases(Minecraft mc) {
        var board=FrontClient.board;
        if(board==null || !board.member() || !board.phase().equals("ACTIVE") || board.paused()
                || mc.screen!=null || !mc.isWindowActive() || OrderWheel.showing())return;
        var screen=new OperationsScreen();
        screen.select(board.profile().equals("mill")?4:5);
        mc.setScreen(screen);
    }

    static void screen(ScreenEvent.Opening event) {
        if(control.pressed())apply(Minecraft.getInstance(),control.end(true));
    }

    private static void tick() {
        var mc=Minecraft.getInstance();
        boolean click=false;
        while(KEY.consumeClick())click=true;
        if(mc.player==null || mc.getConnection()==null) {
            control.end(true);
            RadioSwitch.reset();
            return;
        }
        var board=FrontClient.board;
        // B can wait for a server reply before the screen opens. End routing at the request.
        boolean inField=RadioControl.inField(mc.isWindowActive(),mc.screen!=null,mc.getOverlay()!=null,
                OrderWheel.showing(),FrontClient.OPEN.isDown());
        var input=RadioSwitch.observeInput(inField);
        boolean permitted=inField && !input.waiting() && board!=null && board.member()
                && board.phase().equals("ACTIVE") && !board.paused();
        if(permitted && click && FieldBindings.blocked(KEY))permitted=false;
        var action=control.tick(permitted,input.available(),click,KEY.isDown(),
                board==null?"":board.campaignId(),board==null?"":board.radio(),input.session(),System.nanoTime());
        apply(mc,action);
    }

    private static void apply(Minecraft mc,RadioControl.Action action) {
        if(action==RadioControl.Action.NONE)return;
        if(action==RadioControl.Action.SIGNALS) {
            phrases(mc);
            return;
        }
        boolean held=action==RadioControl.Action.PRESS;
        if(mc.getConnection()!=null)PacketDistributor.sendToServer(
                RadioSwitch.press(control.pulse(),held,action==RadioControl.Action.INTERRUPT));
        if(mc.getConnection()==null)RadioSwitch.reset();
        if(held)interruptedUntil=0;
        if(action==RadioControl.Action.INTERRUPT && mc.player!=null) {
            interruptedUntil=net.minecraft.Util.getMillis()+2500;
            mc.player.playSound(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK.value(),.35f,.7f);
        }
    }
}

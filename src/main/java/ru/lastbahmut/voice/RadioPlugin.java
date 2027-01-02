package ru.lastbahmut.voice;

import de.maxhenkel.voicechat.api.ForgeVoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientVoicechatConnectionEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.PlayerConnectedEvent;
import de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import ru.lastbahmut.platform.MatchServer;

/** Only Simple Voice Chat discovers this class. Keep all references to the optional API here. */
@ForgeVoicechatPlugin
public final class RadioPlugin implements VoicechatPlugin {
    @Override public String getPluginId() { return "lastbahmut"; }

    @Override public void registerEvents(EventRegistration registration) {
        var radio = RadioSwitch.SERVER;
        registration.registerEvent(ClientVoicechatConnectionEvent.class, e -> {
            if(!e.isConnected()) {
                VoiceHearing.publish(1f);
                RadioSwitch.disconnected();
                return;
            }
            var client=e.getVoicechat();
            RadioSwitch.connected(()->!client.isDisconnected() && !client.isMuted()
                    && !client.isDisabled() && client.getGroup()==null,client::isPushToTalkKeyPressed);
        });
        registration.registerEvent(ClientReceiveSoundEvent.EntitySound.class, RadioPlugin::receive);
        registration.registerEvent(ClientReceiveSoundEvent.LocationalSound.class, RadioPlugin::receive);
        registration.registerEvent(ClientReceiveSoundEvent.StaticSound.class, RadioPlugin::receive);
        registration.registerEvent(ClientSoundEvent.class, e -> {
            if(e.isCancelled())return;
            var client=e.getVoicechat();
            short[] original=e.getRawAudio();
            short[] audio=RadioSwitch.FRAMES.process(original,System.nanoTime(),client.isPushToTalkKeyPressed(),
                    client.isDisconnected() || client.isDisabled() || client.isMuted(),client.getGroup()!=null,e.isWhispering());
            if(audio==null)e.cancel();
            else if(audio!=original)e.setRawAudio(audio);
        });
        registration.registerEvent(PlayerConnectedEvent.class, e -> radio.join(e.getConnection().getPlayer().getUuid()));
        registration.registerEvent(PlayerDisconnectedEvent.class, e -> radio.leave(e.getPlayerUuid()));
        registration.registerEvent(VoicechatServerStoppedEvent.class, e -> radio.clear());
        registration.registerEvent(MicrophonePacketEvent.class, this::route, -100);
    }

    private static void receive(ClientReceiveSoundEvent event) {
        if (event.isCancelled() || event.getVoicechat().isDisabled()) return;
        short[] original = event.getRawAudio();
        short[] result = VoiceHearing.LISTENER.attenuate(original, System.nanoTime());
        if (result != original) event.setRawAudio(result);
    }

    private static boolean enabled(VoicechatConnection connection) {
        return connection != null && connection.isInstalled() && connection.isConnected()
                && !connection.isDisabled() && !connection.isInGroup();
    }

    private void route(MicrophonePacketEvent event) {
        var speaker = event.getSenderConnection();
        if (speaker == null || event.isCancelled()) return;
        var id = speaker.getPlayer().getUuid();
        var radio = RadioSwitch.SERVER;
        long now=System.nanoTime();
        var tx=radio.capture(id,now);
        if (tx == null || !event.cancel()) return;
        // Never relay a private group conversation, a whisper, or a disabled speaker.
        if (!enabled(speaker) || event.getPacket().isWhispering()) {
            radio.microphone(id,tx,now,false);
            return;
        }
        var listeners = radio.recipients(id, tx, MatchServer::radio, MatchServer::hearsStation);
        if(!radio.microphone(id,tx,System.nanoTime(),event.getPacket().getOpusEncodedData().length!=0) || listeners.isEmpty())return;
        var packet = event.getPacket().staticSoundPacketBuilder().channelId(tx.stream()).sender(id).build();
        var api = event.getVoicechat();
        for (var receiver : listeners) {
            var target = api.getConnectionOf(receiver);
            if(radio.transmission(id,System.nanoTime())!=tx)return;
            if(enabled(target))api.sendStaticSoundPacketTo(target,packet);
        }
    }
}

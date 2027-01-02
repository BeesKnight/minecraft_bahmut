package ru.lastbahmut;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import ru.lastbahmut.network.Link;
import ru.lastbahmut.platform.MatchServer;

@Mod(LastBahmut.ID)
public final class LastBahmut {
    public static final String ID = "lastbahmut";

    public LastBahmut(IEventBus modBus) {
        ru.lastbahmut.platform.FieldBlocks.register(modBus);
        ru.lastbahmut.platform.FrontAudio.register(modBus);
        modBus.addListener(Link::register);
        ru.lastbahmut.platform.map.CampaignChunks.register(modBus,NeoForge.EVENT_BUS);
        MatchServer.register(NeoForge.EVENT_BUS);
    }
}

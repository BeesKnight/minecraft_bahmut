package ru.lastbahmut.client;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.network.Link;

@Mod(value = LastBahmut.ID, dist = Dist.CLIENT)
public final class FrontClient {
    static Board board;
    static final KeyMapping OPEN = key("hq",GLFW.GLFW_KEY_B);
    private static final KeyMapping AID = key("aid",GLFW.GLFW_KEY_H);
    private static final KeyMapping SPOT = key("spot",GLFW.GLFW_KEY_J);
    private static final KeyMapping CARRY = key("carry",GLFW.GLFW_KEY_K);
    private static KeyMapping key(String id,int key) {
        return new KeyMapping("key.lastbahmut."+id,key,"key.categories.lastbahmut");
    }

    public FrontClient(IEventBus modBus) {
        RadioKey.register(modBus);
        modBus.addListener((RegisterKeyMappingsEvent event) -> {
            event.register(OPEN);
            event.register(AID);
            event.register(SPOT);
            event.register(CARRY);
        });
        Link.receive = (update, open) -> {
            var mc = Minecraft.getInstance();
            Board old = board;
            board = update;
            if (mc.screen instanceof OperationsScreen screen) screen.update(old);
            else if (open && mc.player != null) mc.setScreen(new OperationsScreen());
        };
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            if (Minecraft.getInstance().player == null) return;
            while (OPEN.consumeClick()) Link.command(-1,"menu");
            if (board == null || !board.member()) return;
            while (AID.consumeClick()) Link.command(board.revision(),"aid");
            while (SPOT.consumeClick()) Link.command(board.revision(),"spot");
            while (CARRY.consumeClick()) Link.command(board.revision(),"carry");
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> board=null);
        NeoForge.EVENT_BUS.addListener(FrontClient::overlay);
    }
    static void overlay(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.screen!=null || mc.options.hideGui || board==null || !board.member()) return;
        var g = event.getGuiGraphics();
        String header = (board.paused()?"ПАУЗА":Board.time(board.ticks()))+"   "+board.headline();
        int w = Math.min(g.guiWidth()-10,Math.max(mc.font.width(header),mc.font.width(board.detail()))+16);
        g.fill(5,5,5+w,34,0xcf101e20);
        g.fill(5,5,7,34,0xffd8ac5c);
        g.drawString(mc.font,mc.font.plainSubstrByWidth(header,w-12),12,10,0xffffd993,false);
        g.drawString(mc.font,mc.font.plainSubstrByWidth(board.detail(),w-12),12,21,0xffc7d7cc,false);
        if (board.phase().equals("ACTIVE") && g.guiWidth()>380)
            OperationsScreen.plot(g,board,g.guiWidth()-78,6,70,82);
    }
}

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
import static ru.lastbahmut.client.Ink.*;

@Mod(value = LastBahmut.ID, dist = Dist.CLIENT)
public final class FrontClient {
    static Board board;
    private static boolean working;
    static final KeyMapping OPEN = key("hq",GLFW.GLFW_KEY_B);
    static final KeyMapping MAP = key("map",GLFW.GLFW_KEY_M);
    static final KeyMapping WHEEL = key("orders",GLFW.GLFW_KEY_G);
    private static final TacticalMap radar=new TacticalMap(true);
    private static boolean visible=true;
    static void toggle(){visible=!visible;}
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
            event.register(MAP);
            event.register(WHEEL);
            event.register(AID);
            event.register(SPOT);
            event.register(CARRY);
        });
        Link.receive = (update, open) -> {
            var mc = Minecraft.getInstance();
            Board old = board;
            if(!update.profile().equals(TacticalMap.campaign) || (old!=null && old.member() && !update.member())){
                TacticalMap.clear();TacticalMap.campaign=update.profile();
            }
            board = update;
            if (mc.screen instanceof OperationsScreen screen) screen.update(old);
            else if (open && mc.player != null) mc.setScreen(new OperationsScreen());
        };
        Link.notice = s -> {
            if (Minecraft.getInstance().screen instanceof OperationsScreen screen)screen.feedback(s);
        };
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            if (Minecraft.getInstance().player == null) return;
            while (OPEN.consumeClick()) Link.command(-1,"menu");
            while (MAP.consumeClick()) toggle();
            while (WHEEL.consumeClick()) OrderWheel.open(Minecraft.getInstance());
            if (board == null || !board.member()) return;
            var mc=Minecraft.getInstance();
            var hand=mc.player.getMainHandItem();
            boolean held=mc.screen==null && mc.options.keyUse.isDown() && !board.jobs().isEmpty()
                    && (hand.is(net.minecraft.world.item.Items.IRON_AXE)||hand.is(net.minecraft.world.item.Items.IRON_SHOVEL));
            if(working!=held || held && mc.player.tickCount%5==0) Link.command(-1,held?"labor":"release");
            working=held;
            while (AID.consumeClick()) Link.command(board.revision(),"aid");
            while (SPOT.consumeClick()) Link.command(board.revision(),"spot");
            while (CARRY.consumeClick()) Link.command(board.revision(),"carry");
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            working=false;board=null;TacticalMap.clear();Chart.release();radar.chart=null;
        });
        NeoForge.EVENT_BUS.addListener(FrontClient::overlay);
    }
    static void overlay(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.screen!=null || mc.options.hideGui || board==null || !board.member()) return;
        var g = event.getGuiGraphics();
        g.drawManaged(()->{
            int size=Math.clamp(g.guiWidth()/6,82,132),u=g.guiWidth()-size-8;
            String header = (board.paused()?"ПАУЗА":Board.time(board.ticks()))+"   "+board.headline();
            int width=Math.min(u-17,Math.max(len(header),len(board.detail()))+18);
            box(g,7,7,width,32,0xe0122024);box(g,7,7,2,32,GOLD);
            text(g,fit(header,width-14),15,12,GOLD);
            text(g,fit(board.detail(),width-14),15,25,PAPER);
            if(!visible || board.width()==0 || !board.phase().equals("ACTIVE"))return;
            panel(g,u-2,6,size+4,size+29,DEEP,LINE);
            text(g,Board.title(board.profile()),u+3,10,PAPER);
            end(g,"С ↑",u+size-3,10,GOLD);
            radar.bounds(board.profile(),u,21,size,size);
            radar.paint(g,board,-1,-1,1);
            String loc=mc.player.getBlockX()+" / "+mc.player.getBlockZ();
            text(g,loc,u+3,size+24,SOFT);
            end(g,Board.time(board.ticks()),u+size-3,size+24,SEA);
        });
    }
}

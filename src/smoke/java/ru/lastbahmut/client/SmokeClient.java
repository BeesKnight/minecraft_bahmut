package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import ru.lastbahmut.network.Link;
import java.util.UUID;

/** Opt-in test compiled only for -Psmoke. Never enter an existing world. */
@EventBusSubscriber(modid="lastbahmut",value=Dist.CLIENT)
public final class SmokeClient {
    private static final String PROFILE = System.getProperty("lastbahmut.smoke");
    private static int stage, ticks, wait;
    private static String world;
    private static void step(int next) {
        stage=next;
        wait=ticks+15;
        System.out.println("LB-CHECK stage="+stage+" tick="+ticks);
    }
    private static void shot(Minecraft mc,String suffix) {
        Screenshot.grab(mc.gameDirectory,PROFILE+"-"+suffix+"-check.png",mc.getMainRenderTarget(),
                msg->System.out.println("LB-CHECK "+msg.getString()));
    }
    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (PROFILE==null || stage==99) return;
        var mc=Minecraft.getInstance();
        if (++ticks>5600) {
            System.err.println("LB-CHECK TIMEOUT stage="+stage+" screen="+mc.screen);
            stage=99;
            if (mc.level!=null) mc.level.disconnect();
            throw new IllegalStateException("Timed out during gameplay check");
        }
        if (ticks<wait || mc.getOverlay()!=null) return;
        if (stage==0 && mc.screen instanceof TitleScreen) {
            world="lb-test-"+UUID.randomUUID();
            step(1);
            mc.createWorldOpenFlows().createFreshLevel(world,new LevelSettings(world,GameType.CREATIVE,
                false,Difficulty.NORMAL,true,new GameRules(),WorldDataConfiguration.DEFAULT),
                new WorldOptions(4107,false,false),
                r->r.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                        .value().createWorldDimensions(),mc.screen);
            return;
        }
        if (stage==0 || mc.player==null || mc.level==null || mc.getSingleplayerServer()==null ||
                !mc.getSingleplayerServer().getWorldData().getLevelName().equals(world)) return;
        var board=FrontClient.board;
        if (board==null) return;
        String cmd=null;
        switch (stage) {
            case 1 -> { if (!board.phase().equals("EMPTY")) return; cmd="create "+PROFILE; }
            case 2 -> { if (!board.phase().equals("LOBBY")) return; cmd="join"; }
            case 3 -> {
                if (!board.member() || !mc.level.dimension().location().toString().equals("lastbahmut:front")) return;
                cmd="ready";
            }
            case 4 -> { if (!board.ready()) return; cmd="start"; }
            case 5 -> { if (!board.phase().equals("ACTIVE") || board.ticks()<115) return; cmd="menu"; }
            case 6 -> {
                if (!(mc.screen instanceof OperationsScreen)) return;
                shot(mc,"hq");
                if (!PROFILE.equals("mill")) cmd="recruit 3";
            }
            case 7 -> {
                if (!PROFILE.equals("mill") && board.squads().isEmpty()) return;
                mc.setScreen(null);
                mc.player.setYRot(PROFILE.equals("mill") ? -37 : 0);
                mc.player.setXRot(5);
            }
            case 8 -> {
                if (board.ticks()<208) return;
                shot(mc,"field");
                if (PROFILE.equals("mill") && Boolean.getBoolean("lastbahmut.fastCheck")) {
                    var server=mc.getSingleplayerServer();
                    server.execute(()->server.tickRateManager().requestGameToSprint(2250));
                }
                cmd="save";
            }
            case 9 -> {
                if (PROFILE.equals("mill")) {
                    if (!board.phase().equals("FINISHED")) return;
                    if (board.ticks()!=2480 || !board.headline().contains("6/6") || !board.headline().contains("20/27"))
                        throw new IllegalStateException("Unexpected end state "+board);
                    System.out.println("LB-MILL RESULT "+board.ticks()+" "+board.headline());
                }
            }
            case 10 -> {
                if (PROFILE.equals("mill")) {
                    if (!(mc.screen instanceof OperationsScreen) || board.journal().isEmpty())
                        throw new IllegalStateException("Missing results or transfer log");
                    shot(mc,"result");
                }
                cmd="leave";
            }
            case 11 -> {
                if (board.member() || !mc.player.isCreative() || !mc.level.dimension().equals(Level.OVERWORLD)) return;
                try {
                    java.nio.file.Files.writeString(mc.gameDirectory.toPath().resolve("lb-smoke-result.txt"),"PASS "+PROFILE);
                } catch (java.io.IOException ex) {
                    throw new java.io.UncheckedIOException(ex);
                }
                System.out.println("LB-CHECK PASS "+PROFILE);
                stage=99;
                mc.level.disconnect();
                mc.disconnect();
                mc.stop();
                return;
            }
        }
        if (cmd!=null) Link.command(board.revision(),cmd);
        step(stage+1);
    }
}

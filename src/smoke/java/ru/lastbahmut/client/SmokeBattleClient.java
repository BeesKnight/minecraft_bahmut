package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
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
import ru.lastbahmut.platform.SmokeAssault;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import java.util.ArrayList;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Opt-in test compiled only for -Psmoke. Never enter an existing world. */
@EventBusSubscriber(modid="lastbahmut",value=Dist.CLIENT)
public final class SmokeBattleClient {
    private static final String PROFILE = System.getProperty("lastbahmut.smoke");
    private static int stage, ticks;
    private static String world;
    private static void step(int next) {
        stage=next;
        System.out.println("LB-CHECK stage="+stage+" tick="+ticks);
    }

    private static net.minecraft.world.entity.Marker camera;
    static void cam(Minecraft mc,double x,double y,double z,double tx,double ty,double tz,int fov,boolean hide) {
        mc.options.hideGui=hide;
        if(mc.options.fov().get()!=fov)mc.options.fov().set(fov);
        if(camera==null)camera=new net.minecraft.world.entity.Marker(net.minecraft.world.entity.EntityType.MARKER,mc.level);
        float yaw=(float)Math.toDegrees(Math.atan2(x-tx,tz-z));
        float pitch=(float)Math.toDegrees(Math.atan2(y-ty,Math.hypot(x-tx,z-tz)));
        camera.moveTo(x,y-camera.getEyeHeight(),z,yaw,pitch);
        camera.xRotO=pitch;camera.yRotO=yaw;
        if(mc.getCameraEntity()!=camera)mc.setCameraEntity(camera);
    }
    private static final ArrayList<long[]> frames=new ArrayList<>();
    private static long base;
    private static int seq,interval;
    @SubscribeEvent
    public static void visual(RenderFrameEvent.Post event) {
        if(stage!=2||SmokeAssault.frame<0||SmokeAssault.done)return;
        long now=System.nanoTime();
        if(base==0)base=now;
        frames.add(new long[]{now-base,SmokeAssault.frame});
        if(now-base>=1_000_000_000L*(interval+1)){
            System.out.println("RAID FPS "+(++interval)+" "+(frames.size()-seq)+" at "+SmokeAssault.frame);
            seq=frames.size();
        }
    }
    static void view(Minecraft mc,int t){
        if(t<45)cam(mc,65,84,434,80,65,471,72,true);
        else if(t<85)cam(mc,77,68,431,80,66,443,54,true);
        else if(t<125)cam(mc,72,70,491,82,65,483,68,true);
        else if(t<195)cam(mc,100,69,472,82,65,476,61,true);
        else if(t<260)cam(mc,79,67,483,80,65,470,72,true);
        else if(t<310)cam(mc,61,72,471,80,65,480,61,true);
        else if(t<421)cam(mc,73,71,495,80,65,485,67,true);
        else if(t<575)cam(mc,93,67,480,81,65,483,62,true);
        else if(t<700)cam(mc,71,70,475,80,65,486,68,true);
        else cam(mc,89,72,491,80,65,500,61,true);
    }
    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if(!"assault".equals(PROFILE) || stage==99)return;
        var mc=Minecraft.getInstance();
        if(++ticks>5200)throw new IllegalStateException("TIMEOUT");
        if (stage==0 && mc.screen instanceof TitleScreen) {
            mc.options.pauseOnLostFocus=false;
            mc.options.hideGui=false;
            world="lb-assault-"+UUID.randomUUID();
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

        if(stage==1) {
            mc.options.hideGui=true;
            mc.getWindow().setFramerateLimit(260);
            System.out.println("RAID video "+mc.getMainRenderTarget().width+"x"+mc.getMainRenderTarget().height+" "+org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER));
            SmokeAssault.world=world;step(2);return;
        }
        if(!mc.level.dimension().location().toString().equals("lastbahmut:front"))return;
        int n=SmokeAssault.frame;
        if(stage==2) {
            view(mc,n);
            if(SmokeAssault.done){
                stage=99;
                try{
                    StringBuilder b=new StringBuilder("ns,tick\n");
                    for(var row:frames)b.append(row[0]).append(",").append(row[1]).append("\n");
                    Files.writeString(Path.of("assault-frames.csv"),b);
                    Files.writeString(mc.gameDirectory.toPath().resolve("lb-smoke-result.txt"),"PASS "+PROFILE);
                }catch(Exception e){throw new RuntimeException(e);}
                System.out.println("RAID CLIENT PASS");
                mc.setCameraEntity(mc.player);mc.options.hideGui=false;
                mc.level.disconnect();mc.disconnect();mc.stop();
            }
        }
    }
}

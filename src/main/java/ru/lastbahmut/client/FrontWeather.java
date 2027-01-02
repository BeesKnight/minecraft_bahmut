package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.material.FogType;
import net.neoforged.neoforge.client.event.ViewportEvent;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.maps.WinterBeacons;
import ru.lastbahmut.platform.MatchServer;

/** Local weather in the snow dimension. No changes to the host world's weather or random ticks. */
final class FrontWeather {
    private static float gust;
    private static long nextBell;
    private static net.minecraft.client.multiplayer.ClientLevel world;
    static void update(Minecraft mc,Board board) {
        if(mc.level!=world || board!=null && board.ticks()+160<nextBell)reset();
        if(mc.level==null || mc.player==null || board==null || !board.member() || !board.profile().equals("long")
                || !mc.level.dimension().equals(MatchServer.FRONT)) {
            if(world!=null)world.setRainLevel(0);
            reset();return;
        }
        world=mc.level;
        var forecast=Winter.at(board.ticks());
        world.setRainLevel(forecast.snowfall());
        world.setThunderLevel(0);
        gust=forecast.gust();
        if(gust<=0 || board.paused())return;
        var p=mc.player;
        if(!FrontClient.arriving() && gust>=.4f && board.phase().equals("ACTIVE") && !p.isSpectator() && p.isAlive() && board.ticks()>=nextBell) {
            var hanging=new BlockPos.MutableBlockPos();
            var lamp=WinterBeacons.nearest(p.getX(),p.getZ(),
                    slot->board.marks().stream().anyMatch(mark->mark.friendlyFlag()
                            && Grid.slot(mark.x(),mark.z(),board.width(),board.length())==slot),
                    (x,z)->{
                        hanging.set(x,p.getBlockY(),z);
                        if(!world.hasChunkAt(hanging))return false;
                        // Verify the visible road lamp, including its height on sloping terrain.
                        for(int dy=-8;dy<=12;dy++) {
                            hanging.setY(p.getBlockY()+dy);
                            var block=world.getBlockState(hanging);
                            if(block.is(Blocks.LANTERN) && block.getValue(LanternBlock.HANGING))return true;
                        }
                        return false;
                    });
            nextBell=board.ticks()+(lamp==null?10:160);
            if(lamp!=null) {
                FieldSubtitles.bell(lamp.x()+.5,lamp.z()+.5);
                world.playLocalSound(lamp.x()+.5,hanging.getY()+.5,lamp.z()+.5,
                        SoundEvents.BELL_BLOCK,SoundSource.BLOCKS,.58f,1.35f,false);
            }
        }
        var r=world.random;
        for(int i=0;i<5*gust;i++) {
            double x=p.getX()+r.nextDouble()*20-10,z=p.getZ()+r.nextDouble()*20-10;
            double y=p.getY()+r.nextDouble()*6;
            var pos=BlockPos.containing(x,y,z);
            if(world.hasChunkAt(pos) && world.canSeeSky(pos))
                world.addParticle(ParticleTypes.SNOWFLAKE,x,y,z,.35*gust,-.055,.08*gust);
        }
    }
    static void fog(ViewportEvent.RenderFog event) {
        if(gust<=0 || event.getType()!=FogType.NONE || event.getMode()!=FogRenderer.FogMode.FOG_TERRAIN)return;
        float far=Math.min(event.getFarPlaneDistance(),200-125*gust);
        event.setNearPlaneDistance(Math.min(event.getNearPlaneDistance(),far*(.75f-.54f*gust)));
        event.setFarPlaneDistance(far);
        event.setCanceled(true);
    }
    static void reset() {world=null;gust=0;nextBell=0;}
}

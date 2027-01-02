package ru.lastbahmut.platform.map;

import java.util.LinkedHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import ru.lastbahmut.maps.CityCourtyard;
import ru.lastbahmut.platform.Battlefield;

/** The pad and the complete grille share one chunk. Do not fetch a distant chunk for a latch. */
public final class CityPassage {
    private CityPassage() {}

    public static boolean raise(ServerLevel level,BlockPos feet) {
        if(!CityCourtyard.onPad(feet.getX()+.5,feet.getY(),feet.getZ()+.5))return false;
        var gate=CityCourtyard.GATE;
        var origin=new BlockPos(gate.x(),gate.y(),gate.z());
        if(!level.hasChunkAt(origin) || !level.getBlockState(feet.below()).is(Blocks.YELLOW_CONCRETE))return false;
        var grille=BlockPos.betweenClosed(origin.offset(0,0,-CityCourtyard.RADIUS),
                origin.offset(0,CityCourtyard.HEIGHT-1,CityCourtyard.RADIUS));
        var bars=new LinkedHashMap<BlockPos,BlockState>();
        for(var pos:grille) {
            var state=level.getBlockState(pos);
            if(state.isAir())continue;
            if(!state.is(Blocks.IRON_BARS))return false;
            bars.put(pos.immutable(),state);
        }
        // Keep the physical gate and the navigation latch in sync even if a write fails.
        var air=Blocks.AIR.defaultBlockState();
        for(var bar:bars.entrySet()) {
            if(Battlefield.replace(level,bar.getKey(),bar.getValue(),air))continue;
            for(var changed:bars.entrySet()) {
                if(changed.getKey().equals(bar.getKey()))break;
                Battlefield.replace(level,changed.getKey(),air,changed.getValue());
            }
            return false;
        }
        return true;
    }
}

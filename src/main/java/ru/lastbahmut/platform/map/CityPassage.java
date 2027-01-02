package ru.lastbahmut.platform.map;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import ru.lastbahmut.maps.CityCourtyard;
import ru.lastbahmut.platform.Battlefield;

/** The pad and the complete grille share one chunk. Do not fetch a distant chunk for a latch. */
public final class CityPassage {
    private CityPassage() {}

    public static boolean raise(ServerLevel level,BlockPos feet) {
        var gate=CityCourtyard.GATE;
        var origin=new BlockPos(gate.x(),gate.y(),gate.z());
        if(!level.hasChunkAt(origin) || !level.getBlockState(feet.below()).is(Blocks.YELLOW_CONCRETE))return false;
        var grille=BlockPos.betweenClosed(origin.offset(0,0,-CityCourtyard.RADIUS),
                origin.offset(0,CityCourtyard.HEIGHT-1,CityCourtyard.RADIUS));
        for(var pos:grille) {
            var state=level.getBlockState(pos);
            if(!state.isAir() && !state.is(Blocks.IRON_BARS))return false;
        }
        for(var pos:grille)if(!level.getBlockState(pos).isAir()
                && !Battlefield.write(level,pos,Blocks.AIR.defaultBlockState(),
                Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS))return false;
        return true;
    }
}

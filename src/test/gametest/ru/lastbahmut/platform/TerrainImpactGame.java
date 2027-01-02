package ru.lastbahmut.platform;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.platform.map.ChunkFixture;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.siege.FireControl.Round;

final class TerrainImpactGame {
    private TerrainImpactGame() {}

    static void run(GameTestHelper test,ServerLevel level,Match m) {
        var hill=m.map.point("eastLookout");
        var surface=new BlockPos(hill.x(),hill.y()-1,hill.z());
        for(int cx=(hill.x()-3)>>4;cx<=(hill.x()+3)>>4;cx++)
            for(int cz=(hill.z()-3)>>4;cz<=(hill.z()+3)>>4;cz++)
                ChunkFixture.paint(level,m.map,cx,cz);
        var original=level.getBlockState(surface);
        test.assertTrue(hill.y()>64 && original.is(Blocks.SNOW_BLOCK),"Missing elevated snow surface "+surface);
        var before=m.bytes();
        var strike=new Shell.Position(hill.x()+.5,hill.y(),hill.z()+.5);
        var ledger=new BattleDamage();
        SiegeTerrain.strike(level,m,ledger,strike,Round.SMOKE);
        SiegeTerrain.strike(level,m,ledger,new Shell.Position(strike.x(),strike.y()+5,strike.z()),Round.SIEGE);
        SiegeTerrain.strike(level,m,ledger,new Shell.Position(strike.x(),Double.NaN,strike.z()),Round.SIEGE);
        test.assertTrue(level.getBlockState(surface)==original && m.s.terrain.craters().isEmpty(),
                "Smoke, high burst or invalid shot excavated the hill");
        SiegeTerrain.strike(level,m,ledger,strike,Round.SIEGE);
        test.assertTrue(level.getBlockState(surface).isAir() && level.getBlockState(surface.below()).isAir(),
                "The shell did not excavate the crest");
        test.assertTrue(m.campaign.navigation().floor(strike.x(),strike.z())==hill.y()-2
                && SiegeTerrain.shellSurface(m,hill.x(),hill.z())==hill.y()-2,
                "The army and artillery cannot see the crater");

        var far=m.map.points().values().stream().filter(p->p.z()>2200 &&
                level.getChunkSource().getChunkNow(p.x()>>4,p.z()>>4)==null).findFirst().orElseThrow();
        var point=new BlockPos(far.x(),far.y()+45,far.z());
        var air=Blocks.AIR.defaultBlockState();
        var stone=Blocks.ANDESITE.defaultBlockState();
        test.assertTrue(Battlefield.replace(level,point,air,stone)
                && !Battlefield.replace(level,point,air,stone),"Remote write was not conditional");
        test.assertTrue(level.getChunkSource().getChunkNow(far.x()>>4,far.z()>>4)==null,
                "Remote write forced a chunk load");

        m.restore(m.bytes());
        m.s.terrain.bind(level);
        m.s.terrain.reconcile(level);
        test.assertTrue(m.campaign.navigation().floor(strike.x(),strike.z())==hill.y()-2
                && SiegeTerrain.shellSurface(m,hill.x(),hill.z())==hill.y()-2,
                "Crater vanished during restore before the first repair tick");
        SiegeTerrain.repair(level,m,m.s.works.siege.damageLedger());
        ChunkFixture.paint(level,m.map,far.x()>>4,far.z()>>4);
        test.assertTrue(level.getBlockState(point)==stone,"First chunk visit lost the remote edit");
        var newer=m.s.terrain;
        m.restore(before);
        m.s.terrain.rollbackMissing(newer);
        m.s.terrain.prepare(m.map.width(),m.map.length(),false);
        m.s.terrain.bind(level);
        m.s.terrain.reconcile(level);
        test.assertTrue(level.getBlockState(point).isAir() && level.getBlockState(surface)==original
                && m.campaign.navigation().floor(strike.x(),strike.z())==hill.y()
                && SiegeTerrain.shellSurface(m,hill.x(),hill.z())==hill.y(),"Rollback lost the original surface");
        System.out.println("LB-IMPACT PASS crest "+hill.y()+" -> "+(hill.y()-2)+" -> "+hill.y()
                +", unloaded edit at "+point+", restart and rollback");
    }
}

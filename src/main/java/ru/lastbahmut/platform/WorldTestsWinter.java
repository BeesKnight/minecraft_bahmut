package ru.lastbahmut.platform;

import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.Workstations;
import ru.lastbahmut.platform.map.MapBuilder;

import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** Exercise Minecraft's own collision resolution and picking, separately from the whole-map JUnit test. */
@GameTestHolder(LastBahmut.ID)
@PrefixGameTestTemplate(false)
public final class WorldTestsWinter {
    // Reuse a single disposable plot, well clear of the Mill GameTest.
    private static final BlockPos ORIGIN=new BlockPos(960,64,960);
    private int radius=14, top=4;
    private static final int FLAGS=Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    private final GameTestHelper test;
    private final ServerLevel level;
    private final BattleMap map=BattleMap.load("long");
    private final List<MapPlan.Fill> fills=new MapPlan(map).fills();
    private final FakePlayer player;
    private final LivingEntity skeleton;
    private String site;

    private WorldTestsWinter(GameTestHelper test) {
        this.test=test;
        level=test.getLevel();
        player=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"WinterScout"));
        skeleton=EntityType.SKELETON.create(level);
    }

    @GameTest(template="stand", timeoutTicks=200)
    public static void winterPassage(GameTestHelper test) {
        if (!(test.getLevel().getServer() instanceof GameTestServer)) {
            test.fail("Only run this test in runGameTestServer");
            return;
        }
        var route=new WorldTestsWinter(test);
        try {
            route.buildings();
            route.crossings();
            route.ramparts("fort",1);
            route.ramparts("citadel",-1);
            System.out.println("LB-WINTER PASS player + skeleton, workstations, quarry, bridge, ford, walls, arrows");
            test.succeed();
        } finally {
            route.skeleton.discard();
            route.player.discard();
        }
    }

    /** Coordinates relative to the generated site in world orientation. Move back out on the same path. */
    private void buildings() {
        // The upper furnace obscures the lower door from one block away at standing eye height.
        visit("workshop",BLAST_FURNACE, 0,8, 0,0, 3,0);
        visit("hospital",CRAFTING_TABLE, 0,-10, 0,5, -7,5);
        visit("bunker",LECTERN, 0,8, 0,-3, 3,-3);
        visit("enemyStore",LECTERN, 0,-8, 0,-4, -1,-4);
        visit("mill",CRAFTING_TABLE, 0,8, 0,3, -2,3, -2,1, -3,1);
        visit("citadel",CARTOGRAPHY_TABLE, 0,0, -7,0);
        site="fort";
        var hq=map.point(site);
        project(hq);
        walk(0,0,7,0);
        pick(ORIGIN.offset(CommandDesk.TABLE.getX()-hq.x(),CommandDesk.TABLE.getY()-hq.y(),
                CommandDesk.TABLE.getZ()-hq.z()),CARTOGRAPHY_TABLE);
        back(0,0,7,0);
        site="quarry";
        project(map.point(site));
        walk(0,8,0,0);
        test.assertTrue(Math.abs(player.getY()-62)<.01,"Quarry stairs did not lead to the pit floor");
        back(0,8,0,0);
    }

    private void visit(String id,MapPlan.Tile tile,int... path) {
        site=id;
        var centre=map.point(id);
        project(centre);
        walk(path);
        var stop=Workstations.all(map).stream().filter(s->s.id().equals(id) && s.tile()==tile)
                .findFirst().orElseThrow();
        var target=ORIGIN.offset(stop.x()-centre.x(),stop.y()-centre.y(),stop.z()-centre.z());
        pick(target,tile);
        back(path);
    }

    private void pick(BlockPos target, MapPlan.Tile tile) {
        var state=level.getBlockState(target);
        test.assertTrue(state.is(MapBuilder.state(tile).getBlock()),site+" missing "+tile);
        if(tile==BLAST_FURNACE) {
            test.assertTrue(state.getValue(BlockStateProperties.LIT)
                            && state.getValue(BlockStateProperties.HORIZONTAL_FACING)==Direction.SOUTH,
                    "Workshop furnace must face the aisle and be lit");
        }
        var hit=level.clip(new ClipContext(player.getEyePosition(),Vec3.atCenterOf(target),
                ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player));
        test.assertTrue(hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(target),
                site+" cannot pick "+target+" from "+player.position()+", hit "+hit.getBlockPos());
        var access=level.clip(new ClipContext(player.getEyePosition(),Vec3.atCenterOf(target),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player));
        test.assertTrue(access.getType()!=HitResult.Type.BLOCK || access.getBlockPos().equals(target),
                site+" station is obscured by "+access.getBlockPos());
    }

    private void crossings() {
        var bridge=map.point("bridge");
        int distance=map.riverRadius()+4;
        site="bridge";
        project(bridge);
        walk(0,-distance,0,distance);
        back(0,-distance,0,distance);
        write(bridge,MapPlan.bridge(map,false));
        test.assertTrue(level.isEmptyBlock(ORIGIN.below()),"Missing bridge demolition");
        write(bridge,MapPlan.bridge(map,true));
        walk(0,distance,0,-distance);
        site="ford";
        project(new BattleMap.Point(map.point("westA").x(),64,bridge.z()));
        walk(0,-distance,0,distance);
        back(0,-distance,0,distance);
    }

    private void ramparts(String id,int sign) {
        site=id;
        radius=44;
        top=16;
        project(map.point(id));
        // Climb from the courtyard, walk the complete upper ring without a teleport, then descend.
        for (var actor:List.of(player,skeleton)) {
            actor.setPos(Vec3.atBottomCenterOf(ORIGIN.offset(sign*34,0,sign*19)));
            actor.setOnGround(true);
            leg(actor,34*sign,27*sign);
            test.assertTrue(Math.abs(actor.getY()-71)<.001,site+" stair stops at "+actor.position());
            leg(actor,39*sign,27*sign);
            leg(actor,39*sign,33*sign);
            leg(actor,-39*sign,33*sign);
            leg(actor,-39*sign,-33*sign);
            leg(actor,39*sign,-33*sign);
            leg(actor,39*sign,27*sign);
            leg(actor,34*sign,27*sign);
            test.assertTrue(Math.abs(actor.getY()-71)<.001,site+" incomplete wall walk");
            // Finish clear of the final stair. Vertical collision resolves before horizontal movement.
            leg(actor,34*sign,18*sign);
            test.assertTrue(Math.abs(actor.getY()-64)<.001,site+" missed courtyard at "+actor.position());
            climb(actor,sign);
        }
        // A shot through a gap clears the sill. The adjacent raised stone stops the same shot.
        shot(sign,0,72.50,true);
        shot(sign,2,72.50,false);
        shot(sign,0,71.80,false);
    }

    private void climb(LivingEntity actor,int sign) {
        // South gate tower in local coordinates. Climb through the gallery and step onto the roof.
        actor.setPos(Vec3.atBottomCenterOf(ORIGIN.offset(sign*7,0,sign*36)));
        for(int i=0;i<13*4;i++) {
            test.assertTrue(actor.onClimbable(),site+" missing rung at "+actor.position());
            actor.move(MoverType.SELF,new Vec3(0,.25,0));
        }
        test.assertTrue(Math.abs(actor.getY()-77)<.001,site+" blocked shaft at "+actor.position());
        actor.move(MoverType.SELF,new Vec3(sign,0,0));
        actor.move(MoverType.SELF,new Vec3(0,-.25,0));
        test.assertTrue(actor.onGround() && actor.getBlockX()==ORIGIN.getX()+8*sign,
                site+" no roof landing at "+actor.position());
    }

    private void shot(int sign,int offset,double height,boolean clear) {
        Arrow arrow=new Arrow(EntityType.ARROW,level);
        try {
            arrow.setPos(ORIGIN.getX()+.5+39*sign,height,ORIGIN.getZ()+.5+offset*sign);
            arrow.setDeltaMovement(3*sign,-.3,0);
            arrow.setNoGravity(true);
            arrow.tick();
            double range=sign*(arrow.getX()-ORIGIN.getX()-.5);
            test.assertTrue(clear?range>41:range<40,site+" cover at "+offset+" height "+height);
        } finally {
            arrow.discard();
        }
    }

    private void project(BattleMap.Point centre) {
        // The disposable GameTest world has a different flat preset. Supply the undisturbed
        // foundation first, then replay all overlapping writes including explicit air.
        for(int y=-3;y<=top;y++) {
            var state=MapBuilder.state(y<0?DIRT:AIR);
            for (var p : BlockPos.betweenClosed(ORIGIN.offset(-radius,y,-radius),ORIGIN.offset(radius,y,radius)))
                if (!state.isAir() || !level.isEmptyBlock(p)) level.setBlock(p,state,FLAGS);
        }
        write(centre,fills);
    }

    private void write(BattleMap.Point c,List<MapPlan.Fill> program) {
        for (var f:program) {
            int x=f.x()-c.x(), z=f.z()-c.z(), y=f.y()-c.y();
            if (x>radius || x+f.dx()<=-radius || z>radius || z+f.dz()<=-radius || y>top || y+f.dy()<=-3) continue;
            var state=MapBuilder.material(map,f);
            BlockPos lo=ORIGIN.offset(Math.max(-radius,x),Math.max(-3,y),Math.max(-radius,z));
            BlockPos hi=ORIGIN.offset(Math.min(radius,x+f.dx()-1),Math.min(top,y+f.dy()-1),Math.min(radius,z+f.dz()-1));
            for (var p:BlockPos.betweenClosed(lo,hi)) level.setBlock(p,state,FLAGS);
        }
    }

    private void walk(int... path) {
        for (var actor:List.of(player,skeleton)) {
            actor.setPos(Vec3.atBottomCenterOf(ORIGIN.offset(path[0],0,path[1])));
            actor.setOnGround(true);
            test.assertTrue(level.noCollision(actor,actor.getBoundingBox()),site+" obstructed entrance");
            for (int i=2;i<path.length;i+=2) leg(actor,path[i],path[i+1]);
        }
    }

    private void back(int... path) {
        for (var actor:List.of(player,skeleton))
            for (int i=path.length-4;i>=0;i-=2) leg(actor,path[i],path[i+1]);
    }

    private void leg(Entity actor,int endX,int endZ) {
        var end=Vec3.atBottomCenterOf(ORIGIN.offset(endX,0,endZ));
        double dx=end.x-actor.getX(), dz=end.z-actor.getZ();
        int steps=(int)Math.round(4*(Math.abs(dx)+Math.abs(dz)));
        for(int n=0;n<steps;n++) {
            actor.move(MoverType.SELF,new Vec3(dx/steps,-.55,dz/steps));
            if (actor.getY()<62 || !level.noCollision(actor,actor.getBoundingBox()))
                test.fail(site+" lost footing or clipped geometry at "+actor.position());
        }
        test.assertTrue(Math.abs(actor.getX()-end.x)<.001 && Math.abs(actor.getZ()-end.z)<.001
                        && actor.onGround(),
                site+" blocked "+actor.getType()+" at "+actor.position()+" towards "+endX+"/"+endZ);
    }
}

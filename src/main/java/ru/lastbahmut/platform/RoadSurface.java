package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.engineering.roads.RoadMap;
import static ru.lastbahmut.engineering.roads.RoadNetwork.*;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.maps.MapPlan.Tile;
import ru.lastbahmut.platform.map.MapBuilder;

/** One command or one tick. Neither the level nor the snapshot of occupied cells is saved. */
final class RoadSurface implements Ground,Builder {
    private final ServerLevel level;
    private final Match match;
    private final RoadMap surface;
    private Set<Node> occupied;

    RoadSurface(ServerLevel level,Match match){
        this.level=level;
        this.match=match;
        surface=new RoadMap(match.map,match.campaign.navigation()::tileAt);
    }

    private boolean occupied(int x,int y,int z){
        if(occupied==null){
            occupied=new HashSet<>();
            for(var u:match.campaign.units())if(u.health()>0)
                occupied.add(new Node((int)Math.floor(u.x()),(int)Math.floor(u.z())));
        }
        if(occupied.contains(new Node(x,z)) || match.s.works.occupied(x,z))return true;
        if(level.getChunkSource().getChunkNow(x>>4,z>>4)==null)return false;
        return !level.getEntitiesOfClass(LivingEntity.class,new AABB(x,y-1,z,x+1,y+4,z+1),
                e->e.isAlive() && !e.isSpectator() && !e.getTags().contains("lb.builder")).isEmpty();
    }

    @Override public Terrain at(int x,int z){
        var t=surface.at(x,z);
        if(t.surface()==Surface.PROTECTED || t.surface()==Surface.BRIDGE)return t;
        var c=match.campaign;
        if(!c.friendlyAt(x,z) || c.withdrawal().closed(x,z)
                || c.preparationLeft()>0 && z>=Grid.depth(match.map.length()))
            return new Terrain(t.feet(),Surface.UNSUPPLIED);
        if(occupied(x,t.feet(),z))return new Terrain(t.feet(),Surface.OCCUPIED);
        // The plan covers unvisited chunks. Check actual support and clearance where the
        // server has a live chunk, including obstructions absent from the saved plan.
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if(chunk!=null && (t.surface()==Surface.GROUND || t.surface()==Surface.RUBBLE)){
            var p=new BlockPos(x,t.feet()-1,z);
            var support=chunk.getBlockState(p.below());
            if(!support.isSolid() || !support.getFluidState().isEmpty()
                    || chunk.getBlockState(p).hasBlockEntity())return new Terrain(t.feet(),Surface.BLOCKED);
            for(int i=t.surface()==Surface.RUBBLE || t.trim()?2:1;i<=4;i++)
                if(!chunk.getBlockState(p.above(i)).isAir())return new Terrain(t.feet(),Surface.BLOCKED);
        }
        return t;
    }

    private record Write(BlockPos pos,BlockState old,BlockState next){}
    private BlockState original(Cell cell){
        // The flat generator under nonwinter profiles has grass over dirt.
        Tile tile=cell.original();
        if(tile==Tile.DIRT && cell.feet()==64 && !match.map.id().equals("long"))return Blocks.GRASS_BLOCK.defaultBlockState();
        return MapBuilder.state(tile);
    }
    @Override public boolean apply(Section section,Stage stage){
        var writes=new ArrayList<Write>();
        for(var c:section.cells()){
            var base=new BlockPos(c.x(),c.feet()-1,c.z());
            var old=switch(stage){
                case BASE -> section.repair()?Blocks.COBBLESTONE.defaultBlockState():original(c);
                case DAMAGED -> Blocks.POLISHED_ANDESITE.defaultBlockState();
                case PAVED,RESTORE -> Blocks.DIRT.defaultBlockState();
            };
            var next=stage==Stage.RESTORE && !section.repair()?original(c)
                    :MapBuilder.state(RoadMap.base(c,stage,section.repair()));
            if(!Battlefield.matches(level,base,old))return false;
            if(old!=next)writes.add(new Write(base,old,next));
            var air=Blocks.AIR.defaultBlockState();
            var rubble=Blocks.COBBLESTONE.defaultBlockState();
            var snow=Blocks.SNOW_BLOCK.defaultBlockState();
            var top=section.repair()?rubble:c.trim() && stage==Stage.BASE?snow:air;
            var target=MapBuilder.state(RoadMap.top(c,stage,section.repair()));
            if(stage!=Stage.RESTORE || top!=target){
                if(!Battlefield.matches(level,base.above(),top))return false;
                if(top!=target)writes.add(new Write(base.above(),top,target));
            }
        }
        for(int i=0;i<writes.size();i++){
            var w=writes.get(i);
            if(Battlefield.replace(level,w.pos,w.old,w.next))continue;
            for(int j=i-1;j>=0;j--){
                var prev=writes.get(j);
                if(!Battlefield.replace(level,prev.pos,prev.next,prev.old))throw new IllegalStateException("road.rollback");
            }
            return false;
        }
        return true;
    }
}

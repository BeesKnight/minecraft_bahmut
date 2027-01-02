package ru.lastbahmut.platform;

import java.util.EnumMap;
import java.util.List;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.engineering.clearance.Clearance;
import ru.lastbahmut.engineering.clearance.Clearance.Status;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.maps.MapPlan.Change;
import ru.lastbahmut.maps.debris.Debris;
import ru.lastbahmut.platform.map.MapBuilder;
import ru.lastbahmut.simulation.Navigation;

/** Ephemeral adapter. Match owns the ledger, builders, block deltas and depot in one checkpoint. */
final class ClearanceSite implements Clearance.Site {
    private final ServerLevel level;
    private final Match match;
    private final BiFunction<Integer,Point,Status> working;
    private List<Campaign.Unit> units;
    private List<Campaign.Objective> flags;

    ClearanceSite(ServerLevel level,Match match,BiFunction<Integer,Point,Status> working) {
        this.level=level;
        this.match=match;
        this.working=working;
    }

    @Override public boolean authorized(String actor) { return TerrainWorks.authorized(match,actor); }

    private static BlockPos pos(Change c) { return new BlockPos(c.x(),c.y(),c.z()); }

    @Override public Status check(Debris d) {
        var campaign=match.campaign;
        boolean blocked=false;
        for(var c:d.blocks()) {
            if(!campaign.friendlyAt(c.x(),c.z())) {
                // Keep cut-off friendly ground in a sector order, but never disclose enemy-held cells.
                if(flags==null)flags=campaign.objectives();
                var flag=flags.get(Grid.slot(c.x(),c.z(),match.map));
                if(!flag.owner().equals("human"))return Status.DENIED;
                blocked=true;
            }
            if(campaign.withdrawal().closed(c.x(),c.z()))blocked=true;
        }
        if(blocked)return Status.BLOCKED;
        // The navigation overlay includes remote siege cuts as well as construction.
        // Confirm the entire remaining object before counting work on just one block.
        if(!d.intact(campaign.navigation()::tileAt))return Status.CHANGED;
        for(var c:d.blocks()) {
            if(match.s.works.occupied(c.x(),c.z()) || !Battlefield.matches(level,pos(c),MapBuilder.state(c.tile())))
                return Status.CHANGED;
        }
        var target=d.blocks().getFirst();
        if(!Battlefield.matches(level,pos(target).above(),Blocks.AIR.defaultBlockState()))return Status.CHANGED;
        if(units==null)units=campaign.units();
        for(var u:units) {
            double dx=u.x()-target.x()-.5,dz=u.z()-target.z()-.5;
            if(u.health()<=0)continue;
            double dy=u.y()-target.y();
            if(!u.human() && dx*dx+dy*dy+dz*dz<18*18)return Status.FIRE;
            if(Math.abs(dx)<.8 && Math.abs(dz)<.8 && dy>=-2 && dy<=1)return Status.BLOCKED;
        }
        if(level.getChunkSource().getChunkNow(target.x()>>4,target.z()>>4)!=null) {
            var top=new AABB(pos(target)).deflate(.1,0,.1).expandTowards(0,.1,0);
            if(!level.getEntitiesOfClass(LivingEntity.class,top,e->e.isAlive() && !e.isSpectator()).isEmpty())
                return Status.BLOCKED;
        }
        return Status.READY;
    }

    /** Work beside the next block. Never approach by climbing onto a block about to disappear. */
    @Override public Point approach(Debris d) {
        return stand(d,match.campaign.navigation(),(x,z)->!match.s.works.blockedApproach(x,z,match.time())
                && match.campaign.friendlyAt(x,z) && !match.campaign.withdrawal().closed(x,z));
    }

    interface Open { boolean at(int x,int z); }

    static Point stand(Debris d,Navigation nav,Open open) {
        var target=d.blocks().getFirst();
        for(int r=1;r<=2;r++)for(int dx=-r;dx<=r;dx++)for(int dz=-r;dz<=r;dz++) {
            if(Math.abs(dx)+Math.abs(dz)!=r)continue;
            int x=target.x()+dx,z=target.z()+dz;
            if(!open.at(x,z))continue;
            boolean occupied=false;
            for(var c:d.blocks())if(c.x()==x && c.z()==z) { occupied=true;break; }
            if(occupied)continue;
            int y=nav.floor(x+.5,d.at().y(),z+.5);
            if(y!=0 && nav.canProject("worker",x+.5,y,z+.5))return new Point(x,y,z);
        }
        return null;
    }

    @Override public Status work(int order,String actor,Debris d,Change target) {
        Point p=approach(d);
        return p==null?Status.BLOCKED:working.apply(order,p);
    }

    @Override public boolean remove(Debris slice) {
        if(slice.blocks().size()!=1)return false;
        Change c=slice.blocks().getFirst();
        return Battlefield.replace(level,pos(c),MapBuilder.state(c.tile()),Blocks.AIR.defaultBlockState());
    }

    @Override public boolean credit(String token,Debris.Yield materials) {
        return deposit(match.campaign.logistics(),materials);
    }

    static boolean deposit(Logistics stores,Debris.Yield materials) {
        if(!stores.open(0))return false;
        var goods=new EnumMap<Item,Integer>(Item.class);
        if(materials.timber()>0)goods.put(Item.TIMBER,materials.timber());
        if(materials.iron()>0)goods.put(Item.IRON,materials.iron());
        if(materials.stone()>0)goods.put(Item.STONE,materials.stone());
        // No external send. The ledger consumes this token in the same server-thread mutation.
        return stores.deposit(0,goods);
    }
}

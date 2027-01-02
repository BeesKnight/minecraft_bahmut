package ru.lastbahmut.client;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.Workstations;
import ru.lastbahmut.network.Link;
import ru.lastbahmut.platform.FieldUse;

import static ru.lastbahmut.client.FrontClient.*;

/** Labels and packets are built together from a single block and a single server snapshot. */
record FieldTarget(String hint,String quick,String card,long revision) {
    private static boolean sent;
    private static FieldTarget shown;

    static void hide() {shown=null;}
    static void reset() {sent=false;hide();}
    String show() {
        shown=this;
        return hint;
    }

    static void release(Minecraft mc) {
        if(mc.player==null || !mc.options.keyUse.isDown())sent=false;
    }

    static boolean use(FieldTarget target) {
        if(sent)return true;
        // An urgent medical hint or a hidden HUD must never perform an unseen purchase.
        if(target==null || target.quick.isEmpty() || !showHints || Minecraft.getInstance().options.hideGui
                || !target.equals(shown))return false;
        Link.command(target.revision,target.quick);
        sent=true;
        return true;
    }

    /** B and use-item must both select the physical gun under the crosshair. */
    record GunHit(int x,int y,int z,Blueprint.Material part) {
        Board.Gun find(List<Board.Gun> guns) {
            if(part==null || y<64 || y>65)return null;
            for(var gun:guns) {
                var plan=gun.plan();
                if(plan.kind()!=Blueprint.Kind.GUN || !plan.covers(x,z))continue;
                for(var cell:plan.cells(plan.kind().maxHealth))
                    if(cell.x()==x && cell.y()==y && cell.z()==z && cell.tile()==part)return gun;
            }
            return null;
        }
    }

    static FieldTarget aimed(Minecraft mc) {
        if(!mc.isWindowActive() || board==null || !board.member() || board.paused() || !board.phase().equals("ACTIVE")
                || mc.player==null || mc.level==null || mc.screen!=null || mc.player.isSpectator()
                || !mc.player.isAlive() || board.field().transport().aboard()
                || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType()!=HitResult.Type.BLOCK)return null;
        var pos=hit.getBlockPos();
        int x=pos.getX(), y=pos.getY(), z=pos.getZ();
        var workshop=board.field().workshop();
        var site=Workstations.at(board.profile(),x,y,z);
        var hand=mc.player.getMainHandItem();
        boolean busy=FieldUse.busy(mc.player);
        boolean shift=mc.player.isShiftKeyDown();
        String open=OPEN.getTranslatedKeyMessage().getString();
        if(site!=null) {
            var arrows=workshop.nearby().arrows();
            String card="interact card "+x+" "+y+" "+z;
            String name=site.label();
            if(arrows!=null && site.id().equals(arrows.site())) {
                if(arrows.count()>0 && !busy && !shift)
                    return new FieldTarget(useKey()+" · "+arrows.description(),arrows.command(site),card,board.revision());
                name=arrows.description();
            }
            return new FieldTarget((busy || shift?open:useKey())+" · "+name,"",busy || shift?card:"",board.revision());
        }
        var yard=board.field().yard();
        if(yard!=null && yard.aimed(x,y,z))
            return new FieldTarget(open+" · Осадный двор · западное орудие","","yard",board.revision());
        var job=workshop.nearby().at(workshop.plots(),x,y,z);
        if(job==null || shift) {
            if(hand.is(Items.IRON_SHOVEL) && !busy && y==63 && hit.getDirection()==net.minecraft.core.Direction.UP
                    && mc.player.onGround() && Math.abs(mc.player.getY()-64)<=.5) {
                var stake=workshop.stake();
                String hint=stake==null?"Отметить начало окопа":stake.hint(x,z,workshop.canPlan(),workshop.crew());
                String key=shift?useKey():mc.options.keyShift.getTranslatedKeyMessage().getString()+" + "+useKey();
                return new FieldTarget(key+" · "+hint,shift?"works mark "+x+" "+y+" "+z+" "+(stake==null?0:stake.expires()):"","",board.revision());
            }
            if(y>=61 && y<=68)for(var plot:workshop.plots())
                if(plot.ready() && !plot.garrison().isEmpty() && plot.plan().covers(x,z))
                    return new FieldTarget(plot.plan().kind().title+" · "+plot.garrison(),"","",board.revision());
            return null;
        }
        boolean suitable=hand.is(job.shovel()?Items.IRON_SHOVEL:Items.IRON_AXE);
        String action=job.allowed() && !busy && suitable && !job.joined()?
                "interact work "+x+" "+y+" "+z+" "+job.id():"";
        String hint=busy?job.status()+" · освободите руки":job.hint(useKey(),suitable);
        return new FieldTarget(hint,action,"",board.revision());
    }
}

package ru.lastbahmut.client;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.EntityHitResult;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.FieldActions;
import ru.lastbahmut.client.interactions.CartAim;
import ru.lastbahmut.client.interactions.Boarding;
import ru.lastbahmut.client.interactions.CartOffer;
import ru.lastbahmut.client.interactions.UseLatch;
import ru.lastbahmut.client.interactions.SquadFocus;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Planner;
import ru.lastbahmut.maps.Workstations;
import ru.lastbahmut.network.Link;
import ru.lastbahmut.platform.FieldUse;
import ru.lastbahmut.platform.MatchServer;

import static ru.lastbahmut.client.FrontClient.*;
import static ru.lastbahmut.client.ui.Texts.get;

/** Labels and packets are built together from a single target and a single server snapshot. */
record FieldTarget(String hint,String quick,String card,long revision,int entity,long squad) {
    private static final UseLatch<FieldTarget> latch=new UseLatch<>();
    private static boolean consumed;
    private static UUID shownBoarding;
    private static Board roster;
    private static SquadFocus focus;

    FieldTarget(String hint,String quick,String card,long revision) {
        this(hint,quick,card,revision,0,0);
    }

    static void receiveUnits(Board frame,Map<UUID,Long> fighters) {
        roster=frame;
        focus=new SquadFocus(fighters,Util.getMillis());
    }

    static void hide() {latch.hide();shownBoarding=null;}
    static void reset() {consumed=false;latch.cancel();shownBoarding=null;roster=null;focus=null;}
    String show() {
        latch.show(this,Util.getMillis());
        if(entity!=0 && Minecraft.getInstance().hitResult instanceof EntityHitResult hit
                && hit.getEntity().getId()==entity)
            shownBoarding=board.boardingOffers().get(hit.getEntity().getUUID());
        return hint;
    }

    static void release(Minecraft mc) {
        boolean down=mc.player!=null && mc.options.keyUse.isDown();
        if(latch.pending()) {
            var current=showHints && !mc.options.hideGui && !OrderWheel.showing()?aimed(mc):null;
            var picked=latch.check(current,Util.getMillis(),!down);
            if(picked!=null)Link.command(picked.revision,picked.quick);
        }
        if(!down) {
            latch.release();
            consumed=false;
        } else if(FieldUse.busy(mc.player))latch.cancel();
    }

    static boolean use(FieldTarget target) {
        if(consumed)return true;
        var mc=Minecraft.getInstance();
        // Latch even a miss. Sweeping a held use key onto a purchase must never buy it.
        boolean actionable=target!=null && (!target.quick.isEmpty() || target.entity!=0);
        boolean accepted=latch.press(actionable && showHints && !mc.options.hideGui?target:null,Util.getMillis());
        if(!actionable)return false;
        consumed=true;
        if(!accepted)return true;
        // Only continuous work begins immediately. Purchases, cargo and stakes wait for release.
        if(!target.quick.isEmpty() && !target.quick.startsWith("interact work "))return true;
        latch.cancel();
        if(target.squad>0)OrderWheel.remember(target.squad);
        else if(target.quick.isEmpty())openCart(mc);
        else Link.command(target.revision,target.quick);
        return true;
    }

    /** B and use-item must both select the physical gun under the crosshair. */
    record GunHit(int x,int y,int z,Blueprint.Material part) {
        Board.Gun find(List<Board.Gun> guns) {
            if(part==null)return null;
            for(var gun:guns) {
                var plan=gun.plan();
                if(plan.kind()!=Blueprint.Kind.GUN || !plan.covers(x,z))continue;
                for(var cell:plan.cells(plan.kind().maxHealth))
                    if(cell.x()==x && cell.y()==y && cell.z()==z && cell.tile()==part)return gun;
            }
            return null;
        }
    }

    static boolean active(Minecraft mc) {
        return mc.isWindowActive() && mc.getOverlay()==null && atFront(mc);
    }

    static boolean atFront(Minecraft mc) {
        return board!=null && board.member() && !board.paused()
                && board.phase().equals("ACTIVE") && !board.field().casualty() && !board.field().transport().aboard()
                && mc.player!=null && mc.level!=null && mc.level.dimension().equals(MatchServer.FRONT)
                && !mc.player.isSpectator() && mc.player.isAlive();
    }

    private static RideChoices.Row boardingRow(UUID id) {
        for(var option:board.field().transport().options()) {
            var offer=Boarding.find(option,board.offers(),board.campaignId(),board.revision(),board.ticks());
            if(offer.isPresent() && offer.get().id().equals(id))return new RideChoices.Row(option,offer.get());
        }
        return null;
    }

    /** A world click opens a review only. The confirmation screen sends the opaque offer. */
    static boolean boarding(Minecraft mc) {
        if(!(mc.hitResult instanceof EntityHitResult hit) || board==null)return false;
        var entity=hit.getEntity();
        var id=board.boardingOffers().get(entity.getUUID());
        if(id==null)return false;
        if(consumed)return true;
        consumed=true;
        if(!active(mc) || mc.screen!=null || FieldUse.busy(mc.player) || !showHints || mc.options.hideGui
                || !id.equals(shownBoarding) || !entity.isAlive() || entity.isInvisibleTo(mc.player)
                || !mc.player.hasLineOfSight(entity) || !mc.player.canInteractWithEntity(entity,0))return true;
        var row=boardingRow(id);
        if(row==null)return true;
        var target=aimed(mc);
        if(latch.press(target,Util.getMillis())) {
            latch.cancel();
            mc.setScreen(new RideScreen(row.option(),row.offer()));
        }
        return true;
    }

    static boolean openCart(Minecraft mc) {
        if(mc.screen!=null || !active(mc) || !CartAim.canInspect(mc,board.field().hamlet()))return false;
        var aim=CartAim.find(mc,board.field().hamlet());
        mc.setScreen(new HamletPanel.Manifest(aim==null?null:aim.cargo()));
        return true;
    }

    static String cartHint() {
        var mc=Minecraft.getInstance();
        if(!atFront(mc) || !CartAim.canInspect(mc,board.field().hamlet()))return null;
        var offer=new CartOffer(board.revision(),board.field().hamlet());
        return get("use.cart.near",FieldBindings.keyName(OPEN),offer.free());
    }

    private static FieldTarget cartTarget(CartAim hit,boolean busy,String open) {
        var cart=board.field().hamlet();
        var offer=new CartOffer(board.revision(),cart);
        var cargo=hit.cargo();
        if(cargo==null || !cargo.in(cart.waiting()))
            return new FieldTarget(get("use.cart.near",busy?open:useKey(),offer.free()),"","",board.revision(),hit.entity(),0);
        if(busy)return new FieldTarget(get("use.cart.inspect",open,HamletPanel.label(cargo),offer.free()),
                "","",board.revision(),hit.entity(),0);
        var action=offer.action(cargo);
        String cmd=offer.toggle(cargo);
        String hint=cmd.isEmpty()?get("use.cart.near",open,offer.free()):
                get("use.cart.aim",useKey(),HamletPanel.action(action),HamletPanel.label(cargo),offer.free());
        return new FieldTarget(hint,cmd,"",board.revision(),hit.entity(),0);
    }

    private static String arrows(FieldActions.Arrows offer) {
        if(offer.count()==0)return get("use.arrows.empty",offer.depot());
        return offer.missing()>0?get("use.arrows.short",offer.count(),offer.missing()):get("use.arrows",offer.count());
    }

    private static FieldTarget stake(Minecraft mc,Board.Workshop workshop,int x,int y,int z,boolean shift) {
        var stake=workshop.stake();
        String hint=get("use.stake.start");
        boolean allowed=true;
        if(stake!=null) {
            int dx=Math.abs(x-stake.x()),dz=Math.abs(z-stake.z());
            if(stake.expires()<=board.ticks())return null;
            if(dx+dz==0)hint=get("use.stake.quick");
            else if(dx!=0 && dz!=0 || Math.max(dx,dz)>=Planner.MAX) {
                hint=get("use.stake.line",Planner.MAX);
                allowed=false;
            } else if(!workshop.canPlan() || workshop.crew()==0) {
                hint=get(workshop.canPlan()?"use.stake.crew":"use.stake.command");
                allowed=false;
            } else hint=get("use.stake.build",dx+dz+1);
        }
        String key=shift?useKey():FieldBindings.keyName(mc.options.keyShift)+" + "+useKey();
        String command=shift && allowed?"works mark "+x+" "+y+" "+z+" "+(stake==null?0:stake.expires()):"";
        return new FieldTarget(allowed?key+" · "+hint:hint,command,"",board.revision());
    }

    static FieldTarget aimed(Minecraft mc) {
        if(mc.screen!=null || !active(mc))return null;
        boolean busy=FieldUse.busy(mc.player);
        boolean shift=mc.player.isShiftKeyDown();
        String open=FieldBindings.keyName(OPEN);
        if(mc.hitResult instanceof EntityHitResult hit) {
            var entity=hit.getEntity();
            var id=board.boardingOffers().get(entity.getUUID());
            if(id!=null && entity.isAlive() && !entity.isInvisibleTo(mc.player) && mc.player.hasLineOfSight(entity)) {
                var row=boardingRow(id);
                if(row==null)return null;
                String hint=busy?get("use.ride.hands",FieldBindings.keyName(ROAD)):
                        get("use.ride.review",useKey(),row.option().title());
                return new FieldTarget(hint,"","",board.revision(),entity.getId(),0);
            }
        }
        var cart=CartAim.find(mc,board.field().hamlet());
        if(cart!=null)return cartTarget(cart,busy,open);
        if(!busy && roster==board && focus!=null && mc.hitResult instanceof EntityHitResult aim) {
            var entity=aim.getEntity();
            if(!entity.isAlive() || entity.isInvisibleTo(mc.player) || !mc.player.hasLineOfSight(entity))return null;
            long squad=focus.resolve(entity.getUUID(),board.squads(),board.field().commands(),Util.getMillis());
            if(squad<=0)return null;
            var plan=board.field().commands().get(squad);
            boolean selected=OrderWheel.selected()==squad;
            String hint=get(selected?"use.squad.order":"use.squad.select",
                    selected?FieldBindings.keyName(WHEEL):useKey(),squad,plan.present(),plan.initial());
            return new FieldTarget(hint,"","",board.revision(),entity.getId(),squad);
        }
        if(!(mc.hitResult instanceof BlockHitResult hit) || hit.getType()!=HitResult.Type.BLOCK)return null;
        var pos=hit.getBlockPos();
        if(!mc.player.canInteractWithBlock(pos,0) || !mc.level.hasChunkAt(pos))return null;
        var block=mc.level.getBlockState(pos).getBlock();
        if(block instanceof DoorBlock || block instanceof FenceGateBlock)return null;
        int x=pos.getX(), y=pos.getY(), z=pos.getZ();
        var workshop=board.field().workshop();
        var site=Workstations.at(board.profile(),x,y,z);
        var hand=mc.player.getMainHandItem();
        if(site!=null) {
            var arrows=workshop.nearby().arrows();
            String card="interact card "+x+" "+y+" "+z;
            String name=get("use.site."+site.id().toLowerCase(Locale.ROOT));
            if(arrows!=null && site.id().equals(arrows.site())) {
                if(arrows.count()>0 && !busy && !shift)
                    return new FieldTarget(useKey()+" · "+arrows(arrows),arrows.command(site),card,board.revision());
                name=arrows(arrows);
            }
            return new FieldTarget((busy || shift?open:useKey())+" · "+name,"",card,board.revision());
        }
        var yard=board.field().yard();
        if(yard!=null && yard.aimed(x,y,z))
            return new FieldTarget(open+" · "+get("use.yard"),"","yard",board.revision());
        var job=workshop.nearby().at(workshop.plots(),x,y,z);
        if(job==null || shift) {
            if(FieldUse.supportsStake(mc.player,hit))return stake(mc,workshop,x,y,z,shift);
            for(var plot:workshop.plots()) {
                var plan=plot.plan();
                if(!plot.ready() || plot.garrison().isEmpty() || !plan.covers(x,z))continue;
                for(var cell:plan.cells(plot.health()))
                    if(cell.x()==x && cell.y()==y && cell.z()==z && cell.tile()!=Blueprint.Material.EMPTY)
                        return new FieldTarget(get("use.garrison",plot.garrison()),"","",board.revision());
            }
            return null;
        }
        boolean suitable=hand.is(job.shovel()?Items.IRON_SHOVEL:Items.IRON_AXE);
        String action=job.allowed() && !busy && suitable && !job.joined()?
                "interact work "+x+" "+y+" "+z+" "+job.id():"";
        String hint=busy?get("use.work.hands"):!job.allowed()?get("use.work.engineer"):
                !suitable?get(job.shovel()?"use.work.shovel":"use.work.axe"):
                        get(job.joined()?"use.work.hold":"use.work.join",useKey());
        return new FieldTarget(hint+" · "+job.status(),action,"",board.revision());
    }
}

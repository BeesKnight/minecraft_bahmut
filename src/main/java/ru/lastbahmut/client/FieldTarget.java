package ru.lastbahmut.client;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AbstractBannerBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.EntityHitResult;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.FieldActions;
import ru.lastbahmut.api.FieldExchange.Reply;
import ru.lastbahmut.client.desk.DeskPage;
import ru.lastbahmut.client.interactions.FieldRequest;
import ru.lastbahmut.client.uniform.FieldIcon;
import ru.lastbahmut.client.interactions.CartAim;
import ru.lastbahmut.client.interactions.Boarding;
import ru.lastbahmut.client.interactions.CartOffer;
import ru.lastbahmut.client.interactions.UseLatch;
import ru.lastbahmut.client.interactions.SquadFocus;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Planner;
import ru.lastbahmut.maps.Workstations;
import ru.lastbahmut.network.Link;
import ru.lastbahmut.platform.FieldBlocks;
import ru.lastbahmut.platform.FieldUse;
import ru.lastbahmut.platform.MatchServer;
import ru.lastbahmut.platform.map.MapBuilder;

import static ru.lastbahmut.client.FrontClient.*;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.ui.Texts.get;

/** Labels and packets are built together from a single target and a single server snapshot. */
record FieldTarget(String hint,String quick,String card,long revision,int entity,long squad,Board.Mark object) {
    private static final UseLatch<FieldTarget> latch=new UseLatch<>();
    private static boolean consumed;
    private static UUID shownBoarding;
    private static Board roster;
    private static SquadFocus focus;

    FieldTarget(String hint,String quick,String card,long revision) {
        this(hint,quick,card,revision,0,0);
    }

    FieldTarget(String hint,String quick,String card,long revision,int entity,long squad) {
        this(hint,quick,card,revision,entity,squad,null);
    }

    /** Inspection never submits a command, selects a voice channel or posts to chat. */
    static boolean openObject(Minecraft mc,FieldTarget target) {
        if(target==null || target.object==null && target.squad<=0)return false;
        if(mc.screen!=null || !active(mc) || board.field().stalled() || board.revision()!=target.revision
                || !target.equals(aimed(mc)))return true;
        var screen=new OperationsScreen();
        if(target.squad>0) {
            if(!screen.panel.selectionAllowed() || !board.squads().contains(target.squad))return true;
            screen.panel.pick(target.squad);
        } else if(target.object.kind().equals("radio")) {
            int page=screen.tabs().indexOf(DeskPage.RADIO);
            if(page<0)return true;
            screen.select(page);
        } else screen.focusObject=target.object;
        mc.setScreen(screen);
        return true;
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
        return deployed(mc) && !board.field().transport().aboard();
    }

    static boolean deployed(Minecraft mc) {
        return board!=null && board.member() && !board.paused()
                && board.phase().equals("ACTIVE") && !board.field().casualty()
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

    static boolean openAid(Minecraft mc) {
        if(mc.screen!=null || !active(mc) || mc.player.isShiftKeyDown())return false;
        var care=board.field().care();
        if(care.aidHint().isBlank() && care.carryHint().isBlank())return false;
        mc.setScreen(new AidSheet());
        return true;
    }

    /** B at a casualty. The two rows can refer to different people. Never infer a name from a hint. */
    static final class AidSheet extends Screen {
        private static final int W=224,H=195;
        private final String campaign=board.campaignId();
        private final FieldAlerts.Offer[] rows=new FieldAlerts.Offer[2];
        private FieldRequest pending;
        private int x,y,focus=-1,held=-1;
        private float scale;
        private long drawnAt,nextPress,until;
        private boolean receipt,route;
        private String notice="";

        AidSheet() {super(Component.translatable("lastbahmut.03.use.aid.title"));}
        @Override public boolean isPauseScreen() {return false;}
        @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
        @Override protected void init() {
            scale=(float)Math.min(1.15,Math.min((width/2.-10)/W,(height-8.)/H));
            x=width-Math.round(W*scale)-5;
            y=Math.round((height-H*scale)/2);
            cancelInput();
        }

        void cancelInput() {
            focus=-1;
            rows[0]=rows[1]=null;
            route=false;
            nextPress=Util.getMillis()+220;
        }

        void reply(Reply reply) {
            receipt=pending!=null && pending.accepts(reply);
            if(!receipt)return;
            pending=null;
            cancelInput();
            nextPress=Util.getMillis()+500;
        }

        void feedback(String message) {
            if(receipt)show(message);
            receipt=false;
        }

        private void show(String message) {
            notice=message;
            until=Util.getMillis()+2400;
        }

        private boolean available() {
            return FieldTarget.atFront(minecraft) && board.campaignId().equals(campaign);
        }
        @Override public void tick() {if(!available())onClose();}

        private static boolean medical() {
            var trips=board.field().transport();
            return trips.available() && !trips.aboard()
                    && trips.options().stream().anyMatch(o->o.action().startsWith("ride aid "));
        }

        private static FieldAlerts.Offer offer(int i) {
            return FieldAlerts.Offer.care(i==0?FieldAlerts.Key.AID:FieldAlerts.Key.CARRY,
                    board.field().care(),board.revision());
        }

        private static KeyMapping binding(int i) {return i==0?AID:i==1?CARRY:i==2?ROAD:OPEN;}
        private boolean enabled(int i) {
            if(pending!=null || i<0)return false;
            if(i>=2)return i==3 || route;
            return rows[i]!=null && rows[i].present() && !rows[i].command().isEmpty();
        }

        private void choose(int i) {
            long now=Util.getMillis();
            if(!enabled(i) || now<nextPress || now-drawnAt>300 || !available() || !FieldTarget.active(minecraft))return;
            if(i==3) {
                var screen=new OperationsScreen();
                int page=screen.tabs().indexOf(DeskPage.CARE);
                if(page<0)return;
                screen.select(page);
                minecraft.setScreen(screen);
                return;
            }
            if(i==2) {
                if(medical())minecraft.setScreen(new RideScreen());
                return;
            }
            if(minecraft.player.isUsingItem()) {show(get("use.work.hands"));return;}
            if(!rows[i].equals(offer(i))) {
                cancelInput();
                show(get("use.aid.changed"));
                return;
            }
            pending=FieldRequest.send(campaign,rows[i].revision(),rows[i].command());
            focus=-1;
        }

        @Override public boolean keyPressed(int key,int scan,int mods) {
            if(key==GLFW.GLFW_KEY_ESCAPE) {onClose();return true;}
            if(!available() || !FieldTarget.active(minecraft))return true;
            if(key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_DOWN || key==GLFW.GLFW_KEY_TAB) {
                int step=key==GLFW.GLFW_KEY_UP || hasShiftDown()?-1:1;
                if(focus<0 && step<0)focus=0;
                for(int n=0;n<4;n++) {
                    focus=Math.floorMod(focus+step,4);
                    if(enabled(focus))break;
                }
                return true;
            }
            if(held!=-1)return true;
            if(key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER) {
                held=key;
                choose(focus);
            } else for(int i=0;i<4;i++)if(binding(i).matches(key,scan)) {
                held=key;
                if(!FieldBindings.blocked(binding(i)))choose(i);
                break;
            }
            return true;
        }

        @Override public boolean keyReleased(int key,int scan,int mods) {
            if(key==held)held=-1;
            return true;
        }

        private int row(double mx,double my) {
            double u=(mx-x)/scale,v=(my-y)/scale;
            for(int i=0;i<2;i++)if(hit(u,v,6,23+i*50,W-12,47))return i;
            if(route && hit(u,v,6,124,W-12,20))return 2;
            if(hit(u,v,W/2,172,W/2-5,19))return 3;
            if(hit(u,v,5,172,W/2-5,19))return 4;
            return -1;
        }
        @Override public boolean mouseClicked(double mx,double my,int button) {
            int i=row(mx,my);
            if(button==1 || button==0 && i==4)onClose();
            else if(button==0)choose(i);
            return true;
        }

        private static String label(int i,String cmd) {
            String key=cmd.startsWith("aid bandage ")?"bandage":cmd.startsWith("aid revive ")?"revive":
                    cmd.startsWith("carry drop ")?"drop":cmd.startsWith("carry join ")?"join":
                    cmd.startsWith("carry lift ")?"lift":i==0?"treatment":"stretcher";
            return FieldBindings.keyName(binding(i))+" · "+get("use.aid."+key);
        }

        private static void lines(GuiGraphics g,String value,int top,int limit,int color) {
            var lines=FONT.split(Component.literal(value),W-24);
            for(int i=0;i<Math.min(lines.size(),limit);i++)
                g.drawString(FONT,lines.get(i),12,top+i*10,color,false);
        }

        @Override public void render(GuiGraphics g,int mx,int my,float delta) {
            if(!available())return;
            drawnAt=Util.getMillis();
            route=medical();
            int hover=row(mx,my);
            g.pose().pushPose();
            g.pose().translate(x,y,0);
            g.pose().scale(scale,scale,1);
            box(g,0,0,W,H,0xf018241c);
            box(g,0,0,2,H,BRASS);
            FieldIcon.MEDIC.draw(g,8,6);
            bold(g,get("use.aid.title"),25,8,PAPER);
            for(int i=0;i<2;i++) {
                var current=offer(i);
                if(focus==i && rows[i]!=null && !current.command().equals(rows[i].command()))focus=-1;
                rows[i]=current;
                int top=23+i*50;
                boolean ready=enabled(i);
                panel(g,6,top,W-12,47,ready && hover==i?HOVER:PANEL,ready && focus==i?GOLD:LINE);
                (i==0?FieldIcon.BANDAGE:FieldIcon.STRETCHER).draw(g,10,top+2);
                text(g,fit(label(i,current.command()),W-38),26,top+4,ready?GOLD:SOFT);
                lines(g,current.present()?current.hint():get(i==0?"use.aid.no_patient":"use.aid.no_lift"),
                        top+16,3,ready?PAPER:SOFT);
            }
            if(route)action(g,6,124,W-12,FieldBindings.keyName(ROAD)+" · "+get("use.ride.medical"),
                    enabled(2)?CommandPanel.PRIMARY:CommandPanel.LOCKED,hover==2 || focus==2);
            else lines(g,get(rows[1].command().startsWith("carry drop ")?"use.aid.ward":"use.aid.close"),126,2,SEA);
            if(pending!=null)lines(g,get("use.cart.pending"),149,2,GOLD);
            else if(drawnAt<until)lines(g,notice,149,2,GOLD);
            else if(!rows[0].present() && !rows[1].present())lines(g,get("use.aid.changed"),149,2,GOLD);
            text(g,get("use.cart.close"),9,177,hover==4?GOLD:PAPER);
            end(g,fit(get("use.cart.hq",FieldBindings.keyName(OPEN)),W/2-10),W-8,177,hover==3 || focus==3?GOLD:SOFT);
            g.pose().popPose();
        }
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
            if(id!=null && entity.isAlive() && !entity.isInvisibleTo(mc.player) && mc.player.hasLineOfSight(entity)
                    && mc.player.canInteractWithEntity(entity,0)) {
                var row=boardingRow(id);
                if(row==null)return null;
                String hint=busy?get("use.ride.hands",FieldBindings.keyName(ROAD)):
                        get("use.ride.review",useKey(),row.option().title());
                return new FieldTarget(hint,"","",board.revision(),entity.getId(),0);
            }
        }
        var cart=CartAim.find(mc,board.field().hamlet());
        if(cart!=null)return cartTarget(cart,busy,open);
        if(roster==board && focus!=null && mc.hitResult instanceof EntityHitResult aim) {
            var entity=aim.getEntity();
            if(!entity.isAlive() || entity.isInvisibleTo(mc.player) || !mc.player.hasLineOfSight(entity)
                    || !mc.player.canInteractWithEntity(entity,0))return null;
            long squad=focus.resolve(entity.getUUID(),board.squads(),board.field().commands(),Util.getMillis());
            if(squad<=0)return null;
            var plan=board.field().commands().get(squad);
            boolean selected=OrderWheel.selected()==squad;
            String hint=get(selected?"use.squad.order":"use.squad.select",
                    selected?FieldBindings.keyName(WHEEL):busy?open:useKey(),squad,plan.present(),plan.initial());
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
        if(site!=null && block==MapBuilder.state(site.tile()).getBlock()) {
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
        if(block instanceof AbstractBannerBlock || block==net.minecraft.world.level.block.Blocks.LODESTONE) {
            String kind=block instanceof AbstractBannerBlock?"flag":"magnet";
            for(var mark:board.marks())if(mark.x()==x && mark.z()==z && mark.kind().equals(kind))
                return new FieldTarget(open+" · "+SoloHud.markLabel(mark),"","",board.revision(),0,0,mark);
        }
        var job=workshop.nearby().at(workshop.plots(),x,y,z);
        if(job==null || shift) {
            for(var plot:workshop.plots()) {
                var plan=plot.plan();
                if(!plot.ready() || !plan.covers(x,z) || plan.kind()==Blueprint.Kind.GUN)continue;
                for(var cell:plan.cells(plot.health())) {
                    if(cell.x()!=x || cell.y()!=y || cell.z()!=z || cell.tile()==Blueprint.Material.EMPTY
                            || FieldBlocks.state(cell).getBlock()!=block)continue;
                    boolean radio=cell.tile()==Blueprint.Material.RADIO;
                    String title=radio?get("use.radio",RadioKey.channelName(board.radio())):
                            Component.translatable(plan.titleKey()).getString();
                    String details=radio || plot.garrison().isBlank()?title:get("use.garrison",plot.garrison());
                    var mark=new Board.Mark(x,z,title,GOLD,radio?"radio":"position");
                    return new FieldTarget(open+" · "+details,"","",board.revision(),0,0,mark);
                }
            }
            if(!board.profile().equals("mill") && FieldUse.supportsStake(mc.player,hit)) {
                var map=Chart.get(board.profile()).map;
                if(x>=2 && z>=2 && x<map.width()-2 && z<map.length()-2 && y+1==map.feet(x,z)
                        && Math.abs(mc.player.getY()-map.feet(mc.player.getBlockX(),mc.player.getBlockZ()))<=.5)
                    return stake(mc,workshop,x,y,z,shift);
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

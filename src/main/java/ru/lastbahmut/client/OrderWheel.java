package ru.lastbahmut.client;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.cartography.MapSurvey;
import ru.lastbahmut.client.orders.FormationSketch;
import ru.lastbahmut.client.orders.CoverSketch;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.client.orders.WheelLayout;
import ru.lastbahmut.client.uniform.FieldIcon;
import ru.lastbahmut.core.Playtest;
import ru.lastbahmut.military.CommandPlan;
import ru.lastbahmut.network.Link;
import ru.lastbahmut.platform.MatchServer;

import java.util.List;
import java.util.Locale;

import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;
import ru.lastbahmut.client.orders.OrderCatalog;
import ru.lastbahmut.client.orders.OrderProgress;
import static ru.lastbahmut.client.orders.WheelLayout.*;
import static ru.lastbahmut.client.ui.Texts.get;

/** Only releases the pointer. No Screen, pause or release of the player's movement keys. */
final class OrderWheel {
    record Order(String name,String icon) {
        String label() {
            if(name.equals("shelter") || name.equals("gather"))
                return Component.translatable("lastbahmut.04.order."+name+"Action").getString();
            return get("orders."+name);
        }
        String shortLabel() {
            return switch(name) {
                case "hold","retreat","gather","shelter" -> get("orders.short."+name);
                default -> label();
            };
        }
    }
    private static Order order(String name) {
        String icon=switch(name) {
            case "follow" -> "friend";
            case "hold" -> "base";
            case "assault" -> "squad";
            case "retreat" -> "pin";
            case "cover" -> "flag";
            case "patrol" -> "intel";
            case "shelter" -> "shelter";
            case "gather" -> "gather";
            default -> throw new IllegalArgumentException(name);
        };
        return new Order(name,icon);
    }

    static final List<Order> ORDERS=OrderCatalog.CURRENT.desk().stream().map(OrderWheel::order).toList();
    private static final List<Order> RING=OrderCatalog.CURRENT.ring().stream().map(OrderWheel::order).toList();
    private static final WheelLayout.Ring geometry=new WheelLayout.Ring(RING.size());
    static String label(String action) {
        for(var order:ORDERS)if(order.name.equals(action))return order.label();
        return get("orders.unknown");
    }
    static final OrderProgress progress=new OrderProgress();
    private static final QuickOrders.Memory memory=new QuickOrders.Memory();
    static boolean toggleOnly;
    private static boolean resumePointer;
    private static OrderWheel active;
    private final ClientLevel level;
    private final boolean leader;
    private final String kit;
    private final QuickOrders input;
    private final java.util.Map<Long,Long> squadRevisions;
    private final BlockPos block;
    private final BlockState support;
    private final Cover cover;
    private CoverSketch sketch;
    private final int feet;
    private final int boundary;
    private Board checked;
    private final Playtest.Participant participant;
    private final long opened;
    private int keyboard=-1;
    private Pointer lastMouse;
    private boolean confirmVisible;

    private static void close(boolean submitted) {
        if(active==null)return;
        FrontClient.discardActions();
        if(active.participant!=null)Playtest.log(Playtest.wheel(active.participant,active.opened,
                active.input.chosen(),submitted,Util.getMillis()-active.input.pressed));
        active.input.cancel();
        active=null;
    }

    private OrderWheel(Minecraft mc,BlockHitResult hit) {
        level=mc.level;
        participant=Playtest.ENABLED?new Playtest.Participant(board.field().number(),board.kit(),board.profile()):null;
        opened=board.ticks();
        leader=board.leader();
        kit=board.kit();
        block=hit==null?null:hit.getBlockPos().immutable();
        support=block==null?null:level.getBlockState(block);
        var target=block==null?null:new QuickOrders.Target(block.getX(),
                (int)Math.floor(hit.getLocation().y),block.getZ());
        feet=feetAt(target);
        cover=coverAt(target,feet);
        boundary=preparationBoundary();
        var waiting=new java.util.HashSet<Long>();
        for(long id:board.squads())if(waitingForLeader(id))waiting.add(id);
        squadRevisions=board.squadRevisions();
        input=new QuickOrders(memory,board.campaignId(),board.revision(),board.squads(),
                board.field().commands(),target,Util.getMillis(),waiting,boundary);
        if(toggleOnly)input.lock();
    }

    private static int preparationBoundary() {
        return board.field().workshop().preparation()?Grid.depth(board.length()):-1;
    }

    private static boolean waitingForLeader(long id) {
        var order=board.squadOrders().get(id);
        return order!=null && "lastbahmut.04.order.leader".equals(order.status().reasonKey());
    }

    private static int feetAt(QuickOrders.Target target) {
        if(target==null)return 0;
        var survey=MapSurvey.forMap(board.campaignId(),board.profile());
        var column=survey==null?null:survey.column(target.x(),target.z());
        return column==null?0:column.feet();
    }

    /** Nearby known works are landmarks, never a promise of free posts. */
    private record Cover(String key,int x,int z) {}
    private static Cover coverAt(QuickOrders.Target target,int feet) {
        if(target==null)return null;
        int layer=feet==0?target.y():feet;
        Cover best=null;
        int distance=Integer.MAX_VALUE;
        for(var plot:board.field().workshop().plots()) {
            if(!plot.ready() || plot.health()<=0)continue;
            var plan=plot.plan();
            switch(plan.kind()) {
                case FORT,BUNKER,DITCH,TRENCH,WALL,ROOF -> {}
                default -> {continue;}
            }
            int x=Math.clamp(target.x(),plan.minX(),plan.maxX());
            int z=Math.clamp(target.z(),plan.minZ(),plan.maxZ());
            int dx=x-target.x(),dz=z-target.z();
            if(Math.abs(dx)>6 || Math.abs(dz)>6 || dx*dx+dz*dz>=distance)continue;
            int grade=plan.terraced()?plan.feet():plan.feet(x,z);
            if(layer<grade-(plan.kind().cut()?2:0) || layer>grade+1)continue;
            best=new Cover(plan.titleKey(),x,z);
            distance=dx*dx+dz*dz;
        }
        return best;
    }

    private boolean unchanged() {
        if(checked==board)return true;
        if(board.leader()!=leader || !board.kit().equals(kit) || preparationBoundary()!=boundary
                || !squadRevisions.equals(board.squadRevisions())
                || !input.valid(board.campaignId(),board.revision(),board.squads(),board.field().commands()))return false;
        for(long id:board.squads())if(waitingForLeader(id)!=input.waitingForLeader(id))return false;
        if(!java.util.Objects.equals(cover,coverAt(input.target,feet)))return false;
        sketch=null;
        checked=board;
        return true;
    }

    private static boolean available(Minecraft mc) {
        return mc.screen==null && mc.getOverlay()==null && mc.isWindowActive() && !mc.options.hideGui
                && mc.level!=null && mc.level.dimension().equals(MatchServer.FRONT)
                && mc.player!=null && mc.player.isAlive() && !mc.player.isSpectator() && !mc.player.isUsingItem()
                && board!=null && board.member() && !board.paused() && board.phase().equals("ACTIVE")
                && !board.field().casualty() && !board.field().stalled()
                && !FrontClient.arriving() && !board.squads().isEmpty();
    }
    static void open(Minecraft mc) {
        if(active!=null) {cancel(mc);return;}
        if(mc.screen!=null || mc.player==null || board==null || !board.member()
                || FrontClient.arriving() || FieldBindings.blocked(FrontClient.WHEEL))return;
        if(!available(mc)) {
            if(board.squads().isEmpty() && mc.isWindowActive() && !mc.options.hideGui)
                mc.player.displayClientMessage(Component.literal(get("orders.empty")),true);
            return;
        }
        BlockHitResult target=null;
        if(mc.player.pick(96,1,false) instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK) {
            var p=hit.getBlockPos();
            if(p.getX()>=0 && p.getX()<board.width() && p.getZ()>=0 && p.getZ()<board.length()
                    && mc.level.hasChunkAt(p))target=hit;
        }
        FrontClient.discardActions();
        active=new OrderWheel(mc,target);
        resumePointer=false;
        mc.mouseHandler.releaseMouse();
        var window=mc.getWindow();
        var layout=WheelLayout.fit(window.getGuiScaledWidth(),window.getGuiScaledHeight(),FrontClient.textScale);
        if(layout.y()<window.getGuiScaledHeight()*.5f) {
            // On short screens the hub sits just above the crosshair. Give each direction equal travel.
            GLFW.glfwSetCursorPos(window.getWindow(),window.getScreenWidth()*.5,
                    layout.y()*window.getScreenHeight()/window.getGuiScaledHeight());
        }
    }
    static boolean showing() { return active!=null; }
    static void remember(long id) {
        memory.current(board.campaignId(),board.squads());
        if(board.squads().contains(id))memory.choose(id);
    }
    static long selected() {return memory.current(board.campaignId(),board.squads());}

    static void check(Minecraft mc) {
        if(resumePointer)grab(mc);
        if(board!=null)selected();
        if(active==null)return;
        if(!available(mc) || mc.level!=active.level)cancel(mc);
        else if(!active.unchanged() || active.block!=null && (!mc.level.hasChunkAt(active.block)
                || mc.level.getBlockState(active.block)!=active.support || active.feet!=feetAt(active.input.target))) {
            cancel(mc);
            Link.notice.accept(get("orders.changed"));
        }
    }

    static void reset() {
        progress.clear();
        close(false);
        resumePointer=false;
        memory.current("",List.of());
    }

    static void screen(ScreenEvent.Opening event) {
        if(FrontClient.arriving() && FrontClient.fieldScreen(event.getNewScreen())) {
            event.setCanceled(true);
            return;
        }
        resumePointer=false;
        if(active==null)return;
        var mc=Minecraft.getInstance();
        close(false);
        if(event.getNewScreen() instanceof PauseScreen && mc.isWindowActive()) {
            // Esc closes only the wheel. Resume after Minecraft.pauseGame has paused local sounds.
            event.setCanceled(true);
            mc.tell(()->grab(mc));
        }
    }
    private static void grab(Minecraft mc) {
        resumePointer=false;
        if(mc.screen!=null || mc.player==null || !mc.player.isAlive() || mc.level==null
                || mc.mouseHandler.isMouseGrabbed() || active!=null)return;
        if(!mc.isWindowActive() || mc.getOverlay()!=null) {resumePointer=true;return;}
        mc.mouseHandler.handleAccumulatedMovement();
        mc.mouseHandler.grabMouse();
    }
    static void cancel(Minecraft mc) {
        if(active==null)return;
        close(false);
        grab(mc);
    }

    static void key(InputEvent.Key event) {
        var mc=Minecraft.getInstance();
        int key=event.getKey(),scan=event.getScanCode(),action=event.getAction();
        if(FrontClient.arriving()) {
            if(FrontClient.WHEEL.matches(key,scan))FrontClient.WHEEL.consumeClick();
            cancel(mc);
            return;
        }
        if(FrontClient.WHEEL.matches(key,scan)) {
            boolean pressed=FrontClient.WHEEL.consumeClick();
            if(action==GLFW.GLFW_PRESS && pressed)open(mc);
            if(action==GLFW.GLFW_RELEASE)release(mc);
            return;
        }
        if(active==null || action==GLFW.GLFW_RELEASE)return;
        check(mc);
        if(active==null)return;
        if(key>='0' && key<='9') {
            for(var slot:mc.options.keyHotbarSlots)if(slot.matches(key,scan))slot.consumeClick();
            if(action==GLFW.GLFW_PRESS)active.choose(key<='5'?key-'0':-1);
            return;
        }
        if(action!=GLFW.GLFW_PRESS)return;
        var wheel=active;
        switch(key) {
            case GLFW.GLFW_KEY_UP,GLFW.GLFW_KEY_DOWN -> wheel.cycle(key==GLFW.GLFW_KEY_UP?-1:1);
            case GLFW.GLFW_KEY_LEFT,GLFW.GLFW_KEY_RIGHT -> {
                wheel.confirmVisible=false;
                wheel.input.browse();
                wheel.lastMouse=pointer(mc);
                int start=wheel.keyboard>=0?wheel.keyboard:geometry.part(wheel.lastMouse.x,wheel.lastMouse.y);
                wheel.keyboard=geometry.next(start,key==GLFW.GLFW_KEY_LEFT);
            }
            case GLFW.GLFW_KEY_ENTER,GLFW.GLFW_KEY_KP_ENTER -> {
                if(wheel.keyboard<0 || !pointer(mc).equals(wheel.lastMouse))return;
                if(wheel.confirmVisible && !wheel.input.pending().isEmpty())wheel.finish(mc,wheel.input.confirm());
                else wheel.pick(mc,wheel.keyboard);
            }
        }
    }
    static void button(InputEvent.MouseButton.Pre event) {
        var mc=Minecraft.getInstance();
        int button=event.getButton();
        if(FrontClient.arriving()) {
            cancel(mc);
            return;
        }
        if(FrontClient.WHEEL.matchesMouse(button) && mc.screen==null && board!=null && board.member()) {
            if(FieldBindings.blocked(FrontClient.WHEEL))return;
            event.setCanceled(true);
            if(event.getAction()==GLFW.GLFW_PRESS)open(mc);
            else release(mc);
            return;
        }
        // Never swallow releases for actions which began before the wheel was opened.
        if(active==null || event.getAction()!=GLFW.GLFW_PRESS)return;
        event.setCanceled(true);
        var pointer=pointer(mc);
        click(mc,button,pointer.x,pointer.y);
    }
    static void scroll(InputEvent.MouseScrollingEvent event) {
        if(active==null)return;
        event.setCanceled(true);
        check(Minecraft.getInstance());
        if(active!=null)active.cycle(-(int)Math.signum(event.getScrollDeltaY()));
    }

    private void choose(int index) {
        confirmVisible=false;
        input.lock();
        input.choose(index);
    }
    private void cycle(int step) {
        if(step==0)return;
        confirmVisible=false;
        input.lock();
        input.cycle(step);
    }

    private record Pointer(double x,double y) {}
    private static Pointer pointer(Minecraft mc) {
        var w=mc.getWindow();
        int width=w.getGuiScaledWidth(),height=w.getGuiScaledHeight();
        var layout=WheelLayout.fit(width,height,FrontClient.textScale);
        return new Pointer(layout.localX(mc.mouseHandler.xpos()/w.getScreenWidth()*width),
                layout.localY(mc.mouseHandler.ypos()/w.getScreenHeight()*height));
    }
    private static String action(int part) {return part>=0?RING.get(part).name:"";}
    private static void release(Minecraft mc) {
        check(mc);
        if(active==null || active.input.fixed())return;
        var p=pointer(mc);
        var wheel=active;
        wheel.finish(mc,wheel.input.release(Util.getMillis(),action(geometry.part(p.x,p.y))));
    }
    static void click(Minecraft mc,int button,double x,double y) {
        check(mc);
        if(active==null)return;
        if(button==GLFW.GLFW_MOUSE_BUTTON_RIGHT) {cancel(mc);return;}
        if(button!=GLFW.GLFW_MOUSE_BUTTON_LEFT)return;
        var wheel=active;
        wheel.keyboard=-1;
        int index=WheelLayout.recipient(x,y,wheel.input.count());
        if(index>=0) {
            wheel.choose(index);
            return;
        }
        if(wheel.confirmVisible && !wheel.input.pending().isEmpty() && WheelLayout.button(x,y,CONFIRM_Y))
            wheel.finish(mc,wheel.input.confirm());
        else wheel.pick(mc,geometry.part(x,y));
    }
    private void pick(Minecraft mc,int sector) {
        confirmVisible=false;
        finish(mc,input.click(action(sector)));
    }
    private void finish(Minecraft mc,String command) {
        if(!input.closed())return;
        if(command.isBlank()) {
            cancel(mc);
            return;
        }
        long revision=input.revision;
        close(true);
        grab(mc);
        Link.command(revision,command);
    }

    static void render(GuiGraphics g) {
        var mc=Minecraft.getInstance();
        check(mc);
        if(active!=null)active.paint(g,pointer(mc));
    }
    private void paint(GuiGraphics g,Pointer pointer) {
        if(!pointer.equals(lastMouse))keyboard=-1;
        int hover=keyboard>=0?keyboard:geometry.part(pointer.x,pointer.y);
        int chosen=input.pending().isEmpty()?hover:OrderCatalog.CURRENT.ring().indexOf(input.pending());
        var layout=WheelLayout.fit(g.guiWidth(),g.guiHeight(),FrontClient.textScale);
        g.drawManaged(()->{
            g.pose().pushPose();
            g.pose().translate(layout.x(),layout.y(),0);
            g.pose().scale(layout.scale(),layout.scale(),1);
            for(var run:geometry.shape()) {
                int ink=switch(run.part()) {
                    case RIM -> BRASS;
                    case GAP -> DEEP;
                    default -> run.part()==chosen?GOLD:run.part()==hover?HOVER:
                            run.part()%2==0?0xee202c25:0xee303e34;
                };
                box(g,run.x(),run.y(),run.width(),1,ink);
            }
            for(int i=0;i<RING.size();i++) {
                int x=geometry.labelX(i),y=geometry.labelY(i);
                Order order=RING.get(i);
                boolean blocked=input.blocked(order.name)!=QuickOrders.Denial.NONE;
                icon(g,blocked?"close":order.icon,x,y-7,i==chosen?DEEP:blocked?SOFT:GOLD);
                String label=order.shortLabel();
                int color=i==chosen?DEEP:blocked?SOFT:PAPER;
                if(RING.size()>6 && len(label)>geometry.labelWidth(i)) {
                    float scale=(float)geometry.labelWidth(i)/len(label);
                    g.pose().pushPose();
                    g.pose().translate(x,y+3,0);
                    g.pose().scale(scale,scale,1);
                    mid(g,label,0,0,color);
                    g.pose().popPose();
                } else mid(g,label,x,y+3,color);
            }
            String preview=action(chosen);
            recipient(g,pointer,preview);
            intent(g,pointer,hover,preview);
            g.pose().popPose();
        });
    }

    static String squadName(long id) {
        var order=board.squadOrders().get(id);
        if(order==null || order.name().isBlank())return get("orders.squad",id);
        return "№"+id+"  "+order.name();
    }

    private void recipient(GuiGraphics g,Pointer pointer,String preview) {
        int x=-SIDE-CARD/2;
        String name=input.chosen()==QuickOrders.NONE?get("orders.choose"):
                input.chosen()==QuickOrders.MOBILE?get("orders.mobile",input.size()):squadName(input.chosen());
        var plan=input.plan();
        boolean group=input.chosen()==QuickOrders.MOBILE && input.size()>0 && input.size()<=5;
        int top=group?-31-12*input.size():plan==null?-22:-65;
        box(g,-SIDE-CARD,top,CARD,SQUAD_Y-top,0xef15221d);
        var order=board.squadOrders().get(input.chosen());
        if(order!=null && order.emblem()>0 && order.emblem()<6) {
            String symbol=switch(order.emblem()) {
                case 1 -> "flag";
                case 2 -> "bridge";
                case 3 -> "care";
                case 4 -> "wagon";
                default -> "magnet";
            };
            icon(g,symbol,x-CARD/2+9,top+10,GOLD);
            mid(g,fit(name,CARD-22),x+7,top+6,GOLD);
        } else mid(g,fit(name,CARD-8),x,top+6,GOLD);
        if(group || plan!=null)mid(g,get("orders.people",input.present(),input.initial()),x,top+19,PAPER);
        if(group) {
            int row=top+35;
            for(var id:input.selected()) {
                String count=Integer.toString(board.field().commands().get(id).present());
                text(g,fit(squadName(id),CARD-18-len(count)),x-CARD/2+6,row,SEA);
                end(g,count,x+CARD/2-6,row,PAPER);
                row+=12;
            }
        } else if(plan!=null) {
            int n=Math.min(16,plan.present());
            if(preview.equals("shelter") && input.target!=null)previewCover(g,x,n);
            else {
                var formation=plan.narrow()?CommandPlan.Formation.COLUMN:plan.formation();
                for(int i=0;i<n;i++) {
                    var dot=FormationSketch.dot(formation,i,n);
                    box(g,x+dot.x()-1,dot.y()-12,3,formation==CommandPlan.Formation.COLUMN?1:3,i==0?GOLD:SEA);
                }
                String label=get("orders."+formation.name().toLowerCase(Locale.ROOT));
                mid(g,fit(get("orders.preview",label),CARD-8),x,8,SEA);
            }
        }
        int over=WheelLayout.recipient(pointer.x,pointer.y,input.count());
        String hint=over>0?squadName(input.idAt(over)):input.count()==1?get("orders.single"):
                get("orders.change",Math.min(input.count(),5));
        if(plan==null && !group)mid(g,fit(get("orders.change",Math.min(input.count(),5)),CARD-8),x,2,PAPER);
        for(int i=1;i<=Math.min(input.count(),5);i++) {
            int left=squadLeft(i,input.count()),w=squadWidth(input.count())-1;
            boolean selected=i==input.choice();
            panel(g,left,SQUAD_Y,w,BUTTON,over==i?HOVER:selected?SURFACE:DEEP,selected?GOLD:LINE);
            String key=input.count()==1?get("orders.single"):Integer.toString(i);
            mid(g,fit(key,w-4),left+w/2,SQUAD_Y+7,selected?GOLD:PAPER);
        }
        boolean mobile=input.choice()==0;
        panel(g,-SIDE-CARD,GROUP_Y,CARD,BUTTON,over==0?HOVER:mobile?SURFACE:DEEP,mobile?GOLD:LINE);
        String groupLabel=get("orders.group")+" · "+input.mobileCount();
        mid(g,fit(groupLabel,CARD-6),x,GROUP_Y+7,mobile?GOLD:input.mobileCount()>0?PAPER:SOFT);
        if(over>=0) {
            box(g,-SIDE-CARD,GROUP_Y+BUTTON,CARD,17,DEEP);
            mid(g,fit(over==0?get("orders.posts"):hint,CARD-6),x,GROUP_Y+BUTTON+4,SEA);
        }
    }

    private void previewCover(GuiGraphics g,int x,int count) {
        if(sketch==null)sketch=CoverSketch.around(input.target.x(),feet,input.target.z(),
                MapSurvey.forMap(board.campaignId(),board.profile()),board.field().workshop().plots());
        int shown=Math.min(count,sketch.places().size());
        if(shown==0) {
            icon(g,"shelter",x,-17,GOLD);
            mid(g,fit(get("orders.findCover"),CARD-8),x,3,SEA);
            return;
        }
        for(var wall:sketch.walls())box(g,x+wall.x()*3,-14+wall.y()*3,3,3,EDGE);
        frame(g,x-1,-15,5,5,GOLD);
        for(int i=0;i<shown;i++) {
            var dot=sketch.places().get(i);
            box(g,x+dot.x()*3,-14+dot.y()*3,2,2,SEA);
        }
        mid(g,fit(get("orders.coverPlan",shown,count),CARD-6),x,12,SEA);
    }

    private void intent(GuiGraphics g,Pointer p,int hover,String selected) {
        int x=SIDE+CARD/2;
        boolean pending=!input.pending().isEmpty();
        var denial=input.blocked(selected.isEmpty()?"follow":selected);
        String title=denial!=QuickOrders.Denial.NONE?get("orders."+denial.name().toLowerCase(Locale.ROOT)):
                selected.equals("follow")?get("orders.player"):input.target==null?get("orders.ground"):
                get("orders.target",input.target.x(),input.target.z());
        boolean ground=input.target!=null && !selected.equals("follow");
        boolean nearby=ground && cover!=null;
        int top=nearby?-74:ground?-61:-48;
        box(g,SIDE,top,CARD,28-top,0xef15221d);
        mid(g,fit(title,CARD-8),x,top+6,denial==QuickOrders.Denial.NONE?SEA:RED);
        if(ground) {
            String height=feet==0?get("orders.aim",input.target.y()):feet==input.target.y()
                    ?get("orders.height",feet):get("orders.layers",input.target.y(),feet);
            mid(g,fit(height,CARD-8),x,top+19,PAPER);
        }
        if(nearby) {
            String kind=Component.translatable(cover.key).getString();
            mid(g,fit(get("orders.near",kind,cover.x,cover.z),CARD-8),x,top+32,SEA);
        }
        if(!selected.isEmpty())mid(g,fit(label(selected),CARD-8),x,-29,PAPER);
        if(input.queued()>0)mid(g,get("orders.queue",input.queued()),x,-14,GOLD);
        else if(input.disbanding())mid(g,get("orders.return"),x,-14,GOLD);
        else if(!pending)mid(g,get("orders.keyboard"),x,-14,SOFT);
        if(pending) {
            boolean over=WheelLayout.button(p.x,p.y,CONFIRM_Y);
            panel(g,SIDE,CONFIRM_Y,CARD,BUTTON,over?GOLD:DEEP,GOLD);
            String replace=keyboard<0?get("orders.replace",label(selected)):get("orders.enter",label(selected));
            mid(g,fit(replace,CARD-8),x,CONFIRM_Y+7,over?DEEP:GOLD);
        } else {
            String key=FieldBindings.keyName(FrontClient.WHEEL);
            String hint=input.fixed()?get("orders.click"):get("orders.release",key);
            mid(g,fit(hint,CARD-8),x,9,GOLD);
        }
        confirmVisible=pending;
        boolean cancel=WheelLayout.button(p.x,p.y,CANCEL_Y) || hover==CENTER;
        box(g,SIDE,CANCEL_Y,CARD,BUTTON,cancel?HOVER:DEEP);
        mid(g,get("orders.cancel"),x,CANCEL_Y+7,PAPER);
    }

    static void status(GuiGraphics g) {status(g,g.guiHeight()-72,Math.min(208,g.guiWidth()/2-14),false);}

    /** One field status for the selected squad. Keep it clear of the hotbar and objective. */
    static void status(GuiGraphics g,int y,int width,boolean detailed) {
        if(!board.phase().equals("ACTIVE") || board.squads().isEmpty() || width<70 || y<0)return;
        long selected=selected();
        long report=progress.recent(board,selected);
        long id=report>0?report:selected;
        var v=board.field().commands().get(id);
        if(v==null)return;
        String line="№"+id+"  "+v.present()+"/"+v.initial()+"  ·  "+(v.demobilizing()?get("orders.back"):label(v.action()));
        String detail="";
        var status=progress.at(board,id);
        if(status!=null && !v.demobilizing()) {
            if(detailed || status.progress()==CommandPlan.Progress.BLOCKED || report>0) {
                boolean secure=status.progress()==CommandPlan.Progress.COMPLETE
                        && (v.action().equals("hold") || v.action().equals("cover") || v.action().equals("shelter"));
                String summary=secure?get("orders.secured"):OrderProgress.summary(status);
                if(detailed) {
                    String reason=OrderProgress.reason(status);
                    detail=reason.isEmpty()?summary:summary+" · "+reason;
                } else line="№"+id+"  ·  "+summary;
            }
        } else if(detailed) {
            if(!v.queue().isEmpty()) {
                var gate=v.queue().getFirst().gate();
                String key=gate==CommandPlan.Gate.SIGNAL && v.released()?"received":gate.name().toLowerCase(Locale.ROOT);
                detail=get("orders.waiting",v.queue().size(),get("orders.next."+key));
            }
            String kind="straggler/"+id;
            for(var mark:board.marks())if(mark.kind().equals(kind)) {
                detail=get("orders.straggler",mark.x(),mark.z());
                break;
            }
        }
        box(g,7,y,Math.min(width,Math.max(len(line),len(detail))+26),detail.isEmpty()?17:30,0xdc15221d);
        FieldIcon.SQUAD.draw(g,11,y+2);
        text(g,fit(line,width-26),27,y+4,SEA);
        if(!detail.isEmpty())text(g,fit(detail,width-26),27,y+17,GOLD);
    }
}

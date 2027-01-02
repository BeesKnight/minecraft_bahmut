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
import ru.lastbahmut.client.orders.FormationSketch;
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
    private final String cover;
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
        cover=coverAt(target);
        squadRevisions=board.squadRevisions();
        input=new QuickOrders(memory,board.campaignId(),board.revision(),board.squads(),
                board.field().commands(),target,Util.getMillis());
        if(toggleOnly)input.lock();
    }

    private static String coverAt(QuickOrders.Target target) {
        if(target!=null)for(var plot:board.field().workshop().plots()) {
            if(!plot.ready() || plot.health()<=0 || !plot.plan().covers(target.x(),target.z()))continue;
            switch(plot.plan().kind()) {
                case FORT,BUNKER -> {return "orders.fort";}
                case DITCH,TRENCH -> {return "orders.trench";}
                case WALL -> {return "orders.wall";}
            }
        }
        return "";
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
        else if(board.leader()!=active.leader || !board.kit().equals(active.kit)
                || active.block!=null && (!mc.level.hasChunkAt(active.block)
                || mc.level.getBlockState(active.block)!=active.support)
                || !active.squadRevisions.equals(board.squadRevisions())
                || !active.input.valid(board.campaignId(),board.revision(),board.squads(),board.field().commands())) {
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
        if(key>='0' && key<='5') {
            for(var slot:mc.options.keyHotbarSlots)if(slot.matches(key,scan))slot.consumeClick();
            if(action==GLFW.GLFW_PRESS) {
                active.input.lock();
                active.input.choose(key-'0');
            }
            return;
        }
        if(action!=GLFW.GLFW_PRESS)return;
        var wheel=active;
        switch(key) {
            case GLFW.GLFW_KEY_LEFT,GLFW.GLFW_KEY_RIGHT -> {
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
        check(Minecraft.getInstance());
        if(active==null)return;
        event.setCanceled(true);
        active.input.lock();
        active.input.cycle(-(int)Math.signum(event.getScrollDeltaY()));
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
        var layout=WheelLayout.fit(g.guiWidth(),g.guiHeight(),FrontClient.textScale);
        g.drawManaged(()->{
            g.pose().pushPose();
            g.pose().translate(layout.x(),layout.y(),0);
            g.pose().scale(layout.scale(),layout.scale(),1);
            for(var run:geometry.shape()) {
                int ink=switch(run.part()) {
                    case RIM -> BRASS;
                    case GAP -> DEEP;
                    default -> run.part()==hover?GOLD:run.part()%2==0?0xee202c25:0xee303e34;
                };
                box(g,run.x(),run.y(),run.width(),1,ink);
            }
            for(int i=0;i<RING.size();i++) {
                int x=geometry.labelX(i),y=geometry.labelY(i);
                Order order=RING.get(i);
                boolean blocked=input.blocked(order.name)!=QuickOrders.Denial.NONE;
                icon(g,blocked?"close":order.icon,x,y-7,i==hover?DEEP:blocked?SOFT:GOLD);
                String label=order.shortLabel();
                int color=i==hover?DEEP:blocked?SOFT:PAPER;
                if(RING.size()>6 && len(label)>geometry.labelWidth(i)) {
                    float scale=(float)geometry.labelWidth(i)/len(label);
                    g.pose().pushPose();
                    g.pose().translate(x,y+3,0);
                    g.pose().scale(scale,scale,1);
                    mid(g,label,0,0,color);
                    g.pose().popPose();
                } else mid(g,label,x,y+3,color);
            }
            recipient(g);
            intent(g,pointer,hover);
            g.pose().popPose();
        });
    }

    static String squadName(long id) {
        var order=board.squadOrders().get(id);
        if(order==null || order.name().isBlank())return get("orders.squad",id);
        return "№"+id+"  "+order.name();
    }

    private void recipient(GuiGraphics g) {
        int x=-SIDE-CARD/2;
        String name=input.chosen()==QuickOrders.NONE?get("orders.choose"):
                input.chosen()==QuickOrders.MOBILE?get("orders.mobile",input.size()):squadName(input.chosen());
        var plan=input.plan();
        boolean group=input.chosen()==QuickOrders.MOBILE && input.size()>0;
        int top=group?-31-12*input.size():plan==null?-31:-57;
        boolean switching=input.count()>1 || input.chosen()<=0;
        box(g,-SIDE-CARD,top,CARD,(switching?55:24)-top,0xef15221d);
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
        if(input.size()>0)mid(g,get("orders.people",input.present(),input.initial()),x,top+19,PAPER);
        if(group) {
            int row=top+35;
            for(var id:input.selected()) {
                mid(g,fit(squadName(id),CARD-8),x,row,SEA);
                row+=12;
            }
        } else if(plan!=null) {
            var formation=plan.narrow()?CommandPlan.Formation.COLUMN:plan.formation();
            int n=Math.min(16,plan.present());
            for(int i=0;i<n;i++) {
                var dot=FormationSketch.dot(formation,i,n);
                box(g,x+dot.x()-1,dot.y()-12,3,formation==CommandPlan.Formation.COLUMN?1:3,i==0?GOLD:SEA);
            }
            String label=get("orders."+formation.name().toLowerCase(Locale.ROOT));
            mid(g,fit(get("orders.preview",label),CARD-8),x,8,SEA);
        }
        if(!switching)return;
        box(g,x-56,22,112,1,LINE);
        mid(g,input.count()==1?get("orders.single"):get("orders.change",input.count()),x,28,PAPER);
        mid(g,get("orders.group"),x,41,PAPER);
    }

    private void intent(GuiGraphics g,Pointer p,int hover) {
        int x=SIDE+CARD/2;
        boolean pending=!input.pending().isEmpty();
        String selected=pending?input.pending():action(hover);
        var denial=input.blocked(selected.isEmpty()?"follow":selected);
        String title=denial!=QuickOrders.Denial.NONE?get("orders."+denial.name().toLowerCase(Locale.ROOT)):
                selected.equals("follow")?get("orders.player"):input.target==null?get("orders.ground"):
                get("orders.target",input.target.x(),input.target.z());
        box(g,SIDE,-57,CARD,85,0xef15221d);
        mid(g,fit(title,CARD-8),x,-51,denial==QuickOrders.Denial.NONE?SEA:RED);
        if(input.target!=null && !selected.equals("follow")) {
            String height=get("orders.height",input.target.y());
            mid(g,fit(cover.isEmpty()?height:height+" · "+get(cover),CARD-8),x,-38,PAPER);
        }
        if(!selected.isEmpty() && RING.size()>6)mid(g,label(selected),x,-27,PAPER);
        if(input.queued()>0)mid(g,get("orders.queue",input.queued()),x,-14,GOLD);
        else if(input.disbanding())mid(g,get("orders.return"),x,-14,GOLD);
        else if(!pending)mid(g,get("orders.keyboard"),x,-14,SOFT);
        if(pending) {
            boolean over=WheelLayout.button(p.x,p.y,CONFIRM_Y);
            panel(g,SIDE,CONFIRM_Y,CARD,BUTTON,over?GOLD:DEEP,GOLD);
            String replace=keyboard<0?get("orders.replace",label(selected)):get("orders.enter",label(selected));
            mid(g,replace,x,CONFIRM_Y+7,over?DEEP:GOLD);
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
        long id=selected();
        var v=board.field().commands().get(id);
        if(v==null)return;
        String line="№"+id+"  "+v.present()+"/"+v.initial()+"  ·  "+(v.demobilizing()?get("orders.back"):label(v.action()));
        String detail="";
        var status=progress.at(board,id);
        if(status!=null && !v.demobilizing()) {
            if(detailed) {
                String reason=OrderProgress.reason(status);
                detail=reason.isEmpty()?OrderProgress.summary(status):OrderProgress.summary(status)+" · "+reason;
            } else if(status.progress()==CommandPlan.Progress.BLOCKED) {
                line="№"+id+"  ·  "+OrderProgress.summary(status);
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

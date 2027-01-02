package ru.lastbahmut.client;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.network.Link;
import ru.lastbahmut.core.Playtest;

import java.util.ArrayList;
import java.util.List;

import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;

/** Only releases the pointer. No Screen, pause or release of the player's movement keys. */
final class OrderWheel {
    record Order(String name, String label, String icon) {}
    static final List<Order> ORDERS=List.of(
            new Order("follow","За мной","friend"), new Order("hold","Держать","base"),
            new Order("assault","Штурм","squad"), new Order("retreat","Отойти","pin"),
            new Order("cover","Прикрытие","flag"), new Order("patrol","Патруль","intel"));
    private static final int SECTORS=4;
    private static final double STEP=2*Math.PI/SECTORS;
    static String label(String action) {
        for(var order:ORDERS) if(order.name.equals(action)) return order.label;
        return action;
    }
    private static final int R=108, HUB=42;
    private static final int CENTER=-1, GAP=-2, RIM=-3, OUT=-4;
    private record Run(int x, int y, int width, int part) {}
    private static final List<Run> SHAPE=shape();
    private static final QuickOrders.Memory memory=new QuickOrders.Memory();
    static boolean toggleOnly;
    private static boolean resumePointer;
    private static OrderWheel active;
    private final ClientLevel level;
    private final boolean leader;
    private final QuickOrders input;
    private final Playtest.Participant participant;
    private final long opened;

    private static void close(boolean submitted) {
        if(active==null)return;
        if(active.participant!=null)Playtest.log(Playtest.wheel(active.participant,active.opened,
                active.input.chosen(),submitted,Util.getMillis()-active.input.pressed));
        active.input.cancel();
        active=null;
    }

    private OrderWheel(Minecraft mc,QuickOrders.Target target) {
        level=mc.level;
        participant=Playtest.ENABLED?new Playtest.Participant(board.field().number(),board.kit(),board.profile()):null;
        opened=board.ticks();
        leader=board.leader();
        input=new QuickOrders(memory,board.campaignId(),board.revision(),board.squads(),
                board.field().commands(),target,Util.getMillis());
        if(toggleOnly)input.lock();
    }
    private static boolean available(Minecraft mc) {
        return mc.screen==null && mc.getOverlay()==null && mc.isWindowActive() && !mc.options.hideGui
                && mc.player!=null && mc.player.isAlive() && !mc.player.isSpectator() && !mc.player.isUsingItem()
                && board!=null && board.member() && !board.paused() && board.phase().equals("ACTIVE")
                && !board.squads().isEmpty();
    }
    static void open(Minecraft mc) {
        if(active!=null) {cancel(mc);return;}
        if(mc.screen!=null || mc.player==null || board==null || !board.member()
                || FieldBindings.blocked(FrontClient.WHEEL))return;
        if(!available(mc)) {
            if(board.squads().isEmpty())mc.player.displayClientMessage(
                    Component.literal("Для быстрых приказов нужен свой отряд в кампании"), true);
            return;
        }
        QuickOrders.Target target=null;
        if(mc.player.pick(96,1,false) instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK) {
            var p=hit.getBlockPos();
            if(p.getX()>=0 && p.getX()<board.width() && p.getZ()>=0 && p.getZ()<board.length())
                target=new QuickOrders.Target(p.getX(),p.getZ());
        }
        active=new OrderWheel(mc,target);
        resumePointer=false;
        mc.mouseHandler.releaseMouse();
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
        else if(board.leader()!=active.leader ||
                !active.input.valid(board.campaignId(),board.revision(),board.squads(),board.field().commands())) {
            cancel(mc);
            Link.notice.accept("Приказ отменён · обстановка изменилась. Выберите отряд ещё раз.");
        }
    }

    static void reset() {
        close(false);
        resumePointer=false;
        memory.current("",List.of());
    }

    static void screen(ScreenEvent.Opening event) {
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
        // Flush the pointer's last movement while ungrabbed so it cannot turn the camera.
        mc.mouseHandler.handleAccumulatedMovement();
        mc.mouseHandler.grabMouse();
    }
    static void cancel(Minecraft mc) {
        if(active==null)return;
        FrontClient.discardActions();
        close(false);
        grab(mc);
    }

    static void key(InputEvent.Key event) {
        var mc=Minecraft.getInstance();
        int key=event.getKey(),scan=event.getScanCode(),action=event.getAction();
        if(FrontClient.WHEEL.matches(key,scan)) {
            boolean pressed=FrontClient.WHEEL.consumeClick();
            if(action==GLFW.GLFW_PRESS && pressed)open(mc);
            if(action==GLFW.GLFW_RELEASE)release(mc);
            return;
        }
        if(active==null || action==GLFW.GLFW_RELEASE || key<'0' || key>'5')return;
        for(var slot:mc.options.keyHotbarSlots)if(slot.matches(key,scan))slot.consumeClick();
        if(action==GLFW.GLFW_PRESS)active.input.choose(key-'0');
    }
    static void button(InputEvent.MouseButton.Pre event) {
        var mc=Minecraft.getInstance();
        int button=event.getButton();
        if(FrontClient.WHEEL.matchesMouse(button) && mc.screen==null && board!=null && board.member()) {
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
        active.input.cycle(-(int)Math.signum(event.getScrollDeltaY()));
    }

    private record Pointer(double x,double y) {}
    private static float scale(int width,int height) {
        return Math.min(1.2f*FrontClient.textScale/100,Math.min(width/310f,height/300f));
    }
    private static Pointer pointer(Minecraft mc) {
        var w=mc.getWindow();
        int width=w.getGuiScaledWidth(),height=w.getGuiScaledHeight();
        float s=scale(width,height);
        return new Pointer((mc.mouseHandler.xpos()/w.getScreenWidth()-.5)*width/s,
                (mc.mouseHandler.ypos()/w.getScreenHeight()-.5)*height/s);
    }
    private static String action(int part) {return part>=0?ORDERS.get(part).name:"";}
    private static void release(Minecraft mc) {
        check(mc);
        if(active==null || active.input.fixed())return;
        var p=pointer(mc);
        var wheel=active;
        String action=action(wheel.hover(p));
        wheel.finish(mc,wheel.input.release(Util.getMillis(),action));
    }
    static void click(Minecraft mc,int button,double x,double y) {
        check(mc);
        if(active==null)return;
        if(button==GLFW.GLFW_MOUSE_BUTTON_RIGHT) {cancel(mc);return;}
        if(button!=GLFW.GLFW_MOUSE_BUTTON_LEFT)return;
        var wheel=active;
        boolean confirm=!wheel.input.pending().isEmpty() && hit(x,y,-144,114,288,23);
        wheel.finish(mc,confirm?wheel.input.confirm():wheel.input.click(action(part(x,y))));
    }
    private void finish(Minecraft mc,String command) {
        if(!input.closed())return;
        if(command.isBlank()) {
            cancel(mc);
            return;
        }
        FrontClient.discardActions();
        close(true);
        grab(mc);
        Link.command(input.revision,command);
    }
    private int hover(Pointer pointer) {
        double x=pointer.x,y=pointer.y;
        // For a held gesture, moving past the ring still points in the chosen direction.
        double r=Math.hypot(x,y);
        if(!input.fixed() && r>R-2)return part(x*80/r,y*80/r);
        return part(x,y);
    }

    // Paint and hit testing use the same polar coordinates, including the gaps.
    private static int part(double x,double y) {
        double r=Math.hypot(x,y);
        if(r>R)return OUT;
        if(r>R-2 || Math.abs(r-HUB)<1)return RIM;
        if(r<HUB)return CENTER;
        double a=Math.atan2(x,-y)/STEP;
        int n=(int)Math.round(a);
        if((.5-Math.abs(a-n))*STEP*r<1.6)return GAP;
        return Math.floorMod(n,SECTORS);
    }
    private static List<Run> shape() {
        var runs=new ArrayList<Run>();
        for(int y=-R;y<=R;y++) {
            int from=-R,prev=OUT;
            for(int x=-R;x<=R+1;x++){
                int next=part(x,y);
                if(next==prev)continue;
                if(prev!=OUT)runs.add(new Run(from,y,x-from,prev));
                prev=next;
                from=x;
            }
        }
        return List.copyOf(runs);
    }
    static void render(GuiGraphics g) {
        var mc=Minecraft.getInstance();
        check(mc);
        if(active!=null)active.paint(g,pointer(mc));
    }
    private void paint(GuiGraphics g,Pointer pointer) {
        int hover=hover(pointer);
        float s=scale(g.guiWidth(),g.guiHeight());
        g.drawManaged(()->{
            g.pose().pushPose();
            g.pose().translate(g.guiWidth()*.5f,g.guiHeight()*.5f,0);
            g.pose().scale(s,s,1);
            for(var run:SHAPE) {
                int ink=switch(run.part) {
                    case CENTER -> hover==CENTER?HOVER:DEEP;
                    case RIM -> EDGE;
                    case GAP -> DEEP;
                    default -> run.part==hover?GOLD:run.part%2==0?0xea202c25:0xea303e34;
                };
                box(g,run.x,run.y,run.width,1,ink);
            }
            for(int i=0;i<SECTORS;i++) {
                int x=(int)Math.round(Math.sin(i*STEP)*74), y=-(int)Math.round(Math.cos(i*STEP)*75);
                Order order=ORDERS.get(i);
                boolean blocked=!input.blocked(order.name).isEmpty();
                icon(g,order.icon,x,y-7,i==hover?DEEP:blocked?EDGE:GOLD);
                mid(g,order.label,x,y+3,i==hover?DEEP:blocked?SOFT:PAPER);
            }
            String name=input.chosen()==QuickOrders.NONE?"Выбор 1–5":
                    input.chosen()==QuickOrders.MOBILE?"Мобильные "+input.size():"Отряд №"+input.chosen();
            icon(g,"squad",0,-14,SEA);
            mid(g,fit(name,74),0,-1,PAPER);
            mid(g,"Отмена",0,12,SEA);
            String location=input.target==null?"Укажите землю":"Прицел   "+input.target.x()+" / "+input.target.z();
            String warning=input.blocked(action(hover));
            String hint=!warning.isEmpty()?warning:hover==0?"Следовать за вами":location;
            panel(g,-111,-135,222,21,DEEP,EDGE);
            mid(g,hint,0,-128,warning.isEmpty()?GOLD:RED);
            int queued=input.queued();
            if(!input.pending().isEmpty()) {
                boolean over=hit(pointer.x,pointer.y,-144,114,288,23);
                panel(g,-144,114,288,23,over?GOLD:DEEP,GOLD);
                mid(g,"ЛКМ  ·  "+label(input.pending())+"  ·  Снять этапов "+queued,0,121,over?DEEP:GOLD);
            } else {
                panel(g,-144,112,288,31,DEEP,LINE);
                mid(g,"Колесо или 1–5  отряд    0  мобильные",0,117,SEA);
                String confirm=input.fixed()?"ЛКМ":"Отпустите "+FrontClient.WHEEL.getTranslatedKeyMessage().getString();
                mid(g,fit(queued>0?"Снимет этапов "+queued+"  ·  потребуется ЛКМ":confirm+"  ·  ПКМ или Esc  отмена",278),
                        0,130,queued>0?GOLD:PAPER);
            }
            g.pose().popPose();
        });
    }

    /** One field status for the selected squad. Keep it clear of the hotbar and objective. */
    static void status(GuiGraphics g) {
        if(!board.phase().equals("ACTIVE") || board.squads().isEmpty())return;
        long id=selected();
        var v=board.field().commands().get(id);
        if(v==null)return;
        String line="№"+id+"  "+v.present()+"/"+v.initial()+"  ·  "+(v.demobilizing()?"Роспуск":label(v.action()));
        String reason=v.waiting().equals("В пути к текущей цели")?"":v.waiting();
        String kind="straggler/"+id;
        for(var mark:board.marks())if(mark.kind().equals(kind)) {
            reason=mark.label();
            break;
        }
        int width=Math.min(208,g.guiWidth()/2-14),x=7,y=g.guiHeight()-72;
        if(width<70 || y<98)return;
        String title=fit(line,width-12),detail=fit(reason,width-12);
        box(g,x,y,Math.max(len(title),len(detail))+12,detail.isEmpty()?17:30,0xe0122024);
        text(g,title,x+6,y+5,SEA);
        if(!detail.isEmpty())text(g,detail,x+6,y+18,GOLD);
    }
}

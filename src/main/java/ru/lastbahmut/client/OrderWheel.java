package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import ru.lastbahmut.network.Link;

import java.util.ArrayList;
import java.util.List;

import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;

/** Freeze the point in the crosshair when opening, never the running battle. */
final class OrderWheel extends Screen {
    record Order(String name, String label, String icon) {
        String command(long squad, String target) {
            return "order " + squad + " " + name + " " + target;
        }
    }
    static final List<Order> ORDERS=List.of(
            new Order("follow","За мной","friend"), new Order("hold","Оборона","base"),
            new Order("assault","Штурм","squad"), new Order("retreat","Отход","pin"),
            new Order("cover","Прикрытие","flag"), new Order("patrol","Патруль","intel"));
    private static final double STEP=2*Math.PI/ORDERS.size();
    static String label(String action) {
        for(var order:ORDERS) if(order.name.equals(action)) return order.label;
        return action;
    }
    private static final int R=108, HUB=42;
    private static final int CENTER=-1, GAP=-2, RIM=-3, OUT=-4;
    private record Run(int x, int y, int width, int part) {}
    private static final List<Run> SHAPE=shape();
    private final String location;
    private final String target;
    private long squad;
    private float scale;

    private static boolean available() {
        return board!=null && board.member() && board.phase().equals("ACTIVE") && !board.squads().isEmpty();
    }
    static void open(Minecraft mc) {
        if(mc.screen!=null || mc.player==null || board==null || !board.member())return;
        if(!available()) {
            mc.player.displayClientMessage(Component.literal("Для быстрых приказов нужен свой отряд в кампании"), true);
            return;
        }
        var ray=mc.player.pick(96,1,false);
        var pos=mc.player.blockPosition();
        boolean aimed=false;
        if(ray instanceof BlockHitResult hit && ray.getType()==HitResult.Type.BLOCK) {
            var p=hit.getBlockPos();
            if(p.getX()>=0 && p.getX()<board.width() && p.getZ()>=0 && p.getZ()<board.length()) {
                pos=p;
                aimed=true;
            }
        }
        mc.setScreen(new OrderWheel(pos.getX(),pos.getZ(),aimed));
    }
    private OrderWheel(int x,int z,boolean aimed) {
        super(Component.literal("Быстрые приказы"));
        squad=board.squads().getFirst();
        target=x+" "+z;
        location=(aimed?"Прицел":"У меня")+"    "+x+" / "+z;
    }
    @Override public boolean isPauseScreen() {return false;}
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
    @Override protected void init() {
        scale=Math.min(1.35f,Math.min(width/310f,height/284f));
    }
    private boolean valid() {return available() && (squad==0 || board.squads().contains(squad));}
    @Override public void tick() {if(!valid())onClose();}

    // Paint and hit testing use the same polar coordinates, including the gaps.
    private static int part(double x,double y) {
        double r=Math.hypot(x,y);
        if(r>R)return OUT;
        if(r>R-2 || Math.abs(r-HUB)<1)return RIM;
        if(r<HUB)return CENTER;
        double a=Math.atan2(x,-y)/STEP;
        int n=(int)Math.round(a);
        if((.5-Math.abs(a-n))*STEP*r<1.6)return GAP;
        return Math.floorMod(n,ORDERS.size());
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
    private int at(double x,double y) {
        return part((x-width*.5)/scale,(y-height*.5)/scale);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        if(!valid())return;
        int hover=at(mx,my);
        g.drawManaged(()->{
            box(g,0,0,width,height,0x77061116);
            g.pose().pushPose();
            g.pose().translate(width*.5f,height*.5f,0);
            g.pose().scale(scale,scale,1);
            for(var run:SHAPE) {
                int ink=switch(run.part) {
                    case CENTER -> hover==CENTER?HOVER:DEEP;
                    case RIM -> EDGE;
                    case GAP -> DEEP;
                    default -> run.part==hover?GOLD:run.part%2==0?PANEL:SURFACE;
                };
                box(g,run.x,run.y,run.width,1,ink);
            }
            for(int i=0;i<ORDERS.size();i++) {
                int x=(int)Math.round(Math.sin(i*STEP)*71), y=-(int)Math.round(Math.cos(i*STEP)*75);
                Order order=ORDERS.get(i);
                icon(g,order.icon,x,y-7,i==hover?DEEP:GOLD);
                mid(g,order.label,x,y+3,i==hover?DEEP:PAPER);
            }
            icon(g,"squad",0,-14,SEA);
            mid(g,squad==0?"Все отряды":"Отряд "+squad,0,-1,PAPER);
            mid(g,"‹  сменить  ›",0,12,SEA);
            panel(g,-80,-134,160,20,DEEP,EDGE);
            mid(g,location,0,-128,GOLD);
            panel(g,-144,114,288,20,DEEP,LINE);
            mid(g,"0–5  отряд    ЛКМ  приказ    Shift  этап    ПКМ  держать",0,120,PAPER);
            g.pose().popPose();
        });
    }
    private void cycle(int step) {
        if(!valid())return;
        var ids=board.squads();
        int i=squad==0?0:ids.indexOf(squad)+1;
        i=Math.floorMod(i+step,ids.size()+1);
        squad=i==0?0:ids.get(i-1);
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        cycle(-(int)Math.signum(dy));
        return true;
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        if(!valid()) {onClose();return true;}
        if(button==1) {
            Link.command(board.revision(),"command "+squad+" "+(hasShiftDown()?"add_ARRIVAL_hold":"hold")+" "+target);
            onClose();return true;
        }
        if(button!=0)return false;
        int choice=at(x,y);
        if(choice==CENTER)cycle(1);
        if(choice>=0) {
            var order=ORDERS.get(choice);
            Link.command(board.revision(),hasShiftDown()?"command "+squad+" add_ARRIVAL_"+order.name+" "+target:
                    order.command(squad,target));
            onClose();
        }
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(valid() && key>='0' && key<='5') {
            int index=key-'0';
            if(index==0) squad=0;
            else if(index<=board.squads().size())squad=board.squads().get(index-1);
            return true;
        }
        if(FrontClient.WHEEL.matches(key,scan)) {onClose();return true;}
        return super.keyPressed(key,scan,mods);
    }
}

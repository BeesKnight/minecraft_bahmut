package ru.lastbahmut.client;

import java.util.Locale;
import java.util.StringJoiner;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.api.FieldExchange.Reply;
import ru.lastbahmut.client.interactions.CartAim;
import ru.lastbahmut.client.interactions.CartOffer;
import ru.lastbahmut.client.interactions.FieldRequest;
import ru.lastbahmut.client.uniform.FieldIcon;
import ru.lastbahmut.evacuation.Hamlet;
import ru.lastbahmut.evacuation.Hamlet.Cargo;
import ru.lastbahmut.evacuation.Hamlet.Phase;
import ru.lastbahmut.network.Link;
import static ru.lastbahmut.client.CommandPanel.*;
import static ru.lastbahmut.client.FrontClient.*;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.ui.Texts.get;

/** The buttons refer to the displayed arrangement, shared with every other player. */
final class HamletPanel {
    private static final HamletGuide.Loader loader=new HamletGuide.Loader();
    static void report(CommandPanel panel) {
        panel.key(get("use.report.gate"));
        panel.wrap(get("use.report.patrols"),PAPER);
        panel.wrap(get("use.report.trail"),SOFT);
    }

    static String label(Cargo cargo) {return get("use.cargo."+cargo.name().toLowerCase(Locale.ROOT));}
    static String action(CartOffer.Action action) {return get("use.action."+action.name().toLowerCase(Locale.ROOT));}

    private static String list(int mask) {
        var labels=new StringJoiner(", ");
        for(var item:Cargo.values())if(item.in(mask))labels.add(label(item));
        return labels.toString();
    }

    private static void route(CommandPanel panel,Hamlet.View cart) {
        var path=SoloHud.route(board);
        boolean toCart=path!=null && path.choice()==HamletGuide.Choice.CART;
        boolean toFarm=path!=null && path.choice()==HamletGuide.Choice.TRAIL;
        boolean canWalk=cart.phase()==Phase.FARM && !cart.near();
        if(canWalk && board.field().workshop().preparation()) {
            var ride=board.field().transport();
            var cab=HamletGuide.carriage(ride);
            if(cab!=null) {
                panel.tile(0,1,get("use.cart.ride"),cab.enabled()?PRIMARY:LOCKED,()->panel.send(cab.booking()));
                panel.wrap(cab.detail(),SOFT);
                if(!cab.enabled())panel.wrap(ride.status(),GOLD);
            }
        }
        if(canWalk)panel.tile(0,2,get(toCart?"use.cart.off":"use.cart.route"),toCart?ACTIVE:DEFAULT,()->{
            SoloHud.route(toCart?HamletGuide.Choice.OFF:HamletGuide.Choice.CART);
            if(!toCart)panel.focus(cart.x(),cart.z());
        });
        panel.tile(canWalk?1:0,canWalk?2:1,get(toFarm?"use.cart.offtrail":"use.cart.trail"),
                toFarm?ACTIVE:DEFAULT,()->{
            SoloHud.route(toFarm?HamletGuide.Choice.OFF:HamletGuide.Choice.TRAIL);
            if(!toFarm)panel.focus(380,496);
        });
        if(toFarm)panel.wrap(get(board.field().workshop().preparation()?"use.cart.wait":"use.cart.shortcut"),SOFT);
    }

    private static void manual(CommandPanel panel,String prefix,Hamlet.View cart) {
        loader.choose(board.campaignId(),false);
        if(cart.marked()!=0 || cart.phase()==Phase.LOADING)panel.send(prefix+"manual");
    }

    private static void loading(CommandPanel panel,Hamlet.View v,String prefix) {
        var field=board.field();
        var plan=field.operation();
        boolean standby=HamletGuide.standby(field.solo(),field.workshop().preparation(),
                plan==null?0:plan.total(),plan==null?java.util.List.of():plan.owners());
        boolean assist=loader.assisted(board.campaignId(),v,standby);
        panel.tile(0,2,get("use.cart.sergeant"),assist?ACTIVE:DEFAULT,()->loader.choose(board.campaignId(),true));
        panel.tile(1,2,get("use.cart.manual"),assist?DEFAULT:ACTIVE,()->manual(panel,prefix,v));
        panel.wrap(get(assist?"use.cart.help":"use.cart.byhand"),SOFT);
        for(var item:Cargo.values())if(item.in(v.waiting()|v.aboard())) {
            boolean aboard=item.in(v.aboard()),marked=item.in(v.marked());
            String action=get(aboard?"use.action.remove":marked?"use.action.unmark":assist?"use.action.mark":"use.action.take");
            panel.tile(0,1,action+" · "+label(item),
                    aboard || marked?ACTIVE:Integer.bitCount(v.chosen())==2?LOCKED:DEFAULT,
                    ()->panel.send(prefix+(assist && !aboard?item.mark():item.name())));
        }
        if(v.chosen()!=0) {
            panel.wrap(get("use.cart.chosen",list(v.chosen())),PAPER);
            if((v.waiting()&~v.marked())!=0)panel.wrap(get("use.cart.left",list(v.waiting()&~v.marked())),GOLD);
            if(assist)panel.wrap(get("use.cart.time",v.loadingSeconds()),SOFT);
        }
        panel.tile(0,1,get(assist?"use.cart.assist":"use.cart.send"),v.chosen()!=0?PRIMARY:LOCKED,
                ()->panel.send(prefix+(assist?"help":"send")));
        if(v.chosen()!=0)panel.cmd(0,1,get("use.cart.cancel"),prefix+"cancel");
    }

    static void draw(CommandPanel panel,Hamlet.View v) {
        String prefix="hamlet "+v.version()+" ";
        if(v.phase()==Phase.FARM && !v.near() && v.version()==0) {
            panel.tile(0,1,get("use.cart.focus"),DEFAULT,()->panel.focus(v.x(),v.z()));
            panel.wrap(get("use.cart.arrival"),SOFT);
            route(panel,v);
            return;
        }
        panel.key(get("use.cart.name"));
        if(v.phase()==Phase.DONE || v.phase()==Phase.LOST)panel.label(v.status(),GOLD);
        else panel.tile(0,1,v.status(),ACTIVE,()->panel.focus(v.x(),v.z()));
        if(v.phase()==Phase.FARM && v.near()) {
            loading(panel,v,prefix);
            if(Cargo.FIRST.in(v.waiting()|v.aboard()))panel.wrap(get("use.cart.repair"),SEA);
            panel.wrap(get("use.cart.arrivals"),PAPER);
        } else {
            if(v.aboard()!=0)panel.wrap(get("use.cart.aboard",list(v.aboard())),PAPER);
            if(v.marked()!=0)panel.wrap(get("use.cart.marked",list(v.marked())),GOLD);
            if((v.waiting()&~v.marked())!=0)panel.wrap(get("use.cart.left",list(v.waiting()&~v.marked())),SOFT);
            if(v.phase()==Phase.LOADING) {
                if(v.near()) {
                    panel.tile(0,2,get("use.cart.manual"),DEFAULT,()->manual(panel,prefix,v));
                    panel.cmd(1,2,get("use.cart.cancel"),prefix+"cancel");
                    panel.wrap(get("use.cart.undo"),SOFT);
                } else panel.wrap(get("use.cart.stopnear"),SOFT);
            }
            if(v.phase()==Phase.HOME)panel.primary(get("use.cart.return"),prefix+"back");
            if(v.phase()==Phase.FARM && !v.near())panel.wrap(get("use.cart.approach"),SOFT);
        }
        if(v.delivered()!=0)panel.wrap(get("use.cart.delivered",list(v.delivered())),SEA);
        if(!v.specialist().isEmpty())panel.wrap(v.specialist(),PAPER);
        if(Cargo.TOOLS.in(v.delivered()))panel.wrap(get(v.toolsUsed()?"use.cart.used":"use.cart.tools"),SEA);
        if(v.lost()!=0)panel.wrap(get("use.cart.lost",list(v.lost())),GOLD);
        route(panel,v);
    }

    /** A narrow, non-pausing sheet beside the crosshair. The player can watch the wagon fill. */
    static final class Manifest extends Screen {
        private static final Cargo[] ITEMS=Cargo.values();
        private static final int H=197;
        private final String campaign=board.campaignId();
        private CartOffer drawn,confirmation;
        private String notice="";
        private long until,nextPress,drawnAt;
        private FieldRequest pending;
        private boolean receipt;
        private int x,y,w,focus,heldKey=-1;

        Manifest(Cargo target) {
            super(Component.translatable("lastbahmut.03.use.cart.name"));
            var cart=board.field().hamlet();
            if(target!=null && target.in(cart.waiting()))focus=target.ordinal();
            else if(cart.chosen()!=0)focus=ITEMS.length;
            else if(cart.waiting()!=0)focus=Integer.numberOfTrailingZeros(cart.waiting());
        }
        @Override public boolean isPauseScreen() {return false;}
        @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
        @Override protected void init() {
            // Keep the wagon and crosshair visible on the smallest supported GUI.
            w=Math.min(220,Math.max(164,width/2-54));
            x=width-w-5;
            y=Math.max(2,Math.min((height-H)/2,height-H-48));
            drawn=confirmation=null;
        }

        private boolean available() {
            return FieldTarget.atFront(minecraft) && board.campaignId().equals(campaign)
                    && CartOffer.nearby(board.field().hamlet());
        }

        @Override public void tick() {
            if(!available() || !CartAim.canInspect(minecraft,board.field().hamlet()))onClose();
        }

        void cancelInput() {
            drawn=confirmation=null;
            focus=0;
            nextPress=Util.getMillis()+350;
        }

        void reply(Reply reply) {
            receipt=pending!=null && pending.accepts(reply);
            if(!receipt)return;
            pending=null;
            drawn=null;
        }

        void feedback(String reply) {
            if(receipt)show(reply);
            receipt=false;
        }

        private void show(String reply) {
            notice=reply;
            until=Util.getMillis()+2200;
        }

        private CartOffer current() {return new CartOffer(board.revision(),board.field().hamlet());}

        private void choose(int index) {
            long now=Util.getMillis();
            if(pending!=null || now<nextPress || !available() || !FieldTarget.active(minecraft) || drawn==null || now-drawnAt>300
                    || !CartAim.canInspect(minecraft,board.field().hamlet()))return;
            // The explicit B card is separate from vanilla use. A stowed shield may stay equipped.
            if(minecraft.player.isUsingItem()) {show(get("use.work.hands"));return;}
            if(!drawn.sameLoad(current()) || confirmation!=null && !drawn.sameLoad(confirmation)) {
                confirmation=null;
                show(get("use.cart.changed"));
                return;
            }
            String command;
            if(index<ITEMS.length) {
                if(confirmation!=null)return;
                command=drawn.toggle(ITEMS[index]);
            } else if(!drawn.stop().isEmpty())command=drawn.stop();
            else {
                command=drawn.dispatch();
                if(command.isEmpty())return;
                if(confirmation==null) {
                    confirmation=drawn;
                    focus=ITEMS.length;
                    notice="";
                    nextPress=now+350;
                    return;
                }
            }
            if(command.isEmpty())return;
            confirmation=null;
            nextPress=now+350;
            pending=FieldRequest.send(campaign,drawn.revision(),command);
        }

        private void cancel() {
            if(confirmation!=null)confirmation=null;
            else onClose();
        }

        private void hq() {
            if(!available() || !FieldTarget.active(minecraft) || pending!=null || confirmation!=null)return;
            onClose();
            Link.command(-1,"menu");
        }

        private int row(double mx,double my) {
            if(hit(mx,my,x+5,y+151,w-10,21))return ITEMS.length;
            for(int i=0;i<ITEMS.length;i++)if(hit(mx,my,x+5,y+32+i*21,w-10,20))return i;
            return -1;
        }

        @Override public boolean mouseClicked(double mx,double my,int button) {
            if(button==1)cancel();
            else if(button==0) {
                int row=row(mx,my);
                if(row>=0)choose(row);
                else if(hit(mx,my,x+5,y+175,w/2-5,17))cancel();
                else if(hit(mx,my,x+w/2,y+175,w/2-5,17))hq();
            }
            return true;
        }

        @Override public boolean keyPressed(int key,int scan,int mods) {
            if(key==heldKey)return true;
            if(key==GLFW.GLFW_KEY_ESCAPE) {cancel();return true;}
            if(OPEN.matches(key,scan)) {hq();return true;}
            if(key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER || key==GLFW.GLFW_KEY_SPACE) {
                heldKey=key;
                choose(focus);
            } else if(confirmation==null) {
                if(key>='1' && key<='4') {
                    heldKey=key;
                    focus=key-'1';
                    choose(focus);
                } else if(key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_DOWN || key==GLFW.GLFW_KEY_TAB)
                    focus=Math.floorMod(focus+(key==GLFW.GLFW_KEY_UP || hasShiftDown()?-1:1),ITEMS.length+1);
            }
            return true;
        }

        @Override public boolean keyReleased(int key,int scan,int mods) {
            if(heldKey==key)heldKey=-1;
            return true;
        }

        private String detail(int index) {
            if(confirmation!=null)return get("use.cart.crew")+" · "+
                    (drawn.left()==0?get("use.cart.everyone"):get("use.cart.left",list(drawn.left())));
            if(Util.getMillis()<until && !notice.isEmpty())return notice;
            if(!drawn.stop().isEmpty())return drawn.cart().status();
            if(index==ITEMS.length)return get(drawn.left()==0?"use.cart.everyone":"use.cart.again");
            return get(switch(ITEMS[index]) {
                case FIRST -> "use.cart.ilya";
                case SECOND -> "use.cart.boris";
                case TOOLS -> "use.cart.tools";
                case GRAIN -> "use.cart.grain";
            });
        }

        @Override public void render(GuiGraphics g,int mx,int my,float delta) {
            if(!available())return;
            drawn=current();
            drawnAt=Util.getMillis();
            if(confirmation!=null && !drawn.sameLoad(confirmation)) {
                confirmation=null;
                show(get("use.cart.changed"));
            }
            boolean waiting=pending!=null;
            int hover=row(mx,my);
            box(g,x,y,w,H,0xf018241c);
            box(g,x,y,2,H,BRASS);
            FieldIcon.WAGON.draw(g,x+7,y+5);
            text(g,get("use.cart.name"),x+24,y+7,PAPER);
            text(g,get("use.cart.capacity",drawn.free()),x+7,y+19,GOLD);
            for(int i=0;i<ITEMS.length;i++) {
                var item=ITEMS[i];
                boolean selected=item.in(drawn.cart().chosen());
                boolean enabled=!waiting && confirmation==null && !drawn.toggle(item).isEmpty();
                int top=y+32+i*21;
                box(g,x+5,top,w-10,20,i==hover && enabled?HOVER:selected?SURFACE:PANEL);
                if(focus==i)frame(g,x+5,top,w-10,20,GOLD);
                text(g,Integer.toString(i+1),x+9,top+6,enabled?GOLD:SOFT);
                (i<2?FieldIcon.WOUNDED:i==2?FieldIcon.CARGO:FieldIcon.FOOD).draw(g,x+17,top+4);
                String act=action(drawn.action(item));
                String name=label(item);
                boolean compact=len(name)+len(act)>w-47;
                text(g,name,x+32,top+(compact?1:6),selected?SEA:enabled?PAPER:SOFT);
                end(g,act,x+w-9,top+(compact?11:6),enabled?GOLD:SOFT);
            }
            var lines=FONT.split(Component.literal(detail(hover<0?focus:hover)),w-14);
            for(int i=0;i<Math.min(3,lines.size());i++)
                g.drawString(FONT,lines.get(i),x+7,y+119+i*10,confirmation==null?SOFT:GOLD,false);
            boolean go=!waiting && (!drawn.dispatch().isEmpty() || !drawn.stop().isEmpty());
            String caption=get(waiting?"use.cart.pending":!drawn.stop().isEmpty()?"use.cart.stop":
                    !go?"use.cart.empty":confirmation!=null?"use.cart.confirm":
                            drawn.cart().marked()==0?"use.cart.send":"use.cart.assist");
            panel(g,x+5,y+151,w-10,21,go?(hover==4?PARCHMENT:GOLD):DEEP,focus==4?PAPER:LINE);
            mid(g,fit(caption,w-14),x+w/2,y+158,go?PRINT:SOFT);
            text(g,get(confirmation==null?"use.cart.close":"use.cart.cancel"),x+8,y+180,PAPER);
            if(confirmation==null)end(g,fit(get("use.cart.hq",FieldBindings.keyName(OPEN)),w/2-8),
                    x+w-8,y+180,SOFT);
        }
    }
}

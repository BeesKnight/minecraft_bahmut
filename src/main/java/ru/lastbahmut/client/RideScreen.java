package ru.lastbahmut.client;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.api.FieldExchange.Offer;
import ru.lastbahmut.api.FieldExchange.Reply;
import ru.lastbahmut.api.TransportView.Option;
import ru.lastbahmut.client.RideChoices.Row;
import ru.lastbahmut.client.uniform.FieldIcon;
import ru.lastbahmut.network.Link;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.ui.Texts.get;

/** Short V menu. Preview and confirmation are separate; detailed routes stay in headquarters. */
final class RideScreen extends Screen {
    private static final int W=412,H=218;
    private final String match=board.campaignId();
    private final boolean controls=board.field().transport().aboard();
    private final RideChoices choices=new RideChoices();
    private float scale;
    private int x,y;
    private String notice="";
    private List<Row> visible=List.of();
    private Row highlighted;
    private long revision,drawnAt,noticeUntil;
    private boolean changed,receipt,enterHeld;

    RideScreen() {
        super(Component.translatable(board.field().transport().aboard()?
                "lastbahmut.03.use.ride.controls":"lastbahmut.03.use.ride.title"));
        refresh();
    }
    /** A passenger with only a safe dismount keeps the direct V shortcut. */
    static void aboard(Minecraft mc) {
        if(!FieldTarget.deployed(mc) || mc.screen!=null || mc.getOverlay()!=null || !mc.isWindowActive())return;
        var trips=board.field().transport();
        if(!trips.available() || !trips.aboard())return;
        if(trips.options().size()==1) {
            var exit=trips.options().getFirst();
            if(exit.enabled() && exit.action().equals("ride leave") && RideChoices.control(exit)) {
                Link.command(board.revision(),exit.booking());
                return;
            }
        }
        mc.setScreen(new RideScreen());
    }
    /** Entry from the field or HQ. Only preselect the offer originally shown to the player. */
    RideScreen(Option option,Offer offer) {
        this();
        changed=offer==null || !match.equals(offer.campaignId()) || board.revision()!=offer.revision()
                || board.ticks()>=offer.validUntilTick() || !choices.select(new Row(option,offer));
    }
    @Override public boolean isPauseScreen() {return false;}
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
    @Override protected void init() {
        scale=(float)Math.min(1.35,Math.min(width/(W+10.),height/(H+10.)));
        x=Math.round((width-W*scale)/2);
        y=Math.round((height-H*scale)/2);
        visible=List.of();
        highlighted=null;
        // Enter may have opened this screen through the previous panel or a remapped use key.
        long window=minecraft.getWindow().getWindow();
        enterHeld=InputConstants.isKeyDown(window,GLFW.GLFW_KEY_ENTER)
                || InputConstants.isKeyDown(window,GLFW.GLFW_KEY_KP_ENTER);
    }
    private boolean available() {
        return board!=null && board.member() && board.campaignId().equals(match) && board.phase().equals("ACTIVE")
                && !board.paused() && !board.field().casualty() && board.field().transport().available()
                && board.field().transport().aboard()==controls;
    }
    private boolean interactive() {
        return available() && FieldTarget.deployed(minecraft) && minecraft.isWindowActive()
                && minecraft.getOverlay()==null && minecraft.screen==this;
    }
    void refresh() {
        if(!available()) {if(minecraft!=null)onClose();return;}
        boolean held=choices.ready();
        choices.update(board.field().transport().options(),OrderWheel.selected(),board.revision(),
                board.offers(),match,board.ticks(),controls);
        if(held && !choices.ready())changed=true;
    }
    void cancelInput() {
        choices.clearSelection();
        enterHeld=false;
        visible=List.of();
        highlighted=null;
    }
    void reply(Reply reply) {
        receipt=choices.reply(reply);
        if(!receipt)return;
        highlighted=null;
        visible=List.of();
        changed=false;
        notice="";
    }
    // Link delivers the localized notice immediately after the structured response.
    void feedback(String message) {
        if(receipt) {
            notice=message;
            noticeUntil=Util.getMillis()+2200;
        }
        receipt=false;
    }
    @Override public void tick() {if(!available() || !FieldTarget.deployed(minecraft))onClose();}
    private void more() {
        if(choices.pending() || !interactive())return;
        var screen=new OperationsScreen();
        screen.select(8);
        minecraft.setScreen(screen);
    }
    void confirm() {
        if(!interactive() || minecraft.player.isUsingItem())return;
        refresh();
        String command=choices.confirm();
        if(!command.isEmpty())choices.requested(Link.request(choices.revision(),command));
    }
    void choose(int i) {choices.choose(i);notice="";changed=false;}

    private void chooseSeen(int index) {
        if(choices.pending() || !interactive())return;
        if(Util.getMillis()-drawnAt>300 || !choices.chooseSeen(index,visible,revision)) {
            choices.clearSelection();
            changed=true;
            if(index<visible.size() && !visible.get(index).enabled()) {
                changed=false;
                var o=visible.get(index).option();
                notice=o.enabled()?get("use.ride.wait"):o.detail();
                noticeUntil=Util.getMillis()+2200;
            }
        } else {changed=false;notice="";}
    }

    private void confirmSeen() {
        if(highlighted!=null && choices.selected(highlighted) && revision==choices.revision()
                && Util.getMillis()-drawnAt<=300)confirm();
    }

    private void turn(int step) {
        if(choices.pending() || !interactive())return;
        choices.turn(step);
        visible=List.of();
        highlighted=null;
        notice="";
        changed=false;
    }

    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        if(!available())return;
        double u=(mx-x)/scale,v=(my-y)/scale;
        visible=choices.rows();
        highlighted=visible.stream().filter(choices::selected).findFirst().orElse(null);
        revision=choices.revision();
        drawnAt=Util.getMillis();
        boolean medical=!visible.isEmpty() && visible.getFirst().option().action().startsWith("ride aid ");
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.pose().scale(scale,scale,1);
        g.drawManaged(()->{
            box(g,0,0,W,H,0xf018241c);
            box(g,0,0,W,2,BRASS);
            (medical?FieldIcon.AMBULANCE:FieldIcon.WAGON).draw(g,13,9);
            bold(g,get(controls?"use.ride.controls":medical?"use.ride.medical":"use.ride.title"),32,12,PAPER);
            if(choices.pages()>1) {
                panel(g,186,6,20,17,hit(u,v,186,6,20,17)?HOVER:PANEL,EDGE);
                mid(g,"‹",196,10,GOLD);
                mid(g,(choices.page()+1)+" / "+choices.pages(),230,11,PAPER);
                panel(g,254,6,20,17,hit(u,v,254,6,20,17)?HOVER:PANEL,EDGE);
                mid(g,"›",264,10,GOLD);
            }
            end(g,get("use.cart.close"),W-14,12,SOFT);
            String status=choices.pending()?get("use.ride.pending"):changed?get(controls?"use.ride.check":"use.ride.changed"):
                    notice.isEmpty() || drawnAt>=noticeUntil?board.field().transport().status():notice;
            text(g,fit(status,W-28),14,28,GOLD);
            int i=0;
            for(var row:visible) {
                var o=row.option();
                int top=43+i*44;
                boolean chosen=choices.selected(row),hot=row.enabled() && hit(u,v,12,top,W-24,41);
                box(g,12,top,W-24,41,chosen?SURFACE:hot?HOVER:PANEL);
                if(chosen)frame(g,12,top,W-24,41,GOLD);
                mid(g,""+(++i),26,top+7,row.enabled()?GOLD:SOFT);
                String disabled=row.enabled()?"":get(o.enabled()?"use.ride.wait.short":"use.ride.blocked");
                text(g,fit(o.title(),W-65-len(disabled)),42,top+7,row.enabled()?PAPER:SOFT);
                if(chosen)icon(g,"check",W-24,top+11,SEA);
                if(!row.enabled())end(g,disabled,W-22,top+7,RED);
                var lines=FONT.split(Component.literal(o.detail()),W-64);
                for(int line=0;line<Math.min(lines.size(),2);line++)
                    g.drawString(FONT,lines.get(line),42,top+19+line*10,row.enabled()?SEA:SOFT,false);
            }
            if(i==0)text(g,get("use.ride.none"),15,54,SOFT);
            boolean go=choices.ready();
            panel(g,12,181,185,24,hit(u,v,12,181,185,24)?HOVER:PANEL,EDGE);
            mid(g,fit(get(controls?"use.cart.hq":"use.ride.all",FieldBindings.keyName(FrontClient.OPEN)),174),104,189,PAPER);
            panel(g,203,181,W-215,24,go?(hit(u,v,203,181,W-215,24)?PARCHMENT:GOLD):DEEP,go?BRASS:LINE);
            String action=choices.pending()?"use.ride.pending":controls?go?"use.ride.apply":"use.ride.choose":!go?"use.ride.pick":
                    highlighted!=null && highlighted.offer()!=null?"use.ride.board":"use.ride.go";
            mid(g,fit(get(action),W-225),(W+191)/2,189,go?PRINT:SOFT);
        });
        g.pose().popPose();
    }
    @Override public boolean mouseClicked(double mx,double my,int button) {
        if(button==1) {onClose();return true;}
        if(button!=0)return true;
        double u=(mx-x)/scale,v=(my-y)/scale;
        for(int i=0;i<visible.size();i++)if(hit(u,v,12,43+i*44,W-24,41))chooseSeen(i);
        if(hit(u,v,12,181,185,24))more();
        if(hit(u,v,203,181,W-215,24))confirmSeen();
        if(choices.pages()>1 && hit(u,v,186,6,20,17))turn(-1);
        if(choices.pages()>1 && hit(u,v,254,6,20,17))turn(1);
        if(hit(u,v,W-110,6,98,17))onClose();
        return true;
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {
        if(dy!=0 && choices.pages()>1)turn(dy>0?-1:1);
        return true;
    }
    @Override public boolean keyReleased(int key,int scan,int mods) {
        if(key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER)enterHeld=false;
        return super.keyReleased(key,scan,mods);
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(!interactive())return true;
        if(FrontClient.ROAD.matches(key,scan)){onClose();return true;}
        if(FrontClient.OPEN.matches(key,scan)){more();return true;}
        if(key>='1' && key<='3'){chooseSeen(key-'1');return true;}
        switch(key) {
            case GLFW.GLFW_KEY_LEFT,GLFW.GLFW_KEY_PAGE_UP -> turn(-1);
            case GLFW.GLFW_KEY_RIGHT,GLFW.GLFW_KEY_PAGE_DOWN -> turn(1);
            case GLFW.GLFW_KEY_UP,GLFW.GLFW_KEY_DOWN,GLFW.GLFW_KEY_TAB -> {
                choices.cycle(key==GLFW.GLFW_KEY_UP || hasShiftDown()?-1:1);
                notice="";changed=false;
            }
            case GLFW.GLFW_KEY_ENTER,GLFW.GLFW_KEY_KP_ENTER -> {
                if(!enterHeld)confirmSeen();
                enterHeld=true;
            }
            default -> {return super.keyPressed(key,scan,mods);}
        }
        return true;
    }
}

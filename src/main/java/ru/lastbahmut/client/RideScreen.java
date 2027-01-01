package ru.lastbahmut.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.network.Link;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;

/** Short V menu. Preview and confirmation are separate; detailed routes stay in headquarters. */
final class RideScreen extends Screen {
    private static final int W=412,H=218;
    private final String match=board.campaignId();
    private final RideChoices choices=new RideChoices();
    private float scale;
    private int x,y;
    private String notice="";

    RideScreen() {
        super(Component.literal("Выберите остановку"));
        refresh();
    }
    @Override public boolean isPauseScreen() {return false;}
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
    @Override protected void init() {
        scale=(float)Math.min(1.35,Math.min(width/(W+10.),height/(H+10.)));
        x=Math.round((width-W*scale)/2);
        y=Math.round((height-H*scale)/2);
    }
    private boolean available() {
        return board!=null && board.member() && board.campaignId().equals(match) && board.phase().equals("ACTIVE") && !board.paused()
                && board.field().transport().available() && !board.field().transport().aboard();
    }
    void refresh() {
        if(!available()) {if(minecraft!=null)onClose();return;}
        boolean held=choices.ready();
        choices.update(board.field().transport().options(),OrderWheel.selected(),board.revision());
        if(held && !choices.ready())notice="Рейс изменился. Выберите остановку заново.";
    }
    void feedback(String reply) {choices.rejected();notice=reply;}
    @Override public void tick() {if(!available() || !minecraft.isWindowActive())onClose();}
    private void more() {
        var screen=new OperationsScreen();
        screen.select(8);
        minecraft.setScreen(screen);
    }
    void confirm() {
        if(!available() || !minecraft.isWindowActive())return;
        refresh();
        String command=choices.confirm();
        if(command.isEmpty())return;
        Link.command(choices.revision(),command);
        notice="Ждём подтверждения";
    }
    void choose(int i) {choices.choose(i);notice="";}

    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        if(!available())return;
        double u=(mx-x)/scale,v=(my-y)/scale;
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.pose().scale(scale,scale,1);
        g.drawManaged(()->{
            brass(g,0,0,W,H);
            icon(g,"wagon",19,16,GOLD);
            bold(g,"ВЫБЕРИТЕ ОСТАНОВКУ",32,12,PAPER);
            end(g,"Esc  ·  Закрыть",W-14,12,SOFT);
            text(g,fit(notice.isEmpty()?board.field().transport().status():notice,W-28),14,28,GOLD);
            int i=0;
            for(var o:choices.shown()) {
                int top=43+i*44;
                boolean chosen=choices.selected(o),hot=o.enabled() && hit(u,v,12,top,W-24,41);
                panel(g,12,top,W-24,41,chosen?SURFACE:hot?HOVER:PANEL,chosen?GOLD:hot?EDGE:LINE);
                mid(g,""+(++i),26,top+7,o.enabled()?GOLD:SOFT);
                text(g,fit(o.title(),W-65),42,top+7,o.enabled()?PAPER:SOFT);
                if(chosen)icon(g,"check",W-24,top+11,SEA);
                var lines=FONT.split(Component.literal(o.detail()),W-64);
                for(int line=0;line<Math.min(lines.size(),2);line++)
                    g.drawString(FONT,lines.get(line),42,top+19+line*10,o.enabled()?SEA:SOFT,false);
            }
            if(i==0)text(g,"Нет доступных остановок поблизости",15,54,SOFT);
            while(i<3) {
                int top=43+i++*44;
                box(g,12,top+34,W-24,1,LINE);
            }
            boolean go=choices.ready();
            panel(g,12,181,185,24,hit(u,v,12,181,185,24)?HOVER:PANEL,EDGE);
            mid(g,fit(FrontClient.OPEN.getTranslatedKeyMessage().getString()+"  ·  Все рейсы",174),104,189,PAPER);
            panel(g,203,181,W-215,24,go?(hit(u,v,203,181,W-215,24)?PARCHMENT:GOLD):DEEP,go?BRASS:LINE);
            mid(g,go?"Enter  ·  В путь":"Выберите рейс",(W+191)/2,189,go?PRINT:SOFT);
        });
        g.pose().popPose();
    }
    @Override public boolean mouseClicked(double mx,double my,int button) {
        if(button==1) {onClose();return true;}
        if(button!=0)return true;
        double u=(mx-x)/scale,v=(my-y)/scale;
        for(int i=0;i<choices.shown().size();i++)if(hit(u,v,12,43+i*44,W-24,41))choose(i);
        if(hit(u,v,12,181,185,24))more();
        if(hit(u,v,203,181,W-215,24))confirm();
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(FrontClient.ROAD.matches(key,scan)){onClose();return true;}
        if(FrontClient.OPEN.matches(key,scan)){more();return true;}
        if(key>='1' && key<='3'){choose(key-'1');return true;}
        switch(key) {
            case GLFW.GLFW_KEY_UP -> choices.cycle(-1);
            case GLFW.GLFW_KEY_DOWN,GLFW.GLFW_KEY_TAB -> choices.cycle(hasShiftDown()?-1:1);
            case GLFW.GLFW_KEY_ENTER,GLFW.GLFW_KEY_KP_ENTER -> confirm();
            default -> {return super.keyPressed(key,scan,mods);}
        }
        return true;
    }
}

package ru.lastbahmut.client;

import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Chronicle.PublicChange;
import ru.lastbahmut.campaign.Chronicle.PublicReplay;
import ru.lastbahmut.client.replay.ReplayHistory;
import ru.lastbahmut.maps.Grid;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.ui.Texts.get;

/** Read-only playback of the public record. The map contains no live units or current orders. */
final class ReplayScreen extends Screen {
    private final OperationsScreen previous;
    private final PublicReplay replay;
    private final ReplayHistory.Timeline timeline;
    private final int mapWidth,mapLength;
    private int left,top,panelWidth,panelHeight,mapSize,rows,first;
    private boolean playing,dragging,earlier;
    private Button play,back,next;

    ReplayScreen(OperationsScreen previous,Board board,PublicReplay replay) {
        super(Component.translatable("lastbahmut.03.replay.title"));
        this.previous=previous;
        this.replay=replay;
        timeline=new ReplayHistory.Timeline(replay);
        mapWidth=Math.max(1,board.width());
        mapLength=Math.max(1,board.length());
    }

    private boolean current() {
        return ReplayHistory.current(FrontClient.board)==replay;
    }

    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){minecraft.setScreen(current()?previous:null);}
    @Override public void removed(){playing=false;dragging=false;super.removed();}

    @Override protected void init() {
        panelWidth=Math.min(720,width-16);
        panelHeight=Math.min(460,height-16);
        left=(width-panelWidth)/2;
        top=(height-panelHeight)/2;
        mapSize=Math.min(panelWidth/2,Math.max(82,panelHeight-138));
        rows=Math.max(1,(panelHeight-124)/17);
        int y=top+panelHeight-30;
        int buttonWidth=(panelWidth-32)/4;
        back=button(0,y,buttonWidth,"replay.rewind",()->step(-1));
        play=button(1,y,buttonWidth,"replay.play",this::toggle);
        next=button(2,y,buttonWidth,"replay.forward",()->step(1));
        button(3,y,buttonWidth,"replay.back",this::onClose);
        centerSelection();
    }

    private Button button(int index,int y,int w,String label,Runnable action) {
        return addRenderableWidget(Button.builder(Component.translatable("lastbahmut.03."+label),
                b->action.run()).bounds(left+10+index*(w+4),y,w,20).build());
    }

    private void toggle() {
        earlier=false;
        if(playing)playing=false;
        else {
            if(timeline.tick()==replay.toTick())timeline.reset();
            playing=true;
        }
        centerSelection();
    }

    private void step(int direction) {
        playing=false;
        earlier=false;
        timeline.step(timeline.cursor()+direction);
        centerSelection();
    }

    private void centerSelection() {
        first=Math.clamp(timeline.cursor()-1-rows/2,0,Math.max(0,replay.changes().size()-rows));
    }

    @Override public void tick() {
        if(!current()){onClose();return;}
        if(!minecraft.isWindowActive()) {
            playing=false;
            dragging=false;
        }
        if(!playing)return;
        long speed=Math.max(1,(replay.toTick()-replay.fromTick())/1200);
        timeline.seek(Math.min(replay.toTick(),timeline.tick()+speed));
        if(timeline.tick()>=replay.toTick())playing=false;
        centerSelection();
    }

    private int barY(){return top+panelHeight-56;}
    private int listX(){return left+mapSize+22;}

    private void seek(double x) {
        earlier=false;
        double ratio=Math.clamp((x-left-10)/(panelWidth-20.),0,1);
        timeline.seek(replay.fromTick()+Math.round(ratio*(replay.toTick()-replay.fromTick())));
        playing=false;
        centerSelection();
    }

    @Override public boolean mouseClicked(double x,double y,int button) {
        if(button==0 && hit(x,y,left+10,barY()-5,panelWidth-20,18)) {
            dragging=true;
            seek(x);
            return true;
        }
        if(button==0 && !replay.earlier().isEmpty() && hit(x,y,listX(),top+27,left+panelWidth-listX()-10,20)) {
            earlier=!earlier;
            playing=false;
            first=0;
            if(!earlier)centerSelection();
            return true;
        }
        if(!earlier && button==0 && hit(x,y,listX(),top+50,left+panelWidth-listX()-10,17*rows)) {
            int index=first+((int)y-top-50)/17;
            if(index<replay.changes().size()) {
                playing=false;
                timeline.step(index+1);
                return true;
            }
        }
        return super.mouseClicked(x,y,button);
    }

    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if(dragging && button==0){seek(x);return true;}
        return super.mouseDragged(x,y,button,dx,dy);
    }

    @Override public boolean mouseReleased(double x,double y,int button) {
        if(dragging && button==0){dragging=false;return true;}
        return super.mouseReleased(x,y,button);
    }

    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical) {
        if(vertical==0)return false;
        int count=earlier?replay.earlier().size():replay.changes().size();
        first=Math.clamp(first+(vertical>0?-1:1),0,Math.max(0,count-rows));
        return true;
    }

    @Override public boolean keyPressed(int key,int scan,int mods) {
        switch(key) {
            case GLFW.GLFW_KEY_LEFT -> step(-1);
            case GLFW.GLFW_KEY_RIGHT -> step(1);
            case GLFW.GLFW_KEY_HOME -> {playing=false;earlier=false;timeline.reset();centerSelection();}
            case GLFW.GLFW_KEY_END -> {playing=false;earlier=false;timeline.seek(replay.toTick());centerSelection();}
            case GLFW.GLFW_KEY_TAB -> {
                if(replay.earlier().isEmpty())return super.keyPressed(key,scan,mods);
                playing=false;
                earlier=!earlier;
                first=0;
                if(!earlier)centerSelection();
            }
            case GLFW.GLFW_KEY_SPACE -> toggle();
            default -> {return super.keyPressed(key,scan,mods);}
        }
        return true;
    }

    @Override public void renderBackground(GuiGraphics g,int x,int y,float partial) {}

    @Override public void render(GuiGraphics g,int mx,int my,float partial) {
        if(!current())return;
        box(g,0,0,width,height,0xda101611);
        brass(g,left,top,panelWidth,panelHeight);
        bold(g,fit(title.getString(),panelWidth-116),left+10,top+10,GOLD);
        end(g,Board.time(timeline.tick())+" / "+Board.time(replay.toTick()),left+panelWidth-10,top+10,PAPER);
        drawFront(g);
        events(g,mx,my);
        int y=barY();
        int w=panelWidth-20;
        long duration=replay.toTick()-replay.fromTick();
        int filled=duration==0?w:(int)Math.round(w*(timeline.tick()-replay.fromTick())/(double)duration);
        box(g,left+10,y,w,5,LINE);
        box(g,left+10,y,filled,5,SEA);
        box(g,left+8+filled,y-2,4,9,GOLD);
        text(g,fit(get("replay.keys"),w),left+10,y+10,SOFT);
        play.setMessage(Component.translatable(playing?"lastbahmut.03.replay.pause":"lastbahmut.03.replay.play"));
        back.active=timeline.cursor()>0;
        next.active=timeline.cursor()<replay.changes().size();
        play.active=duration>0;
        super.render(g,mx,my,partial);
    }

    private void drawFront(GuiGraphics g) {
        int x=left+10,y=top+50;
        int h=Math.max(32,panelHeight-152);
        int sectors=Math.max(1,mapLength/Grid.depth(mapLength));
        text(g,fit(get("replay.front",timeline.front().size()),mapSize),x,top+32,SEA);
        panel(g,x,y,mapSize,h,INK,LINE);
        for(int i=1;i<sectors;i++)box(g,x+1,y+h*i/sectors,mapSize-2,1,LINE);
        for(int i=1;i<3;i++)box(g,x+mapSize*i/3,y+1,1,h-2,LINE);
        for(var point:timeline.front()) {
            int px=x+Math.clamp((int)((long)point.x()*mapSize/mapWidth),4,mapSize-5);
            int py=y+Math.clamp((int)((long)point.z()*h/mapLength),4,h-5);
            badge(g,px,py,3,SEA,DEEP);
        }
        var selected=timeline.selected();
        if(selected!=null && selected.x()>=0 && selected.z()>=0) {
            int px=x+Math.clamp((int)((long)selected.x()*mapSize/mapWidth),4,mapSize-5);
            int py=y+Math.clamp((int)((long)selected.z()*h/mapLength),4,h-5);
            frame(g,px-4,py-4,9,9,GOLD);
        }
        text(g,fit(get("replay.personal")+" · "+get("outcome.captures")+" "+replay.captures(),mapSize),x,y+h+5,GOLD);
        var service=replay.personal();
        if(service!=null) {
            String aid=get("outcome.aid")+" "+service.bandages()+" / "+service.revivals();
            String cargo=get("outcome.loads")+" "+service.loads()+" / "+service.boxes();
            text(g,fit(aid,mapSize),x,y+h+16,PAPER);
            text(g,fit(cargo,mapSize),x,y+h+27,PAPER);
        }
    }

    private String event(PublicChange change) {
        String title=Component.translatable("lastbahmut.04.replay."+change.kind().name().toLowerCase(Locale.ROOT)).getString();
        if(change.quantity()>0)title+=" · "+change.quantity();
        if(change.personal())title=get("replay.mine",title);
        if(change.x()>=0 && change.z()>=0)title+=" · "+change.x()+" / "+change.z();
        return title;
    }

    private void events(GuiGraphics g,int mx,int my) {
        int x=listX(),w=left+panelWidth-10-x;
        String heading=get(earlier?"replay.events":replay.truncated()?"replay.truncated":"replay.events");
        if(!replay.earlier().isEmpty())heading+="  ›";
        text(g,fit(heading,w),x,top+32,GOLD);
        if(earlier) {
            for(int i=0;i<rows && i+first<replay.earlier().size();i++) {
                var total=replay.earlier().get(first+i);
                String title=Component.translatable("lastbahmut.04.replay."+total.kind().name().toLowerCase(Locale.ROOT)).getString();
                if(total.personal())title=get("replay.mine",title);
                String summary=get("replay.total",total.events(),total.quantity());
                text(g,fit(title,w-len(summary)-8),x,top+54+i*17,PAPER);
                end(g,summary,x+w,top+54+i*17,SOFT);
            }
            return;
        }
        if(replay.changes().isEmpty())text(g,fit(get("replay.noEvents"),w),x,top+50,SOFT);
        for(int i=0;i<rows && i+first<replay.changes().size();i++) {
            int index=i+first,y=top+50+i*17;
            var change=replay.changes().get(index);
            boolean selected=timeline.cursor()==index+1;
            boolean hot=hit(mx,my,x,y,w,17);
            if(selected || hot)box(g,x,y,w,16,selected?HOVER:SURFACE);
            String time=Board.time(change.tick());
            text(g,time,x+4,y+4,SOFT);
            int labelX=x+len(time)+12;
            String name=event(change);
            text(g,fit(name,x+w-labelX-4),labelX,y+4,selected?GOLD:PAPER);
            if(hot && len(name)>x+w-labelX-4)g.renderTooltip(font,Component.literal(name),mx,my);
        }
    }
}

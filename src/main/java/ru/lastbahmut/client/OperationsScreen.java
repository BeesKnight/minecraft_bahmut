package ru.lastbahmut.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.network.Link;
import java.util.ArrayList;
import java.util.List;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.FrontClient.board;

/** Field table. Hit testing uses the same logical coordinates as paint, independently of GUI scale. */
final class OperationsScreen extends Screen {
    private static final List<String> FIGHT=List.of("Отряды","Работы","Снабжение","Разведка","Медицина","Связь","Журнал");
    private static final List<String> WINTER=List.of("Отряды","Работы","Снабжение","Разведка","Медицина","Связь","Журнал","Штаб","Дорога");
    private static final List<String> MILL=List.of("Эвакуация","Груз","Маршрут","Медицина","Связь","Журнал");
    private static final List<String> END=List.of("Итоги","Журнал");
    private record Area(int x,int y,int w,int h,String label,Runnable action) {
        boolean same(Area other) {
            return other!=null && x==other.x && y==other.y && w==other.w && h==other.h
                    && java.util.Objects.equals(label,other.label);
        }
    }
    record Control(double x,double y) {}
    Control visibleControl(String label) {
        for(var a:areas.reversed())if(label.equals(a.label))return new Control((a.x+a.w*.5)*scale,(a.y+a.h*.5)*scale);
        return null;
    }
    private final List<Area> areas=new ArrayList<>();
    final TacticalMap map=new TacticalMap(false);
    final CommandPanel panel=new CommandPanel(this);
    int w,h,mx,my,tab,scroll,scrollMax;
    Board.Gun focusGun;
    Board.Mark focusSite;
    private float scale;
    private int split,top,bottom,focus=-1;
    private boolean layers;
    private String toast="",tip="";
    private long until;
    private GuiGraphics g;

    OperationsScreen(){
        super(Component.literal("Штаб · Последний Бахмут"));
        if(board!=null) {
            panel.limit=board.field().limit();
            tab=landingTab();
        }
    }
    private int landingTab(){
        if(!board.paused() && board.field().casualty() && tabs().contains("Медицина"))return tabs().indexOf("Медицина");
        if(tabs()!=WINTER)return 0;
        if(board.field().transport().aboard())return 8;
        return board.desk().here() || board.field().operation()!=null || board.field().hamlet()!=null?7:0;
    }
    @Override public boolean isPauseScreen() {return false;}
    @Override public void removed() {
        map.remember(board);
        super.removed();
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta){}
    @Override protected void init(){
        double gui=minecraft.getWindow().getGuiScale();
        double unit=Math.max(1,Math.round(Math.min(width*gui/804,height*gui/452)));
        scale=(float)Math.min(unit/gui,Math.min(width/628.,height/352.));
        w=(int)(width/scale);h=(int)(height/scale);
        split=w-Math.clamp(w*34/100,241,338)-10;
        top=77;bottom=h-40;
    }
    void update(Board previous) {
        // Do not run a callback from an older frame against the new revision or a changed roster.
        if(previous==null || previous.revision()!=board.revision() || !previous.squads().equals(board.squads())) {
            areas.clear();
            focus=-1;
        }
        if(previous!=null && previous.field().limit()!=board.field().limit()) panel.limit=board.field().limit();
        if(previous==null || !previous.phase().equals(board.phase()) || previous.member()!=board.member()
                || !previous.campaignId().equals(board.campaignId())) {
            select(landingTab());panel.squad=0;map.tx=map.tz=-1;panel.limit=board.field().limit();
            if(previous==null || !previous.member() && board.member())map.lens=null;
            map.chart=null;
        } else if(previous.paused()!=board.paused() || !previous.field().casualty() && board.field().casualty()) {
            select(landingTab());
        } else if(!previous.field().transport().aboard() && board.field().transport().aboard()) {
            // Return the camera to the road once the server confirms boarding.
            onClose();
        } else if(previous.field().canOpenFront() && !board.field().canOpenFront() && tab==7)scroll=0;
    }
    void feedback(String message){
        if(message.startsWith("Принято секций"))map.draft.clear();
        if(message.startsWith("Голубь отправлен"))panel.comment="";
        toast=message;
        until=System.currentTimeMillis()+3600;
    }
    void select(int page){
        if(page==DeskSection.ROSTER || page==0)panel.rosterPage(page==DeskSection.ROSTER);
        tab=page==DeskSection.ROSTER?0:page;
        scroll=0;focus=-1;layers=false;panel.editing=false;areas.clear();
    }
    List<String> tabs(){
        if(board.member() && board.phase().equals("FINISHED"))return END;
        if(!board.member() || !board.phase().equals("ACTIVE"))return List.of();
        return board.profile().equals("mill")?MILL:board.profile().equals("long")?WINTER:FIGHT;
    }
    void send(String command){Link.command(board.revision(),command);}
    private void aim(){map.tx=map.tz=-1;}
    String target(){
        return map.tx>=0?map.tx+" "+map.tz:minecraft.player.getBlockX()+" "+minecraft.player.getBlockZ();
    }
    private void keyZoom(double factor){map.zoom(map.x+map.w*.5,map.y+map.h*.5,factor);}
    boolean hot(int x,int y,int width,int height){return hit(mx,my,x,y,width,height);}
    void tooltip(String s){tip=s;}
    boolean area(int x,int y,int width,int height,String desc,Runnable action) {
        return area(x,y,width,height,desc,desc,action);
    }
    boolean area(int x,int y,int width,int height,String desc,String label,Runnable action) {
        int n=areas.size();
        if(action!=null)areas.add(new Area(x,y,width,height,label,action));
        boolean over=hot(x,y,width,height) && !(layers && x<split && hit(mx,my,17,top+6,150,119));
        if(over && desc!=null && !desc.isBlank())tip=desc;
        return over || (focus==n && action!=null);
    }
    private void tool(int x,int width,String label,String icon,boolean selected,String desc,Runnable action){
        boolean over=area(x,top-23,width,20,desc,action);
        if(over||selected)box(g,x,top-23,width,20,over?HOVER:SURFACE);
        int color=selected?GOLD:over?PAPER:SOFT;
        if(icon!=null)icon(g,icon,x+10,top-13,color);
        if(!label.isEmpty())mid(g,label,x+(width+(icon==null?0:12))/2,top-17,color);
    }
    private int tabButton(int x,String name,String symbol,boolean active,int choice) {
        int width=len(name)+(symbol==null?15:30);
        boolean hover=area(x,31,width,20,"",()->select(choice));
        if(active || hover)box(g,x,31,width,20,active?PARCHMENT:HOVER);
        if(symbol!=null)icon(g,symbol,x+11,41,active?PRINT:GOLD);
        text(g,name,x+(symbol==null?7:22),37,active?PRINT:hover||symbol!=null?PAPER:SOFT);
        if(active)box(g,x,50,width,2,BRASS);
        return x+width;
    }
    private int navigation(List<String> tabs) {
        boolean winter=tabs==WINTER;
        int current=tab==0 && panel.rosterPage()?DeskSection.ROSTER:tab;
        var group=DeskSection.of(current);
        int pos=10;
        for(var section:DeskSection.values())
            pos=tabButton(pos,section.name,section.icon,section==group,section.pages(winter).getFirst());
        box(g,pos+5,35,1,13,BRASS);
        pos+=11;
        if(group!=null)for(int page:group.pages(winter)) {
            String name=switch(page) {
                case 0 -> "Приказы";
                case 7 -> "Операция";
                case DeskSection.ROSTER -> "Состав";
                default -> tabs.get(page);
            };
            pos=tabButton(pos,name,null,page==current,page);
        }
        return tabButton(pos+4,"Журнал","paper",tab==DeskSection.JOURNAL,DeskSection.JOURNAL);
    }
    private void frameTop() {
        box(g,0,0,w,h,INK);
        box(g,0,0,w,31,DEEP);
        box(g,0,29,w,1,BRASS);
        box(g,0,30,w,1,LINE);
        badge(g,20,15,11,INK,BRASS);
        icon(g,"priority",20,15,GOLD);
        box(g,17,22,7,1,BRASS);
        bold(g,"ПОСЛЕДНИЙ БАХМУТ",38,11,PAPER);
        int col=38+len("ПОСЛЕДНИЙ БАХМУТ")+29;
        box(g,col-10,9,1,13,LINE);
        String profile=board.profile().isBlank()?panel.profile:board.profile();
        icon(g,"pin",col+3,15,GOLD);text(g,Board.title(profile),col+14,11,GOLD);
        if(profile.equals("long") && board.member()) {
            var sky=ru.lastbahmut.campaign.Winter.at(board.ticks());
            int a=col+len(Board.title(profile))+39;
            if(a+len(sky.now().title)+10<w-268) {
                String icon=switch(sky.now()) {case CLEAR->"sun";case SNOW->"frost";default->"storm";};
                icon(g,icon,a,15,BLUE);
                text(g,sky.now().title,a+10,11,BLUE);
            }
        }
        String time=Board.time(board.ticks());
        int right=w-42;
        boolean close=area(w-32,4,23,23,"Закрыть штаб",this::onClose);
        if(close)box(g,w-32,4,23,23,HOVER);
        icon(g,"close",w-21,15,close?GOLD:SOFT);
        box(g,right+1,7,1,17,LINE);end(g,time,right-10,11,PAPER);
        icon(g,"clock",right-19-len(time),15,GOLD);
        String people=board.players()+" / 12";
        end(g,people,right-83,11,PAPER);icon(g,"friend",right-93-len(people),15,SEA);
        String ready=board.paused()?"ПАУЗА":switch(board.phase()){
            case "ACTIVE"->board.field().workshop().preparation()?"СБОР СИЛ":"В БОЮ";case "BUILDING"->"ПОДГОТОВКА"; case "FINISHED"->"ЗАВЕРШЕНО";default->"СБОР";
        };
        end(g,ready,right-155,11,board.paused()?GOLD:SEA);
        box(g,right-165-len(ready),13,4,4,board.paused()?GOLD:SEA);
        box(g,0,31,w,21,PANEL);box(g,0,51,w,1,LINE);
        var tabs=tabs();
        int lastTab=0;
        if(tabs.isEmpty()) {
            text(g,"ШТАБ",12,37,GOLD);
            text(g,board.phase().equals("EMPTY")?" /  Новая операция":" /  "+board.headline(),46,37,SOFT);
        } else if(tabs==FIGHT || tabs==WINTER) {
            lastTab=navigation(tabs);
        } else {
            lastTab=10;
            for(int i=0;i<tabs.size();i++)lastTab=tabButton(lastTab,tabs.get(i),null,i==tab,i);
        }
        if(board.member()){
            String role=Board.ROLES.get(Math.max(0,Board.KITS.indexOf(board.kit())));
            if(w>725 && board.leader())role+="   ·   Ведущий";
            if(lastTab+len(role)+20<w)end(g,role,w-13,37,SOFT);
        }
    }
    private void tools() {
        box(g,10,top-23,split-14,22,PANEL);
        tool(10,58,"Слои","layers",layers,"Настроить слои карты",()->layers=!layers);
        tool(70,70,"К себе","intel",false,"Центрировать на игроке",()->map.focus(board));
        tool(142,60,"Район",null,false,"Вернуть исходный масштаб",()->map.region(board));
        tool(204,63,"Фронт","crop",map.lens.overview(),"Показать весь фронт",map.lens::all);
        int r=split-4;
        tool(r-22,22,"+",null,false,"Приблизить",()->keyZoom(1.34));
        tool(r-91,22,"-",null,false,"Отдалить",()->keyZoom(1/1.34));
        mid(g,Math.round(map.lens.scale()*100)+"%",r-46,top-17,GOLD);
    }
    private void layerMenu() {
        int u=17,v=top+6;
        panel(g,u,v,150,119,DEEP,EDGE);
        String[] names={"Объекты","Союзники и обозы","Разведданные","Маршруты","Координатная сетка"};
        boolean[] active={TacticalMap.sites,TacticalMap.forces,TacticalMap.intel,TacticalMap.routes,TacticalMap.grid};
        for(int i=0;i<5;i++){
            int y=v+5+22*i;int j=i;
            areas.add(new Area(u+4,y,142,21,names[i],()->{
                switch(j) {
                    case 0->TacticalMap.sites=!TacticalMap.sites;
                    case 1->TacticalMap.forces=!TacticalMap.forces;
                    case 2->TacticalMap.intel=!TacticalMap.intel;
                    case 3->TacticalMap.routes=!TacticalMap.routes;
                    case 4->TacticalMap.grid=!TacticalMap.grid;
                }
            }));
            if(hot(u+4,y,142,21))box(g,u+4,y,142,21,HOVER);
            frame(g,u+10,y+5,11,11,active[i]?SEA:EDGE);
            if(active[i])icon(g,"check",u+15,y+10,SEA);
            text(g,names[i],u+28,y+6,active[i]?PAPER:SOFT);
        }
    }
    private void footer(){
        int v=bottom+1;
        box(g,10,v,split-14,16,PANEL);
        boolean cursor=map.inside(mx,my)&&map.lens.contains(mx-map.x,my-map.y);
        int u=cursor?map.wx(mx):(int)map.lens.x(),z=cursor?map.wz(my):(int)map.lens.z();
        text(g,"X "+u+"   Z "+z,16,v+4,PAPER);
        if(map.tx>=0){
            String aim="Цель   "+map.tx+" / "+map.tz+"   ×";
            int a=split-len(aim)-14;
            if(area(a-6,v,len(aim)+12,16,"Снять цель",this::aim))box(g,a-5,v,len(aim)+10,16,HOVER);
            text(g,aim,a,v+4,GOLD);
        }else end(g,map.chart.map.width()+" × "+map.chart.map.length()+" бл.",split-11,v+4,SOFT);
        box(g,0,h-19,w,19,DEEP);
        String help="ЛКМ  цель     Тянуть  сдвиг     Колесо  масштаб     ПКМ  метка";
        if(w>=760)help+="     "+FrontClient.MAP.getTranslatedKeyMessage().getString()+"  миникарта";
        if(w>=825 && !board.squads().isEmpty())help+="     "+FrontClient.WHEEL.getTranslatedKeyMessage().getString()+"  приказ";
        if(map.draft.active && map.draft.tool!=null)help="ЛКМ  чертёж     ПКМ  секция     R  поворот     СКМ  сдвиг     Del  сброс";
        help=fit(help,w-(board.member()?205:24));
        if(!FieldReport.preview(this,g,w-205,h-13))text(g,help,12,h-13,SOFT);
        if(board.member()){
            boolean out=area(w-111,h-19,104,19,"Вернуться с исходными вещами",()->send("leave"));
            end(g,"Покинуть отряд",w-12,h-13,out?RED:SOFT);
            if(board.leader() && board.phase().equals("ACTIVE") && !board.field().stalled()) {
                boolean pause=area(w-190,h-19,73,19,"Пауза всей операции",()->send(board.paused()?"pause off":"pause on"));
                end(g,board.paused()?"Продолжить":"Пауза",w-122,h-13,pause?PAPER:GOLD);
            }
        }
        if(until>System.currentTimeMillis()) {
            String s=fit(toast,split-52); int bx=(split-len(s))/2;
            panel(g,bx-9,bottom-34,len(s)+18,22,DEEP,GOLD);
            text(g,s,bx,bottom-27,PAPER);
        }
    }

    @Override public void render(GuiGraphics graphics,int mouseX,int mouseY,float delta) {
        if(board==null || minecraft.player==null)return;
        g=graphics;mx=(int)(mouseX/scale);my=(int)(mouseY/scale);
        var last=focus>=0 && focus<areas.size()?areas.get(focus):null;
        areas.clear();tip="";
        g.pose().pushPose();g.pose().scale(scale,scale,1);
        g.drawManaged(()->{
            frameTop();
            map.bounds(board.profile().isBlank()?panel.profile:board.profile(),10,top,split-14,bottom-top);
            if(focusGun!=null && map.lens!=null){map.draft.focusGun(focusGun);focusGun=null;}
            if(focusSite!=null && map.lens!=null) {
                map.tx=focusSite.x();map.tz=focusSite.z();
                map.lens.near(map.tx,map.tz,300);
                focusSite=null;
            }
            map.selected=panel.squad>0 && panel.squad<=board.squads().size()?board.squads().get(panel.squad-1):0;
            map.draft.active=board.member() && board.phase().equals("ACTIVE") && !board.profile().equals("mill")
                    && tab==1 && panel.page==0;
            map.draft.aiming=board.member() && board.phase().equals("ACTIVE") && !board.profile().equals("mill")
                    && tab==1 && panel.page==2;
            map.paint(g,board,mx,my,scale);
            corners(g,10,top,split-14,bottom-top);
            if(!layers && map.inside(mx,my) && !map.overOverview(mx,my))tip=map.hint;
            tools();
            panel.render(g,split,top-23,w-split-10,bottom+17,scale);
            footer();
            if(layers)layerMenu();
            if(!tip.isBlank()) {
                String s=fit(tip,w-32);int u=Math.clamp(mx+10,5,w-len(s)-17);
                int v=my+26<h?my+9:my-21;
                panel(g,u,v,len(s)+12,18,DEEP,EDGE);text(g,s,u+6,v+5,PAPER);
            }
        });
        g.pose().popPose();
        // A live update can move an unrelated action under a keyboard selection.
        if(focus>=0 && (focus>=areas.size() || !areas.get(focus).same(last)))focus=-1;
    }
    @Override public boolean mouseClicked(double x,double y,int key) {
        panel.editing=false;
        double u=x/scale,v=y/scale;
        if(layers && !hit(u,v,17,top+6,150,119)){
            layers=false;return true;
        }
        focus=-1;
        if(key==0) for(var region:areas.reversed()){
            if(hit(u,v,region.x,region.y,region.w,region.h)){
                region.action.run();
                return true;
            }
        }
        return !layers && map.lens!=null && map.press(u,v,key);
    }
    @Override public boolean mouseReleased(double x,double y,int key){return map.release(x/scale,y/scale);}
    @Override public boolean mouseDragged(double x,double y,int key,double dx,double dy){
        return map.drag(x/scale,y/scale);
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        if(layers||map.lens==null)return true;
        double u=x/scale,v=y/scale;
        if(map.inside(u,v))map.zoom(u,v,Math.pow(1.23,Math.clamp(dy,-5.,5.)));
        else scroll=Math.clamp(scroll-(int)Math.signum(dy)*27,0,scrollMax);
        return true;
    }
    @Override public boolean charTyped(char ch,int mods) {
        if(!panel.editing)return super.charTyped(ch,mods);
        if(panel.comment.length()<80 && ch!='§' && !Character.isISOControl(ch) && !Character.isSurrogate(ch))
            panel.comment+=ch;
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(panel.editing) {
            if(key==GLFW.GLFW_KEY_ESCAPE || key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_TAB)
                panel.editing=false;
            if(key==GLFW.GLFW_KEY_BACKSPACE && !panel.comment.isEmpty())
                panel.comment=panel.comment.substring(0,panel.comment.length()-1);
            return true;
        }
        if(key==GLFW.GLFW_KEY_ESCAPE&&layers){layers=false;return true;}
        if(FrontClient.OPEN.matches(key,scan)){if(!FieldBindings.blocked(FrontClient.OPEN))onClose();return true;}
        if(FrontClient.MAP.matches(key,scan)){if(!FieldBindings.blocked(FrontClient.MAP))FrontClient.toggle();return true;}
        if(map.lens==null)return super.keyPressed(key,scan,mods);
        if(key==GLFW.GLFW_KEY_TAB && !areas.isEmpty()){
            focus=Math.floorMod(focus+(hasShiftDown()?-1:1),areas.size());return true;
        }
        if(key==GLFW.GLFW_KEY_ENTER && focus>=0 && focus<areas.size()){
            areas.get(focus).action.run();return true;
        }
        if(map.draft.active && map.draft.tool!=null){
            if(key==GLFW.GLFW_KEY_R){map.draft.rotate();return true;}
            if(key==GLFW.GLFW_KEY_DELETE){map.draft.clear();return true;}
            if(key==GLFW.GLFW_KEY_ESCAPE){map.draft.stop();return true;}
        }
        switch(key) {
            case GLFW.GLFW_KEY_EQUAL,GLFW.GLFW_KEY_KP_ADD->keyZoom(1.3);
            case GLFW.GLFW_KEY_MINUS,GLFW.GLFW_KEY_KP_SUBTRACT->keyZoom(1/1.3);
            case GLFW.GLFW_KEY_HOME->map.focus(board);
            case GLFW.GLFW_KEY_LEFT->map.lens.pan(30,0);
            case GLFW.GLFW_KEY_RIGHT->map.lens.pan(-30,0);
            case GLFW.GLFW_KEY_UP->map.lens.pan(0,30);
            case GLFW.GLFW_KEY_DOWN->map.lens.pan(0,-30);
            case GLFW.GLFW_KEY_DELETE->aim();
            default->{return super.keyPressed(key,scan,mods);}
        }
        return true;
    }
}

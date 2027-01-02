package ru.lastbahmut.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.desk.DeskPage;
import static ru.lastbahmut.client.desk.DeskPage.*;
import static ru.lastbahmut.client.ui.Texts.get;
import ru.lastbahmut.network.Link;
import ru.lastbahmut.client.DeskInput.Area;
import java.util.List;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.FrontClient.board;

/** Field table. Hit testing uses the same logical coordinates as paint, independently of GUI scale. */
final class OperationsScreen extends Screen {
    private record Bookmark(int page,int scroll,Area focus) {}
    private record Confirmation(String description,String command,long revision,long opened) {}
    private final java.util.Map<Integer,Bookmark> locations=new java.util.HashMap<>();
    private Area restore;
    private Confirmation confirmation;
    private String lastCommand="";
    private long lastPress;
    private final DeskInput input=new DeskInput();
    private DeskInput.Cursor cursor;
    private boolean drawingPanel,drawingConfirmation;
    record Control(double x,double y) {}
    Control visibleControl(String label) {
        for(var a:input.frontFirst())if(label.equals(a.label()))
            return new Control((a.x()+a.w()*.5)*scale,(a.y()+a.h()*.5)*scale);
        return null;
    }
    final TacticalMap map=new TacticalMap(false);
    final CommandPanel panel=new CommandPanel(this);
    int w,h,mx,my,tab,scroll,scrollMax;
    Board.Gun focusGun;
    Board.Mark focusSite;
    Board.Mark focusObject;
    private Area inspectionFocus;

    void beginInspection() {
        inspectionFocus=input.layers()?null:input.focused();
        input.unfocus();
    }

    void endInspection() {
        restore=inspectionFocus;
        inspectionFocus=null;
    }
    private float scale;
    private int split,top,bottom;
    private String toast="",tip="";
    private long until;
    private GuiGraphics g;

    OperationsScreen(){
        super(Component.translatable("lastbahmut.03.desk.title"));
        if(board!=null) {
            panel.limit=board.field().limit();
            tab=landingTab();
        }
    }
    private int landingTab(){
        if(!board.paused() && board.field().casualty() && tabs().contains(CARE))return tabs().indexOf(CARE);
        if(tabs()!=WINTER)return 0;
        if(board.field().transport().aboard())return 8;
        return board.desk().here() || board.field().operation()!=null || board.field().hamlet()!=null?7:0;
    }
    @Override public boolean isPauseScreen() {return false;}
    @Override public void removed() {
        var selected=input.layers()?null:input.focused();
        cancelInput();
        restore=selected;
        input.reset();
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
        input.reset();
        cursor=null;
    }
    void update(Board previous) {
        boolean reset=previous==null || !previous.phase().equals(board.phase()) || previous.member()!=board.member()
                || !previous.campaignId().equals(board.campaignId());
        boolean roster=reset || !previous.squads().equals(board.squads())
                || !previous.field().roster().equals(board.field().roster()) || previous.leader()!=board.leader();
        boolean yardChanged=reset || !java.util.Objects.equals(previous.field().yard(),board.field().yard());
        if(!reset && yardChanged && tab==2) {
            var before=previous.field().yard();
            var after=board.field().yard();
            if(before==null || after==null || before.offer()!=after.offer())scroll=0;
        }
        if(roster || yardChanged || previous.revision()!=board.revision() || previous.field().casualty()!=board.field().casualty()
                || !previous.field().commands().equals(board.field().commands())
                || !previous.field().workshop().guns().equals(board.field().workshop().guns())
                || previous.field().mail().destination()!=board.field().mail().destination()
                || previous.field().mail().latest()!=board.field().mail().latest()
                || previous.paused()!=board.paused() || previous.field().stalled()!=board.field().stalled()) {
            restore=roster || yardChanged || input.layers()?null:input.focused();
            if(!input.layers())input.clear();
            if(confirmation!=null) {
                cancelInput();
                feedback(get("desk.label.conditions_changed_select_the_action_aga"));
            }
        }
        if(!reset && previous.revision()!=board.revision())panel.reconcile(previous);
        panel.refresh(reset,roster);
        if(previous!=null && previous.field().limit()!=board.field().limit()) panel.limit=board.field().limit();
        if(reset) {
            locations.clear();
            cancelInput();
            map.draft.stop();
            lastCommand="";
            select(landingTab());panel.squad=0;map.tx=map.tz=-1;panel.limit=board.field().limit();
            if(previous==null || !previous.member() && board.member())map.lens=null;
            map.chart=null;
            locations.clear();
        } else if(previous.paused()!=board.paused() || previous.field().casualty()!=board.field().casualty()
                || previous.field().stalled()!=board.field().stalled()) {
            cancelInput();
            locations.clear();
            select(landingTab());
        } else if(!previous.field().transport().aboard() && board.field().transport().aboard()) {
            // Return the camera to the road once the server confirms boarding.
            onClose();
        } else if(previous.field().canOpenFront() && !board.field().canOpenFront() && tab==7)scroll=0;
    }
    void feedback(String message){
        toast=message;
        until=System.currentTimeMillis()+3600;
    }
    private int currentPage(){return tab==0 && panel.rosterPage()?DeskSection.ROSTER:tab;}
    void cancelInput(){
        confirmation=null;
        map.cancelGesture();
        panel.editing=false;
        panel.cancelAction();
        input.layers(false);
        if(minecraft!=null && !minecraft.isWindowActive())input.reset();
        cursor=null;
        restore=null;
    }
    void select(int page){
        boolean object=panel.closeObject();
        if(page!=currentPage())locations.put(currentPage(),new Bookmark(currentPage(),scroll,object || input.layers()?null:input.focused()));
        cancelInput();
        if(page==DeskSection.ROSTER || page==0)panel.rosterPage(page==DeskSection.ROSTER);
        tab=page==DeskSection.ROSTER?0:page;
        var state=locations.get(page);
        scroll=state==null?0:state.scroll;
        restore=state==null?null:state.focus;
    }
    List<DeskPage> tabs(){return DeskPage.pages(board.member(),board.phase(),board.profile());}
    void send(String command){
        if(confirmation!=null || !minecraft.isWindowActive())return;
        long now=net.minecraft.Util.getMillis();
        if(command.equals(lastCommand) && now-lastPress<350)return;
        lastCommand=command;
        lastPress=now;
        input.clear();
        restore=null;
        Link.command(board.revision(),command);
    }
    void confirm(String description,String command) {
        map.cancelGesture();
        input.layers(true);
        cursor=null;
        restore=null;
        confirmation=new Confirmation(description,command,board.revision(),net.minecraft.Util.getMillis());
    }
    private void confirmDialog() {
        var pending=confirmation;
        drawingConfirmation=true;
        tip="";
        box(g,0,0,w,h,0xa8000000);
        int width=Math.min(w-32,334),u=(w-width)/2;
        var lines=FONT.split(Component.literal(pending.description),width-28);
        int height=67+11*lines.size(),v=(h-height)/2;
        panel(g,u,v,width,height,DEEP,BRASS);
        ru.lastbahmut.client.uniform.FieldIcon.DANGER.draw(g,u+12,v+9);
        bold(g,get("desk.label.confirm_action"),u+31,v+11,GOLD);
        int y=v+28;
        for(var line:lines){g.drawString(FONT,line,u+14,y,PAPER,false);y+=11;}
        int bw=(width-36)/2;
        y=v+height-29;
        boolean cancel=area(u+12,y,bw,20,"",get("desk.label.cancel_2"),this::cancelInput);
        panel(g,u+12,y,bw,20,cancel?HOVER:SURFACE,cancel?GOLD:LINE);
        mid(g,get("desk.label.cancel_2"),u+12+bw/2,y+6,PAPER);
        boolean ready=net.minecraft.Util.getMillis()-pending.opened>=350;
        int right=u+width-12-bw;
        boolean accept=area(right,y,bw,20,"",get("desk.label.confirm"),()->{
            if(!ready || pending!=confirmation || pending.revision!=board.revision())return;
            cancelInput();
            send(pending.command);
        });
        panel(g,right,y,bw,20,accept?0xff703832:SURFACE,accept?GOLD:LINE);
        mid(g,get("desk.label.confirm"),right+bw/2,y+6,ready?RED:SOFT);
        drawingConfirmation=false;
    }
    private void aim(){cursor=null;map.clearSelection();panel.closeObject();}
    String target(){
        return map.tx>=0?map.tx+" "+map.tz:minecraft.player.getBlockX()+" "+minecraft.player.getBlockZ();
    }
    private void keyZoom(double factor){
        map.zoom(cursor==null?map.x+map.w*.5:map.sx(cursor.x()),cursor==null?map.y+map.h*.5:map.sy(cursor.z()),factor);
    }
    boolean hot(int x,int y,int width,int height){return !input.layers() && hit(mx,my,x,y,width,height);}
    void tooltip(String s){if(!input.layers())tip=s;}
    boolean area(int x,int y,int width,int height,String desc,Runnable action) {
        return area(x,y,width,height,desc,desc,action);
    }
    boolean area(int x,int y,int width,int height,String desc,String label,Runnable action) {
        if(input.layers()!=drawingConfirmation)return false;
        boolean selected=input.add(new Area(x,y,width,height,label,drawingPanel,action),drawingConfirmation);
        boolean over=hit(mx,my,x,y,width,height);
        if((over || selected) && desc!=null && !desc.isBlank())tip=desc;
        return over || selected;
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
        boolean hover=area(x,31,width,20,"",name,()->select(choice));
        if(active || hover)box(g,x,31,width,20,active?PARCHMENT:HOVER);
        if(symbol!=null)icon(g,symbol,x+11,41,active?PRINT:GOLD);
        text(g,name,x+(symbol==null?7:22),37,active?PRINT:hover||symbol!=null?PAPER:SOFT);
        if(active)box(g,x,50,width,2,BRASS);
        return x+width;
    }
    private int navigation(List<DeskPage> tabs) {
        boolean winter=tabs==WINTER;
        int current=tab==0 && panel.rosterPage()?DeskSection.ROSTER:tab;
        var group=DeskSection.of(current);
        int pos=10;
        for(var section:DeskSection.values())
            pos=tabButton(pos,get(section.key),section.icon,section==group,section.pages(winter).getFirst());
        if(group==null || group.pages(winter).size()==1)return pos;
        box(g,pos+5,35,1,13,BRASS);
        pos+=11;
        for(int page:group.pages(winter)) {
            String name=switch(page) {
                case 0 -> get("desk.label.orders");
                case 7 -> get("desk.label.operation");
                case 2 -> get("desk.label.logistics");
                case DeskSection.JOURNAL -> get("desk.journal");
                case DeskSection.ROSTER -> get("desk.label.roster");
                default -> get(tabs.get(page).key);
            };
            pos=tabButton(pos,name,null,page==current,page);
        }
        return pos;
    }
    private void frameTop() {
        box(g,0,0,w,h,INK);
        box(g,0,0,w,31,DEEP);
        box(g,0,29,w,1,BRASS);
        box(g,0,30,w,1,LINE);
        badge(g,20,15,11,INK,BRASS);
        icon(g,"priority",20,15,GOLD);
        box(g,17,22,7,1,BRASS);
        bold(g,get("desk.label.last_bahmut"),38,11,PAPER);
        int col=38+len(get("desk.label.last_bahmut"))+29;
        box(g,col-10,9,1,13,LINE);
        String profile=board.profile().isBlank()?panel.profile:board.profile();
        icon(g,"pin",col+3,15,GOLD);text(g,get("desk.profile."+profile),col+14,11,GOLD);
        if(profile.equals("long") && board.member()) {
            var sky=ru.lastbahmut.campaign.Winter.at(board.ticks());
            int a=col+len(get("desk.profile."+profile))+39;
            if(a+len(get("desk.weather."+sky.now().name().toLowerCase(java.util.Locale.ROOT)))+10<w-268) {
                String icon=switch(sky.now()) {case CLEAR->"sun";case SNOW->"frost";default->"storm";};
                icon(g,icon,a,15,BLUE);
                text(g,get("desk.weather."+sky.now().name().toLowerCase(java.util.Locale.ROOT)),a+10,11,BLUE);
            }
        }
        String time=Board.time(board.ticks());
        int right=w-42;
        boolean close=area(w-32,4,23,23,get("desk.label.close_hq"),this::onClose);
        if(close)box(g,w-32,4,23,23,HOVER);
        icon(g,"close",w-21,15,close?GOLD:SOFT);
        box(g,right+1,7,1,17,LINE);end(g,time,right-10,11,PAPER);
        icon(g,"clock",right-19-len(time),15,GOLD);
        String people=board.players()+" / 12";
        end(g,people,right-83,11,PAPER);icon(g,"friend",right-93-len(people),15,SEA);
        String ready=board.paused()?get("desk.label.paused"):switch(board.phase()){
            case "ACTIVE"->board.field().workshop().preparation()?get("desk.label.muster"):get("desk.label.in_battle");case "BUILDING"->get("desk.label.preparing_2"); case "FINISHED"->get("desk.label.finished");default->get("desk.label.assembly");
        };
        end(g,ready,right-155,11,board.paused()?GOLD:SEA);
        box(g,right-165-len(ready),13,4,4,board.paused()?GOLD:SEA);
        box(g,0,31,w,21,PANEL);box(g,0,51,w,1,LINE);
        var tabs=tabs();
        int lastTab=0;
        if(tabs.isEmpty()) {
            text(g,get("desk.label.hq_2"),12,37,GOLD);
            text(g,board.phase().equals("EMPTY")?get("desk.label.new_operation"):" /  "+board.headline(),46,37,SOFT);
        } else if(tabs==STANDARD || tabs==WINTER) {
            lastTab=navigation(tabs);
        } else {
            lastTab=10;
            for(int i=0;i<tabs.size();i++)lastTab=tabButton(lastTab,get(tabs.get(i).key),null,i==tab,i);
        }
        if(board.member()){
            String role=get("desk.role."+board.kit());
            if(w>725 && board.leader())role+=get("desk.label.leader");
            if(lastTab+len(role)+20<w)end(g,role,w-13,37,SOFT);
        }
    }
    private void tools() {
        box(g,10,top-23,split-14,22,PANEL);
        tool(10,58,get("desk.label.layers"),"layers",input.layers() && confirmation==null,get("desk.label.map_layers"),()->{
            map.cancelGesture();
            cursor=null;
            input.layers(true);
        });
        tool(70,70,get("desk.label.me"),"intel",false,get("desk.label.centre_on_me"),()->map.focus(board));
        tool(142,60,get("desk.label.region"),null,false,get("desk.label.reset_zoom"),()->map.region(board));
        tool(204,63,get("desk.label.front"),"crop",map.lens.overview(),get("desk.label.view_the_whole_front"),map.lens::all);
        int r=split-4;
        tool(r-22,22,"+",null,false,get("desk.label.zoom_in"),()->keyZoom(1.34));
        tool(r-91,22,"-",null,false,get("desk.label.zoom_out"),()->keyZoom(1/1.34));
        mid(g,Math.round(map.lens.scale()*100)+"%",r-46,top-17,GOLD);
    }
    private void layerMenu() {
        int u=17,v=top+6;
        panel(g,u,v,150,185,DEEP,EDGE);
        String[] names={get("desk.label.sites"),get("desk.label.allies_and_convoys"),get("desk.label.intel"),get("desk.label.routes"),get("desk.label.grid")};
        boolean[] active={TacticalMap.sites,TacticalMap.forces,TacticalMap.intel,TacticalMap.routes,TacticalMap.grid};
        for(int i=0;i<5;i++){
            int y=v+5+22*i;int j=i;
            boolean selected=input.add(new Area(u+4,y,142,21,names[i],false,()->{
                switch(j) {
                    case 0->TacticalMap.sites=!TacticalMap.sites;
                    case 1->TacticalMap.forces=!TacticalMap.forces;
                    case 2->TacticalMap.intel=!TacticalMap.intel;
                    case 3->TacticalMap.routes=!TacticalMap.routes;
                    case 4->TacticalMap.grid=!TacticalMap.grid;
                }
            }),true);
            if(selected || hit(mx,my,u+4,y,142,21))box(g,u+4,y,142,21,HOVER);
            frame(g,u+10,y+5,11,11,active[i]?SEA:EDGE);
            if(active[i])icon(g,"check",u+15,y+10,SEA);
            text(g,names[i],u+28,y+6,active[i]?PAPER:SOFT);
        }
        String[] moves={get("desk.label.my_squad"),get("desk.label.latest_event"),get("desk.label.clear_selection")};
        for(int i=0;i<3;i++){
            int y=v+115+22*i,j=i;
            boolean over=input.add(new Area(u+4,y,142,21,moves[i],false,()->{
                if(j==0)map.focusSquad(board);
                else if(j==1)map.focusEvent(board);
                else aim();
                input.layers(false);
            }),true) || hit(mx,my,u+4,y,142,21);
            if(over)box(g,u+4,y,142,21,HOVER);
            text(g,moves[i],u+10,y+6,over?PAPER:GOLD);
        }
    }
    private void footer(){
        int v=bottom+1;
        box(g,10,v,split-14,16,PANEL);
        boolean hover=map.inside(mx,my)&&map.lens.contains(mx-map.x,my-map.y);
        int u=cursor!=null?cursor.x():hover?map.wx(mx):(int)map.lens.x();
        int z=cursor!=null?cursor.z():hover?map.wz(my):(int)map.lens.z();
        text(g,"X "+u+"   Z "+z,16,v+4,cursor==null?PAPER:SEA);
        if(map.tx>=0){
            String aim=get("desk.label.target")+map.tx+" / "+map.tz+"   ×";
            int a=split-len(aim)-14;
            if(area(a-6,v,len(aim)+12,16,get("desk.label.clear_target"),this::aim))box(g,a-5,v,len(aim)+10,16,HOVER);
            text(g,aim,a,v+4,GOLD);
        }else end(g,map.chart.map.width()+" × "+map.chart.map.length()+get("desk.label.blocks"),split-11,v+4,SOFT);
        box(g,0,h-19,w,19,DEEP);
        String help=map.help();
        if(w>=760)help+="     "+FieldBindings.keyName(FrontClient.MAP)+get("desk.label.minimap");
        if(w>=825 && !board.squads().isEmpty())help+="     "+FieldBindings.keyName(FrontClient.WHEEL)+get("desk.label.order_2");
        if(confirmation!=null)help=get("desk.keys.confirm");
        else if(input.layers())help=get("desk.keys.layers");
        else if(cursor!=null)help=get("desk.keys.cursor");
        else if(input.focused()!=null)help=get("desk.keys.focus");
        else if(map.draft.active && map.draft.tool!=null)help=get("desk.label.left_draw_right_section_r_rotate_middle");
        else if(scrollMax>0)help=get("desk.keys.scroll");
        help=fit(help,w-(board.member()?205:24));
        if(input.layers() || cursor!=null || input.focused()!=null || !FieldReport.preview(this,g,w-205,h-13))text(g,help,12,h-13,SOFT);
        if(board.member()){
            boolean out=area(w-111,h-19,104,19,get("desk.label.return_with_original_gear"),()->confirm(get("desk.label.leave_the_unit_and_recover_your_original"),"leave"));
            end(g,get("desk.label.leave_unit"),w-12,h-13,out?RED:SOFT);
            if(board.leader() && board.phase().equals("ACTIVE") && !board.field().stalled()) {
                boolean pause=area(w-190,h-19,73,19,get("desk.label.pause_the_whole_operation"),()->send(board.paused()?"pause off":"pause on"));
                end(g,board.paused()?get("desk.label.resume"):get("desk.label.pause"),w-122,h-13,pause?PAPER:GOLD);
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
        input.begin();tip="";
        g.pose().pushPose();g.pose().scale(scale,scale,1);
        g.drawManaged(()->{
            frameTop();
            map.bounds(board.profile().isBlank()?panel.profile:board.profile(),10,top,split-14,bottom-top);
            if(focusGun!=null && map.lens!=null){map.surface();map.draft.focusGun(focusGun);focusGun=null;}
            if(focusObject!=null && map.lens!=null) {
                panel.inspect(focusObject);
                focusObject=null;
            }
            if(focusSite!=null && map.lens!=null) {
                map.surface();
                map.tx=focusSite.x();map.tz=focusSite.z();
                map.lens.near(map.tx,map.tz,300);
                focusSite=null;
            }
            map.selected=panel.squad>0 && panel.squad<=board.squads().size()?board.squads().get(panel.squad-1):0;
            boolean work=board.member() && board.phase().equals("ACTIVE") && !board.profile().equals("mill")
                    && tab==1 && map.floor()==0 && !board.paused() && !board.field().casualty() && !board.field().stalled();
            map.draft.active=work && panel.page==0;
            map.draft.aiming=work && panel.page==2;
            map.paint(g,board,mx,my,scale);
            corners(g,10,top,split-14,bottom-top);
            if(cursor!=null)crosshair();
            if(!input.layers() && map.inside(mx,my) && !map.overOverview(mx,my))tip=map.hint;
            tools();
            drawingPanel=true;
            panel.render(g,split,top-23,w-split-10,bottom+17,scale);
            drawingPanel=false;
            footer();
            if(confirmation!=null)confirmDialog();
            else if(input.layers())layerMenu();
            input.end(scroll);
            if(restore!=null) {
                // A bookmark only restores focus on the same visible, enabled control.
                input.unfocus();
                for(var area:input.frontFirst().reversed()) {
                    input.navigate(DeskInput.Key.NEXT,0,0,0,0);
                    if(area.same(restore))break;
                }
                if(!restore.same(input.focused()))input.unfocus();
                restore=null;
            }
            var selected=input.focused();
            if(selected!=null)frame(g,selected.x(),selected.y(),selected.w(),selected.h(),GOLD);
            if(!tip.isBlank() && cursor==null && !input.layers()) {
                var lines=FONT.split(Component.literal(tip),Math.min(350,w-30));
                int tw=lines.stream().mapToInt(line->FONT.width(line)).max().orElse(0)+12;
                int th=lines.size()*11+8;
                int anchor=selected!=null?selected.x():mx;
                int base=selected!=null?selected.y():my;
                int offset=selected!=null?selected.h()+3:9;
                int u=Math.clamp(anchor+10,5,w-tw-5);
                int v=base+offset+th<h?base+offset:Math.max(4,base-th-4);
                panel(g,u,v,tw,th,DEEP,EDGE);
                for(var line:lines){g.drawString(FONT,line,u+6,v+5,PAPER,false);v+=11;}
            }
        });
        g.pose().popPose();
    }
    @Override public boolean mouseClicked(double x,double y,int key) {
        if(!minecraft.isWindowActive())return false;
        panel.editing=false;
        cursor=null;
        input.unfocus();
        double u=x/scale,v=y/scale;
        if(!map.inside(u,v))map.cancelGesture();
        if(confirmation!=null && key==1){cancelInput();return true;}
        if(confirmation==null && input.layers() && !hit(u,v,17,top+6,150,185)){
            cancelInput();return true;
        }
        if(key==0)for(var a:input.frontFirst()){
            if(hit(u,v,a.x(),a.y(),a.w(),a.h())){
                a.action().run();
                return true;
            }
        }
        return input.layers() || map.lens!=null && map.press(u,v,key);
    }
    @Override public boolean mouseReleased(double x,double y,int key){return input.layers() || map.release(x/scale,y/scale,key);}
    @Override public boolean mouseDragged(double x,double y,int key,double dx,double dy){
        return input.layers() || map.drag(x/scale,y/scale,key);
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        if(input.layers()||map.lens==null)return true;
        cursor=null;
        input.clear();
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
    private void crosshair() {
        int u=Math.clamp(map.sx(cursor.x()),map.x+1,map.x+map.w-2);
        int v=Math.clamp(map.sy(cursor.z()),map.y+1,map.y+map.h-2);
        clip(g,map.x,map.y,map.w,map.h,scale);
        box(g,u-10,v-1,21,3,DEEP);box(g,u-1,v-10,3,21,DEEP);
        box(g,u-9,v,19,1,SEA);box(g,u,v-9,1,19,SEA);
        frame(g,u-4,v-4,9,9,DEEP);frame(g,u-3,v-3,7,7,SEA);
        unclip(g);
    }

    private void move(int dx,int dz,int step) {
        input.unfocus();
        if(cursor==null) {
            boolean visible=map.tx>=0 && map.inside(map.sx(map.tx),map.sy(map.tz));
            cursor=visible?new DeskInput.Cursor(map.tx,map.tz):
                    new DeskInput.Cursor((int)map.lens.x(),(int)map.lens.z());
        }
        cursor=cursor.move(dx,dz,step,map.chart.map.width(),map.chart.map.length());
        map.lens.center(cursor.x()+.5,cursor.z()+.5);
    }

    /** Commit just the client-side target or blueprint. A separate button issues the order. */
    private void accept(boolean drafting) {
        if(cursor==null) {
            var a=input.focused();
            if(a!=null)a.action().run();
            return;
        }
        if(map.floor()!=0) {
            feedback(get("desk.keys.ground"));
            return;
        }
        if(drafting || map.draft.active && map.draft.drawingWork()) {
            int u=map.sx(cursor.x()),v=map.sy(cursor.z());
            if(map.wx(u)!=cursor.x() || map.wz(v)!=cursor.z() || !map.draft.press(u,v,0)) {
                feedback(get("desk.keys.zoom"));
                return;
            }
            map.draft.release();
        } else {
            map.tx=cursor.x();map.tz=cursor.z();
        }
        cursor=null;
        input.clear();
    }

    @Override public boolean keyReleased(int key,int scan,int mods) {
        input.release(key);
        return super.keyReleased(key,scan,mods);
    }

    @Override public boolean keyPressed(int key,int scan,int mods){
        if(!minecraft.isWindowActive())return true;
        boolean drafting=map.draft.active && map.draft.tool!=null;
        boolean shift=(mods&GLFW.GLFW_MOD_SHIFT)!=0 || hasShiftDown();
        var action=DeskInput.key(key,shift,input.layers(),drafting);
        if(action==DeskInput.Key.ACCEPT && !input.press(key))return true;
        if(panel.editing) {
            if(action==DeskInput.Key.BACK || action==DeskInput.Key.ACCEPT || key==GLFW.GLFW_KEY_TAB)
                panel.editing=false;
            if(key==GLFW.GLFW_KEY_BACKSPACE && !panel.comment.isEmpty())
                panel.comment=panel.comment.substring(0,panel.comment.length()-1);
            return true;
        }
        if(!input.layers() && map.contextKey(key))return true;
        switch(action) {
            case PREVIOUS,NEXT,PAGE_DOWN,PAGE_UP -> {
                cursor=null;
                // CommandPanel clips from its top + 30 to its bottom - 6.
                scroll=input.navigate(action,scroll,scrollMax,top+7,bottom+11);
                return true;
            }
            case ACCEPT -> {accept(drafting);return true;}
            case BACK -> {
                if(input.layers())cancelInput();
                else if(cursor!=null)cursor=null;
                else if(panel.closeObject())cancelInput();
                else if(drafting || map.draft.active && map.draft.drawingWork())map.draft.stop();
                else return super.keyPressed(key,scan,mods);
                return true;
            }
            case ROTATE -> {map.draft.rotate();return true;}
            case IGNORE -> {return true;}
            case OTHER -> {}
        }
        if(map.lens!=null) {
            int step=shift?1:((mods&GLFW.GLFW_MOD_CONTROL)!=0 || hasControlDown())?100:10;
            switch(key) {
                case GLFW.GLFW_KEY_EQUAL,GLFW.GLFW_KEY_KP_ADD -> {keyZoom(1.3);return true;}
                case GLFW.GLFW_KEY_MINUS,GLFW.GLFW_KEY_KP_SUBTRACT -> {keyZoom(1/1.3);return true;}
                case GLFW.GLFW_KEY_HOME -> {cursor=null;map.focus(board);return true;}
                case GLFW.GLFW_KEY_LEFT -> {move(-1,0,step);return true;}
                case GLFW.GLFW_KEY_RIGHT -> {move(1,0,step);return true;}
                case GLFW.GLFW_KEY_UP -> {move(0,-1,step);return true;}
                case GLFW.GLFW_KEY_DOWN -> {move(0,1,step);return true;}
                case GLFW.GLFW_KEY_DELETE -> {
                    cursor=null;
                    if(drafting)map.draft.clear();else aim();
                    return true;
                }
            }
        }
        if(FrontClient.OPEN.matches(key,scan)){if(!FieldBindings.blocked(FrontClient.OPEN))onClose();return true;}
        if(FrontClient.MAP.matches(key,scan)){if(!FieldBindings.blocked(FrontClient.MAP))FrontClient.toggle();return true;}
        return super.keyPressed(key,scan,mods);
    }
}

package ru.lastbahmut.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.network.Link;
import java.util.List;
import static ru.lastbahmut.client.FrontClient.board;

final class OperationsScreen extends Screen {
    private static final int PAPER=0xffe6ebdd, GOLD=0xffffcf7d, QUIET=0xff94b5ac;
    private static final List<String> VARIANTS = List.of("normal","close-entry","break-bridge","raid");
    private static final List<String> SCENES = List.of("Учения","Перекрытие","Обрыв моста","Оборона");
    private static final List<String> JOBS = List.of("farm","mill","bakery","lumber","quarry","coal","iron","smelter","workshop","smith","arrows");
    private static final List<String> JOB_NAMES = List.of("Ферма","Мельница","Пекарня","Лесопилка","Карьeр","Уголь","Железо","Печь","Мастерская","Кузница","Стрелы");
    private int x, y, w, h, mapWidth, panelX, panelWidth, base;
    private int tx=-1, tz=-1, page, difficulty=1, scenario, kit=1, squad, job, limit=20;
    private boolean mobs;
    private String profile="mill";

    OperationsScreen() { super(Component.literal("Последний Бахмут")); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if (FrontClient.OPEN.matches(key,scan)) { onClose(); return true; }
        return super.keyPressed(key,scan,mods);
    }
    void update(Board previous) {
        if (previous == null || !previous.phase().equals(board.phase()) || previous.member()!=board.member()) {
            page=0; squad=0; tx=-1; tz=-1;
        }
        if (previous == null || previous.revision()!=board.revision() || !board.phase().equals(previous.phase())
                || !previous.squads().equals(board.squads()) || previous.leader()!=board.leader()) rebuildWidgets();
    }
    @Override protected void init() {
        w=Math.min(520,width-10); h=Math.min(320,height-10);
        x=(width-w)/2; y=(height-h)/2;
        mapWidth=Math.max(86,w/3);
        panelX=x+mapWidth+17; panelWidth=w-mapWidth-25; base=y+h-96;
        if (board == null) return;
        if (!board.kit().isBlank()) kit=Math.max(0,Board.KITS.indexOf(board.kit()));
        if (board.phase().equals("EMPTY") && board.leader()) {
            button(0,0,2,"Мельница",()->select("mill"));
            button(0,1,2,"Блиц",()->select("blitz"));
            button(1,0,2,"Обычная",()->select("normal"));
            button(1,1,2,"Долгая",()->select("long"));
            boolean mill=profile.equals("mill");
            button(2,0,2,mill?SCENES.get(scenario):Board.DIFFICULTIES.get(difficulty),()->{
                if (mill) scenario=(scenario+1)%4; else difficulty=(difficulty+1)%4;
                rebuildWidgets();
            });
            if (mill) button(2,1,2,mobs?"Мобы":"Люди",()->{mobs=!mobs;rebuildWidgets();});
            action(3,0,1,"Создать · "+Board.title(profile),"create "+profile+" "+
                    (mill?VARIANTS.get(scenario)+(mobs?" mobs":""):difficulty));
        } else if (board.phase().equals("BUILDING") || board.phase().equals("EMPTY")) {
            action(3,0,1,"Обновить","view");
        } else if (!board.member()) {
            if (!board.phase().equals("FINISHED")) action(3,0,1,"Вступить в отряд","join");
        } else if (board.phase().equals("LOBBY")) {
            for (int i=0;i<Board.KITS.size();i++) {
                action(i/3,i%3,3,(kit==i?"§6":"")+Board.ROLES.get(i),"kit "+Board.KITS.get(i));
            }
            action(3,0,2,board.ready()?"Отменить":"Готов","ready");
            if (board.leader()) action(3,1,2,"Начать","start");
        } else if (board.phase().equals("FINISHED")) {
            if (board.leader() && board.profile().equals("mill")) {
                for (int i=0;i<4;i++) action(2+i/2,i%2,2,SCENES.get(i),"replay "+VARIANTS.get(i));
            }
        } else if (board.profile().equals("mill")) {
            if (board.leader()) millControls();
            else action(3,0,1,"Помощь раненому","aid");
        } else campaignControls();

        if (board.member()) buttonAt(x+7,y+h-24,mapWidth,17,"Покинуть",()->{send("leave");onClose();});
        else buttonAt(x+7,y+h-24,mapWidth,17,"Закрыть",this::onClose);
    }

    private void millControls() {
        if (page==0) {
            action(0,0,2,"Выход А","send A"); action(0,1,2,"Выход Б","send B");
            action(1,0,2,"Стоп погрузки","cancel"); action(1,1,2,"Продолжить","resume");
            action(2,0,2,"Прикрытие","cover"); action(2,1,2,"Связь","link");
            action(3,0,2,"§6Срочно уйти","urgent");
        } else if (page==1) {
            action(0,0,2,"Лекарства","priority medicine"); action(0,1,2,"Снаряды","priority shells");
            action(1,0,2,"Пайки","priority rations"); action(1,1,2,"Камень","priority stone");
            button(2,0,3,"−",()->{limit=Math.max(0,limit-1);rebuildWidgets();});
            button(2,1,3,limit+" ящ.",()->send("limit "+limit));
            button(2,2,3,"+",()->{limit=Math.min(20,limit+1);rebuildWidgets();});
            button(3,0,2,"Применить",()->send("limit "+limit));
        } else {
            action(0,0,2,"Перекрыть","close-entry"); action(0,1,2,"Сломать мост","break");
            action(1,0,2,"Ремонт","repair"); action(1,1,2,"Сохранить","save");
            action(2,0,1,board.paused()?"Продолжить матч":"Пауза","pause");
            action(3,0,2,"Отчёт","report");
        }
        button(3,1,2,List.of("Груз ›","Сценарий ›","Обоз ›").get(page),()->{page=(page+1)%3;rebuildWidgets();});
    }
    private void campaignControls() {
        if (page==0) {
            if (squad>board.squads().size()) squad=0;
            button(0,0,2,squad==0?"Все отряды":"Отряд "+selected(),()->{
                squad=(squad+1)%(board.squads().size()+1);rebuildWidgets();
            });
            action(0,1,2,"Нанять 3","recruit 3");
            order(1,0,"За мной","follow"); order(1,1,"Оборона","hold");
            order(2,0,"Штурм","assault"); order(2,1,"Отход","retreat");
            order(3,0,"Прикрытие","cover");
        } else if (page==1) {
            action(0,0,2,"Окоп","build trench"); action(0,1,2,"Стена","build wall");
            action(1,0,2,"Бункер","build bunker"); action(1,1,2,"Орудие","build gun");
            action(2,0,2,"Ремонт","repair"); button(2,1,2,"Огонь",()->send("fire "+target()));
            action(3,0,2,"Помощь","aid");
        } else if (page==2) {
            button(0,0,1,JOB_NAMES.get(job)+" ›",()->{job=(job+1)%JOBS.size();rebuildWidgets();});
            for (int i=0;i<3;i++) {
                int count = new int[]{0,3,6}[i];
                action(1,i,3,count+" чел.","work "+JOBS.get(job)+" "+count);
            }
            action(2,0,2,"Склад","stock"); action(2,1,2,"Почта","publish");
            action(3,0,2,"Разведка","spot");
        } else {
            if (board.leader()) {
                action(0,0,2,board.paused()?"Продолжить":"Пауза","pause");
                action(0,1,2,"Сохранить","save");
            }
            action(1,0,2,"Общий","channel all"); action(1,1,2,"Штаб","channel hq");
            action(2,0,2,"Разведка","channel intel"); action(2,1,2,"Снабжение","channel supply");
            action(3,0,2,"Отчёт","report");
        }
        button(3,1,2,List.of("Стройка ›","Снабжение ›","Связь ›","Отряды ›").get(page),()->{page=(page+1)%4;rebuildWidgets();});
    }
    private long selected() {return squad==0?0:board.squads().get(squad-1);}
    private String target() {
        if (tx>=0) return tx+" "+tz;
        return minecraft.player.getBlockX()+" "+minecraft.player.getBlockZ();
    }
    private void order(int row,int col,String label,String code) {
        button(row,col,2,label,()->send("order "+selected()+" "+code+" "+target()));
    }
    private void select(String map) { profile=map; rebuildWidgets(); }
    private void send(String command) { Link.command(board.revision(),command); }
    private void action(int r,int c,int n,String name,String command) { button(r,c,n,name,()->send(command)); }
    private void button(int r,int c,int n,String name,Runnable task) {
        int step=(panelWidth+3)/n;
        buttonAt(panelX+c*step,base+r*23,step-3,20,name,task);
    }
    private void buttonAt(int left,int top,int width,int height,String label,Runnable task) {
        addRenderableWidget(Button.builder(Component.literal(label),b->task.run()).bounds(left,top,width,height).build());
    }
    @Override public boolean mouseClicked(double mx,double my,int key) {
        if (board!=null && board.width()>0 && mx>=x+7 && mx<x+7+mapWidth && my>=y+30 && my<y+h-40) {
            if (key==1) { tx=-1;tz=-1; }
            else {
                tx=(int)((mx-x-7)*board.width()/mapWidth);
                tz=(int)((my-y-30)*board.length()/(h-70));
            }
            return true;
        }
        return super.mouseClicked(mx,my,key);
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
    @Override public void render(GuiGraphics g,int mx,int my,float delta) {
        if (board==null) return;
        g.fill(0,0,width,height,0x9905090b);
        g.fill(x,y,x+w,y+h,0xff142323);
        g.renderOutline(x,y,w,h,0xff54655c);
        g.fill(x+1,y+1,x+w-1,y+23,0xff203434);
        g.fill(x+7,y+6,x+10,y+17,GOLD);
        g.drawString(font,"ПОСЛЕДНИЙ БАХМУТ",x+16,y+8,PAPER,false);
        String right=(board.paused()?"ПАУЗА":board.member()?Board.title(board.profile()):"ШТАБ")+"   "+Board.time(board.ticks());
        g.drawString(font,right,x+w-font.width(right)-8,y+8,GOLD,false);
        plot(g,board,x+7,y+30,mapWidth,h-70);
        String coord = board.width()==0?"LB  /  01":tx<0 ? board.width()+" × "+board.length(): "X "+tx+"  Z "+tz;
        if (tx>=0 && board.width()>0) {
            int aimX=x+7+tx*mapWidth/board.width(), aimY=y+30+tz*(h-70)/board.length();
            g.renderOutline(aimX-4,aimY-4,9,9,GOLD);
        }
        g.drawCenteredString(font,coord,x+7+mapWidth/2,y+h-36,QUIET);
        line(g,board.headline(),y+31,GOLD);
        line(g,board.detail(),y+45,PAPER);
        int row=y+60;
        for (String text : board.rows()) {
            if (row+10>=base-16) break;
            line(g,text,row,QUIET); row+=12;
        }
        line(g,board.advice(),base-14,GOLD);
        super.render(g,mx,my,delta);
        if (mx>=x+7 && mx<x+7+mapWidth && my>=y+30 && my<y+h-40 && board.width()>0) {
            String hint = null;
            for (var mark:board.marks()) if (Math.abs(mx-x-7-mark.x()*mapWidth/board.width())<5 &&
                    Math.abs(my-y-30-mark.z()*(h-70)/board.length())<5) hint=mark.label()+" · "+mark.x()+", "+mark.z();
            if (hint!=null) g.renderTooltip(font,Component.literal(hint),mx,my);
        }
    }
    private void line(GuiGraphics g,String text,int top,int color) {
        g.drawString(font,font.plainSubstrByWidth(text,panelWidth),panelX,top,color,false);
    }
    static void plot(GuiGraphics g, Board v, int left,int top,int w,int h) {
        g.fill(left,top,left+w,top+h,0xed233c37);
        for (int i=1;i<6;i++) {
            g.vLine(left+w*i/6,top,top+h-1,0xff325049);
            g.hLine(left,left+w-1,top+h*i/6,0xff325049);
        }
        if (v.width()>0) {
            if (v.profile().equals("mill")) {
                int a=left+44*w/288,b=left+224*w/288,c=top+48*h/480,d=top+408*h/480;
                g.fill(left,top+218*h/480,left+w,top+238*h/480,0xff386577);
                g.renderOutline(a,c,b-a+1,d-c+1,0xffa69068);
            } else {
                g.vLine(left+w/2,top,top+h-1,0xffa69068);
                for (int i=200;i<v.length();i+=200) g.hLine(left,left+w-1,top+i*h/v.length(),0xff507466);
            }
            for (var m : v.marks()) {
                int xx=left+m.x()*w/v.width(), zz=top+m.z()*h/v.length();
                int r=m.label().equals("Вы")||m.label().startsWith("◆")?2:1;
                g.fill(xx-r,zz-r,xx+r+1,zz+r+1,m.color());
            }
        }
        g.renderOutline(left,top,w,h,0xff62756a);
    }
}

package ru.lastbahmut.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.network.Link;
import java.util.ArrayList;
import java.util.List;
import static ru.lastbahmut.client.FrontClient.board;

final class OperationsScreen extends Screen {
    private static final int PAPER=0xffe6ebdd, GOLD=0xffffcf7d, QUIET=0xff94b5ac;
    private static final List<String> VARIANTS = List.of("normal","close-entry","break-bridge","raid");
    private static final List<String> SCENES = List.of("Учения","Перекрытие","Обрыв моста","Оборона");
    private static final List<String> JOBS = List.of("farm","mill","bakery","lumber","quarry","coal","iron","smelter","workshop","smith","arrows");
    private static final List<String> JOB_NAMES = List.of("Ферма","Мельница","Пекарня","Лесопилка","Карьер","Уголь","Железо","Печь","Мастерская","Кузница","Стрелы");
    private static final List<String> PAGES = List.of("Отряды","Стройка","Снабжение","Связь","Работы","Трофеи","События");
    private static final int[] STAFF = {6,3,3,4,6,6,8,4,4,4,4};
    private int scroll, maxScroll, sections=2, priority=3;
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
            page=0; squad=0; tx=-1; tz=-1; scroll=0;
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
            action(3,0,2,board.ready()?"Отменить":"Готов",board.ready()?"ready no":"ready yes");
            if (board.leader()) action(3,1,2,"Начать","start");
        } else if (board.phase().equals("FINISHED")) {
            button(0,0,1,page==0?"Журнал ›":"Итог ›",()->changePage(1-page));
            if (board.leader() && board.profile().equals("mill")) {
                for (int i=0;i<4;i++) action(2+i/2,i%2,2,SCENES.get(i),"replay "+VARIANTS.get(i));
            }
        } else if (board.profile().equals("mill")) {
            if (board.leader()) millControls();
            else {
                action(3,0,2,"Помощь","aid");
                button(3,1,2,page==0?"Журнал ›":"Обоз ›",()->changePage(page==0?3:0));
            }
        } else campaignControls();

        if (page>0 && board.member() && board.phase().equals("ACTIVE"))
            buttonAt(x+7,y+h-24,mapWidth,17,board.profile().equals("mill")?"‹ Обоз":"‹ Отряды",()->changePage(0));
        else if (board.member()) buttonAt(x+7,y+h-24,mapWidth,17,"Покинуть",()->{send("leave");onClose();});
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
        } else if (page==2) {
            action(0,0,2,"Перекрыть","close-entry"); action(0,1,2,"Сломать мост","break");
            action(1,0,2,"Ремонт","repair"); action(1,1,2,"Сохранить","save");
            action(2,0,1,board.paused()?"Продолжить матч":"Пауза","pause");
            action(3,0,2,"Отчёт","report");
        } else {
            action(3,0,2,"В чат","journal");
        }
        button(3,1,2,List.of("Груз ›","Сценарий ›","Журнал ›","Обоз ›").get(page),()->changePage((page+1)%4));
    }
    private void changePage(int next) { page=next; scroll=0; rebuildWidgets(); }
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
            button(0,0,1,JOB_NAMES.get(job)+" ›",()->{job=(job+1)%JOBS.size();scroll=0;rebuildWidgets();});
            for (int i=0;i<3;i++) {
                int count = new int[]{0,STAFF[job]/2,STAFF[job]}[i];
                action(1,i,3,count+" чел.","work "+JOBS.get(job)+" "+count);
            }
            action(2,0,2,"Склад","stock"); action(2,1,2,"Почта","publish");
            action(3,0,2,"Разведка","spot");
        } else if (page==3) {
            if (board.leader()) {
                action(0,0,2,board.paused()?"Продолжить":"Пауза","pause");
                action(0,1,2,"Сохранить","save");
            }
            action(1,0,2,"Общий","channel all"); action(1,1,2,"Штаб","channel hq");
            action(2,0,2,"Разведка","channel intel"); action(2,1,2,"Снабжение","channel supply");
            action(3,0,2,"Отчёт","report");
        } else if (page==4) {
            button(0,0,2,"Секций · "+sections,()->{sections=sections%8+1;rebuildWidgets();});
            button(0,1,2,"Приоритет · "+priority,()->{priority=priority%5+1;rebuildWidgets();});
            action(1,0,1,"Проложить траншею","build trench "+priority+" "+sections);
            action(2,0,2,"Помочь рядом","works join");
            action(2,1,2,"Отмена своей","works cancel");
            action(3,0,2,"Список","works");
        } else if (page==5) {
            action(0,0,2,"Осмотреть","inspect");
            action(0,1,2,"Вывезти","salvage");
            action(3,0,2,"Склад","stock");
        } else {
            action(3,0,2,"В чат","journal");
        }
        int next=(page+1)%PAGES.size();
        button(3,1,2,PAGES.get(next)+" ›",()->changePage(next));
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
        if (super.mouseClicked(mx,my,key)) return true;
        if (board!=null && board.width()>0 && mx>=x+7 && mx<x+7+mapWidth && my>=y+30 && my<y+h-40) {
            if (key==1) { tx=-1;tz=-1; }
            else {
                tx=(int)((mx-x-7)*board.width()/mapWidth);
                tz=(int)((my-y-30)*board.length()/(h-70));
            }
            return true;
        }
        return false;
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {
        if (maxScroll<=0 || dy==0) return super.mouseScrolled(mx,my,dx,dy);
        scroll=Math.clamp(scroll-(int)Math.signum(dy),0,maxScroll);
        return true;
    }

    private List<String> information() {
        if (!board.member()) return board.rows();
        if (board.phase().equals("FINISHED")) return page==1?board.journal():board.rows();
        if (!board.phase().equals("ACTIVE")) return board.rows();
        if (board.profile().equals("mill")) {
            if (page==3) return board.journal();
            if (page==2) return board.ledger();
            return board.rows();
        }
        if (page==4) return board.jobs().isEmpty()?List.of("Очередь свободна."):board.jobs();
        if (page==6) return board.journal();
        if (page!=2) return board.rows();
        List<String> lines = new ArrayList<>();
        String shift = JOBS.get(job)+" ";
        lines.add(JOB_NAMES.get(job)+" · "+board.ledger().stream().filter(s->s.startsWith(shift))
                .findFirst().map(s->s.substring(shift.length())).orElse("нет смены"));
        for (int i=0;i<Math.min(16,board.ledger().size());i+=2)
            lines.add(String.join("   ·   ",board.ledger().subList(i,Math.min(i+2,board.ledger().size()))));
        return lines;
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
        boolean campaign = board.member() && board.phase().equals("ACTIVE") && !board.profile().equals("mill");
        line(g,campaign?PAGES.get(page)+"   ·   "+board.headline():board.headline(),y+31,GOLD);
        line(g,board.detail(),y+45,PAPER);
        var lines=information();
        int row=y+60, count=Math.max(1,(base-15-row)/12);
        maxScroll=Math.max(0,lines.size()-count);
        scroll=Math.min(scroll,maxScroll);
        String full = null;
        for (int i=scroll; i<Math.min(lines.size(),scroll+count);i++) {
            String text=lines.get(i);
            if (mx>=panelX && mx<panelX+panelWidth && my>=row && my<row+12 && font.width(text)>panelWidth-8) full=text;
            g.drawString(font,font.plainSubstrByWidth(text,panelWidth-8),panelX,row,QUIET,false);
            row+=12;
        }
        if (maxScroll>0) {
            int sx=panelX+panelWidth-3, sy=y+60;
            g.fill(sx,sy,sx+3,sy+count*12,0xff325049);
            int size=Math.max(6,count*count*12/lines.size());
            int handle=sy+(count*12-size)*scroll/maxScroll;
            g.fill(sx,handle,sx+3,handle+size,QUIET);
        }
        String advice=campaign && page==5?"Подойдите к флагу. Осмотр ведёт инженер.":
                campaign && page==4?"Стройка начинается перед бойцом.":board.advice();
        line(g,advice,base-14,GOLD);
        super.render(g,mx,my,delta);
        if (full!=null) g.renderTooltip(font,Component.literal(full),mx,my);
        if (mx>=x+7 && mx<x+7+mapWidth && my>=y+30 && my<y+h-40 && board.width()>0) {
            String hint = null;
            double nearest=30;
            for (var mark:board.marks()) if (Math.abs(mx-x-7-mark.x()*mapWidth/board.width())<5 &&
                    Math.abs(my-y-30-mark.z()*(h-70)/board.length())<5) {
                double dx=mx-x-7-mark.x()*mapWidth/board.width(), dz=my-y-30-mark.z()*(h-70)/board.length();
                if (dx*dx+dz*dz>=nearest) continue;
                nearest=dx*dx+dz*dz;
                hint=mark.label()+" · "+mark.x()+", "+mark.z();
            }
            if (hint!=null) g.renderTooltip(font,Component.literal(hint),mx,my);
        }
    }
    private void line(GuiGraphics g,String text,int top,int color) {
        g.drawString(font,font.plainSubstrByWidth(text,panelWidth),panelX,top,color,false);
    }
    static void plot(GuiGraphics g, Board v, int left,int top,int w,int h) {
        g.fill(left,top,left+w,top+h,0xed233c37);
        var font = net.minecraft.client.Minecraft.getInstance().font;
        boolean full = w>=100 && h>=140;
        for (int i=1;i<6;i++) {
            g.vLine(left+w*i/6,top,top+h-1,0xff325049);
            g.hLine(left,left+w-1,top+h*i/6,0xff325049);
        }
        if (v.width()>0) {
            if (v.profile().equals("mill")) {
                int a=left+44*w/288,b=left+224*w/288,c=top+48*h/480,d=top+408*h/480;
                g.fill(left,top+218*h/480,left+w,top+238*h/480,0xff386577);
                g.renderOutline(a,c,b-a+1,d-c+1,0xffa69068);
                if (full) {
                    g.drawCenteredString(font,"Погрузка",(a+b)/2,c+5,PAPER);
                    g.drawCenteredString(font,"Госпиталь",(a+b)/2,d-12,PAPER);
                    g.drawString(font,"Объезд",a+3,top+h*3/10,QUIET,false);
                    g.drawString(font,"Мост",b-font.width("Мост")-5,top+228*h/480-4,PAPER,false);
                }
            } else {
                int bridge=top+(v.length()/2+30)*h/v.length(), west=left+70*w/v.width();
                g.fill(left,bridge-2,left+w,bridge+3,0xff386577);
                int turn=Math.max(2,50*h/v.length());
                g.renderOutline(west,bridge-turn,left+w/2-west+1,turn*2+1,0xffa69068);
                g.vLine(left+w/2,top,top+h-1,0xffa69068);
                for (int i=0;i<v.length();i+=200) {
                    int z=top+i*h/v.length();
                    if (i>0) g.hLine(left,left+w-1,z,0xff507466);
                    if (full && h*200/v.length()>=14) g.drawString(font,""+(1+i/200),left+3,z+3,QUIET,false);
                }
            }
            for (var m : v.marks()) {
                int xx=left+m.x()*w/v.width(), zz=top+m.z()*h/v.length();
                int r=m.label().equals("Вы")||m.label().startsWith("◆")?2:1;
                if (m.label().equals("Вы")) g.renderOutline(xx-4,zz-4,9,9,0x88ffffff);
                if (m.label().equals("A") || m.label().equals("B")) {
                    int side=m.label().equals("A")?1:-1;
                    if (full) g.drawString(font,m.label(),xx+(side==1?5:-10),zz-4,m.color(),true);
                    r=2;
                }
                if (m.label().equals("Госпиталь") || m.label().startsWith("✚")) {
                    g.fill(xx-3,zz-1,xx+4,zz+2,m.color());
                    g.fill(xx-1,zz-3,xx+2,zz+4,m.color());
                }
                g.fill(xx-r,zz-r,xx+r+1,zz+r+1,m.color());
            }
        }
        g.renderOutline(left,top,w,h,0xff62756a);
    }
}

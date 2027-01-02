package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import ru.lastbahmut.api.Board;
import static ru.lastbahmut.client.Ink.*;

final class SoloHud {
    private SoloHud() {}
    private static String friend="",match="";
    private static final HamletGuide guide=new HamletGuide();

    static void route(HamletGuide.Choice choice) {
        friend="";
        guide.choose(FrontClient.board.campaignId(),choice);
    }

    static HamletGuide.Guide route(Board b) {
        var player=Minecraft.getInstance().player;
        var field=b.field();
        if(player==null || !b.member() || field.hamlet()==null || field.casualty()
                || field.transport().aboard() || b.paused() || !b.phase().equals("ACTIVE"))return null;
        boolean assigned=field.operation()!=null && (field.operation().duty()!=0 || field.operation().ready())
                || b.desk().until()>b.ticks();
        return guide.current(b.campaignId(),field.hamlet(),field.workshop().preparation(),b.ticks(),assigned,
                player.getBlockX(),player.getBlockZ());
    }
    static void track(String name) {
        route(HamletGuide.Choice.OFF);
        friend=name;
        match=FrontClient.board.campaignId();
    }
    static boolean tracking(String name) {
        return match.equals(FrontClient.board.campaignId()) && friend.equals(name);
    }
    /** A thin dashed band on the ground, independent of the client's particle density. */
    static void boundary(RenderLevelStageEvent event) {
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES)return;
        var board=FrontClient.board;
        var mc=Minecraft.getInstance();
        if(board==null || !board.member() || mc.level==null || mc.player==null || mc.options.hideGui)return;
        var c=board.field().capture();
        if(c==null || c.magnet() || board.field().transport().aboard())return;
        var cam=event.getCamera().getPosition();
        var pose=event.getPoseStack().last().pose();
        var buffers=mc.renderBuffers().bufferSource();
        var layer=RenderType.debugQuads();
        var out=buffers.getBuffer(layer);
        int color=c.blocked()?0xe4c42c25:0xe8c88416;
        for(int i=0;i<48;i++) {
            double a=2*Math.PI*i/48;
            double u=Math.sin(a),v=Math.cos(a);
            double x=c.x()+u*c.radius(),z=c.z()+v*c.radius();
            if(!mc.level.hasChunkAt(net.minecraft.core.BlockPos.containing(x,64,z)))continue;
            // Only the client-synchronised heightmaps contain the freshly streamed winter terrain.
            int h=mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING,(int)Math.floor(x),(int)Math.floor(z));
            if(h<61 || h>65)continue;
            x-=cam.x;z-=cam.z;
            float y=(float)(h+.035-cam.y);
            double r=i%4==0?.28:.17;
            out.addVertex(pose,(float)(x-u*r-v*.55),y,(float)(z-v*r+u*.55)).setColor(color);
            out.addVertex(pose,(float)(x+u*r-v*.55),y,(float)(z+v*r+u*.55)).setColor(color);
            out.addVertex(pose,(float)(x+u*r+v*.55),y,(float)(z+v*r-u*.55)).setColor(color);
            out.addVertex(pose,(float)(x-u*r+v*.55),y,(float)(z-v*r-u*.55)).setColor(color);
            if(i%4==0) {
                for(int j=0;j<4;j++) {
                    float side=j<2?-.08f:.08f;
                    out.addVertex(pose,(float)(x+side*v),y+(j==1 || j==2?.42f:0),(float)(z-side*u)).setColor(color);
                }
            }
        }
        buffers.endBatch(layer);
    }
    /** Brackets sit outside the symbol already present, without creating a second label. */
    static void marker(GuiGraphics g,int x,int y,boolean mini) {
        int r=mini?5:11,n=mini?3:6;
        for(int i=-1;i<=1;i+=2)for(int j=-1;j<=1;j+=2) {
            int u=x+i*r,v=y+j*r;
            box(g,u-(i==1?n-1:0),v,n,1,GOLD);
            box(g,u,v-(j==1?n-1:0),1,n,GOLD);
        }
    }

    static void draw(GuiGraphics g,Board board) {
        var player=Minecraft.getInstance().player;
        if(player==null || !board.phase().equals("ACTIVE"))return;
        Board.Mark mission=null;
        String note="";
        for(var mark:board.marks()) {
            if(mark.kind().equals("mission"))mission=mark;
            if(mark.kind().equals("soloStatus"))note=FrontClient.assigned(mark.label());
        }
        int y=board.station().contains("В ЭФИРЕ")?58:41;
        int max=g.guiWidth()-Math.clamp(g.guiWidth()/6,82,132)-25;
        if(board.field().casualty()) {
            String aid=FrontClient.OPEN.getTranslatedKeyMessage().getString()+" · Медицина";
            if(!note.isEmpty() && !note.equals(board.headline()))aid+="   "+note;
            int w=Math.min(max,len(aid)+18);
            box(g,7,y,w,17,0xe012201a);
            text(g,fit(aid,w-14),15,y+4,SEA);
            return;
        }
        var ride=board.field().transport();
        String key=FrontClient.ROAD.getTranslatedKeyMessage().getString();
        if(ride.aboard()) {
            String range=ride.remaining()+" м"+(ride.seconds()>0?" · ≈ "+Board.time(ride.seconds()*20L):"");
            boolean exiting=ride.options().stream().noneMatch(o->o.enabled());
            String seats=exiting?ride.status():"Охрана "+ride.guards()+"  ·  "+key+"  Сойти";
            int w=Math.min(max,Math.max(len(ride.title())+len(range)+34,len(seats)+20));
            box(g,7,y,w,31,0xec17251d);
            icon(g,"wagon",19,y+9,GOLD);
            text(g,fit(ride.title(),w-len(range)-32),30,y+5,PAPER);
            end(g,range,w,y+5,GOLD);
            text(g,fit(seats,w-14),15,y+18,SEA);
            return;
        }
        var c=board.field().capture();
        if(c!=null) {
            int distance=(int)Math.ceil(Math.hypot(player.getX()-c.x(),player.getZ()-c.z()));
            String range=c.magnet()?distance+" м":distance+" / "+c.radius()+" м";
            int color=c.blocked()?RED:GOLD;
            boolean progress=c.total()>0;
            String time=progress?"  "+c.progress()/20+"/"+c.total()/20+" с":"";
            String action=FrontClient.assigned(c.action())+time;
            int w=Math.min(max,Math.max(len(c.title())+len(range)+34,len(action)+20));
            box(g,7,y,w,progress?35:31,0xec17251d);
            icon(g,c.magnet()?"magnet":"flag",19,y+9,color);
            text(g,fit(c.title(),w-len(range)-32),30,y+5,PAPER);
            end(g,range,w,y+5,!c.magnet() && distance<=c.radius()?SEA:SOFT);
            text(g,fit(action,w-14),15,y+18,color);
            if(progress) {
                box(g,14,y+30,w-14,2,LINE);
                box(g,14,y+30,(w-14)*c.progress()/c.total(),2,color);
            }
            return;
        }
        if(!friend.isEmpty()) {
            var ally=board.marks().stream().filter(m->m.kind().equals("friend") && tracking(m.label())).findFirst();
            if(ally.isEmpty())friend="";
            else {
                mission=ally.get();
                note="К товарищу · "+FrontClient.OPEN.getTranslatedKeyMessage().getString()+" · снять маршрут";
            }
        }
        var path=route(board);
        if(path!=null) {
            mission=new Board.Mark(path.next().x(),path.next().z(),path.title(),GOLD,"mission");
            note=path.action();
            if(path.choice()==HamletGuide.Choice.CART && !FrontClient.ROAD.isUnbound()) {
                var cab=HamletGuide.carriage(ride);
                if(cab!=null && cab.enabled())note=key+" · Повозка   "+note;
            }
        }
        if(path==null && friend.isEmpty() && !board.field().casualty() && board.desk().until()>board.ticks()) {
            var desk=board.desk();
            var route=board.field().directions().stream()
                    .filter(r->Math.hypot(r.x()-desk.x(),r.z()-desk.z())<=12).findFirst().orElse(null);
            boolean same=mission!=null && Math.hypot(mission.x()-desk.x(),mission.z()-desk.z())<=12;
            String title="Цель штаба · "+desk.x()+" / "+desk.z();
            if(route!=null)title="Штаб · "+route.title()+" · "+route.benefit();
            else if(same)title="Штаб · "+mission.label();
            if(!same)note="Общий ориентир ещё "+Board.time(desk.until()-board.ticks());
            mission=new Board.Mark(desk.x(),desk.z(),title,GOLD,"priority");
        }
        if(mission!=null)FieldBearing.draw(g,mission);
        if(mission==null && note.isEmpty())return;
        if(mission==null) {
            int w=Math.min(max,len(note)+18);
            box(g,7,y,w,17,0xe012201a);
            text(g,fit(note,w-14),15,y+4,SEA);
            return;
        }
        double dx=mission.x()+.5-player.getX(),dz=mission.z()+.5-player.getZ();
        String range=Math.round(Math.hypot(dx,dz))+" м";
        if(path==null && ride.available() && dx*dx+dz*dz>140*140 && !note.startsWith("Выполнено") && !note.startsWith("В тылу"))
            note=key+" · Повозки     "+note;
        int w=Math.min(max,Math.max(len(mission.label())+len(range)+50,len(note)+28));
        box(g,7,y,w,31,0xec17251d);
        box(g,7,y,2,31,GOLD);
        int u=20,v=y+9;
        if(dx*dx+dz*dz<64)badge(g,u,v,3,SEA,INK);
        else {
            // Bearing relative to the camera. The arrow points up when moving toward the objective.
            double angle=Math.atan2(-dx,dz)-Math.toRadians(player.getYRot());
            double sn=Math.sin(angle),cs=Math.cos(angle);
            for(int i=-4;i<=5;i++)box(g,u+(int)Math.round(i*sn),v-(int)Math.round(i*cs),2,2,GOLD);
            for(int j:new int[]{-1,1})for(int i=1;i<=3;i++)
                box(g,u+(int)Math.round((5-i)*sn+j*i*cs),v-(int)Math.round((5-i)*cs-j*i*sn),2,2,GOLD);
        }
        text(g,fit(FrontClient.assigned(mission.label()),w-len(range)-36),31,y+5,GOLD);
        end(g,range,w,y+5,PAPER);
        text(g,fit(note,w-14),15,y+18,SOFT);
    }
}

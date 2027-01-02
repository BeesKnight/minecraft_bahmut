package ru.lastbahmut.client;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.client.hud.FieldGoal;
import ru.lastbahmut.client.hud.FieldObjective;
import ru.lastbahmut.client.hud.HudLayout;
import ru.lastbahmut.client.interactions.CartOffer;
import ru.lastbahmut.client.uniform.FieldIcon;
import ru.lastbahmut.evacuation.MillSession;
import ru.lastbahmut.maps.MagnetRoom;
import ru.lastbahmut.platform.MatchServer;
import static ru.lastbahmut.client.ui.Texts.get;
import static ru.lastbahmut.client.FrontClient.alerts;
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

    private static long regroupUntil;
    private static int targetX=-1,targetZ;

    static void clear() {
        friend=match="";
        clearPoint();
        guide.choose("",HamletGuide.Choice.AUTO);
        regroupUntil=0;
    }

    static void update(Board previous,Board next) {
        if(previous==null || !next.member() || !previous.member() || !next.phase().equals("ACTIVE")
                || !previous.phase().equals(next.phase()) || !previous.campaignId().equals(next.campaignId())
                || next.ticks()<previous.ticks()) {
            clear();
            return;
        }
        if(previous.field().casualty() && !next.field().casualty())regroupUntil=next.ticks()+300;
        alerts.signals(previous.signals(),next.signals(),previous.ticks(),next.ticks(),Util.getMillis());
        if(!friend.isEmpty() && next.marks().stream().noneMatch(m->m.kind().equals("friend") && m.label().equals(friend))) {
            friend="";
            alerts.post(FieldAlerts.Priority.NEWS,get("hud.friend.left"),Util.getMillis());
        }
    }

    static void trackPoint(int x,int z) {
        var board=FrontClient.board;
        if(board==null || x<0 || z<0 || x>=board.width() || z>=board.length())return;
        route(HamletGuide.Choice.OFF);
        match=board.campaignId();
        targetX=x;
        targetZ=z;
    }
    static void clearPoint() { targetX=-1; }
    static Board.Mark waypoint() {
        return targetX<0 || FrontClient.board==null || !match.equals(FrontClient.board.campaignId()) ? null :
                new Board.Mark(targetX,targetZ,get("hud.pin"),GOLD,"personal");
    }
    static Board.Mark goal(Board b) {
        boolean regroup=b.ticks()<regroupUntil && !b.squads().isEmpty();
        var op=b.field().operation();
        boolean assigned=b.field().solo() || op!=null && op.duty()>0;
        return FieldGoal.choose(b.marks(),b.field().casualty(),waypoint(),friend,assigned,regroup,b.field().arrows(),
                regroup ? OrderWheel.selected() : -1);
    }

    static void route(HamletGuide.Choice choice) {
        clearPoint();
        regroupUntil=0;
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
        if(FrontClient.arriving() || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES)return;
        var board=FrontClient.board;
        var mc=Minecraft.getInstance();
        if(board==null || !board.member() || mc.level==null || mc.player==null || mc.options.hideGui
                || board.paused() || !board.phase().equals("ACTIVE") || board.field().casualty()
                || !mc.level.dimension().equals(MatchServer.FRONT))return;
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
            var at=BlockPos.containing(x,mc.player.getY(),z);
            if(!mc.level.hasChunkAt(at))continue;
            var floor=mc.level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,at).below();
            var state=mc.level.getBlockState(floor);
            if(!state.getFluidState().isEmpty())continue;
            var shape=state.getShape(mc.level,floor);
            if(shape.isEmpty())continue;
            double h=floor.getY()+shape.max(Direction.Axis.Y);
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

    private static final int PAPER_BACK=0xdc15221d;
    private static final int LEFT=HudLayout.LEFT;
    private record Hint(String text,FieldIcon icon,FieldAlerts.Offer offer,boolean urgent) {}

    private static String danger(Minecraft mc) {
        if(mc.player==null)return null;
        if(mc.player.isOnFire() && !mc.player.fireImmune())return get("hud.fire");
        return mc.player.hurtTime>0 && mc.player.getHealth()<6 ? get("hud.wounded") : null;
    }

    /** The wheel owns the center. Only a life-threatening event can interrupt it. */
    static void danger(GuiGraphics g) {
        String danger=danger(Minecraft.getInstance());
        if(danger!=null)line(g,4,155,FieldIcon.DANGER,danger,RED);
    }

    private static Hint prompt(Minecraft mc,Board board) {
        var field=board.field();
        String danger=danger(mc);
        long now=Util.getMillis();
        var offer=alerts.prompt(field.care(),field.mail(),board.revision(),danger!=null,now);
        if(danger!=null)return new Hint(danger+(offer==null?"":" · "+FrontClient.label(offer)),FieldIcon.DANGER,offer,true);
        if(offer!=null) {
            if(offer.key()==FieldAlerts.Key.CARRY && field.transport().options().stream()
                    .anyMatch(o->o.enabled() && o.action().startsWith("ride aid ")))
                return new Hint(get("hud.ambulance",FieldBindings.keyName(FrontClient.ROAD))+" · "+FrontClient.label(offer),
                        FieldIcon.AMBULANCE,offer,false);
            return offer(offer);
        }
        var capture=field.capture();
        if(capture!=null && capture.blocked() && !field.casualty() && !field.transport().aboard())
            return new Hint(captureAction(mc,board),FieldIcon.BLOCKED,null,true);
        boolean fieldHints=FrontClient.showHints && !field.casualty() && !field.transport().aboard();
        boolean handsFree=!mc.player.isUsingItem();
        if(fieldHints && handsFree) {
            var tip=FrontClient.tip(mc);
            if(tip!=null)return new Hint(tip,FieldIcon.TARGET,null,false);
            var cart=FieldTarget.cartHint();
            if(cart!=null)return new Hint(cart,FieldIcon.WAGON,null,false);
        }
        if(fieldHints && field.mail().report()!=null && mc.player.getUseItem().is(Items.SPYGLASS))
            return offer(FieldAlerts.Offer.report(field.mail(),board.revision()));
        var notice=alerts.notice(now);
        if(notice!=null && (!FrontClient.minimal() || notice.priority()==FieldAlerts.Priority.ORDER)) {
            var icon=switch(notice.priority()) {
                case SIGNAL -> FieldIcon.RADIO;
                case DELIVERY -> FieldIcon.CARGO;
                default -> FieldIcon.ORDER;
            };
            return new Hint(notice.text(),icon,null,false);
        }
        if(!fieldHints || FrontClient.minimal())return null;
        if(handsFree && CartOffer.nearby(field.hamlet())) {
            // A server-side proximity report is not permission to load through a wall.
            var load=new CartOffer(board.revision(),field.hamlet());
            return new Hint(get("hud.cart.approach",load.free()),FieldIcon.WAGON,null,false);
        }
        if(handsFree && field.mail().report()!=null)
            return offer(FieldAlerts.Offer.report(field.mail(),board.revision()));
        if(capture!=null && !capture.action().isEmpty() && friend.isEmpty() && waypoint()==null && board.ticks()>=regroupUntil) {
            String action=field.workshop().preparation() && field.solo() && board.profile().equals("long") && field.canOpenFront()
                    ?get("hud.start",FieldBindings.keyName(FrontClient.OPEN)):captureAction(mc,board);
            boolean advancing=capture.total()>capture.progress() && capture.progress()>0;
            String progress=advancing?" · "+get("hud.sec",Math.ceilDiv(capture.total()-capture.progress(),20)):"";
            return new Hint(action+progress,FieldIcon.FLAG,null,false);
        }
        var item=mc.player.getUseItem();
        if(item.is(Items.BOW) || item.is(Items.CROSSBOW))
            return new Hint(get("hud.arrows",mc.player.getInventory().countItem(Items.ARROW)),FieldIcon.AMMO,null,false);
        if(mc.player.getMainHandItem().is(Items.PAPER))
            return new Hint(get("hud.bandages",mc.player.getInventory().countItem(Items.PAPER)),FieldIcon.BANDAGE,null,false);
        var path=route(board);
        if(path!=null) {
            var cab=HamletGuide.carriage(field.transport());
            if(path.choice()==HamletGuide.Choice.CART && cab!=null && cab.enabled() && !FrontClient.ROAD.isUnbound())
                return new Hint(get("hud.ride",FieldBindings.keyName(FrontClient.ROAD))+" · "+path.action(),FieldIcon.CART,null,false);
            return new Hint(path.action(),FieldIcon.ROAD,null,false);
        }
        if(field.solo() && friend.isEmpty() && waypoint()==null) {
            var shift=field.firstShift();
            if(shift!=null && shift.waitSeconds()==0 && board.ticks()-shift.captured()<1200
                    && Math.hypot(mc.player.getX()-shift.x(),mc.player.getZ()-shift.z())<=20)
                return new Hint(get("hud.shift",FieldBindings.keyName(FrontClient.OPEN)),FieldIcon.BUILD,null,false);
            // An active mission already has a translated objective row and a separate squad status.
            if(board.marks().stream().anyMatch(m->m.kind().equals("mission")))return null;
            if(field.workshop().preparation() && board.profile().equals("long")) {
                if(goal(board)!=null || !field.canOpenFront() || field.hamlet()!=null && field.hamlet().near())return null;
                return new Hint(get("hud.start",FieldBindings.keyName(FrontClient.OPEN)),FieldIcon.ORDER,null,false);
            }
            if(field.workshop().preparation())return new Hint(get("hud.prepare"),FieldIcon.BUILD,null,false);
            String note=status(board);
            if(!note.isBlank())return new Hint(note,FieldIcon.ORDER,null,false);
        }
        return null;
    }

    private static MagnetRoom room(Board board) {
        var c=board.field().capture();
        var map=Chart.get(board.profile()).map;
        for(int side=0;side<2;side++) {
            var sites=map.magnets(side==0);
            for(int i=0;i<sites.size();i++) {
                var point=sites.get(i);
                if(c.x()==point.x() && c.z()==point.z())return MagnetRoom.of((side==0?"human":"mob")+i);
            }
        }
        return null;
    }

    private static String captureAction(Minecraft mc,Board board) {
        var capture=board.field().capture();
        double distance=Math.hypot(mc.player.getX()-capture.x(),mc.player.getZ()-capture.z());
        if(capture.magnet() && !capture.blocked() && distance>6) {
            var room=room(board);
            if(room!=null)return Component.translatable(room.approachKey()).getString();
        }
        return get(FieldObjective.actionKey(capture,distance));
    }

    private static Hint offer(FieldAlerts.Offer offer) {
        var icon=switch(offer.key()) {
            case AID -> FieldIcon.MEDIC;
            case CARRY -> FieldIcon.STRETCHER;
            case REPORT -> FieldIcon.RADIO;
        };
        return new Hint(FrontClient.label(offer),icon,offer,false);
    }

    private static String dangerOrText(Hint hint) {
        String threat=danger(Minecraft.getInstance());
        return threat==null?hint.text:threat;
    }

    /** A clipped or hidden price must never become the armed action. */
    private static int hint(GuiGraphics g,HudLayout layout,int y,Hint hint,int max,int limit) {
        if(hint==null)return y;
        float scale=FrontClient.textScale/100f;
        int available=Math.min(layout.width()-24,480);
        var lines=FONT.split(Component.literal(hint.text),(int)(available/scale)-28);
        int height=(int)Math.ceil((6+11*lines.size())*scale);
        int top=layout.promptTop(height,y);
        boolean left=top==y;
        if(left || top<0) {
            available=max;
            lines=FONT.split(Component.literal(hint.text),(int)(available/scale)-28);
            height=(int)Math.ceil((6+11*lines.size())*scale);
            if(y+height>Math.min(limit,layout.topLimit()-20)) {
                scale=1;
                lines=FONT.split(Component.literal(hint.text),available-28);
                height=6+11*lines.size();
            }
            top=y;
            left=true;
        }
        if(lines.isEmpty() || left && top+height>limit) {
            FieldTarget.hide();
            alerts.display(null);
            if(y+17>layout.topLimit())return y;
            String text=hint.urgent?dangerOrText(hint):get("hud.detail",FieldBindings.keyName(FrontClient.OPEN));
            return line(g,y,available,hint.icon,text,hint.urgent?RED:GOLD);
        }
        if(lines.size()>1 && FONT.width(lines.getLast())<FONT.width(lines.getFirst())/2) {
            int balanced=Math.min((int)(available/scale)-28,Math.ceilDiv(len(hint.text),lines.size())+20);
            var candidate=FONT.split(Component.literal(hint.text),balanced);
            if(candidate.size()==lines.size())lines=candidate;
        }
        int width=lines.stream().mapToInt(line->FONT.width(line)).max().orElse(0)+26;
        g.pose().pushPose();
        g.pose().translate(left?LEFT:(layout.width()-width*scale)/2f,top,0);
        g.pose().scale(scale,scale,1);
        box(g,0,0,width,6+11*lines.size(),0xf012201d);
        hint.icon.draw(g,4,2);
        int row=4;
        for(var line:lines) {
            g.drawString(FONT,line,20,row,hint.urgent?RED:GOLD,false);
            row+=11;
        }
        g.pose().popPose();
        alerts.display(hint.offer);
        return left?top+height+2:y;
    }

    static void draw(GuiGraphics g,Board board,TacticalMap radar,boolean visible,boolean detailed) {
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null || mc.options.hideGui || mc.getOverlay()!=null)return;
        if(!board.phase().equals("ACTIVE")) {
            if(board.phase().equals("BUILDING") || board.phase().equals("FINISHED"))
                line(g,LEFT,g.guiWidth()-14,FieldIcon.FLAG,board.headline(),GOLD);
            return;
        }
        if(!mc.level.dimension().equals(MatchServer.FRONT))return;
        boolean minimal=FrontClient.minimal();
        boolean hasMap=visible && board.width()>0 && !minimal && Chart.get(board.profile()).ready();
        var layout=HudLayout.fit(g.guiWidth(),g.guiHeight(),hasMap,!mc.player.getActiveEffects().isEmpty());
        int max=layout.leftWidth(mc.player.getActiveEffects().size());
        int y=LEFT;
        if(board.paused()) {
            line(g,y,max,FieldIcon.CLOCK,get("hud.paused"),GOLD);
            return;
        }
        String radio=RadioKey.status();
        if(radio!=null) {
            String both=radio+" · "+get("hud.broadcast");
            if(board.broadcasting() && len(both)<=max-26)radio=both;
            y=line(g,y,max,FieldIcon.RADIO,radio,RadioKey.ready()?SEA:GOLD);
        } else if(board.broadcasting())y=line(g,y,max,FieldIcon.RADIO,get("hud.broadcast"),SEA);
        y=FieldSubtitles.draw(g,y,max);
        int limit=layout.promptLimit(board.field().casualty(),board.field().transport().aboard());
        var hint=prompt(mc,board);
        y=hint(g,layout,y,hint,max,limit);
        if(board.field().casualty()) {
            y=wound(g,board,y,max,layout.topLimit());
        } else if(board.field().transport().aboard()) {
            y=ride(g,board,y,max,layout.topLimit());
        } else if(board.profile().equals("mill")) {
            long left=MillSession.PATIENT_DEADLINE-board.ticks();
            if(y+17<=layout.topLimit())y=line(g,y,max,FieldIcon.CLOCK,get("hud.time",Board.time(left+19)),left<600?RED:GOLD);
            if(!minimal && y+17<=layout.topLimit())y=line(g,y,max,FieldIcon.WAGON,board.headline(),PAPER);
        } else if(!minimal) {
            y=objective(g,board,y,max,layout.topLimit(),detailed);
            boolean inspecting=!detailed && hint!=null && hint.icon==FieldIcon.TARGET
                    && mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit
                    && board.visibleSquads().containsKey(hit.getEntity().getUUID());
            if(y+17<=layout.topLimit() && !inspecting && !board.squads().isEmpty()) {
                boolean full=detailed && y+30<=layout.topLimit();
                OrderWheel.status(g,y,max,full);
                y+=full?32:19;
            }
        }
        if(detailed && !minimal)details(g,board,y,max,layout.topLimit());
        if(layout.mapSize()>0) {
            int u=layout.mapLeft(),v=layout.mapTop(),size=layout.mapSize();
            panel(g,u-2,v-2,size+4,size+4,DEEP,LINE);
            radar.bounds(board.profile(),u,v,size,size);
            radar.paint(g,board,-1,-1,1);
            String north=get("hud.north");
            box(g,u+size-len(north)-6,v,len(north)+6,12,PAPER_BACK);
            end(g,north,u+size-3,v+2,GOLD);
        }
    }

    private static int line(GuiGraphics g,int y,int max,FieldIcon icon,String label,int color) {
        box(g,LEFT,y,Math.min(max,len(label)+26),17,PAPER_BACK);
        icon.draw(g,LEFT+4,y+2);
        text(g,fit(label,max-26),LEFT+20,y+4,color);
        return y+19;
    }

    private static int wound(GuiGraphics g,Board board,int y,int max,int limit) {
        if(y+17>limit)return y;
        String title=CareText.headline(board);
        var lines=FONT.split(Component.literal(title),max-26);
        int room=(limit-y-6)/11;
        int headline=Math.min(room,lines.size());
        String note=CareText.support(board);
        String menu=get("hud.aid",FieldBindings.keyName(FrontClient.OPEN));
        String support=note.isBlank()?menu:menu+"  ·  "+note;
        var post=board.returnPoint();
        String place=post==null?"":get("care.return",markLabel(post));
        int n=Math.min(room,headline+1+(place.isBlank()?0:1));
        int w=Math.min(max,26+Math.max(len(title),Math.max(len(support),len(place))));
        box(g,LEFT,y,w,6+11*n,PAPER_BACK);
        FieldIcon.WOUNDED.draw(g,LEFT+4,y+2);
        for(int i=0;i<headline;i++)g.drawString(FONT,lines.get(i),LEFT+20,y+4+11*i,PAPER,false);
        if(headline<n)text(g,fit(support,w-26),LEFT+20,y+4+11*headline,SEA);
        if(headline+1<n)text(g,fit(place,w-26),LEFT+20,y+15+11*headline,SOFT);
        return y+8+11*n;
    }

    private static int ride(GuiGraphics g,Board board,int y,int max,int limit) {
        if(y+18>limit)return y;
        var ride=board.field().transport();
        boolean controls=ride.options().size()>1;
        boolean leave=ride.options().stream().anyMatch(o->o.enabled() && o.action().equals("ride leave"));
        if(ride.seconds()>=0) {
            String range=get("hud.distance",ride.remaining())+(ride.seconds()>0?" · ≈ "+Board.time(ride.seconds()*20L):"");
            y=strip(g,y,max,FieldIcon.WAGON,ride.title(),range,null,GOLD);
        }
        String action=controls || leave?get(controls?"hud.ride.controls":"hud.dismount",FieldBindings.keyName(FrontClient.ROAD)):"";
        if(!action.isEmpty() && y+36>limit && y+17<=limit)
            return line(g,y,max,FieldIcon.ROAD,action+" · "+ride.status(),SEA);
        if(y+17<=limit)y=line(g,y,max,FieldIcon.ROAD,ride.status(),PAPER);
        if(!action.isEmpty() && y+17<=limit)y=line(g,y,max,FieldIcon.SOLDIER,
                action+(ride.guards()>0?" · "+get("hud.guards",ride.guards()):""),SEA);
        return y;
    }

    private static String status(Board board) {
        for(var mark:board.marks())if(mark.kind().equals("soloStatus"))return markLabel(mark);
        return "";
    }

    /** Compass and range share a single row. A bearing is not a traversable route. */
    private static int strip(GuiGraphics g,int y,int max,FieldIcon icon,String title,String range,
                             Board.Mark mark,int color) {
        int width=Math.min(max,len(title)+len(range)+37);
        box(g,LEFT,y,width,18,PAPER_BACK);
        if(mark!=null) {
            var player=Minecraft.getInstance().player;
            double dx=mark.x()+.5-player.getX(),dz=mark.z()+.5-player.getZ();
            if(dx*dx+dz*dz<9)badge(g,LEFT+10,y+9,3,SEA,INK);
            else {
                double angle=Math.atan2(-dx,dz)-Math.toRadians(player.getYRot());
                double sn=Math.sin(angle),cs=Math.cos(angle);
                for(int i=-4;i<=5;i++)
                    box(g,LEFT+10+(int)Math.round(i*sn),y+9-(int)Math.round(i*cs),2,2,color);
                for(int j=-1;j<=1;j+=2)for(int i=1;i<=3;i++)
                    box(g,LEFT+10+(int)Math.round((5-i)*sn+j*i*cs),y+9-(int)Math.round((5-i)*cs-j*i*sn),2,2,color);
            }
        } else icon.draw(g,LEFT+4,y+3);
        text(g,fit(title,width-len(range)-34),LEFT+20,y+5,color);
        end(g,range,LEFT+width-6,y+5,PAPER);
        return y+20;
    }

    static String markLabel(Board.Mark mark) {
        if(mark.labelKey().isBlank())return mark.label();
        String label=net.minecraft.network.chat.Component.translatable(mark.labelKey(),mark.labelArgs().toArray()).getString();
        return mark.kind().equals("pin") && !mark.label().isBlank()?mark.label()+" · "+label:label;
    }

    private static int objective(GuiGraphics g,Board board,int y,int max,int limit,boolean detailed) {
        if(y+18>limit)return y;
        var player=Minecraft.getInstance().player;
        var capture=board.field().capture();
        var current=goal(board);
        boolean personal=current!=null && switch(current.kind()) {
            case "personal","friend","regroup" -> true;
            default -> false;
        };
        if(capture!=null && (!personal || capture.blocked())) {
            int distance=(int)Math.ceil(Math.hypot(player.getX()-capture.x(),player.getZ()-capture.z()));
            String range=get("hud.distance",capture.magnet()?""+distance:distance+" / "+capture.radius());
            var room=capture.magnet()?room(board):null;
            String title=room==null?FieldObjective.title(board):Component.translatable(room.titleKey()).getString();
            var target=new Board.Mark(capture.x(),capture.z(),title,GOLD,"capture");
            if(capture.magnet())range=FieldBearing.floor(target)+range;
            int color=capture.blocked()?RED:GOLD;
            y=strip(g,y,max,FieldIcon.FLAG,title,range,target,color);
            if(capture.total()>0) {
                int w=Math.min(max,len(title)+len(range)+37);
                box(g,LEFT,y-4,w,2,LINE);
                box(g,LEFT,y-4,w*Math.clamp(capture.progress(),0,capture.total())/capture.total(),2,color);
            }
            return y;
        }
        var path=personal?null:route(board);
        var aim=path==null ? current :
                new Board.Mark(path.next().x(),path.next().z(),path.title(),GOLD,"trail");
        if(aim==null)return y;
        var op=board.field().operation();
        String title=switch(aim.kind()) {
            case "friend" -> get("hud.friend",aim.label());
            case "regroup" -> get("hud.rejoin",aim.label());
            case "priority" -> board.field().directions().stream()
                    .filter(r->Math.hypot(r.x()-aim.x(),r.z()-aim.z())<=12)
                    .map(r->get("hud.order",FieldObjective.route(board,r))).findFirst().orElseGet(()->get("hud.shared"));
            case "mission" -> aim.labelKey().isBlank() && op!=null && !board.field().solo()
                    ?get("hud.objective",FieldObjective.route(board,op.target())):markLabel(aim);
            default -> markLabel(aim);
        };
        double distance=Math.hypot(aim.x()+.5-player.getX(),aim.z()+.5-player.getZ());
        int color=switch(aim.kind()) {
            case "friend","personal","trail" -> SEA;
            case "regroup" -> BLUE;
            default -> GOLD;
        };
        String range=get("hud.distance",Math.round(distance));
        if(aim.kind().equals("friend"))range=FieldBearing.floor(aim)+range;
        if(!detailed)FieldBearing.draw(g,aim);
        boolean duty=aim.kind().equals("duty");
        y=strip(g,y,max,duty?FieldIcon.ORDER:FieldIcon.FLAG,title,range,aim,color);
        if(!duty && op!=null && op.duty()>0 && op.duty()<=op.duties().size() && y+17<=limit)
            y=line(g,y,max,FieldIcon.ORDER,get("hud.duty",FieldObjective.duty(board,op.duty())),BLUE);
        if(detailed && distance>140 && board.field().transport().available() && y+17<=limit)
            y=line(g,y,max,FieldIcon.WAGON,get("hud.ride",FieldBindings.keyName(FrontClient.ROAD)),SEA);
        return y;
    }

    private static void details(GuiGraphics g,Board b,int y,int max,int limit) {
        if(y+18>limit)return;
        var f=b.field();
        String weather="";
        if(b.profile().equals("long")) {
            var sky=Winter.at(b.ticks());
            weather=" · "+get("hud.weather."+sky.now().name().toLowerCase(java.util.Locale.ROOT));
        }
        String time=b.profile().equals("mill")?"":Board.time(b.ticks())+weather+" · ";
        var rows=new java.util.ArrayList<String>();
        rows.add(time+get(f.broken()?"hud.bridge.broken":f.closed()?"hud.bridge.closed":"hud.bridge.open"));
        if(!f.casualty() && !b.profile().equals("mill")) {
            var d=b.desk();
            if(d.here())rows.add(get("hud.reserve",d.reserve(),d.food(),d.material()));
            else for(var store:f.workshop().stores())if(store.id()==0) {
                rows.add(get("hud.stores",f.workshop().reserve(),store.basic(),store.steel()));
                break;
            }
        }
        var op=f.operation();
        b.signals().stream().filter(s->s.tick()<=b.ticks() && s.expires()>b.ticks()
                && s.status()!=ru.lastbahmut.campaign.TeamSignals.Status.CANCELLED)
                .max(java.util.Comparator.comparingLong(ru.lastbahmut.campaign.TeamSignals.View::id))
                .ifPresent(s->rows.add(alerts.signalLabel(s)));
        if(op!=null) {
            if(op.request()!=null) {
                var text=op.request().text();
                rows.add(text==null?op.request().title():Component.translatable(text.title(),text.arguments().toArray()).getString());
            }
            for(int i=0;i<Math.min(op.duties().size(),op.owners().size());i++) {
                String owner=op.owners().get(i);
                if(!owner.isEmpty())rows.add(owner+" · "+FieldObjective.duty(b,i+1));
            }
        }
        if(!f.mail().entries().isEmpty())rows.add(get("hud.reports",f.mail().entries().size()));
        if(b.players()>1) {
            var teammates=new java.util.ArrayList<String>();
            for(String name:f.roster()) {
                boolean medic=b.marks().stream().anyMatch(m->m.medic() && m.kind().equals("friend") && m.label().equals(name));
                String role=name.equals(f.leader())?"★ ":name.equals(f.deputy())?"☆ ":"";
                teammates.add(role+(medic?"✚ ":"")+name);
            }
            rows.add(Math.min(1,rows.size()),get("hud.team",b.players(),12)+" · "+String.join(", ",teammates));
        }
        for(var mark:b.marks())if(mark.kind().equals("duty") && !mark.labelKey().isBlank() && mark!=goal(b))
            rows.add(markLabel(mark));
        if(!b.station().isBlank() && !b.broadcasting())rows.add(b.station());
        int n=Math.min((limit-y-6)/12,rows.size());
        if(n<1)return;
        int w=0;
        for(int i=0;i<n;i++)w=Math.max(w,Math.min(max,len(rows.get(i))+14));
        box(g,LEFT,y,w,6+12*n,PAPER_BACK);
        for(int i=0;i<n;i++)text(g,fit(rows.get(i),w-14),LEFT+7,y+5+i*12,i==0?GOLD:PAPER);
    }
}

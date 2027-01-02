package ru.lastbahmut.client;

import ru.lastbahmut.core.Playtest;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.FieldAlerts.Key;
import ru.lastbahmut.client.FieldAlerts.Offer;
import ru.lastbahmut.engineering.Blueprint.Material;
import ru.lastbahmut.platform.FieldBlocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import ru.lastbahmut.network.Link;
import static ru.lastbahmut.client.Ink.*;

@Mod(value = LastBahmut.ID, dist = Dist.CLIENT)
public final class FrontClient {
    static Board board;
    private static final Playtest.Clock measurement=new Playtest.Clock(Playtest::log);
    private static void measure(Minecraft mc) {
        long now=net.minecraft.Util.getMillis();
        if(board==null || !board.member() || mc.player==null || !board.phase().equals("ACTIVE")) {
            measurement.close(now);
            return;
        }
        var field=board.field();
        boolean planning=mc.screen instanceof OperationsScreen s && (s.map.draft.active || s.tab==1 ||
                s.tab==7 && field.operation()!=null && field.operation().commander())
                || mc.screen instanceof LogisticsScreen || mc.screen instanceof WithdrawalScreen;
        var state=Playtest.activity(!board.paused() && !mc.isPaused() && mc.isWindowActive(),field.casualty(),
                field.transport().aboard(),mc.screen!=null,planning);
        measurement.sample(new Playtest.Participant(field.number(),board.kit(),board.profile()),state,board.ticks(),now);
    }
    private static boolean working;
    static final KeyMapping OPEN = key("hq",GLFW.GLFW_KEY_B);
    static final KeyMapping MAP = key("map",GLFW.GLFW_KEY_M);
    static final KeyMapping WHEEL = key("orders",GLFW.GLFW_KEY_G);
    private static final TacticalMap radar=new TacticalMap(true);
    private static boolean visible=true;
    static void toggle(){visible=!visible;}
    static final KeyMapping AID = key("aid",GLFW.GLFW_KEY_H);
    static final KeyMapping SPOT = key("spot",GLFW.GLFW_KEY_J);
    static final KeyMapping CARRY = key("carry",GLFW.GLFW_KEY_K);
    static final KeyMapping ROAD = key("road",GLFW.GLFW_KEY_V);
    static boolean showHints=true;
    static int textScale=100;
    static final FieldAlerts alerts=new FieldAlerts();
    static String useKey() {
        var key=Minecraft.getInstance().options.keyUse;
        return key.matchesMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT)?"ПКМ":key.getTranslatedKeyMessage().getString();
    }
    static String assigned(String hint) {
        return hint.replace("B → Штаб",OPEN.getTranslatedKeyMessage().getString()+" → Карта")
                .replace("Перевяжите раненого · H","Перевяжите раненого · "+AID.getTranslatedKeyMessage().getString())
                .replace("нажмите H","нажмите "+AID.getTranslatedKeyMessage().getString());
    }
    private static KeyMapping key(String id,int key) {
        return new KeyMapping("key.lastbahmut."+id,key,"key.categories.lastbahmut");
    }

    public FrontClient(IEventBus modBus) {
        RadioKey.register(modBus);
        ru.lastbahmut.client.audio.FrontSoundPlayer.register(() -> board != null && board.member()
                && !board.paused() && board.field() != null && board.field().transport().aboard());
        modBus.addListener((RegisterKeyMappingsEvent event) -> {
            event.register(OPEN);
            event.register(MAP);
            event.register(WHEEL);
            event.register(AID);
            event.register(SPOT);
            event.register(CARRY);
            event.register(ROAD);
        });
        ru.lastbahmut.network.FacilityLink.receive=FacilityScreen::receive;
        NeoForge.EVENT_BUS.addListener(FrontWeather::fog);
        NeoForge.EVENT_BUS.addListener(SoloHud::boundary);
        NeoForge.EVENT_BUS.addListener(FieldSubtitles::message);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.RenderNameTagEvent event)->{
            var player=Minecraft.getInstance().player;
            if(player!=null && board!=null && board.field().transport().aboard()
                    && event.getEntity() instanceof net.minecraft.world.entity.animal.horse.AbstractHorse horse
                    && horse.distanceToSqr(player)<36)
                event.setCanRender(net.neoforged.neoforge.common.util.TriState.FALSE);
        });
        Link.receive = (update, open) -> {
            var mc = Minecraft.getInstance();
            Board old = board;
            if(!update.campaignId().equals(TacticalMap.campaign) || (old!=null && old.member() && !update.member())){
                measurement.close(net.minecraft.Util.getMillis());
                TacticalMap.clear();TacticalMap.campaign=update.campaignId();
                alerts.clear();
                FieldSubtitles.clear();
                FieldReport.cancel();
            } else if(old!=null && update.member() && update.desk().here() && old.desk().here()
                    && !update.journal().isEmpty() && !update.journal().equals(old.journal())) {
                var latest=update.journal().getFirst();
                if(latest.startsWith("Тыловая поставка прибыла"))
                    alerts.post(FieldAlerts.Priority.DELIVERY,latest,net.minecraft.Util.getMillis());
                else if(latest.startsWith("Наступление началось"))
                    alerts.post(FieldAlerts.Priority.NEWS,latest,net.minecraft.Util.getMillis());
            }
            if(old!=null && old.member() && update.member() && old.campaignId().equals(update.campaignId())
                    && old.phase().equals("ACTIVE") && update.phase().equals("ACTIVE"))
                alerts.deliveries(old.field().deliveries(),update.field().deliveries(),net.minecraft.Util.getMillis());
            if(!update.profile().isBlank() && (old==null || !old.profile().equals(update.profile())))
                Chart.preload(update.profile());
            board = update;
            OrderWheel.check(mc);
            if (mc.screen instanceof OperationsScreen screen) {
                screen.update(old);
                if(open && board.desk().here() && !board.field().casualty())screen.select(7);
            }
            else if(mc.screen instanceof RideScreen screen)screen.refresh();
            else if ((mc.screen instanceof LogisticsScreen || mc.screen instanceof WithdrawalScreen)
                    && update.member() && update.phase().equals("ACTIVE")) return;
            else if (open && mc.player != null) mc.setScreen(new OperationsScreen());
        };
        Link.notice = s -> {
            if (Minecraft.getInstance().screen instanceof OperationsScreen screen)screen.feedback(s);
            else if (Minecraft.getInstance().screen instanceof RideScreen screen)screen.feedback(s);
            else if (Minecraft.getInstance().screen instanceof FacilityScreen screen)screen.feedback(s);
            else if (Minecraft.getInstance().screen instanceof LogisticsScreen screen) screen.feedback(s);
            else if (Minecraft.getInstance().screen instanceof WithdrawalScreen screen) screen.feedback(s);
            else if(Minecraft.getInstance().screen==null)alerts.post(FieldAlerts.Priority.ORDER,s,net.minecraft.Util.getMillis());
        };
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            if(Playtest.ENABLED)measure(Minecraft.getInstance());
            FrontWeather.update(Minecraft.getInstance(),board);
            OrderWheel.check(Minecraft.getInstance());
            var mc=Minecraft.getInstance();
            if(mc.player==null || OrderWheel.showing()) {
                discardActions();
                return;
            }
            FieldTarget.release(mc);
            while (OPEN.consumeClick()) {
                if(!mc.isWindowActive() || mc.screen!=null || mc.getOverlay()!=null || FieldBindings.blocked(OPEN))continue;
                var target=board!=null && board.field().casualty()?null:FieldTarget.aimed(mc);
                if(target!=null && target.card().equals("yard")) {
                    var screen=new OperationsScreen();
                    screen.select(2);
                    mc.setScreen(screen);
                } else if(target!=null && !target.card().isEmpty())Link.command(target.revision(),target.card());
                else if(!openGun(mc))Link.command(-1,"menu");
            }
            while (MAP.consumeClick()) if(mc.isWindowActive() && !FieldBindings.blocked(MAP))toggle();
            if(board==null || !board.member()) {
                discardActions();
                return;
            }
            while (ROAD.consumeClick()) {
                var trips=board.field().transport();
                if(!trips.available() || !board.profile().equals("long") || !board.phase().equals("ACTIVE")
                        || board.paused() || FieldBindings.blocked(ROAD))continue;
                var exit=trips.options().stream().filter(o->o.enabled() && o.action().startsWith("ride leave")).findFirst();
                if(mc.screen!=null || !mc.isWindowActive())continue;
                if(trips.aboard())exit.ifPresent(o->Link.command(board.revision(),o.action()));
                else mc.setScreen(new RideScreen());
            }
            var hand=mc.player.getMainHandItem();
            boolean held=mc.screen==null && mc.isWindowActive() && mc.options.keyUse.isDown() && !board.jobs().isEmpty()
                    && !mc.player.isShiftKeyDown() && !ru.lastbahmut.platform.FieldUse.busy(mc.player)
                    && (hand.is(net.minecraft.world.item.Items.IRON_AXE)||hand.is(net.minecraft.world.item.Items.IRON_SHOVEL));
            if(working!=held || held && mc.player.tickCount%5==0) Link.command(-1,held?"labor":"release");
            working=held;
            if(!mc.isWindowActive() || mc.level==null || !mc.level.dimension().equals(ru.lastbahmut.platform.MatchServer.FRONT)
                    || mc.getOverlay()!=null || !mc.player.isAlive() || board.paused() || !board.phase().equals("ACTIVE")) {
                discardActions();
                return;
            }
            while (AID.consumeClick()) care(mc,Key.AID);
            FieldReport.tick(mc,board,SPOT);
            while (CARRY.consumeClick()) care(mc,Key.CARRY);
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            OrderWheel.reset();
            FieldTarget.reset();
            FieldReport.cancel();
            alerts.clear();
            FieldSubtitles.clear();
            measurement.close(net.minecraft.Util.getMillis());
            working=false;board=null;FrontWeather.reset();TacticalMap.clear();Chart.release();radar.chart=null;
        });
        NeoForge.EVENT_BUS.addListener(OrderWheel::key);
        NeoForge.EVENT_BUS.addListener(OrderWheel::button);
        NeoForge.EVENT_BUS.addListener(OrderWheel::scroll);
        NeoForge.EVENT_BUS.addListener(OrderWheel::screen);
        NeoForge.EVENT_BUS.addListener(RadioKey::screen);
        NeoForge.EVENT_BUS.addListener(FrontClient::overlay);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.MovementInputUpdateEvent event)->{
            if(board==null || !board.member() || !board.paused()
                    || !event.getEntity().level().dimension().equals(ru.lastbahmut.platform.MatchServer.FRONT))return;
            var input=event.getInput();
            input.forwardImpulse=input.leftImpulse=0;
            input.up=input.down=input.left=input.right=input.jumping=input.shiftKeyDown=false;
        });
        NeoForge.EVENT_BUS.addListener((InputEvent.InteractionKeyMappingTriggered event)->{
            if(OrderWheel.showing() || board!=null && board.member() && board.paused()) {
                event.setSwingHand(false);
                event.setCanceled(true);
                return;
            }
            if(!event.isUseItem() || event.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND)return;
            var mc=Minecraft.getInstance();
            if(mc.player==null || !mc.isWindowActive() || ru.lastbahmut.platform.FieldUse.busy(mc.player))return;
            var target=FieldTarget.aimed(mc);
            if(FieldTarget.use(target)) {
                event.setSwingHand(false);
                event.setCanceled(true);
                return;
            }
            if(mc.player.isShiftKeyDown() || !openGun(mc))return;
            event.setSwingHand(false);
            event.setCanceled(true);
        });
    }
    static void discardActions() {
        FieldReport.cancel();
        alerts.cancel();
        for(var key:new KeyMapping[]{OPEN,MAP,ROAD,AID,CARRY,SPOT})
            while(key.consumeClick()) { /* A wheel interaction must not trigger another action. */ }
    }
    private static boolean openGun(Minecraft mc) {
        var gun=aimedGun(mc);
        if(gun==null)return false;
        var menu=new OperationsScreen();
        menu.select(1);
        menu.panel.page=2;
        menu.focusGun=gun;
        mc.setScreen(menu);
        return true;
    }
    private static Board.Gun aimedGun(Minecraft mc) {
        if(board==null || mc.player==null || mc.level==null || mc.screen!=null
                || !mc.isWindowActive() || mc.getOverlay()!=null || !mc.player.isAlive() || mc.player.isSpectator()
                || !board.member() || !board.phase().equals("ACTIVE") || board.paused()
                || board.field().casualty() || board.field().transport().aboard()
                || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType()!=HitResult.Type.BLOCK)return null;
        var pos=hit.getBlockPos();
        var part=FieldBlocks.part(mc.level.getBlockState(pos));
        return new FieldTarget.GunHit(pos.getX(),pos.getY(),pos.getZ(),part).find(board.field().workshop().guns());
    }

    private static final java.util.EnumMap<Material,Long> trenchHints=new java.util.EnumMap<>(Material.class);
    private static void care(Minecraft mc,Key key) {
        if(mc.screen!=null || mc.player.isSpectator() && !board.field().casualty()
                || FieldBindings.blocked(key==Key.AID?AID:CARRY))return;
        var offer=Offer.care(key,board.field().care(),board.revision());
        if(alerts.take(offer,mc.options.hideGui?null:alerts.shown(),net.minecraft.Util.getMillis()))
            Link.command(offer.revision(),offer.command());
    }

    private static String label(Offer offer) {
        var key=switch(offer.key()) { case AID->AID;case CARRY->CARRY;case REPORT->SPOT; };
        String text=offer.hint().isEmpty()?(offer.key()==Key.REPORT?"Нет свежей метки · наведите трубу":
                "Нет доступной цели рядом"):offer.hint();
        return key.getTranslatedKeyMessage().getString()+" · "+text;
    }

    private static String tip(Minecraft mc){
        if(board!=null && board.member() && board.phase().equals("ACTIVE") && mc.player!=null && mc.screen==null
                && mc.hitResult instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK) {
            var b=hit.getBlockPos();
            if(board.desk().here() && b.getX()==board.width()/2+8 && b.getY()==64 &&
                    b.getZ()==(board.profile().equals("long")?100:50))
                return (ru.lastbahmut.platform.FieldUse.busy(mc.player)?OPEN.getTranslatedKeyMessage().getString():useKey())
                        +"  ·  Открыть штабную карту";
            var target=FieldTarget.aimed(mc);
            if(target!=null)return target.show();
        }
        if(mc.player!=null && board!=null && !board.paused())for(var mark:board.marks()) {
            if(mark.kind().equals("courtyard") && Math.hypot(mc.player.getX()-mark.x(),mc.player.getZ()-mark.z())<20)
                return mark.label();
        }
        var gun=aimedGun(mc);
        if(gun!=null)return ru.lastbahmut.platform.FieldUse.busy(mc.player)?
                OPEN.getTranslatedKeyMessage().getString()+" · Работы · орудие №"+gun.id():
                useKey()+"  ·  Навести орудие №"+gun.id()+"   •   "+gun.ammo()+" / 6";
        if(mc.player==null || mc.level==null || mc.player.getY()>=64)return null;
        var part=FieldBlocks.part(mc.level.getBlockState(mc.player.blockPosition().below()));
        if(part!=Material.FIRE_STEP && part!=Material.WALK)return null;
        long now=net.minecraft.Util.getMillis();
        if(now>=trenchHints.computeIfAbsent(part,k->now+4000))return null;
        return part==Material.WALK?"Для выстрела запрыгните на жёлтую ступень":
                mc.player.isShiftKeyDown()?"Встаньте для выстрела":"Для укрытия спуститесь на настил";
    }

    static void overlay(RenderGuiEvent.Post event) {
        FieldTarget.hide();
        alerts.display(null);
        var mc = Minecraft.getInstance();
        if (mc.screen!=null || mc.player==null || mc.options.hideGui || board==null || !board.member()) return;
        var g = event.getGuiGraphics();
        if(OrderWheel.showing()) {
            OrderWheel.render(g);
            return;
        }
        g.drawManaged(()->{
            int size=Math.clamp(g.guiWidth()/6,82,132),u=g.guiWidth()-size-8;
            String clock=board.paused()?"ПАУЗА":Board.time(board.ticks());
            String header=clock+"   "+board.headline();
            String radio=RadioKey.status();
            int radioColor=RadioKey.ready()?SEA:GOLD;
            if(!FieldSubtitles.draw(g,radio==null?header:clock+"   "+radio,radio==null?GOLD:radioColor,u-17)) {
                String detail=radio==null?board.detail():radio;
                int width=Math.min(u-17,Math.max(len(header),len(detail))+18);
                box(g,7,7,width,32,0xec18241c);box(g,7,7,2,32,GOLD);
                text(g,fit(header,width-14),15,12,GOLD);
                text(g,fit(detail,width-14),15,25,radio==null?PAPER:radioColor);
            }
            String danger=mc.player.isOnFire()?"Вы горите!":mc.player.hurtTime>0 && mc.player.getHealth()<6?
                    "Тяжёлое ранение · в укрытие":null;
            var capture=board.field().capture();
            String obstacle=capture!=null && capture.blocked()?capture.action():null;
            long now=net.minecraft.Util.getMillis();
            var offer=alerts.prompt(board.field().care(),board.field().mail(),board.revision(),danger!=null,now);
            String hint=offer==null?alerts.hint(danger,null,obstacle,now):
                    (danger==null?"":danger+" · ")+label(offer);
            var wagon=board.field().hamlet();
            boolean fieldHints=showHints && !board.field().casualty();
            boolean handsFree=!mc.player.isUsingItem();
            if(hint==null && fieldHints && handsFree && wagon!=null && wagon.near())
                hint=OPEN.getTranslatedKeyMessage().getString()+" · Последний обоз · "+wagon.status();
            if(hint==null && fieldHints && handsFree)hint=tip(mc);
            if(hint==null && fieldHints && !board.field().mail().hint().isEmpty()
                    && (handsFree || mc.player.getUseItem().is(net.minecraft.world.item.Items.SPYGLASS))) {
                offer=Offer.report(board.field().mail(),board.revision());
                hint=label(offer);
            }
            if(board.station().contains("В ЭФИРЕ"))text(g,fit(board.station(),u-20),14,41,RED);
            SoloHud.draw(g,board);
            OrderWheel.status(g);
            if(hint!=null) {
                float scale=textScale/100f;
                int limit=(int)((g.guiWidth()-36)/scale);
                var lines=FONT.split(net.minecraft.network.chat.Component.literal(offer==null?fit(hint,limit):hint),limit);
                int hw=lines.stream().mapToInt(line->FONT.width(line)).max().orElse(0)/2;
                int extra=(lines.size()-1)*11;
                g.pose().pushPose();
                g.pose().translate(g.guiWidth()/2f,g.guiHeight()-92,0);
                g.pose().scale(scale,scale,1);
                box(g,-hw-7,-8-extra,hw*2+14,17+extra,0xf0122024);
                int y=-4-extra;
                for(var line:lines) {
                    g.drawString(FONT,line,-FONT.width(line)/2,y,danger==null?GOLD:RED,false);
                    y+=11;
                }
                g.pose().popPose();
                if(!lines.isEmpty())alerts.display(offer);
            }
            if(!visible || board.width()==0 || !board.phase().equals("ACTIVE"))return;
            var sky=board.profile().equals("long")?ru.lastbahmut.campaign.Winter.at(board.ticks()):null;
            panel(g,u-2,6,size+4,size+(sky==null?29:42),DEEP,LINE);
            text(g,fit(sky==null?Board.title(board.profile()):sky.now().title,size-24),u+3,10,PAPER);
            end(g,"С ↑",u+size-3,10,GOLD);
            radar.bounds(board.profile(),u,21,size,size);
            radar.paint(g,board,-1,-1,1);
            String loc=mc.player.getBlockX()+" / "+mc.player.getBlockZ();
            text(g,fit(loc,size-6),u+3,size+24,SOFT);
            if(sky!=null) {
                String range=sky.sight(32)+" м";
                text(g,len("Обзор мобов")+len(range)+10<size?"Обзор мобов":"Мобы",u+3,size+36,SOFT);
                end(g,range,u+size-3,size+36,GOLD);
            } else if(len(loc)+len(Board.time(board.ticks()))+10<size)
                end(g,Board.time(board.ticks()),u+size-3,size+24,SEA);
        });
    }
}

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
import ru.lastbahmut.network.ArrivalLink;
import ru.lastbahmut.client.arrival.ArrivalClient;
import ru.lastbahmut.network.SurveyLink;
import ru.lastbahmut.network.ReplayLink;
import ru.lastbahmut.client.replay.ReplayHistory;
import ru.lastbahmut.client.cartography.MapSurvey;
import ru.lastbahmut.client.planning.WorkPreview;
import ru.lastbahmut.client.desk.FrontHistory;
import ru.lastbahmut.client.ui.ArrivalGate;
import ru.lastbahmut.client.ui.FieldEvents;
import ru.lastbahmut.client.ui.FieldInput;
import ru.lastbahmut.client.uniform.Insignia;
import ru.lastbahmut.client.ui.HudSettings;
import static ru.lastbahmut.client.ui.Texts.get;
import static ru.lastbahmut.client.FieldBindings.keyName;

@Mod(value = LastBahmut.ID, dist = Dist.CLIENT)
public final class FrontClient {
    static Board board;
    private static final Playtest.Clock measurement=new Playtest.Clock(Playtest::log);
    private static void measure(Minecraft mc) {
        long now=net.minecraft.Util.getMillis();
        if(arriving() || board==null || !board.member() || mc.player==null || !board.phase().equals("ACTIVE")) {
            measurement.close(now);
            return;
        }
        var field=board.field();
        boolean planning=mc.screen instanceof OperationsScreen s && (s.map.draft.active || s.tab==1 ||
                s.tab==7 && field.operation()!=null && field.operation().commander())
                || mc.screen instanceof LogisticsScreen || mc.screen instanceof WithdrawalScreen;
        var state=Playtest.activity(!board.paused() && !mc.isPaused() && mc.isWindowActive(),field.casualty(),
                field.transport().aboard(),mc.screen!=null || OrderWheel.showing(),planning);
        measurement.sample(new Playtest.Participant(field.number(),board.kit(),board.profile()),state,board.ticks(),now);
    }
    private static boolean working;
    static final KeyMapping OPEN = key("hq",GLFW.GLFW_KEY_B);
    static final KeyMapping MAP = key("map",GLFW.GLFW_KEY_M);
    static final KeyMapping WHEEL = key("orders",GLFW.GLFW_KEY_G);
    private static final TacticalMap radar=new TacticalMap(true);
    private static boolean visible=true;
    private static final FieldInput input=new FieldInput();
    private static final FieldEvents events=new FieldEvents();
    private static final ArrivalGate station=new ArrivalGate();
    private static String arrivalCampaign;
    private static String landingCampaign;
    private static net.minecraft.client.multiplayer.ClientLevel world;
    private static boolean focused;
    private static boolean detailsHeld;
    private static HudSettings.Mode mode=HudSettings.Mode.NORMAL;
    private static int motion=100;
    private static java.nio.file.Path settingsPath;

    // Registration belongs to the integrator. The persistent mode is usable independently.
    static final KeyMapping DETAILS=key("details",GLFW.GLFW_KEY_UNKNOWN);

    /** Client thread. Keep true from the station through the last convoy frame, including a stalled scene. */
    public static void arrival(boolean active) {
        String current=board!=null && board.member() && board.phase().equals("ACTIVE")?board.campaignId():null;
        if(!station.change(active,current))return;
        var mc=Minecraft.getInstance();
        measurement.close(net.minecraft.Util.getMillis());
        clearSession(mc);
        if(fieldScreen(mc.screen))mc.setScreen(null);
    }

    public static boolean arriving(){return station.ownsInput();}

    private static void arrivalTransition(String campaign, ArrivalLink.Transition state) {
        if(state==ArrivalLink.Transition.STATION) {
            ArrivalClient.reset();
            ArrivalLayers.restore();
            arrivalCampaign=campaign;
            landingCampaign=null;
            board=null;
            arrival(true);
            return;
        }
        if(!campaign.equals(arrivalCampaign))return;
        arrivalCampaign=null;
        ArrivalClient.reset();
        ArrivalLayers.restore();
        if(state==ArrivalLink.Transition.CLOSE) {
            station.reset();
            clearSession(Minecraft.getInstance());
        } else {
            // The first active board from this campaign must follow the actual handover.
            landingCampaign=campaign;
            board=null;
            arrival(false);
        }
    }

    private static void registerArrival() {
        ArrivalLink.transitions=FrontClient::arrivalTransition;
        ArrivalLink.documents=(campaign,view,open)->{
            if(!campaign.equals(arrivalCampaign) || ArrivalClient.inScene())return;
            if(open)ArrivalClient.open(view,request->ArrivalLink.request(campaign,request));
            else ArrivalClient.update(view);
        };
        ArrivalLink.frames=(campaign,frame)->{
            // A reconnect in transit can start with the first frame instead of a station visit.
            if(arrivalCampaign==null && frame.active())arrivalTransition(campaign,ArrivalLink.Transition.STATION);
            if(!campaign.equals(arrivalCampaign))return;
            if(frame.active() && frame.winter() && !ArrivalClient.inScene())Chart.preload("long");
            ArrivalClient.scene(frame,request->ArrivalLink.request(campaign,request));
            if(!ArrivalClient.inScene() && !frame.active())arrivalTransition(campaign,ArrivalLink.Transition.LANDED);
        };
        NeoForge.EVENT_BUS.addListener(ArrivalClient::camera);
    }

    static boolean fieldScreen(net.minecraft.client.gui.screens.Screen screen) {
        return screen instanceof OperationsScreen || screen instanceof LogisticsScreen
                || screen instanceof WithdrawalScreen || screen instanceof FacilityScreen
                || screen instanceof RideScreen || screen instanceof HamletPanel.Manifest || screen instanceof FieldTarget.AidSheet;
    }

    static boolean detailed(){return detailsHeld || mode==HudSettings.Mode.DETAILED;}
    static boolean minimal(){return !detailsHeld && mode==HudSettings.Mode.MINIMAL;}
    /** Factor for client-side arrival and wagon camera offsets only. */
    public static float cameraMotion(){return motion/100f;}

    static void toggle(){visible=!visible;saveSettings();}
    static void toggleHints(){showHints=!showHints;saveSettings();}
    static void toggleWheel(){OrderWheel.toggleOnly=!OrderWheel.toggleOnly;saveSettings();}
    static void cycleSubtitles(){FieldSubtitles.cycle();saveSettings();}
    static void cycleMode(){mode=mode.next();saveSettings();}
    static void cycleMotion(){motion=motion==0?100:motion-50;saveSettings();}
    static void cycleScale(){textScale=textScale==130?100:textScale+15;saveSettings();}
    static void resetLayout(){applySettings(HudSettings.DEFAULT);saveSettings();}

    static HudSettings settings() {
        return new HudSettings(mode,visible,showHints,textScale,motion,OrderWheel.toggleOnly,FieldSubtitles.percent());
    }

    private static void applySettings(HudSettings settings) {
        mode=settings.mode();
        visible=settings.minimap();
        showHints=settings.hints();
        textScale=settings.scale();
        motion=settings.motion();
        OrderWheel.toggleOnly=settings.clickOrders();
        FieldSubtitles.percent(settings.subtitles());
    }

    private static void loadSettings(Minecraft mc) {
        settingsPath=mc.gameDirectory.toPath().resolve("config/lastbahmut-hud.properties");
        try {
            applySettings(HudSettings.read(settingsPath));
        } catch(java.io.IOException | IllegalArgumentException error) {
            org.slf4j.LoggerFactory.getLogger(FrontClient.class).warn("Cannot read HUD settings",error);
        }
    }

    private static void saveSettings() {
        if(settingsPath==null)return;
        try {
            settings().write(settingsPath);
        } catch(java.io.IOException error) {
            org.slf4j.LoggerFactory.getLogger(FrontClient.class).warn("Cannot save HUD settings",error);
            Link.notice.accept(get("settings.error"));
        }
    }

    static final KeyMapping AID = key("aid",GLFW.GLFW_KEY_H);
    static final KeyMapping SPOT = key("spot",GLFW.GLFW_KEY_J);
    static final KeyMapping CARRY = key("carry",GLFW.GLFW_KEY_K);
    static final KeyMapping ROAD = key("road",GLFW.GLFW_KEY_V);
    static boolean showHints=true;
    static int textScale=100;
    static final FieldAlerts alerts=new FieldAlerts();
    static String useKey() {
        return keyName(Minecraft.getInstance().options.keyUse);
    }
    private static KeyMapping key(String id,int key) {
        return new KeyMapping("key.lastbahmut."+id,key,"key.categories.lastbahmut");
    }

    public FrontClient(IEventBus modBus) {
        registerArrival();
        ArrivalLayers.register();
        RadioKey.register(modBus);
        modBus.addListener((net.neoforged.neoforge.client.event.EntityRenderersEvent.AddLayers event) ->
                UniformLayers.dressPlayers(event));
        ru.lastbahmut.client.audio.FrontSoundPlayer.register(() -> ArrivalClient.aboard() || !arriving() && board != null && board.member()
                && !board.paused() && board.field() != null && board.field().transport().aboard());
        modBus.addListener((RegisterKeyMappingsEvent event) -> {
            event.register(OPEN);
            event.register(MAP);
            event.register(WHEEL);
            event.register(AID);
            event.register(SPOT);
            event.register(CARRY);
            event.register(ROAD);
            event.register(DETAILS);
        });
        ru.lastbahmut.network.FacilityLink.receive=FacilityScreen::receive;
        ReplayLink.receive=ReplayHistory::receive;
        SurveyLink.receive=window->{
            if(arriving() || board==null || !board.member() || !board.phase().equals("ACTIVE")
                    || !board.campaignId().equals(window.campaignId()))return;
            var survey=MapSurvey.forMap(board.campaignId(),board.profile());
            if(survey!=null)survey.replace(window);
        };
        NeoForge.EVENT_BUS.addListener(FrontWeather::fog);
        NeoForge.EVENT_BUS.addListener(SoloHud::boundary);
        NeoForge.EVENT_BUS.addListener(FieldSubtitles::message);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.RenderNameTagEvent event)->{
            var mc=Minecraft.getInstance();
            var player=mc.player;
            var entity=event.getEntity();
            if(inField(mc)) {
                boolean obscured=board.field().casualty() || OrderWheel.showing();
                if(obscured || !detailed() && entity!=mc.crosshairPickEntity) {
                    var guard=guardInsignia(entity);
                    if(guard!=null && (obscured || !guard.sergeant()))
                        event.setCanRender(net.neoforged.neoforge.common.util.TriState.FALSE);
                }
            }
            if(player!=null && board!=null && board.field().transport().aboard()
                    && event.getEntity() instanceof net.minecraft.world.entity.animal.horse.AbstractHorse horse
                    && horse.distanceToSqr(player)<36)
                event.setCanRender(net.neoforged.neoforge.common.util.TriState.FALSE);
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.RenderLivingEvent.Pre<?,?> event)->{
            var mc=Minecraft.getInstance();
            if(!inField(mc) || !board.field().casualty() || mc.getCameraEntity()!=mc.player
                    || !mc.options.getCameraType().isFirstPerson())return;
            var entity=event.getEntity();
            var camera=mc.gameRenderer.getMainCamera();
            if(camera.isInitialized() && entity.getBoundingBox().inflate(.2).contains(camera.getPosition())
                    && guardInsignia(entity)!=null)event.setCanceled(true);
        });
        Link.receive = (update, open) -> {
            if(landingCampaign!=null) {
                if(!landingCampaign.equals(update.campaignId()) || !update.member()
                        || !update.phase().equals("ACTIVE")) return;
                landingCampaign=null;
            }
            boolean landing=arriving();
            if(!station.accept(update.campaignId(),update.phase(),update.member()))return;
            if(landing)open=false;
            var mc = Minecraft.getInstance();
            flushOrder(mc);
            Board old = board;
            boolean changed=!update.campaignId().equals(TacticalMap.campaign)
                    || old!=null && old.member()!=update.member();
            if(changed) {
                measurement.close(net.minecraft.Util.getMillis());
                TacticalMap.clear();
                TacticalMap.campaign=update.campaignId();
                FrontHistory.clear();
                radar.chart=null;
            }
            if(changed || old!=null && !old.phase().equals(update.phase())) {
                clearSession(mc);
            } else if(old!=null && (old.paused()!=update.paused() || old.field().casualty()!=update.field().casualty()
                    || old.field().transport().aboard()!=update.field().transport().aboard()
                    || !old.kit().equals(update.kit()) || old.leader()!=update.leader())) {
                cancelInput(mc,true);
            }
            if(arriving())return;
            TacticalMap.observe(update);
            SoloHud.update(old,update);
            if(old!=null && old.member() && update.member() && old.campaignId().equals(update.campaignId())
                    && old.phase().equals("ACTIVE") && update.phase().equals("ACTIVE"))
                alerts.deliveries(old.field().deliveries(),update.field().deliveries(),net.minecraft.Util.getMillis());
            if(!update.profile().isBlank() && (old==null || !old.profile().equals(update.profile())))
                Chart.preload(update.profile());
            board = update;
            WorkPreview.bind(board, java.util.Set.copyOf(board.workKinds()),
                    board.workOffer(), WorkPreview.Request::line);
            OrderWheel.progress.bind(board);
            FieldTarget.receiveUnits(board,board.visibleSquads());
            FrontHistory.record(board);
            OrderWheel.check(mc);
            if(board.member() && board.phase().equals("ACTIVE"))
                events.observe(board.campaignId(),board.revision(),board.events());
            if (mc.screen instanceof OperationsScreen screen) {
                screen.update(old);
                if(open && board.desk().here() && !board.field().casualty())screen.select(7);
            }
            else if(mc.screen instanceof RideScreen screen)screen.refresh();
            else if ((mc.screen instanceof LogisticsScreen || mc.screen instanceof WithdrawalScreen)
                    && update.member() && update.phase().equals("ACTIVE")) return;
            else if (open && mc.player != null) mc.setScreen(new OperationsScreen());
        };
        // Link dispatches receive, optional reply and optional notice in that order on the client thread.
        Link.reply = reply -> {
            events.reply(reply);
            WorkPreview.reply(reply);
            if(arriving() || board==null || !board.campaignId().equals(reply.campaignId()))return;
            FieldReport.reply(reply);
            if(Minecraft.getInstance().screen instanceof RideScreen screen)screen.reply(reply);
            else if(Minecraft.getInstance().screen instanceof HamletPanel.Manifest screen)screen.reply(reply);
            else if(Minecraft.getInstance().screen instanceof FieldTarget.AidSheet screen)screen.reply(reply);
        };
        Link.notice = s -> {
            if(arriving())return;
            var order=events.notice();
            if(order!=null && net.minecraft.locale.Language.getInstance().has(order.key())) {
                if(Minecraft.getInstance().screen==null) {
                    alerts.postEvent(FieldAlerts.Priority.ORDER,order,net.minecraft.Util.getMillis());
                    return;
                }
                s=net.minecraft.network.chat.Component.translatable(order.key(),order.args().toArray()).getString();
            }
            if (Minecraft.getInstance().screen instanceof OperationsScreen screen)screen.feedback(s);
            else if (Minecraft.getInstance().screen instanceof RideScreen screen)screen.feedback(s);
            else if (Minecraft.getInstance().screen instanceof HamletPanel.Manifest screen)screen.feedback(s);
            else if (Minecraft.getInstance().screen instanceof FieldTarget.AidSheet screen)screen.feedback(s);
            else if (Minecraft.getInstance().screen instanceof FacilityScreen screen)screen.feedback(s);
            else if (Minecraft.getInstance().screen instanceof LogisticsScreen screen) screen.feedback(s);
            else if (Minecraft.getInstance().screen instanceof WithdrawalScreen screen) screen.feedback(s);
            else if(Minecraft.getInstance().screen==null)alerts.post(FieldAlerts.Priority.ORDER,s,net.minecraft.Util.getMillis());
        };
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            ReplayLink.tick();
            tick(Minecraft.getInstance());
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            OrderWheel.reset();
            ReplayLink.reset();
            ReplayHistory.clear();
            WorkPreview.bind(null,null,null,null);
            FieldTarget.reset();
            discardActions();
            FrontHistory.clear();
            SoloHud.clear();
            trenchHints.clear();
            world=null;
            FieldBindings.resetEntry();
            station.reset();
            arrivalCampaign=null;
            landingCampaign=null;
            ArrivalClient.reset();
            ArrivalLayers.restore();
            events.reset();
            focused=false;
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
            if(!ArrivalClient.inScene() && (arriving() || board==null || !board.member() || !board.paused()
                    || !event.getEntity().level().dimension().equals(ru.lastbahmut.platform.MatchServer.FRONT)))return;
            var input=event.getInput();
            input.forwardImpulse=input.leftImpulse=0;
            input.up=input.down=input.left=input.right=input.jumping=input.shiftKeyDown=false;
        });
        NeoForge.EVENT_BUS.addListener((InputEvent.InteractionKeyMappingTriggered event)->{
            if(arriving() && !ArrivalClient.inScene())return;
            if(ArrivalClient.inScene() || OrderWheel.showing() || board!=null && board.member() && board.paused()) {
                event.setSwingHand(false);
                event.setCanceled(true);
                return;
            }
            if(!event.isUseItem() || event.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND)return;
            var mc=Minecraft.getInstance();
            if(mc.player==null || mc.screen!=null || mc.getOverlay()!=null || !mc.isWindowActive()
                    || ru.lastbahmut.platform.FieldUse.busy(mc.player))return;
            if(input.useBlocked() && inField(mc)) {
                event.setSwingHand(false);
                event.setCanceled(true);
                return;
            }
            if(mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit && inField(mc)) {
                boolean conflict=board.boardingOffers().containsKey(hit.getEntity().getUUID())
                        && FieldBindings.blocked(mc.options.keyUse);
                if(conflict || FieldTarget.boarding(mc)) {
                    event.setSwingHand(false);
                    event.setCanceled(true);
                    return;
                }
            }
            var target=FieldTarget.aimed(mc);
            // A remapped use button must not spend resources when the same gesture invokes another binding.
            boolean ambiguous=target!=null && (!target.quick().isEmpty() || target.entity()!=0)
                    && FieldBindings.blocked(mc.options.keyUse);
            if(ambiguous || FieldTarget.use(target)) {
                event.setSwingHand(false);
                event.setCanceled(true);
                return;
            }
            if(mc.player.isShiftKeyDown() || !openGun(mc))return;
            event.setSwingHand(false);
            event.setCanceled(true);
        });
    }
    private static Insignia guardInsignia(net.minecraft.world.entity.Entity entity) {
        var name=entity.getCustomName();
        if(name==null)return null;
        var insignia=Insignia.read(name.getStyle().getInsertion());
        return insignia!=null && insignia.rank()==Insignia.Rank.GUARD?insignia:null;
    }

    private static boolean atStation(Minecraft mc) {
        return mc.level!=null && mc.level.dimension().equals(ru.lastbahmut.platform.ArrivalStation.STATION);
    }

    private static boolean inField(Minecraft mc) {
        return !arriving() && board!=null && board.member() && board.phase().equals("ACTIVE") && !board.paused()
                && mc.level!=null && mc.level.dimension().equals(ru.lastbahmut.platform.MatchServer.FRONT)
                && mc.player!=null && mc.player.isAlive();
    }

    private static boolean consume(KeyMapping key) {
        boolean clicked=key.consumeClick();
        while(key.consumeClick()) { /* drain repeats */ }
        return clicked;
    }

    private static boolean press(FieldInput.Key action,KeyMapping key) {
        return input.press(action,consume(key),key.isDown());
    }

    private static void flushOrder(Minecraft mc) {
        var order=events.take();
        if(order!=null && inField(mc) && net.minecraft.locale.Language.getInstance().has(order.key()))
            alerts.postEvent(FieldAlerts.Priority.ORDER,order,net.minecraft.Util.getMillis());
    }

    private static void tick(Minecraft mc) {
        flushOrder(mc);
        if(settingsPath==null)loadSettings(mc);
        if(Playtest.ENABLED)measure(mc);
        FrontWeather.update(mc,board);
        OrderWheel.check(mc);
        if(mc.level!=world) {
            if(world!=null)clearSession(mc);
            world=mc.level;
        }
        boolean active=mc.player!=null && mc.isWindowActive() && mc.getOverlay()==null;
        if(!active && focused)cancelInput(mc,false);
        focused=active;
        FieldTarget.release(mc);
        if(arriving() || atStation(mc) || !active || mc.screen!=null || OrderWheel.showing()) {
            stopWork(mc);
            // Preserve a report explicitly previewed by the desk for the first tap after closing it.
            drain();
            return;
        }

        input.begin(mc.options.keyUse.isDown());
        boolean desk=press(FieldInput.Key.DESK,OPEN);
        boolean map=press(FieldInput.Key.MAP,MAP);
        boolean ride=press(FieldInput.Key.RIDE,ROAD);
        boolean aid=press(FieldInput.Key.AID,AID);
        boolean carry=press(FieldInput.Key.CARRY,CARRY);
        if(consume(DETAILS))detailsHeld=!FieldBindings.blocked(DETAILS);
        if(!DETAILS.isDown())detailsHeld=false;

        if(desk || map || ride || aid || carry || !inField(mc)) {
            FieldReport.cancel();
            consume(SPOT);
        }
        if(desk) {
            stopWork(mc);
            if(!FieldBindings.blocked(OPEN))openDesk(mc);
            return;
        }
        if(!inField(mc)) {
            stopWork(mc);
            return;
        }
        if(map && !FieldBindings.blocked(MAP))toggle();
        if(ride && !FieldBindings.blocked(ROAD)) {
            stopWork(mc);
            var trips=board.field().transport();
            if(trips.available() && board.profile().equals("long")) {
                if(trips.aboard())RideScreen.aboard(mc);
                else mc.setScreen(new RideScreen());
            }
            return;
        }
        if(aid)care(mc,Key.AID);
        else if(carry)care(mc,Key.CARRY);
        else if(!map)FieldReport.tick(mc,board,SPOT);

        var hand=mc.player.getMainHandItem();
        boolean held=mc.screen==null && !mc.options.hideGui && !input.useBlocked() && mc.options.keyUse.isDown()
                && !board.jobs().isEmpty() && !mc.player.isShiftKeyDown() && !ru.lastbahmut.platform.FieldUse.busy(mc.player)
                && !board.field().casualty() && !board.field().transport().aboard() && !mc.player.isSpectator()
                && (hand.is(net.minecraft.world.item.Items.IRON_AXE)||hand.is(net.minecraft.world.item.Items.IRON_SHOVEL));
        if(!held)stopWork(mc);
        else {
            if(!working || mc.player.tickCount%5==0)Link.command(-1,"labor");
            working=true;
        }
    }

    private static void openDesk(Minecraft mc) {
        var target=board!=null && board.field().casualty()?null:FieldTarget.aimed(mc);
        if(FieldTarget.openObject(mc,target))return;
        if(target!=null && target.card().equals("yard")) {
            // The siege yard is a supply page. Opening it spends nothing and sends no order.
            var screen=new OperationsScreen();
            screen.select(2);
            mc.setScreen(screen);
        } else if(target!=null && !target.card().isEmpty())Link.command(target.revision(),target.card());
        else if(!openGun(mc) && !FieldTarget.openCart(mc) && !FieldTarget.openAid(mc))Link.command(-1,"menu");
    }

    private static void stopWork(Minecraft mc) {
        if(working && mc.getConnection()!=null && mc.player!=null)Link.command(-1,"release");
        working=false;
    }

    private static void drain() {
        input.cancel(Minecraft.getInstance().options.keyUse.isDown());
        press(FieldInput.Key.DESK,OPEN);
        press(FieldInput.Key.MAP,MAP);
        press(FieldInput.Key.RIDE,ROAD);
        press(FieldInput.Key.AID,AID);
        press(FieldInput.Key.CARRY,CARRY);
        consume(SPOT);
        consume(DETAILS);
        detailsHeld=false;
        FieldReport.cancel();
        FieldTarget.hide();
    }

    static void discardActions() {
        drain();
        alerts.cancel();
    }

    private static void cancelInput(Minecraft mc,boolean invalidated) {
        stopWork(mc);
        OrderWheel.cancel(mc);
        discardActions();
        FieldTarget.reset();
        if(invalidated) {
            alerts.clear();
            FieldSubtitles.clear();
        }
        // Focus changes cancel the pending intent without discarding the page or its receipt.
        if(mc.screen instanceof OperationsScreen desk)desk.cancelInput();
        else if(invalidated) {
            if(fieldScreen(mc.screen))mc.setScreen(null);
        } else if(mc.screen instanceof LogisticsScreen logistics)logistics.cancelInput();
        else if(mc.screen instanceof WithdrawalScreen withdrawal)withdrawal.cancelInput();
        else if(mc.screen instanceof FacilityScreen facility)facility.cancelInput();
        else if(mc.screen instanceof RideScreen ride)ride.cancelInput();
        else if(mc.screen instanceof HamletPanel.Manifest cart)cart.cancelInput();
        else if(mc.screen instanceof FieldTarget.AidSheet aid)aid.cancelInput();
    }

    private static void clearSession(Minecraft mc) {
        ReplayLink.reset();
        ReplayHistory.clear();
        if(mc.screen instanceof ReplayScreen)mc.setScreen(null);
        FieldBindings.resetEntry();
        WorkPreview.bind(null,null,null,null);
        events.reset();
        cancelInput(mc,true);
        SoloHud.clear();
        trenchHints.clear();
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
        if(!mc.player.canInteractWithBlock(pos,0) || !mc.level.hasChunkAt(pos))return null;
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

    static String label(Offer offer) {
        var key=switch(offer.key()) { case AID->AID;case CARRY->CARRY;case REPORT->SPOT; };
        // Preserve the original offer for the server check. Patient names, costs and deadlines
        // in free-form hints remain literal until the server can send them as arguments.
        if(offer.key()==Key.REPORT) {
            String hint=ReportText.hint(offer.report(),offer.destination());
            return keyName(key)+" · "+(hint.isEmpty()?get("hint.report"):offer.command().isBlank()?hint:get("hint.send",hint));
        }
        String text=offer.hint().isEmpty()?get("hint.nearby"):
                switch(offer.command()) {
                    case "carry home" -> get("hint.home");
                    case "carry front" -> get("hint.front");
                    case "aid request" -> get(board.field().care().giveUpCommand().isEmpty()?
                            "hint.reserve":"hint.request");
                    default -> offer.hint();
                };
        return keyName(key)+" · "+text;
    }

    static String tip(Minecraft mc) {
        if(!inField(mc) || mc.screen!=null)return null;
        var target=FieldTarget.aimed(mc);
        if(target!=null)return target.show();
        if(mc.hitResult instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK) {
            var b=hit.getBlockPos();
            if(board.desk().here() && mc.level.hasChunkAt(b) && mc.level.getBlockState(b).is(net.minecraft.world.level.block.Blocks.CARTOGRAPHY_TABLE)
                    && board.marks().stream().anyMatch(m->m.kind().equals("desk") && m.x()==b.getX() && m.z()==b.getZ()))
                return (ru.lastbahmut.platform.FieldUse.busy(mc.player)?keyName(OPEN):useKey())
                        +" · "+get("hint.desk");
        }
        var gun=aimedGun(mc);
        if(gun!=null)return ru.lastbahmut.platform.FieldUse.busy(mc.player)?
                keyName(OPEN)+" · "+get("hint.gun.inspect",gun.id()):
                useKey()+" · "+get("hint.gun.aim",gun.id(),gun.ammo());
        for(var mark:board.marks()) {
            if(mark.kind().equals("courtyard") && Math.hypot(mc.player.getX()-mark.x(),mc.player.getZ()-mark.z())<20)
                return mark.label();
        }
        var below=mc.player.blockPosition().below();
        if(!mc.level.hasChunkAt(below))return null;
        var part=FieldBlocks.part(mc.level.getBlockState(below));
        if(part!=Material.FIRE_STEP && part!=Material.WALK)return null;
        long now=net.minecraft.Util.getMillis();
        if(now>=trenchHints.computeIfAbsent(part,k->now+4000))return null;
        return get(part==Material.WALK?"hint.trench.step":mc.player.isShiftKeyDown()?
                "hint.trench.stand":"hint.trench.cover");
    }

    static void overlay(RenderGuiEvent.Post event) {
        FieldTarget.hide();
        alerts.display(null);
        var mc=Minecraft.getInstance();
        Board frame=board;
        if(ArrivalClient.inScene()) {
            ArrivalClient.render(event.getGuiGraphics(),event.getPartialTick().getGameTimeDeltaPartialTick(false));
            return;
        }
        if(arriving() || atStation(mc) || mc.screen!=null || mc.getOverlay()!=null || mc.player==null || mc.options.hideGui
                || frame==null)return;
        var g=event.getGuiGraphics();
        if(!frame.member() || !frame.phase().equals("ACTIVE") && !frame.phase().equals("FINISHED")) {
            if(showHints && !minimal() && mc.isWindowActive() && mc.player.isAlive() && !mc.player.isSpectator())
                FieldBindings.entry(g,frame);
            return;
        }
        if(OrderWheel.showing()) {
            OrderWheel.render(g);
            SoloHud.danger(g);
            return;
        }
        g.drawManaged(()->SoloHud.draw(g,frame,radar,visible,detailed()));
    }
}

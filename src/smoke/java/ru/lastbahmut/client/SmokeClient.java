package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import ru.lastbahmut.network.Link;
import java.util.UUID;
import static ru.lastbahmut.client.ui.Texts.get;

/** Opt-in test compiled only for -Psmoke. Never enter an existing world. */
@EventBusSubscriber(modid="lastbahmut",value=Dist.CLIENT)
public final class SmokeClient {
    private static final String PROFILE = System.getProperty("lastbahmut.smoke");
    private static int stage, ticks, wait;
    private static final java.util.List<String> heard = new java.util.ArrayList<>();

    @SubscribeEvent
    public static void onSound(net.neoforged.neoforge.client.event.sound.PlaySoundEvent event) {
        if (PROFILE != null && PROFILE.startsWith("audio-") &&
                event.getOriginalSound().getLocation().getNamespace().equals("lastbahmut"))
            heard.add(event.getName());
    }

    private static String world;
    private static boolean sprint;
    private static int beforeCrew;
    private static long wheelVersion,guard,mobile;
    private static java.util.List<ru.lastbahmut.military.CommandPlan.Stage> queue;

    private static void wheelKey(int number) {
        OrderWheel.key(new net.neoforged.neoforge.client.event.InputEvent.Key('0'+number,0,org.lwjgl.glfw.GLFW.GLFW_PRESS,0));
    }
    private static void verifyGuard() {
        var card=FrontClient.board.field().commands().get(guard);
        if(card==null || !card.action().equals("hold") || card.mobile() || card.released() || !card.queue().equals(queue))
            throw new IllegalStateException("Orders or garrison changed unexpectedly: "+card);
    }

    private static OperationsScreen.Control refusal;
    private static long requested,orderedStart,radioRevision;
    private static int beforeDeparture;
    private static boolean firstOnBoard;
    private static boolean press(Minecraft mc,String label) {
        if(!(mc.screen instanceof OperationsScreen screen))throw new IllegalStateException("Missing field table");
        var button=screen.visibleControl(label);
        if(button!=null && screen.mouseClicked(button.x(),button.y(),0))return true;
        if(ticks>wait+120)throw new IllegalStateException("Missing control "+label+" at "+screen.scroll+"/"+screen.scrollMax);
        if((ticks-wait)%4==0)screen.mouseScrolled(screen.width-20,screen.height/2.,0,-1);
        return false;
    }
    private static boolean layerSites;
    private static int focusX,focusZ;
    private static void tap(net.minecraft.client.gui.screens.Screen screen,int key) {
        screen.keyPressed(key,0,0);
        screen.keyReleased(key,0,0);
    }
    private static ru.lastbahmut.evacuation.Withdrawal.Panel retreat() {
        return new com.google.gson.Gson().fromJson(FrontClient.board.withdrawal(),
                ru.lastbahmut.evacuation.Withdrawal.Panel.class);
    }
    private static boolean withdrawClick(WithdrawalScreen s,int x,int y) {
        float scale=(float)Math.min(s.width/710.,s.height/388.);
        return s.mouseClicked((s.width-704*scale)*.5+x*scale,(s.height-382*scale)*.5+y*scale,0);
    }
    private static void facilityClick(Minecraft mc,int x,int y) {
        if(!(mc.screen instanceof FacilityScreen s))throw new IllegalStateException("Missing facility window");
        double pixel=mc.getWindow().getGuiScale();
        double fit=Math.min((s.width-8d)/526,(s.height-8d)/326);
        float scale=(float)Math.min(fit,Math.max(1,Math.floor(fit*pixel))/pixel);
        int left=Math.round((s.width/scale-526)/2),top=Math.round((s.height/scale-326)/2);
        if(!s.mouseClicked((left+x)*scale,(top+y)*scale,0))
            throw new IllegalStateException("Control unavailable at "+x+"/"+y);
    }

    private static void visit(Minecraft mc,double x,double y,double z,float yaw,float pitch) {
        mc.setScreen(null);
        var server=mc.getSingleplayerServer();
        var id=mc.player.getUUID();
        server.execute(()->{
            var p=server.getPlayerList().getPlayer(id);
            if(p!=null && p.serverLevel().dimension().equals(ru.lastbahmut.platform.MatchServer.FRONT))
                p.teleportTo(p.serverLevel(),x,y,z,yaw,pitch);
        });
    }
    private static void interact(Minecraft mc,int x,int y,int z) {
        var pos=new net.minecraft.core.BlockPos(x,y,z);
        var look=pos.getCenter().subtract(mc.player.getEyePosition());
        mc.player.setYRot((float)Math.toDegrees(Math.atan2(-look.x,look.z)));
        mc.player.setXRot((float)Math.toDegrees(Math.atan2(-look.y,look.horizontalDistance())));
        if(!(mc.player.pick(4.5,1,false) instanceof net.minecraft.world.phys.BlockHitResult aim) ||
                !aim.getBlockPos().equals(pos))
            throw new IllegalStateException("Workplace obscured at "+pos+" from "+mc.player.position());
        mc.gameMode.useItemOn(mc.player,net.minecraft.world.InteractionHand.MAIN_HAND,aim);
    }
    private static void step(int next) {
        stage=next;
        wait=ticks+15;
        System.out.println("LB-CHECK stage="+stage+" tick="+ticks);
    }
    private static void shot(Minecraft mc,String suffix) {
        Screenshot.grab(mc.gameDirectory,PROFILE+"-"+suffix+"-check.png",mc.getMainRenderTarget(),
                msg->System.out.println("LB-CHECK "+msg.getString()));
    }
    // A board update can invalidate the previous frame before ClientTickEvent.Post.
    // Send both keys against the freshly rendered controls, with normal focus checks.
    @SubscribeEvent
    public static void logisticsFrame(net.neoforged.neoforge.client.event.RenderFrameEvent.Post event) {
        if(stage!=42 || ticks<wait)return;
        var mc=Minecraft.getInstance();
        if(!(mc.screen instanceof LogisticsScreen s) || !SupplyInput.active(s))return;
        shot(mc,"logistics");
        tap(s,org.lwjgl.glfw.GLFW.GLFW_KEY_TAB);
        tap(s,org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER);
        if(!(mc.screen instanceof OperationsScreen))
            throw new IllegalStateException("First keyboard control did not return to headquarters");
        System.out.println("LB-STORES-KEYS PASS Tab and Enter returned to headquarters");
        step(43);
    }
    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (PROFILE==null || PROFILE.equals("assault") || stage==99) return;
        var mc=Minecraft.getInstance();
        if (++ticks>(PROFILE.equals("long")?60000:5600)) {
            System.err.println("LB-CHECK TIMEOUT stage="+stage+" screen="+mc.screen);
            stage=99;
            if (mc.level!=null) mc.level.disconnect();
            throw new IllegalStateException("Timed out during gameplay check");
        }
        if (ticks<wait || mc.getOverlay()!=null) return;
        if (stage==0 && mc.screen instanceof TitleScreen) {
            if(!"null".equals(System.getenv("ALSOFT_DRIVERS")))throw new IllegalStateException("Expected silent OpenAL driver");
            System.out.println("LB-AUDIO null driver, master="+mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER));
            world="lb-test-"+UUID.randomUUID();
            step(1);
            mc.createWorldOpenFlows().createFreshLevel(world,new LevelSettings(world,GameType.CREATIVE,
                false,Difficulty.NORMAL,true,new GameRules(),WorldDataConfiguration.DEFAULT),
                new WorldOptions(4107,false,false),
                r->r.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                        .value().createWorldDimensions(),mc.screen);
            return;
        }
        if (stage==0 || mc.player==null || mc.level==null || mc.getSingleplayerServer()==null ||
                !mc.getSingleplayerServer().getWorldData().getLevelName().equals(world)) return;
        if (PROFILE.startsWith("audio-")) {
            if (stage == 1) {
                var id = mc.player.getUUID();
                var server = mc.getSingleplayerServer();
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(id);
                    ru.lastbahmut.platform.FrontAudio.intro(player);
                    ru.lastbahmut.platform.FrontAudio.intro(player);
                    ru.lastbahmut.network.AudioLink.send(player, ru.lastbahmut.audio.BattleSound.at(160,0,0,0));
                    ru.lastbahmut.network.AudioLink.send(player, ru.lastbahmut.audio.BattleSound.at(-2,1,1,6));
                });
                step(201);
                return;
            }
            if (stage == 201) {
                if (heard.size() < 3 && ticks < wait+60) return;
                String order = PROFILE.equals("audio-ru") ? "intro.order_ru" : "intro.order_en";
                if (!heard.equals(java.util.List.of(order, "battle.impact", "battle.distant")))
                    throw new IllegalStateException("Unexpected order, duplicates or missing audio: "+heard);
                for (String key : heard) {
                    var loc = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("lastbahmut",key);
                    var eventSet = mc.getSoundManager().getSoundEvent(loc);
                    if (eventSet == null || eventSet.getWeight() == 0)
                        throw new IllegalStateException("Missing sound: "+loc);
                }
                System.out.println("LB-AUDIO PASS "+heard);
                shot(mc,"order");
                step(11);
                return;
            }
        }
        var board=FrontClient.board;
        if (board==null) return;
        String cmd=null;
        switch (stage) {
            case 1 -> {
                if (!board.phase().equals("EMPTY")) return;
                Link.command(board.revision(),"menu");
                step(20);return;
            }
            case 20 -> {
                if (!(mc.screen instanceof OperationsScreen s) || s.map.chart==null || !s.map.chart.ready())return;
                s.panel.profile=PROFILE;
            }
            case 21 -> {
                shot(mc,"setup");
                requested=System.nanoTime();
                Link.command(board.revision(),"create "+PROFILE);
                step(2);return;
            }
            case 2 -> {
                if (!board.phase().equals("LOBBY")) {
                    if(PROFILE.equals("long") && board.phase().equals("BUILDING")) {
                        if(ticks%200==0)System.out.println("LB-WINTER "+board.headline());
                        if(Boolean.getBoolean("lastbahmut.fastCheck") && !sprint) {
                            sprint=true;
                            var server=mc.getSingleplayerServer();
                            server.execute(()->server.tickRateManager().requestGameToSprint(33000));
                        }
                    }
                    return;
                }
                if(sprint) {
                    var server=mc.getSingleplayerServer();
                    server.execute(()->server.tickRateManager().stopSprinting());
                }
                System.out.println("LB-LOBBY "+PROFILE+" "+(System.nanoTime()-requested)/1_000_000+" ms");
                cmd="join";
            }
            case 3 -> {
                if (!board.member() || !mc.level.dimension().location().toString().equals("lastbahmut:front")) return;
                if(PROFILE.equals("blitz") && !board.kit().equals("scout")) {
                    Link.command(board.revision(),"kit scout");
                    step(3);return;
                }
                shot(mc,"lobby");cmd="ready yes";
            }
            case 4 -> { if (!board.ready()) return; orderedStart=System.nanoTime(); cmd="start"; }
            case 5 -> {
                if(!board.phase().equals("ACTIVE")) return;
                if(orderedStart!=0 && board.ticks()>0) {
                    System.out.println("LB-ACTIVE "+PROFILE+" "+(System.nanoTime()-orderedStart)/1_000_000+" ms");
                    orderedStart=0;
                }
                if(board.ticks()<115)return;
                if(PROFILE.equals("normal")) {
                    mc.setScreen(null);
                    step(27);return;
                }
                if(PROFILE.equals("long")) {
                    visit(mc,505.5,64,100.5,-90,18);
                    step(60);return;
                }
                cmd="menu";
            }
            case 91 -> {
                    visit(mc,288.5,71,1162.5,178,6);
                    step(78);return;
            }
            case 78 -> {
                if(mc.player.getZ()<1150 || !mc.player.onGround()) {
                    if(ticks>wait+150)throw new IllegalStateException("Missing far fortress");
                    return;
                }
                if(mc.player.getY()<70.9 || mc.level.getBiome(mc.player.blockPosition())
                        .is(net.minecraft.world.level.biome.Biomes.SNOWY_PLAINS))
                    throw new IllegalStateException("Wrong terrain in the temperate campaign");
                System.out.println("LB-STREAM PASS temperate citadel");
                visit(mc,273.5,70,1170.5,-8,22);
                step(142);return;
            }
            case 142 -> {
                var hud=board.field().capture();
                if(hud==null || !hud.magnet() || !hud.title().contains("Башня") || !hud.action().contains("нижнем")) {
                    if(ticks>wait+80)throw new IllegalStateException("Missing tower entry hint: "+hud);
                    return;
                }
                if(hud.progress()!=0)throw new IllegalStateException("Tower progress on roof: "+hud);
                shot(mc,"roof");
                visit(mc,272.5,64,1168.5,0,31);
                step(143);return;
            }
            case 143 -> {
                var hud=board.field().capture();
                if(hud==null || !hud.magnet() || hud.total()!=600 ||
                        !(hud.action().contains("Удерживайте") || hud.action().contains("Вытесните"))) {
                    if(ticks>wait+80)throw new IllegalStateException("Missing tower capture HUD: "+hud);
                    return;
                }
                shot(mc,"chamber");
                System.out.println("LB-CHAMBER PASS entry hint on roof and live 30 second objective in tower");
                step(8);return;
            }
            case 60 -> {
                if(!board.desk().here()) {
                    if(ticks>wait+80)throw new IllegalStateException("Missing command desk: "+mc.player.position());
                    return;
                }
                shot(mc,"table");
                interact(mc,508,64,100);
                step(61);return;
            }
            case 61 -> {
                if(!(mc.screen instanceof OperationsScreen s) || s.tab!=7)
                    throw new IllegalStateException("Desk did not open the command map");
                if(s.map.lens==null)return;
                s.map.lens.near(500,225,554);
                s.map.tx=508;s.map.tz=750;
                Link.command(board.revision(),"priority 508 750");
                step(62);return;
            }
            case 62 -> {
                if(board.desk().until()<=board.ticks())throw new IllegalStateException("No command objective");
                shot(mc,"command");
                step(63);return;
            }
            case 63 -> {
                Link.command(board.revision(),"telegraph workshop");
                step(70);return;
            }
            case 70 -> {
                if(!(mc.screen instanceof FacilityScreen menu))throw new IllegalStateException("Telegraph not connected");
                shot(mc,"telegraph");
                menu.onClose();
                step(71);return;
            }
            case 71 -> {
                if(!(mc.screen instanceof OperationsScreen))throw new IllegalStateException("No return to command table");
                visit(mc,527.5,64,112.5,180,17);
                step(64);return;
            }
            case 64 -> {
                shot(mc,"furnace");
                interact(mc,527,64,109);
                step(65);return;
            }
            case 65 -> {
                if(!(mc.screen instanceof FacilityScreen))throw new IllegalStateException("Smithy not interactive: "+mc.screen);
                shot(mc,"smithy-open");
                beforeCrew=board.field().workshop().reserve();
                facilityClick(mc,350,181);
                step(72);return;
            }
            case 72 -> {
                shot(mc,"smithy");
                facilityClick(mc,353,270);
                step(73);return;
            }
            case 73 -> {
                if(board.field().workshop().reserve()!=beforeCrew-1) {
                    if(ticks>wait+50)throw new IllegalStateException("Shift not charged");
                    return;
                }
                shot(mc,"shift");
                System.out.println("LB-SMITH PASS telegraph + controls + staff");
                step(66);return;
            }
            case 66 -> {
                visit(mc,500.5,64,159.5,180,-5);
                step(67);return;
            }
            case 67 -> {
                if(board.desk().here())throw new IllegalStateException("Desk benefits persisted in field");
                if(!mc.level.getBiome(mc.player.blockPosition()).is(net.minecraft.world.level.biome.Biomes.SNOWY_PLAINS))
                    throw new IllegalStateException("Not a snow biome");
                shot(mc,"fort");
                step(68);return;
            }
            case 68 -> {
                visit(mc,534.5,64,114.5,0,-16);
                step(75);return;
            }
            case 75 -> {
                shot(mc,"stairs");
                visit(mc,538.5,71,112.5,178,6);
                step(76);return;
            }
            case 76 -> {
                if(mc.player.getY()<70.9 || !mc.player.onGround())throw new IllegalStateException("Missing wall walk");
                shot(mc,"rampart");
                visit(mc,500.5,64,273.5,0,-4);
                step(69);return;
            }
            case 77 -> {
                if(mc.player.getZ()<4900 || !mc.player.onGround()) {
                    if(ticks>wait+150)throw new IllegalStateException("Distant wall not loaded");
                    return;
                }
                if(mc.player.getY()<70.9 || !mc.level.getBiome(mc.player.blockPosition())
                        .is(net.minecraft.world.level.biome.Biomes.SNOWY_PLAINS))
                    throw new IllegalStateException("Missing terrain on first arrival");
                System.out.println("LB-STREAM PASS far rampart + biome");
                shot(mc,"citadel");
                step(8);return;
            }
            case 69 -> {
                shot(mc,"road");
                System.out.println("LB-WINTER PASS snow + desk + shared objective + smithy + field");
                visit(mc,450.5,64,428.5,180,9);
                step(100);return;
            }
            case 100 -> {
                var cart=board.field().hamlet();
                if(cart==null || !cart.near() || !mc.player.onGround()) {
                    if(ticks>wait+120)throw new IllegalStateException("Cannot reach hamlet "+mc.player.position()+" "+cart);
                    return;
                }
                shot(mc,"hamlet");
                Link.command(board.revision(),"menu");
                step(101);return;
            }
            case 101 -> {
                if(!(mc.screen instanceof OperationsScreen s) || s.tab!=7)
                    throw new IllegalStateException("Hamlet panel unavailable");
                var cart=board.field().hamlet();
                if(cart.waiting()!=15 || cart.aboard()!=0)throw new IllegalStateException("Initial wagon state "+cart);
                if(!press(mc,get("use.action.mark")+" · "+get("use.cargo.first")))return;
                step(102);return;
            }
            case 102 -> {
                var cart=board.field().hamlet();
                if(cart.aboard()!=0 || cart.marked()!=1)throw new IllegalStateException("Cannot mark smith "+cart);
                if(!press(mc,get("use.action.mark")+" · "+get("use.cargo.grain")))return;
                step(103);return;
            }
            case 103 -> {
                var cart=board.field().hamlet();
                if(cart.marked()!=9 || cart.aboard()!=0 || cart.waiting()!=15)
                    throw new IllegalStateException("Cargo differs from selection "+cart);
                beforeDeparture=board.field().workshop().reserve();
                if(!press(mc,get("use.cart.assist")))return;
                shot(mc,"hamlet-load");
                step(104);return;
            }
            case 104 -> {
                var cart=board.field().hamlet();
                if(board.field().workshop().reserve()!=beforeDeparture-1)
                    throw new IllegalStateException("Unexpected driver cost "+cart);
                if(cart.phase()==ru.lastbahmut.evacuation.Hamlet.Phase.LOADING && ticks<=wait+260) {
                    if(!firstOnBoard && cart.aboard()==1 && cart.marked()==8) {
                        shot(mc,"hamlet-progress");
                        firstOnBoard=true;
                    }
                    return;
                }
                if(!firstOnBoard || cart.phase()!=ru.lastbahmut.evacuation.Hamlet.Phase.OUT ||
                        cart.aboard()!=9 || cart.waiting()!=6 || cart.marked()!=0)
                    throw new IllegalStateException("Wrong departure "+cart);
                mc.setScreen(null);
                System.out.println("LB-HAMLET-CLIENT PASS click smith + grain, one driver, two loads, tools + Boris remain");
                var server=mc.getSingleplayerServer();
                if(Boolean.getBoolean("lastbahmut.fastCheck")) {
                    int advance=(int)(6610-board.ticks());
                    if(advance>0)server.execute(()->server.tickRateManager().requestGameToSprint(advance));
                    step(74);return;
                }
                visit(mc,500.5,64,100.5,0,9);
                step(80);return;
            }
            case 80 -> {
                if(!board.field().canOpenFront() || board.field().directions().size()!=3)
                    throw new IllegalStateException("Missing first solo choice");
                // The scripted visit to the hamlet moves only the player. Let the escort get back on foot.
                if(board.field().transport().guards()!=6) {
                    if(ticks>wait+1200)throw new IllegalStateException("Guard did not regroup "+board.field().transport());
                    return;
                }
                System.out.println("LB-REGROUP PASS six guards ready after "+(ticks-wait)+" ticks");
                Link.command(board.revision(),"menu");
                step(81);return;
            }
            case 81 -> {
                if(!(mc.screen instanceof OperationsScreen s) || s.tab!=7)
                    throw new IllegalStateException("No solo headquarters on B");
                shot(mc,"first-order");
                s.panel.logistics(LogisticsScreen.MATERIALS);
                step(82);return;
            }
            case 82 -> {
                if(!(mc.screen instanceof LogisticsScreen s))throw new IllegalStateException("No supply chain");
                shot(mc,"materials");
                s.onClose();
                Link.command(board.revision(),"advance 1");
                step(83);return;
            }
            case 83 -> {
                if(board.field().canOpenFront())throw new IllegalStateException("Did not enter battle");
                mc.setScreen(null);
                net.minecraft.client.KeyMapping.click(FrontClient.ROAD.getKey());
                step(84);return;
            }
            case 84 -> {
                if(!(mc.screen instanceof RideScreen s) || board.field().transport().aboard())
                    throw new IllegalStateException("No passenger panel on V, focus="+mc.isWindowActive()
                            +" screen="+mc.screen+" routes="+board.field().transport());
                shot(mc,"depart");
                var trip=board.field().transport().options().stream().filter(o->o.action().startsWith("ride front ") && o.enabled())
                        .findFirst().orElseThrow();
                s.choose(0);
                s.confirm();
                step(85);return;
            }
            case 85 -> {
                if(!board.field().transport().aboard() || !mc.player.isPassenger() || mc.screen!=null
                        || board.field().transport().guards()!=6) {
                    if(ticks>wait+80)throw new IllegalStateException("Boarding not visible "+board.field().transport());
                    return;
                }
                if(mc.player.getZ()<180)return;
                shot(mc,"passenger");
                Link.command(board.revision(),"pause on");
                step(92);return;
            }
            case 92 -> {
                if(!board.paused() || board.field().briefing().isEmpty())
                    throw new IllegalStateException("No mid-trip briefing");
                Link.command(board.revision(),"menu");
                step(93);return;
            }
            case 93 -> {
                if(!(mc.screen instanceof OperationsScreen) || !board.field().transport().aboard()
                        || board.field().transport().guards()!=6)throw new IllegalStateException("Lost ride while paused");
                shot(mc,"break");
                mc.setScreen(null);
                Link.command(board.revision(),"pause off");
                step(86);return;
            }
            case 86 -> {
                if(ticks>wait+1400)throw new IllegalStateException("Passenger stalled at "+mc.player.position());
                if(board.field().transport().aboard() || mc.player.isPassenger() || !mc.player.onGround())return;
                if(mc.player.getZ()<680 || mc.player.getZ()>710)
                    throw new IllegalStateException("Early exit at "+mc.player.position());
                System.out.println("LB-PASSENGER PASS solo + materials + V + ride + streamed terrain "+mc.player.position());
                step(88);return;
            }
            case 88 -> {
                shot(mc,"arrival");
                mc.options.keyUp.setDown(true);
                step(89);return;
            }
            case 89,90 -> {
                // Stay on the carriageway between the posts before turning towards the flag.
                double dx=(mc.player.getZ()<730?500.5:508)-mc.player.getX();
                double dz=mc.player.getZ()<730?6:750-mc.player.getZ();
                mc.player.setYRot((float)-Math.toDegrees(Math.atan2(dx,dz)));
                mc.player.setXRot(14);
                if(ticks>wait+420) {
                    mc.options.keyUp.setDown(false);
                    throw new IllegalStateException("Approach blocked at "+mc.player.position());
                }
                if(stage==89 && mc.player.getZ()>731) {
                    shot(mc,"approach");
                    step(90);return;
                }
                if(mc.player.getZ()<742)return;
                mc.options.keyUp.setDown(false);
                System.out.println("LB-APPROACH PASS marched to "+mc.player.position());
                step(87);return;
            }
            case 87 -> {
                if(board.field().capture()==null || board.field().capture().progress()==0) {
                    if(ticks>wait+100)throw new IllegalStateException("No capture UI");
                    return;
                }
                shot(mc,"capture");
                visit(mc,477.5,64,3164.5,90,-9);
                step(105);return;
            }
            case 105 -> {
                if(mc.player.getZ()<3100 || !mc.player.onGround()
                        || !mc.level.getBlockState(new net.minecraft.core.BlockPos(469,65,3164))
                                .is(net.minecraft.world.level.block.Blocks.IRON_BARS)) {
                    if(ticks>wait+120)throw new IllegalStateException("Hospital grille missing "+mc.player.position());
                    return;
                }
                shot(mc,"hospital-east");
                visit(mc,461.5,64,3164.5,-90,10);
                step(106);return;
            }
            case 106 -> {
                if(mc.player.getX()>465 || !mc.player.onGround()) {
                    if(ticks>wait+120)throw new IllegalStateException("Cannot enter courtyard "+mc.player.position());
                    return;
                }
                shot(mc,"hospital-yard");
                mc.options.keyUp.setDown(true);
                step(107);return;
            }
            case 107 -> {
                if(mc.player.getX()<472) {
                    if(ticks>wait+180) {
                        mc.options.keyUp.setDown(false);
                        throw new IllegalStateException("Hospital shortcut blocked "+mc.player.position());
                    }
                    return;
                }
                mc.options.keyUp.setDown(false);
                if(!mc.level.getBlockState(new net.minecraft.core.BlockPos(469,65,3164)).isAir()
                        || board.marks().stream().noneMatch(mark->mark.kind().equals("courtyard") && mark.label().contains("открыт")))
                    throw new IllegalStateException("Hospital shortcut not synchronized");
                System.out.println("LB-COURTYARD-CLIENT PASS east gate + walk from west "+mc.player.position());
                visit(mc,538.5,71,4912.5,178,6);
                step(77);return;
            }
            case 74 -> {
                if(board.ticks()<6550)return;
                if(mc.level.getRainLevel(1)<.95)throw new IllegalStateException("Snowstorm did not start");
                var cart=board.field().hamlet();
                if(cart.delivered()!=9 || cart.waiting()!=6)
                    throw new IllegalStateException("Wagon did not unload both cargoes "+cart);
                if(!cart.specialist().startsWith("Кузнец Илья №") || !cart.specialist().contains("10 с вместо 15 с"))
                    throw new IllegalStateException("Missing smith after discharge "+cart);
                System.out.println("LB-HAMLET-CLIENT PASS hospital + warehouse delivery + discharged smith");
                shot(mc,"blizzard");
                System.out.println("LB-STORM PASS weather cycle");
                visit(mc,406.5,64,279.5,0,23);
                step(108);return;
            }
            case 108 -> {
                if(!mc.player.onGround() || mc.player.getBlockX()!=406) {
                    if(ticks>wait+120)throw new IllegalStateException("Cannot reach building site "+mc.player.position());
                    return;
                }
                var bag=mc.player.getInventory();
                for(int i=0;i<9;i++)if(bag.getItem(i).is(net.minecraft.world.item.Items.IRON_SHOVEL))bag.selected=i;
                mc.options.keyShift.setDown(true);
                step(109);return;
            }
            case 109,110 -> {
                var target=FieldTarget.aimed(mc);
                var first=board.field().workshop().stake();
                if(target==null || !target.quick().startsWith("works mark 406 63 282 ") ||
                        (stage==110 && (first==null || !target.hint().contains("2 блока")))) {
                    if(ticks>wait+100)throw new IllegalStateException("Bad shovel target "+target+" at "+mc.hitResult+
                            " focus="+mc.isWindowActive()+" shift="+mc.player.isShiftKeyDown()+" first="+first);
                    return;
                }
                if(stage==110)shot(mc,"shovel");
                net.minecraft.client.KeyMapping.click(mc.options.keyUse.getKey());
                step(stage+1);
                // The receipt for the first stake owns the hint until it expires.
                if(stage==110)wait+=40;
                return;
            }
            case 111 -> {
                var pos=new net.minecraft.core.BlockPos(406,63,282);
                if(board.field().workshop().stake()!=null || !mc.level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.LADDER)
                        || !mc.level.getBlockState(pos.east()).isAir()) {
                    if(ticks>wait+100)throw new IllegalStateException("Missing physical trench "+mc.level.getBlockState(pos)
                            +" "+mc.level.getBlockState(pos.east())+" first="+board.field().workshop().stake());
                    return;
                }
                mc.options.keyShift.setDown(false);
                System.out.println("LB-STAKE-CLIENT PASS Shift + use twice, ladder and cover at "+pos);
                shot(mc,"shelter");
                step(8);return;
            }
            case 6 -> {
                if (!(mc.screen instanceof OperationsScreen s) || s.map.chart==null || !s.map.chart.ready()) return;
                shot(mc,"hq");
                if(s.panel.limit!=board.field().limit())throw new IllegalStateException("Cargo limit mismatch");
                double u=s.map.x+s.map.w*.4,v=s.map.y+s.map.h*.6;
                int wx=s.map.wx(u),wz=s.map.wz(v);
                s.map.zoom(u,v,1.5);
                s.map.press(u,v,0);
                s.map.release(u,v);
                if (Math.abs(s.map.tx-wx)>1 || Math.abs(s.map.tz-wz)>1)
                    throw new IllegalStateException("Map target moved during zoom");
                s.map.press(u+30,v+15,1);
                if(TacticalMap.pins.size()!=1)throw new IllegalStateException("Personal mark not created");
                s.select(1);
                // Solo already paid for its first squad. A redundant hire would consume the wagon crew.
                if (!PROFILE.equals("mill") && board.squads().isEmpty()) cmd="recruit 3";
            }
            case 7 -> {
                if (!PROFILE.equals("mill") && board.squads().isEmpty()) return;
                if (!(mc.screen instanceof OperationsScreen s)) return;
                shot(mc,"zoom");
                s.map.lens.all();
                s.select(0);
                if(!PROFILE.equals("mill"))s.panel.squad=1;
                step(PROFILE.equals("blitz")?150:24);return;
            }
            case 150 -> {
                if(!(mc.screen instanceof OperationsScreen s))throw new IllegalStateException("Missing map");
                layerSites=TacticalMap.sites;
                var layers=s.visibleControl(get("desk.label.map_layers"));
                if(layers==null || !s.mouseClicked(layers.x(),layers.y(),0))throw new IllegalStateException("Missing layers");
                wheelVersion=board.revision();
                step(151);return;
            }
            case 151 -> {
                if(!(mc.screen instanceof OperationsScreen s) || s.visibleControl(get("desk.label.close_hq"))!=null ||
                        s.visibleControl(get("desk.label.sites"))==null)throw new IllegalStateException("Layer focus reached the map");
                tap(s,org.lwjgl.glfw.GLFW.GLFW_KEY_TAB);
                s.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0);
                s.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0);
                s.keyReleased(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0);
                if(TacticalMap.sites==layerSites)throw new IllegalStateException("Held Enter toggled layer twice");
                step(144);return;
            }
            case 144 -> {
                if(!(mc.screen instanceof OperationsScreen s))throw new IllegalStateException("Lost keyboard focus");
                shot(mc,"layers");
                tap(s,org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER);
                tap(s,org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE);
                s.map.lens.near(250,300,460);
                s.map.tx=250;s.map.tz=300;
                tap(s,org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT);
                tap(s,org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE);
                if(TacticalMap.sites!=layerSites || s.map.tx!=250)throw new IllegalStateException("Keyboard preview committed early");
                tap(s,org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT);
                focusX=240;focusZ=300;
                step(145);return;
            }
            case 145 -> {
                if(!(mc.screen instanceof OperationsScreen s))throw new IllegalStateException("Map closed by Esc");
                shot(mc,"key-target");
                tap(s,org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER);
                if(s.map.tx!=focusX || s.map.tz!=focusZ || wheelVersion!=board.revision())
                    throw new IllegalStateException("Local target committed as order or moved: "+s.target());
                System.out.println("LB-MAP-KEYS PASS modal layers, held Enter, arrow preview, Esc, target "+s.target());
                s.map.lens.all();
                step(24);return;
            }
            case 24 -> {
                shot(mc,"overview");
                if(!(mc.screen instanceof OperationsScreen s))return;
                if(s.map.lens.u(0)>=58) {
                    int z=PROFILE.equals("mill")?240:300;
                    int oldX=s.map.tx,oldZ=s.map.tz;
                    s.map.press(s.map.x+20,s.map.sy(z),0);
                    if(s.map.lens.overview() || Math.abs(s.map.lens.z()-z)>1 || s.map.tx!=oldX || s.map.tz!=oldZ)
                        throw new IllegalStateException("Sector navigation changed the target or moved to the wrong sector");
                }
                if(!PROFILE.equals("mill")){
                    s.map.lens.near(250,300,490);
                    s.select(3);
                    s.panel.editing=true;
                    for(char ch:"Западная переправа".toCharArray())s.charTyped(ch,0);
                    tap(s,org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER);
                    if(!s.panel.comment.equals("Западная переправа") || s.panel.editing)
                        throw new IllegalStateException("Cannot enter letter text");
                    Link.command(board.revision(),"spot word 73 323");
                    step(25);return;
                }
                step(27);return;
            }
            case 25 -> {
                if(board.field().mail().entries().stream().noneMatch(r->r.title().contains("Со слов") && r.action()==0))
                    throw new IllegalStateException("Missing private map note");
                shot(mc,"intel");
                if(!(mc.screen instanceof OperationsScreen s))return;
                s.select(0);
                s.map.lens.near(250,125,225);
                int u=s.map.sx(258),v=s.map.sy(170);
                s.map.press(u,v,0);
                s.map.release(u,v);
                if(Math.abs(s.map.tx-258)>1 || Math.abs(s.map.tz-170)>1)
                    throw new IllegalStateException("Could not select the order target on the map");
                Link.command(board.revision(),"order "+board.squads().getFirst()+" hold "+s.target());
            }
            case 26 -> {
                if(!(mc.screen instanceof OperationsScreen s))return;
                if(board.field().squads().isEmpty())throw new IllegalStateException("Missing squad card");
                if(board.field().arrows().stream().noneMatch(a->a.toX()==s.map.tx && a.toZ()==s.map.tz)) {
                    if(ticks>wait+80)throw new IllegalStateException("Rear guard order did not appear on the map");
                    return;
                }
                shot(mc,"command");
                mc.setScreen(null);
                OrderWheel.remember(board.squads().getFirst());
                OrderWheel.open(mc);
                step(28);return;
            }
            case 28 -> {
                if(mc.screen!=null || !OrderWheel.showing() || mc.mouseHandler.isMouseGrabbed())
                    throw new IllegalStateException("Missing order wheel overlay");
                shot(mc,"wheel");
                wheelVersion=board.revision();
                OrderWheel.click(mc,1,77,0);
                if(OrderWheel.showing() || !mc.mouseHandler.isMouseGrabbed())
                    throw new IllegalStateException("Right-click did not cancel the order wheel");
                OrderWheel.open(mc);
                OrderWheel.click(mc,0,0,0);
                if(OrderWheel.showing())throw new IllegalStateException("Centre did not cancel");
                step(112);return;
            }
            case 112 -> {
                if(wheelVersion!=board.revision() || board.field().arrows().stream().noneMatch(a->a.task().equals("hold")))
                    throw new IllegalStateException("Cancelled input changed the guard order");
                System.out.println("LB-WHEEL PASS two cancellations preserved the order and revision");
                OrderWheel.open(mc);
                OrderWheel.click(mc,0,0,-75);
                step(29);return;
            }
            case 29 -> {
                if(board.field().arrows().stream().noneMatch(a->a.task().equals("follow")))return;
                mc.player.setYRot(0);
                mc.player.setXRot(-12);
                if(PROFILE.equals("blitz") && !ru.lastbahmut.voice.RadioSwitch.available()) {
                    radioRevision=board.revision();
                    net.minecraft.client.KeyMapping.click(RadioKey.KEY.getKey());
                    step(94);return;
                }
            }
            case 94 -> {
                if(!(mc.screen instanceof OperationsScreen s) || s.tab!=5)
                    throw new IllegalStateException("R did not open the signal screen without voice");
                if(board.revision()!=radioRevision)
                    throw new IllegalStateException("Opening the signals changed the match");
                shot(mc,"signals");
                s.onClose();
                System.out.println("LB-RADIO PASS R opened signals without voice or a match command");
                ru.lastbahmut.platform.SmokeServer.observation(mc.getSingleplayerServer(),mc.player.getUUID());
                step(95);return;
            }
            case 95 -> {
                var mail=board.field().mail();
                if(mail.latest()<=0 || mail.destination()<=0 || mail.report()==null
                        || !mail.report().targetKey().equals("lastbahmut.06.report.battery")
                        || mail.report().x()!=230 || mail.report().z()!=166) {
                    if(ticks>wait+60)throw new IllegalStateException("No mark or addressee after identification: "+mail);
                    return;
                }
                String report=ReportText.hint(mail);
                if(report.contains("lastbahmut.") || !report.contains("230 / 166")
                        || mc.options.languageCode.equals("en_us") && report.codePoints().anyMatch(c->Character.UnicodeScript.of(c)==Character.UnicodeScript.CYRILLIC))
                    throw new IllegalStateException("Untranslated quick report "+report);
                System.out.println("LB-REPORT-LOCALE "+mc.options.languageCode+" "+report);
                shot(mc,"report");
                radioRevision=board.revision();
                FrontClient.SPOT.setDown(true);
                net.minecraft.client.KeyMapping.click(FrontClient.SPOT.getKey());
                step(96);return;
            }
            case 96 -> {
                FrontClient.SPOT.setDown(false);
                if(!(mc.screen instanceof OperationsScreen s) || s.tab!=3 || board.revision()!=radioRevision)
                    throw new IllegalStateException("Holding J did not preview the report safely");
                s.onClose();
                net.minecraft.client.KeyMapping.click(FrontClient.SPOT.getKey());
                step(97);return;
            }
            case 97 -> {
                if(board.revision()==radioRevision && ticks<=wait+60)return;
                if(board.revision()!=radioRevision+1 || board.field().mail().latest()!=0 || mc.screen!=null)
                    throw new IllegalStateException("J failed to send exactly one report: "+board.field().mail());
                System.out.println("LB-REPORT PASS J hold preview + tap sent selected mark");
                step(30);return;
            }
            case 30 -> {
                Link.command(board.revision(),"loft train");
                step(31);wait=ticks+10;return;
            }
            case 31 -> {
                shot(mc,"pigeon");
                var server=mc.getSingleplayerServer();
                int count=server.submit(()->{
                    int parts=0;
                    for(var e:server.getLevel(ru.lastbahmut.platform.MatchServer.FRONT).getAllEntities())
                        if(e.getTags().contains("lb.pigeon"))parts++;
                    return parts;
                }).join();
                if(count<4)throw new IllegalStateException("Missing visible field pigeon");
                System.out.println("LB-PIGEON parts="+count);
                step(32);wait=ticks+63;return;
            }
            case 32 -> {
                shot(mc,"pigeon-return");
                cmd="menu";
            }
            case 33 -> {
                if(!(mc.screen instanceof OperationsScreen s))return;
                s.select(1);
                s.panel.page=0;
                s.map.draft.choose(ru.lastbahmut.engineering.Blueprint.Kind.DITCH);
                s.map.lens.near(250,70,126);
            }
            case 34 -> {
                if(!(mc.screen instanceof OperationsScreen s))return;
                var map=s.map;
                int u=map.sx(224),v=map.sy(77),a=map.sx(272);
                map.press(u,v,0);map.drag(a,v);map.release(a,v);
                map.press(map.sx(232),v,1);
            }
            case 35 -> {
                if(!(mc.screen instanceof OperationsScreen s))return;
                var draft=s.map.draft;
                if(!draft.placed() || draft.quote==null || draft.quote.accepted()==0)
                    throw new IllegalStateException("Cannot draw trench "+draft.quote);
                shot(mc,"blueprint");
                cmd=draft.command();
            }
            case 36 -> {
                if(board.jobs().isEmpty())throw new IllegalStateException("Blueprint not approved by server");
                cmd="works crew 2";
            }
            case 37 -> {
                if(!(mc.screen instanceof OperationsScreen s))return;
                if(board.field().workshop().crew()!=2)throw new IllegalStateException("Missing builders");
                s.panel.page=1;
                cmd="plan gun 262 66 2 1 0 1";
            }
            case 38 -> {
                shot(mc,"builders");
                if(Boolean.getBoolean("lastbahmut.fastCheck")){
                    var server=mc.getSingleplayerServer();
                    server.execute(()->server.tickRateManager().requestGameToSprint(920));
                }
            }
            case 39 -> {
                if(board.field().workshop().plots().stream().noneMatch(p->p.plan().kind()==ru.lastbahmut.engineering.Blueprint.Kind.GUN))
                    throw new IllegalStateException("Gun placement denied");
                if(board.field().workshop().guns().isEmpty()) {
                    if(ticks%200==0)System.out.println("LB-WORKS waiting "+board.ticks()+" "+board.jobs());
                    return;
                }
                if(!(mc.screen instanceof OperationsScreen s))return;
                System.out.println("LB-WORKS built="+board.field().workshop().plots().stream().filter(p->p.ready()).count());
                s.panel.page=2;
                s.map.lens.near(250,177,500);
                s.map.tx=275;s.map.tz=230;
            }
            case 40 -> {
                shot(mc,"battery");
                if(!(mc.screen instanceof OperationsScreen s))throw new IllegalStateException("Missing command screen");
                s.select(2);
                step(41);return;
            }
            case 41 -> {
                if(!(mc.screen instanceof OperationsScreen s))return;
                shot(mc,"supply");
                mc.setScreen(new LogisticsScreen(s));
                step(42);return;
            }
            case 42 -> {
                if(ticks>wait+120)throw new IllegalStateException("No active logistics frame, screen="+mc.screen+
                        ", focused="+mc.isWindowActive());
                return;
            }
            case 43 -> {
                if(!(mc.screen instanceof OperationsScreen s))throw new IllegalStateException("Cannot return to headquarters");
                mc.setScreen(new WithdrawalScreen(s));
                step(44);return;
            }
            case 44 -> {
                if(!(mc.screen instanceof WithdrawalScreen s))throw new IllegalStateException("Missing withdrawal screen");
                shot(mc,"withdrawal");
                if(!withdrawClick(s,95,332))throw new IllegalStateException("Could not save withdrawal plan");
                step(146);return;
            }
            case 146 -> {
                if(!(mc.screen instanceof WithdrawalScreen s))throw new IllegalStateException("Lost plan");
                if(retreat().drafts().isEmpty()) {
                    if(ticks>wait+80)throw new IllegalStateException("Draft not saved: "+retreat());
                    return;
                }
                s.onClose();
                if(!(mc.screen instanceof OperationsScreen desk))throw new IllegalStateException("Missing headquarters");
                mc.setScreen(new WithdrawalScreen(desk));
                step(147);return;
            }
            case 147 -> {
                if(!(mc.screen instanceof WithdrawalScreen s) || !withdrawClick(s,250,307))
                    throw new IllegalStateException("Missing departure preview button");
                step(148);return;
            }
            case 148 -> {
                if(!(mc.screen instanceof WithdrawalScreen s))throw new IllegalStateException("Lost preview");
                var panel=retreat();
                if(panel.preview()==null) {
                    if(ticks>wait+80)throw new IllegalStateException("No departure preview: "+panel);
                    return;
                }
                if(!panel.preview().draft().equals(panel.drafts().getFirst()) || panel.active() || withdrawClick(s,250,307))
                    throw new IllegalStateException("Second click reached a hidden action");
                shot(mc,"consequences");
                tap(s,org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER); // Default is cancel
                step(149);return;
            }
            case 149 -> {
                if(retreat().preview()!=null) {
                    if(ticks>wait+80)throw new IllegalStateException("Server kept a cancelled proposal");
                    return;
                }
                if(!(mc.screen instanceof WithdrawalScreen) || retreat().active() || retreat().sites().stream()
                        .noneMatch(site->site.id()==0 && site.open()))throw new IllegalStateException("Accidental base closure");
                System.out.println("LB-BASE-CLIENT PASS save, reopen, preview, repeated click and cancellation");
                Link.command(board.revision(),"withdraw move 0 1 120 1 bridge 4 food");
                step(45);return;
            }
            case 45 -> {
                if(!new com.google.gson.Gson().fromJson(board.withdrawal(),
                        ru.lastbahmut.evacuation.Withdrawal.Panel.class).active()) {
                    if(ticks>wait+80)throw new IllegalStateException("Withdrawal did not start");
                    return;
                }
                shot(mc,"convoy");
                step(27);return;
            }
            case 27 -> {
                mc.setScreen(null);
                mc.player.setYRot(PROFILE.equals("mill") ? -37 : 0);
                mc.player.setXRot(5);
                if(PROFILE.equals("normal")) {
                    if(board.squads().size()!=1)throw new IllegalStateException("Expected one solo escort");
                    guard=board.squads().getFirst();
                    Link.command(board.revision(),"recruit 3");
                    step(121);return;
                }
                step(8);return;
            }
            case 121 -> {
                if(board.squads().size()!=2)throw new IllegalStateException("Second squad missing: "+board.field().recruitment());
                mobile=board.squads().getLast();
                Link.command(board.revision(),"command "+mobile+" retreat 262 108");
                step(130);return;
            }
            case 130 -> {
                var other=board.field().commands().get(mobile);
                if(!other.action().equals("retreat") || !other.mobile())throw new IllegalStateException("No mobile squad: "+other);
                Link.command(board.revision(),"command "+guard+" hold 258 170");
                step(122);return;
            }
            case 122,123,124 -> {
                var plan=board.field().commands().get(guard);
                if(!plan.action().equals("hold") || plan.queue().size()!=stage-122)
                    throw new IllegalStateException("Cannot create three-stage route: "+plan);
                cmd="command "+guard+" add_SIGNAL_hold 258 "+(175+(stage-122)*5);
            }
            case 125 -> {
                wheelVersion=board.revision();
                queue=board.field().commands().get(guard).queue();
                if(queue.size()!=3)throw new IllegalStateException("Incomplete route: "+queue);
                verifyGuard();
                for(int i=0;i<20;i++) {
                    int n=2-i%2;
                    OrderWheel.open(mc);
                    if(!OrderWheel.showing())throw new IllegalStateException("No wheel on switch "+i);
                    wheelKey(n);
                    OrderWheel.click(mc,1,77,0);
                    if(OrderWheel.selected()!=board.squads().get(n-1))throw new IllegalStateException("Lost selection on switch "+i);
                }
                mc.player.setXRot(-90);
                step(126);return;
            }
            case 126 -> {
                OrderWheel.open(mc);
                OrderWheel.click(mc,0,0,76);
                if(!OrderWheel.showing())throw new IllegalStateException("Sky accepted as assault target");
                OrderWheel.click(mc,0,0,-76);
                if(!OrderWheel.showing())throw new IllegalStateException("No confirmation for queued route");
                step(127);return;
            }
            case 127 -> {
                shot(mc,"queue");
                mc.pauseGame(false);
                step(128);return;
            }
            case 128 -> {
                if(mc.screen!=null || OrderWheel.showing() || !mc.mouseHandler.isMouseGrabbed() || board.revision()!=wheelVersion)
                    throw new IllegalStateException("Esc changed the route or left the pointer ungrabbed");
                verifyGuard();
                OrderWheel.open(mc);
                wheelKey(0);
                OrderWheel.click(mc,0,0,-75);
                // Large-map filters should not hide the selected squad and the route in the HUD.
                TacticalMap.sites=TacticalMap.forces=TacticalMap.routes=TacticalMap.intel=false;
                step(129);return;
            }
            case 129 -> {
                if(board.revision()!=wheelVersion+1 || OrderWheel.selected()!=guard ||
                        !board.field().commands().get(mobile).action().equals("follow"))
                    throw new IllegalStateException("Mobile command did not leave the selected squad intact");
                verifyGuard();
                mc.player.setXRot(5);
                shot(mc,"minimap");
                Link.command(board.revision(),"command "+mobile+" add_SIGNAL_retreat 262 108");
                step(131);return;
            }
            case 131 -> {
                if(board.field().commands().get(mobile).queue().size()!=1)
                    throw new IllegalStateException("Missing signal stage on second squad");
                Link.command(board.revision(),"command 0 signal 0 0");
                step(132);return;
            }
            case 132 -> {
                verifyGuard();
                var second=board.field().commands().get(mobile);
                if(!second.released() && !second.action().equals("retreat"))
                    throw new IllegalStateException("Signal missed the mobile squad: "+second);
                OrderWheel.open(mc);
                wheelKey(2);
                OrderWheel.click(mc,1,77,0);
                if(OrderWheel.selected()!=mobile)throw new IllegalStateException("Wrong squad before disband");
                Link.command(board.revision(),"disband "+mobile);
                step(133);return;
            }
            case 133 -> {
                if(board.squads().contains(mobile)) {
                    if(ticks>wait+600)throw new IllegalStateException("Squad did not disband: "+board.field().commands().get(mobile));
                    return;
                }
                wheelVersion=board.revision();
                OrderWheel.open(mc);
                OrderWheel.click(mc,0,0,-75);
                if(!OrderWheel.showing() || OrderWheel.selected()!=QuickOrders.NONE)
                    throw new IllegalStateException("Command redirected to remaining garrison");
                OrderWheel.click(mc,1,77,0);
                step(134);return;
            }
            case 134 -> {
                verifyGuard();
                if(board.revision()!=wheelVersion)throw new IllegalStateException("Sent order after disband");
                System.out.println("LB-QUEUE PASS 20 switches, sky, Esc, mobile order, signal and disband preserved three steps for "+guard);
                // Only the entry is staged. Ascend the flight and cross to the curtain by walking.
                visit(mc,275.5,64,33.5,180,-14);
                step(135);return;
            }
            case 135 -> {
                if(mc.player.getZ()>34 || !mc.player.onGround() || mc.player.getY()!=64) {
                    if(ticks>wait+120)throw new IllegalStateException("No tower landing: "+mc.player.position());
                    return;
                }
                shot(mc,"stairwell");
                mc.options.keyUp.setDown(true);
                step(136);return;
            }
            case 136 -> {
                if(mc.player.getY()<70) {
                    if(ticks>wait+100)throw new IllegalStateException("No ascent to the platform: "+mc.player.position());
                    return;
                }
                mc.options.keyUp.setDown(false);
                step(137);return;
            }
            case 137 -> {
                mc.player.setYRot(90);
                mc.player.setXRot(17);
                mc.options.keyUp.setDown(true);
                step(138);
                wait=ticks+1;return;
            }
            case 138 -> {
                if(mc.player.getX()>273.5) {
                    if(ticks>wait+80)throw new IllegalStateException("No turn at tower head: "+mc.player.position());
                    return;
                }
                mc.options.keyUp.setDown(false);
                mc.player.setYRot(180);
                step(139);return;
            }
            case 139 -> {
                if(mc.player.getY()!=70)throw new IllegalStateException("Not on the tower platform: "+mc.player.position());
                shot(mc,"gallery");
                mc.options.keyUp.setDown(true);
                step(140);return;
            }
            case 140 -> {
                if(mc.player.getZ()>19) {
                    if(ticks>wait+120)throw new IllegalStateException("No way to the curtain: "+mc.player.position());
                    return;
                }
                mc.options.keyUp.setDown(false);
                if(mc.player.getY()!=71)throw new IllegalStateException("Missed the gallery: "+mc.player.position());
                shot(mc,"walkway");
                System.out.println("LB-TOWER PASS walk from tower floor via stairs to curtain "+mc.player.position());
                for(int i=0;i<3;i++)FieldSubtitles.cycle();
                ru.lastbahmut.platform.SmokeServer.caption(mc.getSingleplayerServer(),mc.player.getUUID());
                step(141);return;
            }
            case 141 -> {
                var caption=FieldSubtitles.current(mc);
                if(caption==null || !caption.text().equals(net.minecraft.network.chat.Component.translatable(ru.lastbahmut.api.FieldCue.BLOCK.key).getString())
                        || !FieldSubtitles.setting().equals("175%"))
                    throw new IllegalStateException("Missing server subtitle: "+caption+" scale "+FieldSubtitles.setting());
                shot(mc,"subtitle");
                System.out.println("LB-SUBTITLE PASS server overlay at "+FieldSubtitles.setting()+" "+caption.text());
                Link.command(board.revision(),"skip");
                step(91);return;
            }
            case 8 -> {
                if (board.ticks()<208) return;
                shot(mc,"field");
                if(PROFILE.equals("blitz")) {
                    ru.lastbahmut.platform.SmokeServer.wound(mc.getSingleplayerServer(),mc.player.getUUID());
                    step(113);return;
                }
                if (PROFILE.equals("mill") && Boolean.getBoolean("lastbahmut.fastCheck")) {
                    var server=mc.getSingleplayerServer();
                    server.execute(()->server.tickRateManager().requestGameToSprint(2250));
                }
                cmd="save";
            }
            case 113 -> {
                if(!board.field().casualty() || !mc.player.isSpectator())return;
                if(board.returnPoint()==null || !board.field().care().giveUpCost().contains("резерва"))
                    throw new IllegalStateException("Missing return point or cost");
                shot(mc,"wounded");
                net.minecraft.client.KeyMapping.click(FrontClient.OPEN.getKey());
                step(114);return;
            }
            case 114 -> {
                if(!(mc.screen instanceof OperationsScreen s) || s.tab!=4)
                    throw new IllegalStateException("B did not open the medical tab: screen="+mc.screen+
                            ", tab="+(mc.screen instanceof OperationsScreen desk?desk.tab:-1)+
                            ", active="+mc.isWindowActive()+", overlay="+mc.getOverlay());
                shot(mc,"casualty");
                if(!board.field().care().carryCommand().equals("carry home"))
                    throw new IllegalStateException("Missing action to return at the fortress");
                if(!press(mc,FrontClient.label(FieldAlerts.Offer.care(
                        FieldAlerts.Key.CARRY,board.field().care(),board.revision()))))return;
                step(115);return;
            }
            case 115 -> {
                if(board.returnPoint()==null || !board.returnPoint().labelKey().equals("lastbahmut.06.return.fort"))
                    throw new IllegalStateException("Home choice rejected");
                refusal=((OperationsScreen)mc.screen).visibleControl(get("desk.label.decline_help"));
                if(refusal==null) {
                    if(ticks>wait+120)throw new IllegalStateException("No refusal control");
                    ((OperationsScreen)mc.screen).mouseScrolled(mc.screen.width-20,mc.screen.height/2.,0,-1);
                    return;
                }
                mc.screen.mouseClicked(refusal.x(),refusal.y(),0);
                step(119);return;
            }
            case 119 -> {
                if(!board.field().care().giveUpCommand().equals("giveup confirm"))
                    throw new IllegalStateException("First click did not show a warning");
                mc.screen.mouseClicked(refusal.x(),refusal.y(),0);
                step(120);return;
            }
            case 120 -> {
                if(!board.field().care().giveUpCommand().equals("giveup") || !mc.player.isSpectator())
                    throw new IllegalStateException("Repeat click at the same location did not cancel the refusal");
                if(!press(mc,get("desk.label.decline_help")))return;
                step(116);return;
            }
            case 116 -> {
                if(!board.field().care().giveUpCommand().equals("giveup confirm") || !mc.player.isSpectator())
                    throw new IllegalStateException("No warning before losing a life");
                shot(mc,"confirm");
                if(!press(mc,get("desk.label.confirm_loss_of_life")))return;
                step(117);return;
            }
            case 117 -> {
                if(!board.headline().startsWith("Пополнение") || !board.field().care().giveUpCommand().isEmpty())
                    throw new IllegalStateException("Expected reinforcement after confirmation");
                mc.setScreen(null);
                if(Boolean.getBoolean("lastbahmut.fastCheck")) {
                    var server=mc.getSingleplayerServer();
                    server.execute(()->server.tickRateManager().requestGameToSprint(320));
                }
                step(118);return;
            }
            case 118 -> {
                if(mc.player.isSpectator() || board.field().casualty())return;
                if(board.returnPoint()!=null || mc.player.getHealth()<=1)
                    throw new IllegalStateException("Stale location or health after reinforcement");
                System.out.println("LB-MEDICAL-CLIENT PASS wound, B, fortress, warning, confirmation and return");
                Link.command(board.revision(),"save");
                step(9);return;
            }
            case 9 -> {
                if (PROFILE.equals("mill")) {
                    if (!board.phase().equals("FINISHED")) return;
                    if (board.ticks()!=2480 || !board.headline().contains("6/6") || !board.headline().contains("20/27"))
                        throw new IllegalStateException("Unexpected end state "+board);
                    System.out.println("LB-MILL RESULT "+board.ticks()+" "+board.headline());
                }
            }
            case 10 -> {
                if (PROFILE.equals("mill")) {
                    if (!(mc.screen instanceof OperationsScreen) || board.journal().isEmpty())
                        throw new IllegalStateException("Missing results or transfer log");
                    shot(mc,"result");
                }
                cmd="leave";
            }
            case 11 -> {
                if (board.member() || !mc.player.isCreative() || !mc.level.dimension().equals(Level.OVERWORLD)) return;
                try {
                    java.nio.file.Files.writeString(mc.gameDirectory.toPath().resolve("lb-smoke-result.txt"),"PASS "+PROFILE);
                } catch (java.io.IOException ex) {
                    throw new java.io.UncheckedIOException(ex);
                }
                System.out.println("LB-CHECK PASS "+PROFILE);
                stage=99;
                mc.level.disconnect();
                mc.disconnect();
                mc.stop();
                return;
            }
        }
        if (cmd!=null) Link.command(board.revision(),cmd);
        step(stage+1);
    }
}

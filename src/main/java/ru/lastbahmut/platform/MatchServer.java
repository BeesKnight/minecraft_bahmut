package ru.lastbahmut.platform;

import ru.lastbahmut.core.Playtest;
import ru.lastbahmut.core.Requests;
import ru.lastbahmut.api.FieldExchange.Outcome;
import ru.lastbahmut.api.FieldExchange.Reply;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.*;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.core.Timings;
import ru.lastbahmut.network.Link;
import ru.lastbahmut.platform.map.MapBuilder;

import java.util.*;

public final class MatchServer {
    public static final ResourceKey<Level> FRONT = ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"front"));
    private static final Map<ServerPlayer,Requests.Window> LAST_INPUT = new WeakHashMap<>();
    private static volatile Map<UUID,String> channels = Map.of();
    static Timings metrics = new Timings();

    /** Audio callbacks may run off-thread. Never access a ServerLevel on that thread. */
    public static boolean hearsStation(UUID id,String frequency) { return Stations.hears(id,frequency); }
    public static String radio(UUID id) { return channels.getOrDefault(id,""); }

    private static void updateChannels(ServerLevel level, Match m) {
        var online = new HashMap<UUID,String>();
        for (var player : level.players()) {
            Match.Member member=m.s.team.get(Match.id(player));
            if (member!=null && !player.hasDisconnected())
                online.put(player.getUUID(),member.channel);
        }
        channels = Map.copyOf(online);
        Stations.update(level,m);
    }

    public static void register(IEventBus bus) {
        ArrivalGuard.register(bus, server -> {
            var level=server.getLevel(FRONT);
            return level==null ? null : Match.of(level).s.arrival;
        });
        bus.addListener(MatchServer::commands);
        bus.addListener((ServerTickEvent.Pre e) -> metrics.begin());
        bus.addListener((ServerTickEvent.Post e) -> {
            try { tick(e); }
            finally { metrics.end(); }
        });
        bus.addListener(MatchServer::startStation);
        bus.addListener(MatchServer::stop);
        bus.addListener(MatchServer::joinWorld);
        bus.addListener((net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent.Start event)->{
            if(event.getEntity() instanceof ServerPlayer p && p.serverLevel().dimension().equals(FRONT)
                    && blockedUse(Match.of(p.serverLevel()),p,event.getItem()))event.setCanceled(true);
        });
        bus.addListener(MatchServer::damage);
        bus.addListener(Classes::loose);
        bus.addListener(Classes::charge);
        bus.addListener(Skirmish::block);
        bus.addListener(Skirmish::before);
        bus.addListener(Skirmish::after);
        bus.addListener(MatchServer::death);
        bus.addListener(MatchServer::connect);
        bus.addListener(MatchServer::logout);
        bus.addListener((LivingDropsEvent event) -> {
            if (event.getEntity().getTags().contains(Actors.ACTOR)) event.setCanceled(true);
        });
        bus.addListener((PlayerInteractEvent.EntityInteract event) -> {
            if(!event.getTarget().getTags().contains(Actors.ACTOR))return;
            if(FieldUse.busy(event.getEntity())) {
                event.setCancellationResult(net.minecraft.world.InteractionResult.PASS);
                event.setCanceled(true);
                return;
            }
            // A vanilla entity click carries no campaign revision, offer or request ID.
            // Suppress vanilla mounting. The explicit field action uses the normal input path.
            event.setCanceled(true);
        });
        bus.addListener((PlayerInteractEvent.RightClickBlock event) -> {
            if (!event.getLevel().dimension().equals(FRONT))return;
            if(FieldUse.vanilla(event))return;
            if(event.getEntity() instanceof ServerPlayer p && event.getHand()==net.minecraft.world.InteractionHand.MAIN_HAND) {
                var level=p.serverLevel();
                var m=Match.of(level);
                // A shovel stake requires the field snapshot and request ID. A repeated vanilla
                // use packet must not turn a first mark into an immediate trench.
                if(!CommandDesk.open(level,p,m,event.getPos()))Facilities.open(level,p,m,event.getPos());
            }
            event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            event.setCanceled(true);
        });
    }

    private static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("lb").executes(ctx ->
                run(ctx.getSource().getPlayerOrException(),"menu",null))
                .then(Commands.argument("приказ", StringArgumentType.greedyString())
                        .suggests((ctx,b) -> {
                            for (String word : List.of("create station","create mill","create mill close-entry","create mill break-bridge",
                                    "create mill raid","create blitz 1","create normal 1","create long 1","join","ready",
                                    "start","leave","status","save","pause","radio ","aid","carry","giveup","spot","publish","stock",
                                    "wing 1","wing 2","wingpriority 1","wingpriority 2","report","journal","inspect","salvage","rescue","dispatch","works","works join","works cancel","metrics","channel ","order ","recruit 3","lead ","deputy ","loft build","loft list","loft bind","loft train","loft repair","publish all",
                                    "help","solo next","solo escort","yard haul","yard disable","documents","discard","condemn","claim","recover","close","delegate ","revoke ","kit ","command ","store ","route ","request ","quartermaster ","shipment ","withdraw ","station ",
                                    "plan ","works crew ","works load ","fire status","fire cancel","fire clear","fire "))
                                if (word.startsWith(b.getRemaining())) b.suggest(word);
                            return b.buildFuture();
                        }).executes(ctx -> run(ctx.getSource().getPlayerOrException(),
                                StringArgumentType.getString(ctx,"приказ"),null))));
    }
    private static Reply result(Match m,Link.Action action,Outcome outcome,String key,String arg) {
        if(action==null)return null;
        return new Reply(UUID.fromString(action.id()),m.s.campaignId,m.s.revision,outcome,
                key.isEmpty()?"":translationKey(key),arg.isEmpty()?List.of():List.of(translationKey(arg)));
    }

    public static void arrivalInput(ServerPlayer player,String campaignId,
            ru.lastbahmut.arrival.contract.Contract.Request request) {
        var level=player.serverLevel().getServer().getLevel(FRONT);
        if(level==null || player.hasDisconnected())return;
        var match=Match.of(level);
        if(match.s.arrival!=null && match.s.campaignId.equals(campaignId))
            match.s.arrival.input(player,request);
    }

    public static void input(ServerPlayer p, Link.Action action) {
        try {
            if(!UUID.fromString(action.id()).toString().equals(action.id()))return;
        } catch(IllegalArgumentException invalid) { return; }
        if(action.command().equals("labor") || action.command().equals("release")) {
            if(p.serverLevel().dimension().equals(FRONT)){
                var match=Match.of(p.serverLevel());
                if(!match.s.campaignId.equals(action.campaignId()))return;
                boolean held=action.command().equals("labor");
                if(match.campaign!=null && match.campaign.spoils().holding(Match.id(p))) {
                    var me=match.s.team.get(Match.id(p));
                    match.campaign.spoils().hold(Match.id(p),match.time(),held && match.active() && !match.s.paused
                            && me!=null && me.role().equals("engineer") && !p.isSpectator()
                            && p.getMainHandItem().is(net.minecraft.world.item.Items.IRON_AXE));
                    match.s.works.labor(p,match,false);
                } else match.s.works.labor(p,match,held);
            }
            return;
        }
        int now = p.serverLevel().getServer().getTickCount();
        var window=LAST_INPUT.computeIfAbsent(p,key->new Requests.Window());
        switch(window.check(now,action.id(),action.command())) {
            case ACCEPT -> run(p,action.command(),action);
            case DUPLICATE -> { }
            case BUSY -> {
                var level=p.serverLevel().getServer().getLevel(FRONT);
                if(level==null)return;
                var m=Match.of(level);
                Link.respond(p,Views.forPlayer(p,m),message("action.busy"),
                        result(m,action,Outcome.BUSY,"action.busy",""));
                var member=m.s.team.get(Match.id(p));
                if(Playtest.ENABLED && member!=null)
                    Playtest.log(Playtest.action(new Playtest.Participant(member.number,member.role(),m.s.profile),
                            m.time(),action.command(),"",false,0,Playtest.Refusal.UNAVAILABLE));
            }
        }
    }

    private static int run(ServerPlayer p, String line, Link.Action action) {
        var level = p.serverLevel().getServer().getLevel(FRONT);
        if (level == null) {
            if (line.equals("leave")) Participants.leave(p);
            tell(p,message("front.missing",FRONT.location().toString()));
            return 0;
        }
        var m = Match.of(level);
        if(p.serverLevel()==level) {
            TruceLine.check(level,m,p);
            if(m.s.paused)holdPosition(m,p);
        }
        if(line.equals("create station") && action==null && m.lead(p) && m.enableArrival()) {
            for(var player:List.copyOf(level.getServer().getPlayerList().getPlayers()))
                m.s.arrival.connect(player);
            m.checkpoint();
            return 1;
        }
        if(m.s.arrival!=null && (m.s.arrival.protectedPlayer(p)
                || p.serverLevel().dimension().equals(ArrivalStation.STATION))) {
            // A field action has no contract version. A delayed click must never sign a new sheet.
            if(action!=null || line.equals("menu") || line.equals("view"))return 0;
        }
        if (line.equals("menu") || line.equals("view")) {
            Link.send(p,Views.forPlayer(p,m),line.equals("menu"));
            return 1;
        }
        if (action!=null && !m.s.campaignId.equals(action.campaignId())) {
            Link.respond(p,Views.forPlayer(p,m),message("action.campaign_changed"),
                    result(m,action,Outcome.STALE,"action.campaign_changed",""));
            return 0;
        }
        if (line.equals("help")) {
            tell(p,message("help.map",Component.keybind("key.lastbahmut.hq")));
            tell(p,message("help.withdraw"));
            tell(p,"/lb withdraw rush|cancel|repair|tow|route|reopen");
            return 1;
        }
        if (line.equals("metrics") && m.lead(p)) {
            tell(p,metrics.report());
            if(m.campaign!=null)tell(p,m.actors.projectionReport());
            return 1;
        }
        if (line.equals("status") || line.equals("report") || line.equals("journal")) {
            var v = Views.forPlayer(p,m);
            tell(p,v.headline()+" · "+v.detail());
            for (var row : line.equals("journal") ? v.journal() : v.rows()) tell(p,row);
            if (line.equals("report") && v.member() && m.mill!=null && m.active())
                for (String row : v.ledger()) tell(p,row);
            return 1;
        }
        if (line.length()>160 || line.isBlank()) return 0;
        long start = System.nanoTime();
        Component notice;
        Reply response;
        String reply="";
        Playtest.Refusal refusal=null;
        boolean replayed=false, welcome=false;
        try {
            UUID id = action == null ? UUID.randomUUID() : UUID.fromString(action.id());
            replayed=Playtest.ENABLED && m.s.requests.seen(p.getUUID(),id);
            // A personal refusal consumes only this player's matching offer. Never relax
            // the revision check for the confirmation, even when it follows the same preview.
            boolean personal = line.startsWith("withdraw dismiss ") || line.startsWith("yard cancel ")
                    || m.s.phase==Match.Phase.LOBBY &&
                    (line.equals("join") || line.startsWith("kit ") || line.equals("ready yes") || line.equals("ready no"));
            long rev = action == null || personal ? m.s.revision : action.revision();
            long before = m.s.revision;
            var receipt = m.s.requests.issue(p.getUUID(),id,rev,before,line,()->{
                var result = m.s.arrival!=null && m.s.arrival.command(p,line,id)
                        ? new Requests.Receipt(Requests.Status.REPLY,"") : Orders.issue(level,p,m,line);
                String outcome = result.reply();
                var who=m.s.team.get(Match.id(p));
                if(who!=null && (outcome.startsWith("Приказ получен") || outcome.startsWith("Приказ принят")
                        || outcome.startsWith("Этап добавлен"))) {
                    who.orders++;
                    m.event(who,ru.lastbahmut.api.Board.Kind.ORDER_ACCEPTED,"lastbahmut.06.event.order");
                    m.returns.action(m,who,ru.lastbahmut.core.ReturnWatch.Action.ORDER);
                }
                m.s.revision++;
                return result;
            });
            if ((m.s.phase != Match.Phase.EMPTY || m.s.arrival!=null) && m.s.revision != before) {
                updateChannels(level,m);
                if(line.equals("save") || line.equals("join") || line.equals("pause") || line.startsWith("pause ") || line.startsWith("create ") || line.equals("start")
                        || line.startsWith("replay "))m.checkpoint();
                else m.commit(id);
            }
            reply=receipt.reply();
            welcome = receipt.key().equals("lobby.welcome") || receipt.key().equals("lobby.restored");
            if(receipt.status()!=Requests.Status.REPLY)refusal=Playtest.Refusal.STALE;
            if(receipt.status()==Requests.Status.CHANGED)replayed=false;
            notice=switch(receipt.status()) {
                case STALE -> message("action.stale");
                case CHANGED -> message("action.changed");
                case REPLY -> receipt.key().isEmpty() ? Component.literal(reply.substring(0,Math.min(2048,reply.length())))
                        : receiptMessage(receipt);
            };
            response=switch(receipt.status()) {
                case STALE -> result(m,action,Outcome.STALE,"action.stale","");
                case CHANGED -> result(m,action,Outcome.CHANGED,"action.changed","");
                case REPLY -> result(m,action,switch(receipt.key()) {
                    case "offer.boarded" -> Outcome.APPLIED;
                    case "offer.refused" -> Outcome.REFUSED;
                    case "offer.expired" -> Outcome.EXPIRED;
                    default -> Outcome.REPLY;
                },receipt.key(),receipt.argumentKey());
            };
            if(response!=null && !receipt.values().isEmpty()) {
                var args=new java.util.ArrayList<>(response.args());
                args.addAll(receipt.values());
                response=new Reply(response.requestId(),response.campaignId(),response.revision(),response.outcome(),response.key(),args);
            }
            if(action==null || !m.active())tell(p,notice);
            if(action!=null && !m.active())p.displayClientMessage(notice,true);
        } catch (IllegalArgumentException ex) {
            refusal=Playtest.Refusal.ARGUMENTS;
            var invalid = ex instanceof Orders.InvalidArgument order ? order.receipt
                    : Requests.Receipt.translated("action.invalid","Некорректный приказ.");
            response=result(m,action,Outcome.INVALID,invalid.key(),invalid.argumentKey());
            if (response!=null && !invalid.values().isEmpty()) {
                var args = new ArrayList<>(response.args());
                args.addAll(invalid.values());
                response = new Reply(response.requestId(),response.campaignId(),response.revision(),
                        response.outcome(),response.key(),args);
            }
            notice=receiptMessage(invalid);
            tell(p,notice);
        }
        var updated=Views.forPlayer(p,m);
        Link.respond(p,updated,notice,response);
        if(!replayed && welcome)welcome(p,updated);
        if(line.startsWith("interact card "))Facilities.refresh(p,m);
        long elapsed=System.nanoTime()-start;
        metrics.order(elapsed);
        if(Playtest.ENABLED) {
            var member=m.s.team.getOrDefault(Match.id(p),m.s.departed.get(Match.id(p)));
            if(member!=null)Playtest.log(Playtest.action(new Playtest.Participant(member.number,member.role(),m.s.profile),
                    m.time(),line,reply,replayed,elapsed/1_000_000,refusal));
        }
        return 1;
    }

    private static void welcome(ServerPlayer player,ru.lastbahmut.api.Board board) {
        var summary=Views.arrival(board);
        if(summary.isEmpty())return;
        Component route = board.field().operation()==null && board.field().council().isEmpty()
                ? message(board.field().broken()?"arrival.ford":"arrival.bridge") : Component.literal(summary);
        if(board.field().casualty())tell(player,message("arrival.medicine",summary,Component.keybind("key.lastbahmut.hq")));
        else if(board.profile().equals("long") && board.marks().stream().anyMatch(a->a.kind().equals("friend")))
            tell(player,message("arrival.friend",route,Component.keybind("key.lastbahmut.hq")));
        else tell(player,route);
    }

    private static Component receiptMessage(Requests.Receipt receipt) {
        var args=new java.util.ArrayList<Object>();
        if(!receipt.argumentKey().isEmpty())args.add(message(receipt.argumentKey()));
        args.addAll(receipt.values());
        return message(receipt.key(),args.toArray());
    }

    private static String translationKey(String key) {
        return key.startsWith("lastbahmut.") ? key : "lastbahmut.06."+key;
    }

    private static Component message(String key,Object... arguments) {
        return Component.translatable(translationKey(key),arguments);
    }
    private static void tell(ServerPlayer p,String text) {
        tell(p,Component.literal(text));
    }
    private static void tell(ServerPlayer p,Component text) {
        var title=Component.translatable("lastbahmut.06.chat.prefix").withStyle(net.minecraft.ChatFormatting.GOLD);
        p.sendSystemMessage(Component.empty().append(title).append(" ").append(text));
    }
    /** Decide once before the first tick. Existing worlds keep their saved entry mode. */
    private static void startStation(ServerStartedEvent event) {
        var server = event.getServer();
        if (!server.isDedicatedServer() || server.overworld().getGameTime()!=0
                || !Boolean.parseBoolean(System.getProperty("lastbahmut.station","true"))) return;
        var front = server.getLevel(FRONT);
        if (front!=null && server.getLevel(ArrivalStation.STATION)!=null) Match.of(front).enableArrival();
    }

    private static void connect(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var level = p.serverLevel().getServer().getLevel(FRONT);
        if (level == null) return;
        var m = Match.of(level);
        if(m.s.arrival!=null && m.s.arrival.connect(p)) {
            if(m.s.phase==Match.Phase.FINISHED && p.serverLevel()==level && m.s.team.containsKey(Match.id(p))) {
                Link.send(p,Views.forPlayer(p,m),false);
                sendReplay(m,p);
            }
            if(m.active() && m.s.team.containsKey(Match.id(p)) && !m.s.arrival.protectedPlayer(p)
                    && p.serverLevel()==level) {
                if(m.campaign!=null && m.campaign.reconnected(Match.id(p)))m.s.revision++;
                m.checkpoint();
                Link.send(p,Views.forPlayer(p,m),false);
            }
            return;
        }
        var member=returnOrResume(level,m,p);
        if(member!=null && !Participants.reconcile(level,p,member) && member.needsRestore)
            tell(p,message("arrival.restore"));
        if(member!=null && !member.needsRestore && p.serverLevel()==level && m.active()
                && m.s.transport.aboard(p))m.s.transport.restore(level,p,m);
        if(member!=null && !member.needsRestore && p.serverLevel()==level && m.active()
                && m.campaign!=null && m.campaign.reconnected(Match.id(p))) {
            m.s.revision++;
            m.checkpoint();
        }
        if(p.serverLevel()==level) {
            TruceLine.check(level,m,p);
            if(m.s.paused)holdPosition(m,p);
        }
        if (m.s.phase != Match.Phase.EMPTY || m.lead(p)) tell(p,message("arrival.start",Component.keybind("key.lastbahmut.hq")));
        var live=Views.forPlayer(p,m);
        Link.send(p,live,member!=null && m.s.paused);
        sendReplay(m,p);
        if(member!=null && !member.needsRestore && p.serverLevel()==level)welcome(p,live);
    }
    private static void sendReplay(Match match, ServerPlayer player) {
        if (match.s.phase!=Match.Phase.FINISHED || match.campaign==null || player.isFakePlayer()) return;
        var replay = match.campaign.publicReplay(Match.id(player));
        if (replay!=null) ru.lastbahmut.network.ReplayLink.send(player,match.s.campaignId,replay);
    }

    static Match.Member returnOrResume(ServerLevel level,Match m,ServerPlayer p) {
        var member=m.s.team.get(Match.id(p));
        if (Participants.enrolled(p) && (member==null || p.serverLevel()!=level)) Participants.leave(p);
        return member;
    }

    private static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p))return;
        LAST_INPUT.remove(p);
        // The host can still be in the source dimension while preparing the map.
        var level=p.serverLevel().getServer().getLevel(FRONT);
        if(level==null)return;
        var m=Match.of(level);
        if(m.s.arrival!=null) {
            boolean inTransit=m.s.arrival.protectedPlayer(p);
            m.s.arrival.disconnect(p);
            if(inTransit || p.serverLevel().dimension().equals(ArrivalStation.STATION))return;
        }
        if(logoutLobby(m,p) || p.serverLevel()!=level)return;
        m.s.works.labor(p,m,false);
        m.s.transport.logout(p,m);
        var member=m.s.team.get(Match.id(p));
        if (member!=null) {
            if(m.campaign!=null && m.campaign.disconnected(Match.id(p)))m.s.revision++;
            if(Participants.enrolled(p) && !member.needsRestore)Participants.capture(p,member);
            m.checkpoint();
        }
    }

    static boolean logoutLobby(Match m,ServerPlayer p) {
        if(!m.leaveLobby(Match.id(p)))return false;
        // Don't teleport a closing connection. Remove temporary gear (including cursor
        // and crafting slots) before vanilla can drop it. HOME is restored on login.
        if(Participants.enrolled(p))Participants.clearLoadout(p);
        m.s.revision++;
        m.checkpoint();
        return true;
    }

    private static void stop(ServerStoppingEvent event) {
        channels = Map.of();
        Stations.clear();
        LAST_INPUT.clear();
        metrics = new Timings();
        var level = event.getServer().getLevel(FRONT);
        if (level == null) return;
        var m = Match.of(level);
        if(m.s.arrival!=null) {
            m.s.arrival.stop();
            if(m.s.phase==Match.Phase.EMPTY)m.checkpoint();
        }
        ru.lastbahmut.platform.map.CampaignChunks.detach(level);
        if (m.s.phase != Match.Phase.EMPTY) {
            Battlefield.detach(level);
            m.s.transport.clear();
            Medics.clear(level,m);
            m.actors.clear();
            m.rescue.clear();
            Recon.clear(m);
            m.s.works.clear();
            m.s.hamlet.clear();
            m.scene.clear();
            m.checkpoint();
        }
    }

    private static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        var level = server.getLevel(FRONT);
        if (level == null) return;
        var m = Match.of(level);
        if(m.s.phase==Match.Phase.EMPTY && m.s.arrival==null)return;
        int now = server.getTickCount();
        boolean restored=true;
        if(m.s.phase!=Match.Phase.EMPTY || m.s.resetting) {
            m.s.terrain.bind(level);
            restored=m.s.terrain.reconcile(level);
        }
        if(m.s.resetting) {
            if(!restored)return;
            m.s.resetting=false;
            m.s.terrain=new Battlefield();
            m.s.terrain.bind(level);
            m.checkpoint();
        }
        boolean held=m.s.arrival!=null && m.s.arrival.tick();
        if(m.s.phase==Match.Phase.EMPTY || held && m.builder==null)return;
        // Check before medics copy a carrier's coordinates and before the last preparation tick.
        if(TruceLine.closed(m)) for(var p:level.players()) TruceLine.check(level,m,p);
        if (now % 5 == 0) updateChannels(level,m);
        if (m.builder != null) {
            if (m.builder.tick(level,4096)) {
                m.builder = null;
                m.s.phase = Match.Phase.LOBBY;
                m.s.revision++;
                m.checkpoint();
                if(m.s.arrival==null)for (var p : server.getPlayerList().getPlayers())
                    tell(p,message("arrival.ready",Component.keybind("key.lastbahmut.hq")));
            } else if (now % 100 == 0) m.setDirty();
        } else if (m.active()) {
            List<ServerPlayer> players = level.players().stream().filter(p -> m.s.team.containsKey(Match.id(p))).toList();
            if(now%20==0 && !players.isEmpty()) succession(m,players);
            if (players.isEmpty() || m.s.paused) {
                if(m.s.paused)players.forEach(p->holdPosition(m,p));
                Medics.hold(level,m);
                m.actors.freeze();
                m.rescue.clear();
                Recon.clear(m);
                m.s.works.clear();
                m.s.hamlet.clear();
                m.scene.freeze();
                if (!m.s.paused && players.isEmpty() && m.campaign != null) m.campaign.tick(List.of(),List.of());
            } else advance(level,m,players);
        } else if (m.s.phase == Match.Phase.FINISHED) {
            Medics.hold(level,m);
            var station = m.s.arrival==null ? null : server.getLevel(ArrivalStation.STATION);
            boolean present = !level.players().isEmpty() || station!=null && !station.players().isEmpty();
            if((m.campaign!=null || m.s.arrival!=null) && m.s.returnIn>0 && present && --m.s.returnIn==0) {
                m.replay(level);
                m.checkpoint();
            }
        }
        if(held)return;
        if (now % 5 == 0) for (var p : server.getPlayerList().getPlayers()) {
            if(m.s.arrival!=null && p.serverLevel().dimension().equals(ArrivalStation.STATION))continue;
            boolean desk=CommandDesk.near(p,m);
            if(now%10!=0 && !desk)continue;
            if (m.builder!=null || m.s.phase==Match.Phase.LOBBY || m.s.team.containsKey(Match.id(p)) || m.lead(p)) {
                Link.send(p,Views.forPlayer(p,m),false);
                Facilities.refresh(p,m);
            }
            // The first window must follow the board that binds the campaign on the client.
            if(now%20==0)SurveyFeed.update(m,p);
        }
    }

    /** The server holds participants in place even if their client closes the break screen. */
    static void holdPosition(Match m,ServerPlayer p) {
        var member=m.s.team.get(Match.id(p));
        if(member==null || member.needsRestore || member.down>0 || member.respawn>0 || p.isPassenger())return;
        if(member.breakPosition==null)member.breakPosition=p.position();
        var pos=member.breakPosition;
        if(p.position().distanceToSqr(pos)>.0025)p.teleportTo(pos.x,pos.y,pos.z);
        p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        p.fallDistance=0;
        if(p.isUsingItem())p.stopUsingItem();
    }

    static void succession(Match m,List<ServerPlayer> players) {
        var effective=new HashMap<String,ServerPlayer>();
        for(var player:players) {
            var member=m.s.team.get(Match.id(player));
            if(member==null || member.down>0 || member.respawn>0 || player.isSpectator() || !player.isAlive())continue;
            effective.put(Match.id(player),player);
        }
        var s=m.s;
        boolean absent=players.stream().noneMatch(p->Match.id(p).equals(s.leader));
        boolean immobilized=s.paused || effective.isEmpty() && m.campaign!=null && m.campaign.reserve()==0;
        if(!absent || !immobilized)m.absentLeaderSeconds=0;
        else m.absentLeaderSeconds++;
        // On a break nobody can walk to HQ. If everyone is out, a replacement may require a shift release.
        boolean remote=absent && immobilized && m.absentLeaderSeconds>=60;
        if(remote && effective.isEmpty())for(var player:players) {
            var member=s.team.get(Match.id(player));
            if(member!=null && (s.paused || member.respawn>0))effective.put(Match.id(player),player);
        }
        if(effective.isEmpty() || effective.containsKey(s.leader))return;
        var spawn=m.map.spawn(true);
        String candidate=effective.containsKey(s.deputy)?s.deputy:effective.containsKey(s.founder)?s.founder:
                s.team.keySet().stream().filter(id->effective.containsKey(id)
                && (remote || effective.get(id).distanceToSqr(spawn.x(),spawn.y(),spawn.z())<=256)).findFirst().orElse("");
        if(candidate.isEmpty()) return;
        s.leader=candidate;
        m.absentLeaderSeconds=0;
        if(candidate.equals(s.deputy))s.deputy="";
        if(m.campaign!=null)m.campaign.commanders(s.leader,s.deputy);
        String text="Командование принял "+s.team.get(candidate).name+". Действующие приказы сохранены.";
        m.note(text);
        s.revision++;
        m.checkpoint();
        for(var player:players)tell(player,message("command.transfer",s.team.get(candidate).name));
    }

    static void checkExhaustion(Match m,List<ServerPlayer> players) {
        if(!m.active() || m.s.paused || m.campaign==null || !m.campaign.exhausted(m.roster().hasFighter()
                || players.stream().anyMatch(p->!p.isSpectator() && p.isAlive()),m.roster().hasPatient()))return;
        m.s.stalled=m.s.paused=true;
        m.campaign.pause(true);
        m.s.revision++;
        players.forEach(p->tell(p,message("command.exhausted")));
        m.checkpoint();
    }

    static void advance(ServerLevel level,Match m,List<ServerPlayer> players) {
        if(m.s.checkAttendance && m.campaign!=null) {
            m.s.checkAttendance=false;
            for(var id:m.s.team.keySet())if(players.stream().noneMatch(p->id.equals(Match.id(p)))) {
                if(!m.s.transport.reserved(UUID.fromString(id)) && !Medics.awaitingBearer(m,id))
                    m.s.transport.cancelOnResume(m,id);
                if(m.campaign.disconnected(id))m.s.revision++;
            }
        }
        Medics.tick(level,m,players);
        boolean done;
        if (m.mill != null) {
            m.mill.tick();
            m.scene.update(level,m.mill,m.s.combat);
            boolean broken = m.mill.view().bridgeBroken();
            if (broken != m.s.broken) {
                MapBuilder.setBridge(level,m.map,!broken);
                m.s.broken = broken;
            }
            done = m.mill.view().finished();
        } else {
            var c = m.campaign;
            c.stretcher(Medics.evacuating(m));
            c.breach((x,z)->m.s.works.impact(level,m,new ru.lastbahmut.engineering.Shell.Position(x+.5,65,z+.5),200)
                    || m.s.works.siege.breach(level,m,x,z));
            c.sight(m.actors::canSee,m.actors::canSeePlayer);
            c.magnetAccess((point,x,z,player,unit)->m.actors.inChamber(level,c,point,x,z,player,unit));
            m.s.works.tick(level,m);
            c.logistics().planner().batteries(m.s.works.batteries());
            for (var p : players) {
                m.actors.fight.bind(p,m.s.team.get(Match.id(p)).engagement);
                Classes.draw(p,m);
            }
            c.commanders(m.s.leader,m.s.deputy);
            if(c.spoils().gun()==ru.lastbahmut.economy.Trophies.Gun.DISMANTLING)
                c.spoils().gunCrew(id->players.stream().anyMatch(p->Match.id(p).equals(id) && Orders.yardEngineer(m,p)));
            c.tick(players.stream().map(p -> new Campaign.Player(Match.id(p),p.getX(),p.getZ(),
                    p.isAlive() && !p.isSpectator() && !m.s.transport.aboard(p))).toList(),m.s.transport.presence(m));
            m.returns.tick(m,players);
            YardAudio.work(level,c);
            m.s.hamlet.tick(level,m);
            m.s.transport.update(level,m,players);
            m.rescue.update(level,c,players);
            for (String text : c.drainEvents()) {
                m.note(text);
                if (text.contains("магнетит") || text.contains("штурм")) players.forEach(p -> tell(p,text));
            }
            done = c.finished();
            if(!done && m.time()%100==0)checkExhaustion(m,players);
        }
        m.actors.update(level,m,players);
        if(m.campaign!=null && !done && m.time()%2==0)m.s.transport.project(level,m,players);
        Recon.tick(level,m,players);
        if (m.time()%20 == 0) m.s.intel.prune(m.time());
        m.setDirty();
        if (done) {
            for(var p:players)m.s.transport.disconnect(level,p,m);
            m.s.transport.clear();
            Medics.clear(level,m);
            m.s.phase = Match.Phase.FINISHED;
            if(m.campaign!=null || m.s.arrival!=null)m.s.returnIn=1200;
            m.s.revision++;
            for (var player : players) {
                if (player.isFakePlayer() || player.hasDisconnected()) continue;
                Link.send(player,Views.forPlayer(player,m),false);
                sendReplay(m,player);
            }
            m.actors.clear();
            m.rescue.clear();
            Recon.clear(m);
            m.s.works.clear();
            m.s.hamlet.clear();
            m.scene.clear();
            String report = m.mill != null ? m.mill.report() : m.campaign.status();
            for (var p : players) {
                tell(p,report);
                Link.send(p,Views.forPlayer(p,m),true);
            }
        }
        if (done || m.time()%1200 == 0)m.checkpoint();
        else if(m.campaign!=null && m.campaign.decisiveTick() ||
                m.time()%20==0 && (m.mill!=null || m.campaign.withdrawal().active()))
            m.commit(new UUID(0,m.time()));
    }

    static boolean blockedUse(Match m,ServerPlayer player,net.minecraft.world.item.ItemStack stack) {
        if(m.s.paused && m.s.team.containsKey(Match.id(player)))return true;
        return m.s.transport.aboard(player) && (stack.is(net.minecraft.world.item.Items.BOW)
                || stack.is(net.minecraft.world.item.Items.CROSSBOW) || stack.is(net.minecraft.world.item.Items.SPYGLASS)
                || stack.is(net.minecraft.world.item.Items.FIRE_CHARGE));
    }

    static boolean blockedShot(Match m,net.minecraft.world.entity.projectile.Projectile shot) {
        return shot.getOwner() instanceof ServerPlayer p && (m.s.transport.aboard(p)
                || m.s.paused && m.s.team.containsKey(Match.id(p)));
    }

    private static void joinWorld(EntityJoinLevelEvent e) {
        if (!(e.getLevel() instanceof ServerLevel level) || !level.dimension().equals(FRONT)) return;
        if(!e.loadedFromDisk() && e.getEntity() instanceof net.minecraft.world.entity.projectile.Projectile shot
                && blockedShot(Match.of(level),shot)) {
            e.setCanceled(true);
            return;
        }
        if (!e.loadedFromDisk() && e.getEntity() instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow
                && arrow.getOwner() instanceof ServerPlayer) Classes.shot(arrow,Match.of(level));
        if (e.getEntity() instanceof Mob && !e.getEntity().getTags().contains(Actors.ACTOR) ||
                e.loadedFromDisk() && e.getEntity().getTags().contains(Actors.ACTOR)) e.setCanceled(true);
    }

    private static void damage(LivingIncomingDamageEvent e) {
        if (!(e.getEntity().level() instanceof ServerLevel level) || !level.dimension().equals(FRONT)) return;
        var m = Match.of(level);
        Entity src = e.getSource().getEntity(), target = e.getEntity();
        if (!m.active() || m.s.paused || (m.campaign!=null && m.campaign.preparationLeft()>0)
                || src instanceof ServerPlayer rider && m.s.transport.aboard(rider)
                || target instanceof ServerPlayer passenger && m.s.transport.aboard(passenger) ||
                (src != null && sameTeam(src,target) && !allowsFriendlyFire(m,src,target))) e.setCanceled(true);
    }
    private static boolean allowsFriendlyFire(Match m,Entity source,Entity target) {
        return m.campaign!=null && m.campaign.friendlyFire() && participant(m,source) && participant(m,target);
    }
    private static boolean participant(Match m,Entity entity) {
        return entity instanceof ServerPlayer p ? m.s.team.containsKey(Match.id(p))
                : entity.getTags().contains(Actors.ALLY);
    }
    private static boolean sameTeam(Entity a,Entity b) {
        boolean friendly = a instanceof ServerPlayer || a.getTags().contains(Actors.ALLY);
        if (friendly) return b instanceof ServerPlayer || b.getTags().contains(Actors.ALLY);
        return a.getTags().contains(Actors.ENEMY) && b.getTags().contains(Actors.ENEMY);
    }
    private static void death(LivingDeathEvent e) {
        if (!(e.getEntity().level() instanceof ServerLevel level) || !level.dimension().equals(FRONT)) return;
        Match m = Match.of(level);
        if (e.getEntity() instanceof ServerPlayer p) {
            var member = m.s.team.get(Match.id(p));
            if (member == null) return;
            e.setCanceled(true);
            m.s.transport.disconnect(level,p,m);
            Medics.wound(level,p,m,member);
        } else if (e.getEntity().getTags().contains(Actors.ACTOR)) {
            long id = e.getEntity().getPersistentData().getLong("lbUnit");
            if (id>0 && e.getEntity().getTags().contains(Actors.ENEMY)
                    && e.getSource().getEntity() instanceof ServerPlayer attacker) {
                var member=m.s.team.get(Match.id(attacker));
                if(member!=null)member.kills++;
            }
            if (m.campaign != null) {
                var tag = e.getEntity().getPersistentData();
                if (tag.contains("lbConvoy")) m.campaign.destroyConvoy(tag.getLong("lbConvoy"));
                else m.campaign.killed(id);
            }
            if (m.mill != null) m.scene.killed(id);
        }
    }
}

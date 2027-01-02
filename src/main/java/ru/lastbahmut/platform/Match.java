package ru.lastbahmut.platform;

import com.google.gson.Gson;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Chronicle;
import ru.lastbahmut.core.Requests;
import ru.lastbahmut.evacuation.MillSession;
import ru.lastbahmut.intelligence.Dispatch;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.persistence.Checkpoint;
import ru.lastbahmut.persistence.CommandLog;
import ru.lastbahmut.platform.map.MapBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class Match extends SavedData {
    static final Gson JSON = new Gson();
    enum Phase { EMPTY, BUILDING, LOBBY, ACTIVE, FINISHED }
    static final class Member {
        String name, kit = "knight", channel = "all";
        boolean ready, fieldRevived;
        int down, respawn, number;
        boolean basicKit, medicIssued, chargeIssued;
        int sparePaper, spareMedicine, spareCharges;
        long rageEnd, nextRage;
        transient long aimedAt = -1;
        private transient WorkOffers workOffers;
        WorkOffers workOffers() {
            if(workOffers==null)workOffers=new WorkOffers();
            return workOffers;
        }
        private transient ru.lastbahmut.core.FieldOffers offers;
        ru.lastbahmut.core.FieldOffers offers() {
            if(offers==null) offers=new ru.lastbahmut.core.FieldOffers();
            return offers;
        }
        List<ru.lastbahmut.api.Board.Event> events=new ArrayList<>();
        int kills, orders, falls;
        ru.lastbahmut.core.ReturnWatch returnWatch;
        Chronicle.Contribution service=new Chronicle.Contribution();
        ru.lastbahmut.simulation.Engagement engagement = new ru.lastbahmut.simulation.Engagement();
        long nextSignal,signalUntil;
        int signalX,signalZ;
        String signal="";
        Medics.Injury injury = new Medics.Injury();
        String pausedKit;
        Participants.FieldState field;
        transient boolean needsRestore;
        transient net.minecraft.world.phys.Vec3 trucePosition,breakPosition;
        float pausedHealth;
        int pausedFood;
        String role() { return basicKit ? "reserve" : kit; }
        Member(String name) { this.name = name; }
    }
    // A disconnected fighter keeps their life. Rejoining the team does not cost another recruit.
    record Roster(Map<String,Member> team,Map<String,Member> departed) {
        private java.util.stream.Stream<Member> members() {
            return java.util.stream.Stream.concat(team.values().stream(),departed.values().stream());
        }
        boolean hasFighter() { return members().anyMatch(v->v.respawn==0 && v.down==0); }
        boolean hasPatient() { return members().anyMatch(v->v.down>0); }
    }

    Roster roster() { return new Roster(s.team,s.departed); }

    static final class State {
        String campaignId = UUID.randomUUID().toString();
        int priorityX,priorityZ, nextMember;
        long priorityUntil;
        String buildId=ru.lastbahmut.core.BuildIdentity.ID;
        int schema = 2, mapVersion, buildVersion, cursor, difficulty = 1;
        String profile = "", variant = "normal", leader = "", founder="", deputy="";
        Phase phase = Phase.EMPTY;
        ArrivalCoordinator arrival;
        ru.lastbahmut.arrival.contract.Contract.Departure departure;
        ru.lastbahmut.arrival.scene.Convoy.Delivery landing;
        long openedGate;
        boolean checkAttendance;
        boolean paused, mobs, broken, combat, backupClerk;
        MillScene.State scene = new MillScene.State();
        long revision, generation, lastEvent;
        Map<Integer,Stations.Receiver> receivers=new HashMap<>();
        Map<String,Member> team = new LinkedHashMap<>();
        Map<String,Member> departed = new LinkedHashMap<>();
        Chronicle chronicle=new Chronicle();
        Requests requests = new Requests();
        Dispatch intel = new Dispatch();
        List<String> history = new ArrayList<>();
        Battlefield terrain=new Battlefield();
        boolean resetting, stopped, stalled;
        int returnIn;
        FieldWorks works = new FieldWorks();
        HamletScene hamlet=new HamletScene();
        TransportService transport=new TransportService();
        String millData, campaignData;
    }

    State s = new State();
    int absentLeaderSeconds;
    BattleMap map;
    MapBuilder builder;
    MillSession mill;
    Campaign campaign;
    final Actors actors = new Actors();
    ReturnEvents returns=new ReturnEvents(ru.lastbahmut.core.Playtest.ENABLED?ru.lastbahmut.core.Playtest::log:null);
    final CampaignRescue rescue = new CampaignRescue();
    MillScene scene = new MillScene(s.scene);
    private ServerLevel world;
    private Checkpoint disk;
    private CommandLog journal;
    private Checkpoint fallback;
    private long snapshotIndex;
    private static final Factory<Match> FACTORY = new Factory<>(Match::new, Match::decodeTag);

    private static Match decodeTag(CompoundTag tag, HolderLookup.Provider registries) {
        Match result = new Match();
        result.restore(tag.getByteArray("match"));
        return result;
    }
    static Match of(ServerLevel level) {
        Match found = level.getDataStorage().computeIfAbsent(FACTORY, "lastbahmut_match");
        if(found.disk==null)found.attach(level,level.getServer().getWorldPath(LevelResource.ROOT).resolve("lastbahmut"));
        return found;
    }

    /** Reconcile a level's saved data with its checkpoint and any later commands. */
    void attach(ServerLevel level,java.nio.file.Path directory) {
        if(disk!=null)throw new IllegalStateException("Match storage already attached");
        var storage=new Checkpoint(directory);
        try {
            var snapshot=storage.read();
            snapshotIndex=snapshot==null?0:snapshot.sequence();
            journal=new CommandLog(directory);
            var copy=journal.replay(snapshot);
            if(copy!=null && copy.sequence()>s.generation)restore(copy.payload());
            world=level;
            if(s.buildVersion==MapBuilder.STREAMED)
                ru.lastbahmut.platform.map.CampaignChunks.bind(level,map);
            disk=storage;
            fallback=new Checkpoint(directory.resolve("rally"));
        } catch(IOException ex) { throw new UncheckedIOException(ex); }
        if(s.arrival!=null)bindArrival();
        else if(s.phase==Phase.EMPTY && Boolean.getBoolean("lastbahmut.station"))enableArrival();
    }

    boolean enableArrival() {
        if(s.phase!=Phase.EMPTY || s.arrival!=null || world==null)return false;
        s.arrival=new ArrivalCoordinator(1L,ru.lastbahmut.arrival.contract.Contract.Rules.defaults());
        bindArrival();
        s.revision++;
        checkpoint();
        return true;
    }

    private void bindArrival() {
        s.arrival.bind(this,new ArrivalPort(this,world));
    }
    static String id(ServerPlayer player) { return player.getUUID().toString(); }
    boolean lead(ServerPlayer player) {
        return s.leader.equals(id(player)) || player.hasPermissions(2) ||
                player.serverLevel().getServer().isSingleplayerOwner(player.getGameProfile());
    }
    /** A lobby seat has not spent a life. Only fighters who leave during play can
     * rejoin through departed without paying for a reinforcement. */
    boolean leaveLobby(String id) {
        if(s.phase!=Phase.LOBBY && s.phase!=Phase.BUILDING)return false;
        var member=s.team.remove(id);
        if(member==null && !id.equals(s.leader) && !id.equals(s.deputy))return false;
        if(member!=null)member.ready=false;
        if(id.equals(s.deputy))s.deputy="";
        if(id.equals(s.leader)) {
            s.leader=s.team.containsKey(s.deputy)?s.deputy:s.team.keySet().stream().findFirst().orElse("");
            if(s.leader.equals(s.deputy))s.deputy="";
        }
        return true;
    }

    boolean active() { return s.phase == Phase.ACTIVE; }
    long time() { return mill != null ? mill.view().tick() : campaign == null ? 0 : campaign.ticks(); }
    void event(Member recipient,ru.lastbahmut.api.Board.Kind kind,String key,String... args) {
        if(recipient.events.size()>=16) recipient.events.removeFirst();
        recipient.events.add(new ru.lastbahmut.api.Board.Event(++s.lastEvent,time(),kind,key,List.of(args)));
    }
    void note(String text) {
        if (s.history.size() >= 12) s.history.removeFirst();
        s.history.add(text);
    }
    void build(String profile, String variant, int difficulty, boolean mobs, ServerPlayer leader) {
        map = BattleMap.load(profile);
        builder = new MapBuilder(map, 0);
        s.profile = profile;
        s.mapVersion = map.version();
        s.buildVersion = MapBuilder.version(map);
        s.variant = variant;
        s.difficulty = difficulty;
        s.mobs = mobs;
        s.founder = s.leader = id(leader);
        s.phase = Phase.BUILDING;
    }
    void connectChronicle() {
        s.chronicle.validate(campaign.ticks());
        var participants = java.util.stream.Stream.concat(s.team.values().stream(),s.departed.values().stream());
        participants.forEach(member -> {
            member.service.validate();
            member.engagement.validate(campaign.ticks());
        });
        s.chronicle.bind(id->{
            var member=s.team.getOrDefault(id,s.departed.get(id));
            return member==null?null:member.service;
        });
        campaign.chronicle(s.chronicle);
    }
    void connectRoutes() {
        if(campaign!=null)campaign.fieldDamage(s.works.siege.damageLedger());
        s.transport.terrain(campaign!=null && "long".equals(s.profile)
                ? ru.lastbahmut.maps.routing.TerrainWagons.provider(campaign.navigation()) : null);
    }

    void start() {
        if (s.profile.equals("mill")) mill = MillSession.create(s.variant, s.mobs);
        else {
            campaign = Campaign.start(s.profile, s.difficulty, s.team.size(), 4107);
            connectChronicle();
            s.team.forEach((id, member) -> {
                Classes.recordIssue(member);
                campaign.setOfficer(id, member.kit.equals("officer"));
            });
            campaign.roster(s.team.keySet());
            campaign.commanders(s.leader,s.deputy);
            if(s.team.size()==1)campaign.solo(s.team.keySet().iterator().next());
        }
        connectRoutes();
        s.phase = Phase.ACTIVE;
        s.paused = false;
    }
    void replay(ServerLevel level) {
        s.transport.clear();
        actors.clear();
        rescue.clear();
        Medics.clear(level,this);
        Recon.clear(this);
        s.works.clear();
        s.hamlet.clear();
        Stations.clear();
        State old=s;
        var fresh=new State();
        fresh.profile=old.profile;
        fresh.mapVersion=old.mapVersion;
        fresh.buildVersion=MapBuilder.version(map);
        fresh.difficulty=old.difficulty;
        fresh.founder=old.founder;
        fresh.leader=old.leader;
        fresh.generation=old.generation;
        fresh.revision=old.revision+1;
        fresh.phase=Phase.BUILDING;
        fresh.resetting=true;
        fresh.terrain=old.terrain;
        fresh.terrain.prepare(map.width(),map.length(),true);
        if(old.arrival!=null) {
            fresh.arrival=old.arrival;
            s=fresh;
            scene=new MillScene(s.scene);
            builder=new MapBuilder(map,0);
            campaign=null;
            mill=null;
            fresh.arrival.restart(this,new ArrivalPort(this,level));
            return;
        }
        for(var player:List.copyOf(level.players())) {
            String id=id(player);
            var prior=old.team.get(id);
            if(prior==null) continue;
            var member=new Member(prior.name);
            member.number=++fresh.nextMember;
            member.kit=prior.kit;
            fresh.team.put(id,member);
            Participants.spawn(level,player,map.spawn(true),member);
        }
        if(!fresh.team.isEmpty() && !fresh.team.containsKey(fresh.leader))
            fresh.leader=fresh.team.keySet().iterator().next();
        s=fresh;
        scene=new MillScene(s.scene);
        builder=new MapBuilder(map,0);
        campaign=null;
    }

    String recover(ServerLevel level) {
        return recoverReceipt(level).reply();
    }

    Requests.Receipt recoverReceipt(ServerLevel level) {
        if(!s.stalled || fallback==null)return Requests.Receipt.translated("orders.recover.unavailable","Нет доступной контрольной точки");
        try {
            var copy=fallback.read();
            if(copy==null)return Requests.Receipt.translated("orders.recover.missing","Не найдено пригодной контрольной точки");
            var candidate=new Match();
            candidate.restore(copy.payload());
            if(!candidate.s.campaignId.equals(s.campaignId) || !candidate.active()
                    || !candidate.s.team.keySet().equals(s.team.keySet()))return Requests.Receipt.translated("orders.recover.roster","Состав партии изменился");
            var previous=s;
            actors.clear();
            rescue.clear();
            Medics.clear(level,this);
            restore(copy.payload());
            s.terrain.rollbackMissing(previous.terrain);
            s.terrain.prepare(map.width(),map.length(),false);
            s.terrain.bind(level);
            s.terrain.reconcile(level);
            s.generation=previous.generation;
            s.revision=previous.revision+1;
            s.campaignId=UUID.randomUUID().toString();
            s.paused=true;
            campaign.pause(true);
            for(var p:level.players()) {
                var member=s.team.get(id(p));
                if(member!=null && !Participants.reconcile(level,p,member)
                        && member.down==0 && member.respawn==0 && p.isSpectator())
                    Participants.spawn(level,p,map.spawn(true),member);
            }
            return Requests.Receipt.translated("orders.recover.restored","Восстановлена последняя играбельная точка. Продолжить — /lb pause");
        } catch(IOException ex) { throw new UncheckedIOException(ex); }
    }

    void commit(UUID request) {
        setDirty();
        if(disk==null)return;
        long start=System.nanoTime();
        s.generation++;
        try {
            if(journal.append(request,s.generation,bytes()))checkpoint();
        } catch(IOException ex) { throw new UncheckedIOException(ex); }
        MatchServer.metrics.save(System.nanoTime()-start);
    }
    void checkpoint() {
        setDirty();
        if (disk == null) return;
        long start = System.nanoTime();
        s.generation++;
        if((s.generation&1)==(snapshotIndex&1))s.generation++;
        try {
            var image=bytes();
            disk.write(s.generation,image);
            if(campaign!=null && active() && !s.stalled && !s.paused && time()%1200==0
                    && (campaign.reserve()>0 || roster().hasFighter()))
                fallback.write(s.generation,image);
            snapshotIndex=s.generation;
            journal.compact(s.generation);
        }
        catch (IOException ex) { throw new UncheckedIOException(ex); }
        MatchServer.metrics.save(System.nanoTime()-start);
    }
    byte[] bytes() {
        if(world!=null)for(var player:world.players()) {
            var member=s.team.get(id(player));
            if(member!=null && !member.needsRestore && Participants.enrolled(player))
                Participants.capture(player,member);
        }
        if (builder != null) s.cursor = builder.cursor();
        s.millData = mill == null ? null : mill.save();
        s.campaignData = campaign == null ? null : campaign.save();
        return JSON.toJson(s).getBytes(StandardCharsets.UTF_8);
    }
    void restore(byte[] data) {
        var image=com.google.gson.JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
        if(!image.has("buildId") || !ru.lastbahmut.core.BuildIdentity.ID.equals(image.get("buildId").getAsString()))
            throw new IllegalStateException("Другая сборка Last Bahmut. Откройте мир с исходной сборкой "+
                    (image.has("buildId")?image.get("buildId").getAsString():"(без номера)"));
        State loaded = JSON.fromJson(image, State.class);
        if (loaded == null || loaded.schema != 2 || loaded.phase == null || loaded.team.size() > 12)
            throw new IllegalStateException("Unsupported or damaged Last Bahmut save");
        Recon.clear(this);
        s.works.clear();
        s.hamlet.clear();
        s.transport.clear();
        s = loaded;
        s.team.values().forEach(member->member.needsRestore=member.field!=null);
        if(s.founder.isEmpty())s.founder=s.leader;
        scene = new MillScene(s.scene);
        UUID.fromString(s.campaignId);
        if (s.phase == Phase.EMPTY) {
            if(world!=null && s.arrival!=null)bindArrival();
            return;
        }
        map = BattleMap.load(s.profile);
        if (s.mapVersion != map.version()) throw new IllegalStateException("Другая редакция карты " + s.profile + ". Для нового поля создайте отдельный мир. Старый мир открывайте с прежним модом.");
        if (s.phase == Phase.BUILDING && s.buildVersion != MapBuilder.version(map)) {
            s.cursor = 0;
            s.buildVersion = MapBuilder.version(map);
        }
        builder = s.phase == Phase.BUILDING ? new MapBuilder(map, s.cursor) : null;
        mill = s.millData == null ? null : MillSession.load(s.millData);
        campaign = s.campaignData == null ? null : Campaign.load(s.campaignData);
        if(campaign!=null) {
            connectChronicle();
            if(s.arrival==null || s.phase!=Phase.LOBBY) {
                campaign.roster(s.team.keySet());
                campaign.commanders(s.leader,s.deputy);
            }
        }
        s.terrain.prepare(map.width(),map.length(),s.resetting);
        s.works.restore(this);
        if(campaign!=null)campaign.logistics().planner().batteries(s.works.batteries());
        connectRoutes();
        s.transport.validate(this);
        if(world!=null && s.arrival!=null)bindArrival();
        s.hamlet.validate();
        if(campaign!=null && s.works.builders()!=campaign.constructionWorkers())
            throw new IllegalStateException("Construction crew does not match the reserve");
        if ((active() || s.phase == Phase.FINISHED) && (mill == null) == (campaign == null))
            throw new IllegalStateException("Missing or duplicate simulation");
    }
    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putByteArray("match", bytes());
        return tag;
    }
}

package ru.lastbahmut.platform;

import com.google.gson.Gson;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.core.Requests;
import ru.lastbahmut.evacuation.MillSession;
import ru.lastbahmut.intelligence.Dispatch;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.persistence.Checkpoint;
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
        int down, respawn;
        Medics.Injury injury = new Medics.Injury();
        String pausedKit;
        float pausedHealth;
        int pausedFood;
        Member(String name) { this.name = name; }
    }
    static final class State {
        int schema = 1, mapVersion, buildVersion, cursor, difficulty = 1;
        String profile = "", variant = "normal", leader = "", founder="", deputy="";
        Phase phase = Phase.EMPTY;
        boolean paused, mobs, broken, combat;
        MillScene.State scene = new MillScene.State();
        long revision, generation;
        Map<String,Member> team = new LinkedHashMap<>();
        Map<String,Member> departed = new LinkedHashMap<>();
        Requests requests = new Requests();
        Dispatch intel = new Dispatch();
        List<String> history = new ArrayList<>();
        FieldWorks works = new FieldWorks();
        String millData, campaignData;
    }

    State s = new State();
    BattleMap map;
    MapBuilder builder;
    MillSession mill;
    Campaign campaign;
    final Actors actors = new Actors();
    final CampaignRescue rescue = new CampaignRescue();
    MillScene scene = new MillScene(s.scene);
    private Checkpoint disk;
    private static final Factory<Match> FACTORY = new Factory<>(Match::new, Match::decodeTag);

    private static Match decodeTag(CompoundTag tag, HolderLookup.Provider registries) {
        Match result = new Match();
        result.restore(tag.getByteArray("match"));
        return result;
    }
    static Match of(ServerLevel level) {
        Match found = level.getDataStorage().computeIfAbsent(FACTORY, "lastbahmut_match");
        if (found.disk == null) {
            var storage = new Checkpoint(level.getServer().getWorldPath(LevelResource.ROOT).resolve("lastbahmut"));
            try {
                var copy = storage.read();
                if (copy != null && copy.sequence() > found.s.generation) found.restore(copy.payload());
                found.disk = storage;
            } catch (IOException ex) { throw new UncheckedIOException(ex); }
        }
        return found;
    }
    static String id(ServerPlayer player) { return player.getUUID().toString(); }
    boolean lead(ServerPlayer player) {
        return s.leader.equals(id(player)) || player.hasPermissions(2) ||
                player.serverLevel().getServer().isSingleplayerOwner(player.getGameProfile());
    }
    boolean active() { return s.phase == Phase.ACTIVE; }
    long time() { return mill != null ? mill.view().tick() : campaign == null ? 0 : campaign.ticks(); }
    void note(String text) {
        if (s.history.size() >= 12) s.history.removeFirst();
        s.history.add(text);
    }
    void build(String profile, String variant, int difficulty, boolean mobs, ServerPlayer leader) {
        map = BattleMap.load(profile);
        builder = new MapBuilder(map, 0);
        s.profile = profile;
        s.mapVersion = map.version();
        s.buildVersion = MapBuilder.VERSION;
        s.variant = variant;
        s.difficulty = difficulty;
        s.mobs = mobs;
        s.founder = s.leader = id(leader);
        s.phase = Phase.BUILDING;
    }
    void start() {
        if (s.profile.equals("mill")) mill = MillSession.create(s.variant, s.mobs);
        else {
            campaign = Campaign.start(s.profile, s.difficulty, s.team.size(), 4107);
            s.team.forEach((id, member) -> campaign.setOfficer(id, member.kit.equals("officer")));
        }
        s.phase = Phase.ACTIVE;
        s.paused = false;
    }
    void checkpoint() {
        setDirty();
        if (disk == null) return;
        long start = System.nanoTime();
        s.generation++;
        try { disk.write(s.generation, bytes()); }
        catch (IOException ex) { throw new UncheckedIOException(ex); }
        MatchServer.metrics.save(System.nanoTime()-start);
    }
    byte[] bytes() {
        if (builder != null) s.cursor = builder.cursor();
        s.millData = mill == null ? null : mill.save();
        s.campaignData = campaign == null ? null : campaign.save();
        return JSON.toJson(s).getBytes(StandardCharsets.UTF_8);
    }
    void restore(byte[] data) {
        State loaded = JSON.fromJson(new String(data, StandardCharsets.UTF_8), State.class);
        if (loaded == null || loaded.schema != 1 || loaded.phase == null || loaded.team.size() > 12)
            throw new IllegalStateException("Unsupported or damaged Last Bahmut save");
        Recon.clear(this);
        s.works.clear();
        s = loaded;
        if(s.founder.isEmpty())s.founder=s.leader;
        scene = new MillScene(s.scene);
        if (s.phase == Phase.EMPTY) return;
        map = BattleMap.load(s.profile);
        if (s.mapVersion != map.version()) throw new IllegalStateException("Incorrect map version");
        if (s.phase == Phase.BUILDING && s.buildVersion != MapBuilder.VERSION) {
            s.cursor = 0;
            s.buildVersion = MapBuilder.VERSION;
        }
        builder = s.phase == Phase.BUILDING ? new MapBuilder(map, s.cursor) : null;
        mill = s.millData == null ? null : MillSession.load(s.millData);
        campaign = s.campaignData == null ? null : Campaign.load(s.campaignData);
        s.works.restore(this);
        if(campaign!=null && s.works.builders()!=campaign.workersHired())
            throw new IllegalStateException("Construction crew does not match the reserve");
        if ((active() || s.phase == Phase.FINISHED) && (mill == null) == (campaign == null))
            throw new IllegalStateException("Missing or duplicate simulation");
    }
    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putByteArray("match", bytes());
        return tag;
    }
}

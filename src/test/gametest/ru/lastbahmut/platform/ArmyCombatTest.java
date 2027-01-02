package ru.lastbahmut.platform;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.platform.map.ChunkFixture;

/** Exercise projected mobs in the disposable GameTest dimension and compare their survival to the model. */
@GameTestHolder(LastBahmut.ID)
@PrefixGameTestTemplate(false)
public final class ArmyCombatTest {
    private static final int PAIRS=30, TICKS=160;
    private static final AABB ARENA=new AABB(240,60,150,261,80,171);

    @GameTest(template="stand",batch="army",timeoutTicks=2400)
    public static void combat(GameTestHelper test) {
        var level=test.getLevel();
        if(!(level.getServer() instanceof GameTestServer)) {
            test.fail("Disposable GameTest server required");
            return;
        }
        var forced=new ArrayList<BlockPos>();
        for(int x=15;x<=16;x++)for(int z=9;z<=10;z++) {
            if(level.setChunkForced(x,z,true))forced.add(new BlockPos(x,0,z));
        }
        waitForArena(test,forced,0);
    }

    private static void waitForArena(GameTestHelper test,List<BlockPos> forced,int elapsed) {
        var level=test.getLevel();
        boolean ready=true;
        for(int x=15;x<=16;x++)for(int z=9;z<=10;z++) {
            if(!level.isPositionEntityTicking(new BlockPos(x*16+8,64,z*16+8)))ready=false;
        }
        if(!ready && elapsed<2300) {
            test.runAfterDelay(5,()->waitForArena(test,forced,elapsed+5));
            return;
        }
        try {
            test.assertTrue(ready,"Combat arena is not ticking after "+elapsed+" ticks");
            var map=BattleMap.load("blitz");
            for(int x=15;x<=16;x++)for(int z=9;z<=10;z++)ChunkFixture.paint(level,map,x,z);
            run(test,level);
            test.succeed();
        } finally {
            for(var chunk:forced)level.setChunkForced(chunk.getX(),chunk.getZ(),false);
        }
    }

    private static void run(GameTestHelper test,ServerLevel level) {
        var observer=new FakePlayer(level,new GameProfile(UUID.randomUUID(),"Observer"));
        observer.setPos(290,64,160);
        var online=List.of(new Campaign.Player(Match.id(observer),290,160,true));
        int projected=0,remote=0,initial=0;
        try {
            for(int seed=4100;seed<4100+PAIRS;seed++) {
                var match=new Match();
                match.s.profile="blitz";
                match.s.phase=Match.Phase.ACTIVE;
                match.map=BattleMap.load("blitz");
                match.campaign=Campaign.start("blitz",0,6,seed);
                var c=match.campaign;
                var starts=new ArrayList<Campaign.Presence>();
                var ids=new HashSet<Long>();
                var random=new Random(seed);
                for(boolean human:List.of(true,false)) {
                    int slot=0;
                    for(var u:c.units()) {
                        if(u.human()!=human || slot>=4)continue;
                        double x=248.5+slot++*1.25+random.nextDouble()*.2;
                        // The patrols return to opposite fortresses, so their paths cross at the centre.
                        double z=160.5+(human?1:-1)*(u.role().equals("archer")?5:.8+random.nextDouble()*.25);
                        starts.add(new Campaign.Presence(u.id(),x,64,z,20));
                        ids.add(u.id());
                    }
                }
                test.assertTrue(ids.size()==8,"Missing garrison");
                for(int tick=1;tick<=10;tick++) {
                    if(tick==10)c.skipPreparation();
                    c.tick(online,starts);
                }
                var distant=Campaign.load(c.save());
                var hits=new Hits(match);
                try {
                    hits.bind();
                    match.actors.update(level,match,List.of(observer));
                    test.assertTrue(match.actors.presence().size()==ids.size(),"Missing live soldiers");
                    for(int t=1;t<=TICKS;t++) {
                        var visible=match.actors.presence();
                        // The GameTest level does not run the front dimension's death event.
                        for(long id:ids)if(visible.stream().noneMatch(p->p.id()==id))c.killed(id);
                        c.tick(online,visible);
                        distant.tick(online,List.of());
                        match.actors.update(level,match,List.of(observer));
                        for(var entity:level.getEntitiesOfClass(Entity.class,ARENA,
                                e->e.getTags().contains(Actors.ACTOR) && e.isAlive())) {
                            level.tickNonPassenger(entity);
                        }
                        if(seed==4100 && (t==10 || t==20 || t==40 || t==80 || t==160)) {
                            log(c,ids,"live",t);
                            log(distant,ids,"remote",t);
                        }
                    }
                    initial+=ids.size();
                    projected+=match.actors.presence().stream().filter(p->ids.contains(p.id())).count();
                    remote+=distant.units().stream().filter(u->ids.contains(u.id())).count();
                } finally {
                    hits.close();
                    match.actors.clear();
                    level.getEntitiesOfClass(Entity.class,ARENA,e->e.getTags().contains(Actors.ACTOR)).forEach(Entity::discard);
                }
            }
        } finally {
            observer.discard();
        }
        System.out.printf("LB-ARMY-COMBAT seeds=4100..4129 ticks=%d near=%d/%d far=%d/%d%n",
                TICKS,projected,initial,remote,initial);
        test.assertTrue(projected<initial && remote<initial,"No losses in one of the simulations");
        test.assertTrue(Math.abs(projected-remote)*10<=initial,"Mean survival differs by more than ten percentage points");
    }

    /** The disposable level is not the front. Bind the real combat callbacks just to this trial's mobs. */
    private static final class Hits {
        private final Match match;
        private final java.util.function.Consumer<LivingIncomingDamageEvent> incoming;
        private final java.util.function.Consumer<LivingDamageEvent.Pre> before;
        private final java.util.function.Consumer<LivingDamageEvent.Post> after;
        private final java.util.function.Consumer<LivingShieldBlockEvent> block;

        Hits(Match match) {
            this.match=match;
            incoming=e->{
                var target=e.getEntity();
                var attacker=e.getSource().getEntity();
                if(ours(target,attacker) && target.getTags().contains(Actors.ALLY)==attacker.getTags().contains(Actors.ALLY))
                    e.setCanceled(true);
            };
            before=e->{if(ours(e.getEntity(),e.getSource().getEntity()))Skirmish.beforeInMatch(e,match);};
            after=e->{if(ours(e.getEntity(),e.getSource().getEntity()))Skirmish.afterInMatch(e,match);};
            block=e->{if(ours(e.getEntity(),e.getDamageSource().getEntity()))Skirmish.blockInMatch(e,match);};
        }

        private boolean ours(LivingEntity victim,Entity attacker) {
            return victim.getTags().contains(Actors.ACTOR) && victim.getPersistentData().contains("lbUnit")
                    && attacker instanceof LivingEntity mob && mob.getTags().contains(Actors.ACTOR)
                    && mob.getPersistentData().contains("lbUnit")
                    && match.campaign.engagement(Skirmish.identity(victim))!=null;
        }

        void bind() {
            var bus=NeoForge.EVENT_BUS;
            bus.addListener(LivingIncomingDamageEvent.class,incoming);
            bus.addListener(LivingDamageEvent.Pre.class,before);
            bus.addListener(LivingDamageEvent.Post.class,after);
            bus.addListener(LivingShieldBlockEvent.class,block);
        }

        void close() {
            var bus=NeoForge.EVENT_BUS;
            bus.unregister(incoming);
            bus.unregister(before);
            bus.unregister(after);
            bus.unregister(block);
        }
    }

    private static void log(Campaign c,HashSet<Long> ids,String band,int t) {
        var units=c.units().stream().filter(u->ids.contains(u.id())).map(u->String.format(java.util.Locale.ROOT,
                "%d@%.1f,%.1f hp=%.1f shot=%s",u.id(),u.x(),u.z(),u.health(),c.engagement(u.id()).aiming())).toList();
        System.out.println("LB-ARMY-COMBAT "+band+" "+t+" "+units);
    }
}

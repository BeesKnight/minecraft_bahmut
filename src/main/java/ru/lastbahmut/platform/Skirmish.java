package ru.lastbahmut.platform;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.damagesource.DamageContainer.Reduction;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import ru.lastbahmut.api.FieldCue;
import ru.lastbahmut.simulation.Engagement;

/** Live soldiers use their campaign engagement. Players keep a separate state for the current life. */
final class Skirmish {
    private final Map<Integer,Engagement> exchanges=new HashMap<>();
    private final Map<Integer,Long> tips=new HashMap<>();

    Engagement of(LivingEntity who) {
        return exchanges.computeIfAbsent(who.getId(),k->new Engagement());
    }
    void bind(LivingEntity who,Engagement state) {
        exchanges.put(who.getId(),java.util.Objects.requireNonNull(state));
    }

    static long identity(LivingEntity who) {
        if(soldier(who))return who.getPersistentData().getLong("lbUnit");
        var id=who.getUUID();
        // Keep player IDs negative and disjoint from the no-target sentinel -1.
        return ((id.getMostSignificantBits() ^ id.getLeastSignificantBits()) | Long.MIN_VALUE) & ~1L;
    }
    void clear() { exchanges.clear();tips.clear(); }
    void discard(LivingEntity who) { exchanges.remove(who.getId()); }
    void prune(ServerLevel level) {
        exchanges.keySet().removeIf(id->!(level.getEntity(id) instanceof LivingEntity e) || !e.isAlive() || e.isSpectator());
        tips.keySet().removeIf(id->!(level.getEntity(id) instanceof ServerPlayer));
    }

    private static boolean soldier(LivingEntity e) {
        return e.getTags().contains(Actors.ACTOR) && e.getPersistentData().contains("lbUnit");
    }

    private static Match match(LivingEntity defender,DamageSource source) {
        if(!(defender.level() instanceof ServerLevel level) || !level.dimension().equals(MatchServer.FRONT)
                || !(source.getEntity() instanceof LivingEntity attacker)
                || (source.getDirectEntity()!=attacker && !(source.getDirectEntity() instanceof AbstractArrow)))return null;
        if(!(defender instanceof ServerPlayer || soldier(defender))
                || !(attacker instanceof ServerPlayer || soldier(attacker))
                || defender.isSpectator() || attacker.isSpectator())return null;
        Match m=Match.of(level);
        if(m.campaign==null || !m.active() || m.s.paused || m.campaign.preparationLeft()>0)return null;
        if(attacker instanceof ServerPlayer p && Classes.participant(p,m)==null
                || defender instanceof ServerPlayer player && Classes.participant(player,m)==null)return null;
        return m;
    }

    private static Vec3 bearing(LivingEntity defender,DamageSource src) {
        // Use the incoming projectile, not the current position of an archer who may have moved.
        if(src.getDirectEntity() instanceof AbstractArrow arrow)return arrow.getDeltaMovement().reverse();
        return src.getEntity().position().subtract(defender.position());
    }

    void warn(ServerPlayer p,long now,String text) {
        warn(p,now,Component.literal(text));
    }

    private void warn(ServerPlayer p,long now,Component text) {
        if(now<tips.getOrDefault(p.getId(),0L))return;
        p.displayClientMessage(text,true);
        tips.put(p.getId(),now+35);
    }

    static void block(LivingShieldBlockEvent event) {
        var defender=event.getEntity();
        if(event.getBlocked() && defender instanceof ServerPlayer p && p.level().dimension().equals(MatchServer.FRONT)
                && Classes.active(p, Match.of(p.serverLevel()),"knight")!=null)
            event.setShieldDamage(event.shieldDamage()*.5f);
        var m=match(defender,event.getDamageSource());
        if(m!=null)blockInMatch(event,m);
    }

    static void blockInMatch(LivingShieldBlockEvent event,Match m) {
        var defender=event.getEntity();
        if(event.getBlocked()) {
            var attacker=event.getDamageSource().getEntity();
            if(attacker instanceof ServerPlayer p)cue(p,SoundEvents.SHIELD_BLOCK,FieldCue.SHIELD);
            if(defender instanceof ServerPlayer p)cue(p,SoundEvents.SHIELD_BLOCK,FieldCue.BLOCK);
        }
        if(!event.getBlocked() || !soldier(defender)
                || !(event.getDamageSource().getDirectEntity() instanceof LivingEntity attacker)
                || !attacker.getMainHandItem().is(ItemTags.AXES)
                || event.getOriginalBlockedDamage()<4)return;
        // The shield absorbs this blow. The next one has an opening.
        m.actors.fight.of(defender).breakGuard(m.time());
        defender.stopUsingItem();
        defender.level().playSound(null,defender.blockPosition(),SoundEvents.SHIELD_BREAK,SoundSource.HOSTILE,.85f,1);
        if(attacker instanceof ServerPlayer p)
            notice(p,FieldCue.BREAK);
    }

    static void before(LivingDamageEvent.Pre event) {
        var m=match(event.getEntity(),event.getSource());
        if(m!=null)beforeInMatch(event,m);
    }

    static void beforeInMatch(LivingDamageEvent.Pre event,Match m) {
        if(event.getNewDamage()<=0)return;
        var who=event.getEntity();
        var src=event.getSource();
        var fight=m.actors.fight;
        var state=fight.of(who);
        var dir=bearing(who,src);
        float original=event.getNewDamage();
        float damage=state.damage(original,identity((LivingEntity)src.getEntity()),m.time(),dir.x,dir.z);
        boolean flanked=damage>original;
        if (src.getEntity() instanceof ServerPlayer p && src.getDirectEntity()==p) {
            var berserker=Classes.active(p,m,"viking");
            if( berserker!=null && berserker.rageEnd>m.time() ) {
                damage*=1.35f;
            }
        }
        if(damage>original)event.setNewDamage(damage);
        if(flanked) {
            if(who instanceof ServerPlayer p)
                p.displayClientMessage(Component.translatable("lastbahmut.04.combat.flanked").withColor(0xFF5555),true);
            else if(src.getEntity() instanceof ServerPlayer p)
                fight.warn(p,m.time(),Component.translatable("lastbahmut.04.combat.flank").withColor(0xFFAA00));
        }
    }

    static void notice(ServerPlayer player,FieldCue cue) {
        player.displayClientMessage(Component.translatableWithFallback(cue.key,cue.caption).withColor(cue.rgb),true);
    }

    private static void cue(ServerPlayer player,net.minecraft.sounds.SoundEvent sound,FieldCue cue) {
        player.playNotifySound(sound,SoundSource.PLAYERS,.38f,1);
        notice(player,cue);
    }

    static void after(LivingDamageEvent.Post event) {
        var m=match(event.getEntity(),event.getSource());
        if(m!=null)afterInMatch(event,m);
    }

    static void afterInMatch(LivingDamageEvent.Post event,Match m) {
        if(event.getNewDamage()<=0)return;
        var who=event.getEntity();
        var src=event.getSource();
        if(who instanceof ServerPlayer player && event.getReduction(Reduction.ARMOR)>0)
            notice(player,FieldCue.ARMOR);
        if(who.getTags().contains(Actors.ENEMY) && src.getEntity() instanceof ServerPlayer attacker)
            m.returns.action(m,m.s.team.get(Match.id(attacker)),ru.lastbahmut.core.ReturnWatch.Action.HIT);
        if(who instanceof ServerPlayer p && p.getHealth()>0 && p.getHealth()<=p.getMaxHealth()*.35f) {
            var me=Classes.active(p,m,"viking");
            if(me!=null && me.nextRage<=m.time()) {
                me.rageEnd=m.time()+100;
                me.nextRage=m.time()+600;
                p.displayClientMessage(Component.translatable("lastbahmut.04.combat.rage").withColor(0xFFAA00),true);
            }
        }
        var state=m.actors.fight.of(who);
        var dir=bearing(who,src);
        state.recordDamage(m.time(),event.getOriginalDamage());
        if(state.hit(identity((LivingEntity)src.getEntity()),m.time(),dir.x,dir.z)) {
            who.stopUsingItem();
            if(src.getEntity() instanceof ServerPlayer p)cue(p,SoundEvents.ITEM_BREAK,FieldCue.INTERRUPT);
        } else if(src.getEntity() instanceof ServerPlayer p) {
            cue(p,SoundEvents.ARROW_HIT_PLAYER,FieldCue.HIT);
        }
    }
}

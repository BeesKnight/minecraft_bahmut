package ru.lastbahmut.platform;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.BlockParticleOption;
import ru.lastbahmut.engineering.Blueprint;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.siege.FireControl.Impact;
import ru.lastbahmut.siege.FireControl.Round;
import ru.lastbahmut.siege.FireControl.Shot;

/** Render trajectories and execute an already-claimed impact. Display entities carry no game state. */
final class SiegeEffects {
    private final Map<Long, Display.BlockDisplay> models = new HashMap<>();
    void clear() {
        models.values().forEach(Entity::discard);
        models.clear();
    }

    void remove(long id) {
        var old=models.remove(id);
        if (old!=null) old.discard();
    }

    static void launch(ServerLevel level,Shot shot,Blueprint gun) {
        var p=shot.path();
        SiegeTerrain.ready(level,p.targetX(),p.targetZ(),16);
        double x=p.x()+.5+gun.forwardX()*2.75,z=p.z()+.5+gun.forwardZ()*2.75;
        level.sendParticles(ParticleTypes.FLASH,x,65.5,z,1,0,0,0,0);
        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,x,65.5,z,14,.32,.2,.32,.03);
        level.sendParticles(ParticleTypes.FLAME,x,65.5,z,18,.18,.18,.18,.11);
        level.playSound(null,p.x(),66,p.z(),SoundEvents.GENERIC_EXPLODE.value(),SoundSource.BLOCKS,4,.65f);
    }

    private static Display.BlockDisplay model(ServerLevel level, Round round) {
        var body=EntityType.BLOCK_DISPLAY.create(level);
        if (body==null) return null;
        var block=switch(round) {
            case HE -> Blocks.TNT;
            case SIEGE -> Blocks.IRON_BLOCK;
            case SMOKE -> Blocks.WHITE_CONCRETE;
        };
        var tag=body.saveWithoutId(new CompoundTag());
        tag.put("block_state",NbtUtils.writeBlockState(block.defaultBlockState()));
        tag.putInt("teleport_duration",1);
        var transform=new ListTag();
        for (float v : new float[]{.5f,0,0,-.25f, 0,.5f,0,-.25f, 0,0,.5f,-.25f, 0,0,0,1})
            transform.add(FloatTag.valueOf(v));
        tag.put("transformation",transform);
        body.load(tag);
        body.setNoGravity(true);
        body.setInvulnerable(true);
        body.noPhysics=true;
        body.addTag(Actors.ACTOR);
        return body;
    }

    void flight(ServerLevel level,Shot shot,long now) {
        Shell path = shot.path();
        Shell.Position p = path.at(now);
        if (path.arrival()-now==12) {
            level.playSound(null,path.targetX(),67,path.targetZ(),SoundEvents.FIREWORK_ROCKET_LAUNCH,
                    SoundSource.BLOCKS,2,1.8f);
            level.playSound(null,path.targetX(),67,path.targetZ(),SoundEvents.FIREWORK_ROCKET_BLAST_FAR,
                    SoundSource.BLOCKS,1,1.4f);
        }
        if (!level.isPositionEntityTicking(BlockPos.containing(p.x(),p.y(),p.z()))) {
            remove(shot.id());
            return;
        }
        level.sendParticles(ParticleTypes.LARGE_SMOKE,p.x(),p.y(),p.z(),3,.06,.06,.06,.01);
        level.sendParticles(ParticleTypes.FLAME,p.x(),p.y(),p.z(),2,.04,.04,.04,.01);
        var body=models.get(shot.id());
        boolean spawn=body==null || body.isRemoved();
        if (spawn) body=model(level,shot.round());
        if (body==null) return;
        long age=now-path.launch();
        body.moveTo(p.x(),p.y(),p.z(),age*13,age*8);
        if (spawn && level.addFreshEntity(body)) models.put(shot.id(),body);
    }

    static void drift(ServerLevel level,BattleDamage ledger,long now) {
        if (now%4!=0) return;
        for (var c : ledger.clouds()) {
            if (!level.isPositionEntityTicking(BlockPos.containing(c.x(),c.y(),c.z()))) continue;
            level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,c.x(),c.y()+1,c.z(),26,3,.8,3,.016);
            level.sendParticles(ParticleTypes.LARGE_SMOKE,c.x(),c.y()+1,c.z(),20,3,.5,3,.02);
        }
    }

    static boolean blocked(ServerLevel level,Shell.Position point) {
        var pos=BlockPos.containing(point.x(),point.y(),point.z());
        var shape=level.getBlockState(pos).getCollisionShape(level,pos);
        if (shape.isEmpty()) return false;
        for (var box : shape.toAabbs())
            if (box.contains(point.x()-pos.getX(),point.y()-pos.getY(),point.z()-pos.getZ())) return true;
        return false;
    }

    // Only emit on a structural threshold. Debris is cosmetic and never becomes a falling block.
    static void collapse(ServerLevel level,Blueprint plan,boolean roof) {
        double x=plan.x()+.5,z=plan.z()+.5;
        int r=plan.kind().radius;
        var stone=new BlockParticleOption(ParticleTypes.BLOCK,Blocks.CRACKED_STONE_BRICKS.defaultBlockState());
        var timber=new BlockParticleOption(ParticleTypes.BLOCK,Blocks.SPRUCE_PLANKS.defaultBlockState());
        for(int i=-1;i<=1;i++) for(int j=-1;j<=1;j++){
            if(roof && i<=0)continue;
            double px=x+(i*plan.forwardZ()+j*plan.forwardX())*r*.8;
            double pz=z+(-i*plan.forwardX()+j*plan.forwardZ())*r*.8;
            double y=roof?67.6:65.7;
            level.sendParticles((i+j)%3==0?timber:stone,px,y,pz,14,.62,.48,.62,.31);
            level.sendParticles(ParticleTypes.POOF,px,y-.5,pz,7,.65,.38,.65,.12);
            level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,px,y-1,pz,2,.48,.12,.48,.024);
        }
        level.playSound(null,x,65,z,SoundEvents.STONE_BREAK,SoundSource.BLOCKS,3,.6f);
    }

    static void hit(ServerLevel level,Match m,BattleDamage ledger,Impact impact) {
        var pos=impact.at();
        double x=pos.x(),y=pos.y(),z=pos.z();
        Round round=impact.shot().round();
        if (round==Round.SMOKE) {
            ledger.obscure(x,y,z,m.time());
            level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,x,y+1,z,70,2,.8,2,.04);
            level.playSound(null,x,y,z,SoundEvents.FIRE_EXTINGUISH,SoundSource.BLOCKS,2,.75f);
            return;
        }
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER,x,y,z,1,0,0,0,0);
        level.sendParticles(ParticleTypes.LARGE_SMOKE,x,y+.55,z,22,.55,.48,.55,.18);
        level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK,Blocks.COARSE_DIRT.defaultBlockState()),
                x,y+.32,z,32,.72,.26,.72,.36);
        level.playSound(null,x,y,z,SoundEvents.GENERIC_EXPLODE.value(),SoundSource.BLOCKS,3,1);
        boolean human=impact.shot().human();
        double radius=round.radius;
        var projected=new HashSet<Long>();
        var area=new AABB(x-radius,y-radius,z-radius,x+radius,y+radius,z+radius);
        for (var target : level.getEntitiesOfClass(LivingEntity.class,area,e -> e.isAlive() && !e.isSpectator())) {
            if (target instanceof ServerPlayer player) {
                if (human || !m.s.team.containsKey(Match.id(player))) continue;
            } else {
                if (!target.getTags().contains(human?Actors.ENEMY:Actors.ALLY)
                        || !target.getPersistentData().contains("lbUnit")) continue;
                projected.add(target.getPersistentData().getLong("lbUnit"));
            }
            double distance=Math.sqrt(target.distanceToSqr(x,y,z));
            if (distance<radius) target.hurt(level.damageSources().explosion(null,null),
                    (float)(round.damage*(1-distance/radius)));
        }
        double dy=Math.abs(y-64);
        if (dy<radius) {
            // Both the radius on the ground and the centre damage shrink on a roof hit.
            m.campaign.shell(x,z,projected,human,round.damage*(1-dy/radius),Math.sqrt(radius*radius-dy*dy));
            for (var cart : m.campaign.convoys()) {
                if (cart.human()==human) continue;
                double dx=cart.x()-x,dz=cart.z()-z;
                if (dx*dx+dz*dz+dy*dy<9) m.campaign.destroyConvoy(cart.id());
            }
        }
        m.s.works.impact(level,m,pos,round.structure);
        SiegeTerrain.strike(level,m,ledger,pos,round);
        m.s.revision++;
    }
}

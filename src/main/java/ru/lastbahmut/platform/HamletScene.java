package ru.lastbahmut.platform;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.Blocks;
import ru.lastbahmut.evacuation.Hamlet;
import ru.lastbahmut.evacuation.Hamlet.Cargo;
import ru.lastbahmut.maps.BattleMap;

/** The cart and displays are disposable. No projected entity ever owns inventory or a patient. */
final class HamletScene {
    private final Hamlet event=new Hamlet();
    private final transient WagonModels wagon=new WagonModels();
    private final transient Map<String,Entity> props=new HashMap<>();
    private transient BattleMap terrain;
    private static boolean available(Match m) {
        return m.active() && m.campaign!=null && "long".equals(m.s.profile);
    }
    private static boolean nearby(Match m,ServerPlayer p) {
        var member=m.s.team.get(Match.id(p));
        return member!=null && member.respawn==0 && member.down==0 && p.isAlive() && !p.isSpectator()
                && !m.s.transport.aboard(p)
                && farmVisible(m,p);
    }

    private static boolean farmVisible(Match m,ServerPlayer p) {
        double x=450.5,z=419.5;
        int feet=m.map.feet(450,419);
        if(p.distanceToSqr(x,feet,z)>144 || !loaded(p.serverLevel(),x,z))return false;
        var hit=p.serverLevel().clip(new net.minecraft.world.level.ClipContext(p.getEyePosition(),
                new net.minecraft.world.phys.Vec3(x,feet+1.25,z),
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE,p));
        return hit.getType()==net.minecraft.world.phys.HitResult.Type.MISS;
    }
    Hamlet.View view(Match m,ServerPlayer p) {
        return available(m) && m.s.team.containsKey(Match.id(p))
                ?event.view(p.serverLevel().dimension().equals(MatchServer.FRONT) && nearby(m,p),m.campaign.hamletSmith()):null;
    }
    boolean takeTools() {return event.takeTools();}
    void validate() {event.validate();}

    String command(ServerLevel level,ServerPlayer player,Match m,String[] args) {
        var member=m.s.team.get(Match.id(player));
        if(!available(m) || args.length!=3 || m.s.paused || m.campaign.paused() || member==null
                || member.down>0 || member.respawn>0 || player.isSpectator() || !player.isAlive()
                || member.needsRestore || player.isUsingItem() || player.serverLevel()!=level || m.s.transport.aboard(player))return "Обоз сейчас недоступен";
        return event.command(Integer.parseInt(args[1]),args[2],nearby(m,player),route(level,m));
    }

    private static HamletRoute route(ServerLevel level,Match m) {
        return new HamletRoute(m.campaign,(x,z)->{
            int escorts=0;
            int feet=m.map.feet(x.intValue(),z.intValue());
            for(var p:level.players()) {
                var member=m.s.team.get(Match.id(p));
                if(member!=null && member.down==0 && member.respawn==0 && p.isAlive() && !p.isSpectator()
                        && !m.s.transport.aboard(p) && p.distanceToSqr(x,feet,z)<400
                        && m.campaign.navigation().visible(p.getX(),p.getEyeY(),p.getZ(),
                            x,feet+1.4,z))escorts++;
            }
            return escorts;
        });
    }

    void tick(ServerLevel level,Match m) {
        if(!available(m) || m.s.paused || m.campaign.paused() || m.campaign.finished())return;
        terrain=m.map;
        event.ground(m.map.feet((int)event.x(), (int)event.z()));
        if(!event.finished()) {
            int prior = event.delivered();
            event.tick(m.time(),route(level,m),m::note);
            int received = event.delivered() & ~prior;
            if (received != 0) m.s.chronicle.evacuation(m.time(), received, 1);
        }
        if((m.time()&1)==0)project(level,level.players(),m.campaign.preparationLeft()>0);
    }

    void project(ServerLevel level,Iterable<ServerPlayer> players,boolean preparing) {
        if (terrain == null) terrain = BattleMap.load("long");
        int farm = terrain.feet(450,419), gate = terrain.feet(496,128);
        double nearest=Double.MAX_VALUE;
        boolean atFarm=false,atGate=false,atDesk=false;
        for(var player:players) {
            nearest=Math.min(nearest,player.distanceToSqr(event.x(),event.y(),event.z()));
            if(player.distanceToSqr(450,farm,419)<=80*80)atFarm=true;
            if(preparing && player.distanceToSqr(496.5,gate,128.5)<=64*64)atGate=true;
            if(preparing && player.distanceToSqr(CommandDesk.TABLE.getCenter())<=48*48)atDesk=true;
        }
        // Keep the carriageway and the clickable surface of the table clear.
        prop(level,"duty",496.5,gate,128.5,atGate && !event.finished(),4,"duty");
        var desk=CommandDesk.TABLE;
        boolean report=atDesk && level.hasChunkAt(desk) && level.getBlockState(desk).is(Blocks.CARTOGRAPHY_TABLE);
        prop(level,"report",desk.getX()+.5,desk.getY()+1.04,desk.getZ()+.5,report,5,"report");
        if(!event.finished() && nearest<=80*80 && loaded(level,event.x(),event.z()))
            wagon.hamlet(level,event,nearest);
        else wagon.clear();
        int waiting=atFarm?event.waiting():0;
        for(var item:Cargo.values()) {
            boolean present=item.in(waiting);
            int i=item.ordinal();
            String key=item.name().toLowerCase(java.util.Locale.ROOT);
            if(i<2) {
                double z=418.5+i*2;
                int feet=terrain.feet(447,(int)z);
                prop(level,item.name()+"-pad",447.5,feet+.08,z,present,0,"");
                prop(level,item.name(),448.36,feet+.39,z,present,1,key);
            } else {
                double z=418.5+(i-2)*2;
                prop(level,item.name(),454.5,terrain.feet(454,(int)z),z,present,i,key);
            }
        }
    }
    private static boolean loaded(ServerLevel level,double x,double z) {
        return level.getChunkSource().getChunkNow((int)x>>4,(int)z>>4)!=null;
    }
    private void prop(ServerLevel level,String key,double x,double y,double z,boolean present,int kind,String label) {
        var old=props.get(key);
        if(!present || !loaded(level,x,z)) {
            if(old!=null)props.remove(key).discard();
            return;
        }
        if(old!=null && old.isAlive())return;
        Entity entity=switch(kind) {
            case 0 -> WagonModels.stretcher(level);
            case 1,4 -> EntityType.VILLAGER.create(level);
            case 2 -> WagonModels.crate(level,Blocks.BARREL);
            case 3 -> WagonModels.crate(level,Blocks.HAY_BLOCK);
            case 5 -> {
                var paper=EntityType.ITEM_DISPLAY.create(level);
                if(paper!=null) {
                    var tag=paper.saveWithoutId(new net.minecraft.nbt.CompoundTag());
                    var stack=new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.PAPER);
                    tag.put("item",stack.save(level.registryAccess()));
                    tag.putString("item_display","fixed");
                    paper.load(tag);
                }
                yield paper;
            }
            default -> throw new IllegalArgumentException(key);
        };
        if(entity==null)return;
        entity.addTag(Actors.ACTOR);
        entity.addTag("lb.hamlet");
        if(kind==4 || kind==5)entity.addTag("lb.hamlet."+key);
        entity.setInvulnerable(true);
        entity.setNoGravity(true);
        entity.noPhysics=true;
        if(entity instanceof Villager mob) {
            mob.setNoAi(true);
            mob.setPersistenceRequired();
            mob.setSilent(true);
            mob.setCanPickUpLoot(false);
            if(kind==1)mob.setPose(Pose.SLEEPING);
            else {
                mob.setYHeadRot(180);
                mob.setYBodyRot(180);
            }
        }
        if(!label.isEmpty()) {
            entity.setCustomName(Component.literal(kind==1?"§a✚ ":"§6")
                    .append(Component.translatable("lastbahmut.04.hamlet."+label)));
            entity.setCustomNameVisible(true);
        }
        entity.moveTo(x,y,z,kind==4?180:0,kind==5?90:0);
        if(level.addFreshEntity(entity))props.put(key,entity);
    }
    void clear() {
        wagon.clear();
        props.values().forEach(Entity::discard);
        props.clear();
    }
}

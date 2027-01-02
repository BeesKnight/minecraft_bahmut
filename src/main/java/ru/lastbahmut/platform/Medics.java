package ru.lastbahmut.platform;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.TeamSignals;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.FieldCare;
import ru.lastbahmut.medical.MedicalStation;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.medical.Triage;
import ru.lastbahmut.transport.PassengerTrip;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/** Player casualties remain in the campaign even when their network connection is absent. */
final class Medics {
    private static final String MARKER = "lb.casualty";
    private static final int CONFIRM_TICKS = 200;
    private static final List<String> HOSPITALS = List.of("hospital", "fieldHospital", "cityHospital");

    static final class Injury {
        FieldCare care;
        double x, y, z;
        int recoveryPercent;
        boolean returnHome;
        long nextCall;
        long npcMedic;
        int npcWork;
        private transient long confirmationUntil;
        private transient Triage.Refusal confirmation;
        transient UUID marker;
        int queuePosition;
        transient boolean waitingForBed;
        boolean waitingForSupplies;

        void request(Triage.Refusal cost,long now) {
            confirmation=cost;
            confirmationUntil=now+CONFIRM_TICKS;
        }

        boolean prompted(Triage.Refusal cost,long now) {
            return now<confirmationUntil && cost.equals(confirmation);
        }

        static boolean carrying(Match.Member patient,Map<String,Match.Member> team) {
            if(patient.down<=0 || patient.down>MedicalStation.EVACUATION_TICKS || patient.injury==null)return false;
            var care=patient.injury.care;
            if(care==null || care.phase()!=FieldCare.Phase.STABLE || care.lead()==null)return false;
            var lead=team.get(care.lead());
            return lead!=null && lead.down==0 && lead.respawn==0;
        }

        void release(String id,PassengerTrip stranded) {
            if(care==null || !care.occupied(id))return;
            if(stranded!=null && id.equals(care.lead())) {
                x=stranded.safeX();
                y=stranded.safeY();
                z=stranded.safeZ();
            }
            care.release(id);
        }

        void anchor(ServerPlayer player) {
            x = player.getX();
            y = player.getY();
            z = player.getZ();
        }

        double distance(ServerPlayer player) {
            return player.distanceToSqr(x, y, z);
        }
    }

    private static Stream<Map.Entry<String, Match.Member>> roster(Match match) {
        return Stream.concat(match.s.team.entrySet().stream(), match.s.departed.entrySet().stream());
    }

    /** After tick(), both a walking litter and an ambulance still have a validated lead.
     * The same patient clock runs through handoffs, joining a wagon and reloading the match. */
    static boolean evacuating(Match match) {
        return roster(match).anyMatch(entry->Injury.carrying(entry.getValue(),match.s.team));
    }

    static boolean awaitingBearer(Match match,String id) {
        return bearerDeadline(match,id)>0;
    }

    /** The transport owns its grace period. A casualty's clock can only shorten it. */
    static int bearerDeadline(Match match,String id) {
        if(!match.s.transport.reserved(UUID.fromString(id)))return 0;
        return roster(match).filter(entry->Injury.carrying(entry.getValue(),match.s.team)
                && id.equals(entry.getValue().injury.care.lead())
                && match.s.transport.reserved(UUID.fromString(entry.getKey())))
                .mapToInt(entry->entry.getValue().down).findFirst().orElse(0);
    }

    private static Injury injury(Match.Member member) {
        if (member.injury == null) member.injury = new Injury();
        return member.injury;
    }

    static void wound(ServerLevel level, ServerPlayer player, Match match, Match.Member member) {
        player.setHealth(1);
        if (member.down > 0 || member.respawn > 0) return;
        player.closeContainer();
        player.stopRiding();
        player.stopUsingItem();
        player.clearFire();
        member.injury = new Injury();
        Injury wound = member.injury;
        wound.anchor(player);
        wound.care = new FieldCare();
        member.down = MedicalStation.DOWN_TICKS;
        match.returns.wounded(match,member);
        player.setGameMode(GameType.SPECTATOR);
        pin(level, player, wound);
        marker(level, member);
        var aid = Component.keybind("key.lastbahmut.aid");
        var alert = Component.translatable("lastbahmut.04.care.ally_wounded",
                member.name, player.getBlockX(), player.getBlockZ(), aid);
        for (ServerPlayer ally : level.players()) {
            if (ally != player && match.s.team.containsKey(Match.id(ally))) ally.sendSystemMessage(alert);
        }
        player.sendSystemMessage(Component.translatable("lastbahmut.04.care.wounded",
                Math.ceilDiv(member.down, 20), aid, Component.keybind("key.lastbahmut.hq")));
        match.setDirty();
    }

    private static boolean reachable(ServerLevel level, ServerPlayer player, Injury wound) {
        if (player == null || !player.isAlive() || player.isSpectator() || player.level() != level
                || wound.distance(player) > 16 || !Participants.enrolled(player)) return false;
        Vec3 end = new Vec3(wound.x, wound.y + .75, wound.z);
        return level.clip(new ClipContext(player.getEyePosition(), end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS;
    }

    private static boolean medic(Match.Member me) {
        return !me.basicKit && me.kit.equals("medic");
    }

    private static boolean aimed(ServerPlayer player,double x,double y,double z) {
        var eye=player.getEyePosition();
        var direction=player.getLookAngle();
        return Triage.aimed(x-eye.x,y+.75-eye.y,z-eye.z,direction.x,direction.y,direction.z);
    }

    static BattleMap.Point personalHelp(ServerLevel level,ServerPlayer player,Match match) {
        if(match.campaign==null || !match.active() || match.s.paused || match.s.stalled
                || player.level()!=level || !player.isAlive() || !Participants.enrolled(player)
                || match.s.transport.aboard(player))return null;
        var member=match.s.team.get(Match.id(player));
        if(member==null || member.needsRestore || member.respawn>0)return null;
        if(member.down>0) {
            var injury=member.injury;
            if(injury==null || injury.care==null || injury.care.phase()==FieldCare.Phase.IN_BED)return null;
            return new BattleMap.Point((int)Math.floor(injury.x),(int)Math.floor(injury.y),(int)Math.floor(injury.z));
        }
        return player.isSpectator()?null:new BattleMap.Point(player.getBlockX(),player.getBlockY(),player.getBlockZ());
    }

    /** Recheck the actual contact point and sightline before publishing a soldier's position. */
    static TeamSignals.Target localHelp(ServerLevel level,ServerPlayer player,Match match,long targetId) {
        if(targetId<=0 || personalHelp(level,player,match)==null || player.isSpectator()
                || match.s.team.get(Match.id(player)).down>0)return null;
        var rescue=match.campaign.rescue();
        var patient=rescue.helpPatient(targetId,match.time());
        if(patient==null || !npcReachable(level,player,patient.x(),patient.y(),patient.z()))return null;
        return new TeamSignals.Target(TeamSignals.Kind.HELP,targetId,rescue.helpAddress(targetId,match.time()));
    }

    private static List<Triage.Target> nearby(ServerLevel level,ServerPlayer player,Match match) {
        var targets=new java.util.ArrayList<Triage.Target>();
        if(match.campaign!=null) {
            var rescue=match.campaign.rescue();
            var active=rescue.dressings();
            for(var npc:rescue.patients()) {
                if(npc.phase()!=Rescue.Phase.BLEEDING || !npcReachable(level,player,npc.x(),npc.y(),npc.z()))continue;
                targets.add(new Triage.Target("n"+npc.id(),"№"+npc.id(),(int)(npc.deadline()-match.time()),
                        player.distanceToSqr(npc.x(),npc.y(),npc.z()),aimed(player,npc.x(),npc.y(),npc.z()),true,
                        active.stream().anyMatch(a->a.id()==npc.id()),false,false));
            }
        }
        roster(match).forEach(entry->{
            var member=entry.getValue();
            var w=member.injury;
            if(entry.getKey().equals(Match.id(player)) || member.down<=0 || w==null || w.care==null
                    || w.care.phase()==FieldCare.Phase.IN_BED || !reachable(level,player,w))return;
            boolean inTransit=w.care.lead()!=null && match.s.transport.reserved(UUID.fromString(w.care.lead()));
            targets.add(new Triage.Target("p"+entry.getKey(),member.name,member.down,w.distance(player),
                    aimed(player,w.x,w.y,w.z),w.care.phase()==FieldCare.Phase.BLEEDING,
                    w.care.helper()!=null || w.care.partner()!=null || inTransit,!member.fieldRevived,w.care.lead()!=null));
        });
        return targets;
    }

    private static FieldCare assignment(Match match, String id) {
        return roster(match).map(Map.Entry::getValue).filter(member -> member.down > 0)
                .map(member -> injury(member).care).filter(care -> care != null && care.occupied(id))
                .findFirst().orElse(null);
    }

    static boolean busy(Match match,String id) {
        return assignment(match,id)!=null || match.campaign!=null && match.campaign.rescue().busy(id);
    }

    private static Triage.Refusal refusal(Match match,Injury wound) {
        var c=match.campaign;
        return new Triage.Refusal(c==null?15:c.respawnSeconds(),c!=null,c!=null && c.reserve()==0,wound.care.phase());
    }

    static Triage.Prompt prompt(ServerLevel level,ServerPlayer player,Match match) {
        String id=Match.id(player);
        var me=match.s.team.get(id);
        if(me==null || !match.active() || level!=player.level())return Triage.Prompt.NONE;
        if(me.down>0 || me.respawn>0) {
            var wound=me.injury;
            boolean empty=me.respawn>0 && match.campaign!=null && match.campaign.reserve()==0;
            var headline=headline(match,me,empty);
            if(match.s.paused || wound==null || me.down>0 && (wound.care==null || wound.care.phase()==FieldCare.Phase.IN_BED))
                return new Triage.Prompt("","","","","","",null,me.down,me.respawn,headline.key,headline.args,empty);
            boolean call=wound.nextCall<=match.time() && (me.down>0 || empty);
            var cost=me.down>0?refusal(match,wound):null;
            boolean confirm=cost!=null && wound.prompted(cost,match.time());
            String aidHint=call?empty?"Запросить смену у штаба":"Позвать на помощь":
                    me.down>0 && wound.nextCall>match.time()?"Запрос передан · "+Board.time(wound.nextCall-match.time()):"";
            return new Triage.Prompt(call?"aid request":"",aidHint,
                    match.campaign==null?"":wound.returnHome?"carry front":"carry home",
                    match.campaign==null?"":wound.returnHome?"Вернуться у безопасного знамени":"Вернуться в крепости",
                    cost==null?"":confirm?"giveup confirm":"giveup",cost==null?"":cost.price(),
                    cost,me.down,me.respawn,headline.key,headline.args,empty);
        }
        if(match.s.paused || player.isSpectator() || match.s.transport.aboard(player))return Triage.Prompt.NONE;
        var current=assignment(match,id);
        if(current!=null) {
            if(id.equals(current.helper()))return Triage.Prompt.NONE;
            var target=roster(match).filter(e->e.getValue().injury!=null && e.getValue().injury.care==current)
                    .findFirst().orElseThrow();
            return new Triage.Prompt("","","carry drop p"+target.getKey(),"Отпустить · "+target.getValue().name,"","");
        }
        if(match.campaign!=null && match.campaign.rescue().busy(id))return Triage.Prompt.NONE;
        return Triage.suggest(nearby(level,player,match),medic(me),
                slot(player,Items.PAPER)>=0,slot(player,Items.HONEY_BOTTLE)>=0);
    }

    private static Match.Member patient(Match match,String token) {
        String key=token.substring(1);
        return match.s.team.getOrDefault(key,match.s.departed.get(key));
    }

    static String help(ServerLevel level, ServerPlayer player, Match match, Match.Member me,String[] args) {
        var offer=prompt(level,player,match);
        if(!Triage.matches(args,offer.aidCommand())) {
            if(args.length>1)return "Цель или действие изменились. Проверьте подсказку.";
            return offer.aidHint().isEmpty()?"Нужен раненый в четырёх блоках без преград.":offer.aidHint();
        }
        if(offer.aidCommand().equals("aid request")) {
            me.injury.nextCall=match.time()+200;
            String request=me.down>0?me.name+" просит помощи у "+(int)me.injury.x+" / "+(int)me.injury.z:
                    me.name+" ждёт пополнения. Освободите бойца из смены или отряда.";
            for(var ally:level.players())if(ally!=player && match.s.team.containsKey(Match.id(ally)))message(ally,request);
            match.note(request);
            if(me.down>0)player.sendSystemMessage(Component.translatable("lastbahmut.04.care.requested"));
            return "Запрос передан в штаб.";
        }
        String id=Match.id(player), token=offer.aidCommand().split(" ")[2];
        boolean skilled=medic(me);
        if(token.startsWith("n")) {
            long npc=Long.parseLong(token.substring(1));
            if(!match.campaign.rescue().aid(npc,id,skilled,match.time()))return "Бойцу уже помогают.";
            return "Перевязка №"+npc+" • "+(skilled?3:5)+" с. Оставайтесь рядом.";
        }
        var patient=patient(match,token);
        var care=patient.injury.care;
        if(!care.begin(id,skilled,patient.fieldRevived))return "Помощь недоступна.";
        var recipient=online(level,match,token.substring(1));
        if(recipient!=null)recipient.sendSystemMessage(Component.translatable("lastbahmut.04.care.responding",me.name));
        return (care.phase()==FieldCare.Phase.STABLE?"Полевой подъём":"Перевязка")+" • "+patient.name+" • "
                +care.work()/20+" с. Оставайтесь рядом.";
    }

    static String carry(ServerLevel level, ServerPlayer player, Match match, Match.Member me,String[] args) {
        var offer=prompt(level,player,match);
        if(!Triage.matches(args,offer.carryCommand()))return args.length>1?
                "Цель или действие изменились. Проверьте подсказку.":"Нет свободных носилок рядом.";
        if(me.down>0 || me.respawn>0) {
            if(args.length!=2)return "Выберите место пополнения.";
            me.injury.returnHome=offer.carryCommand().equals("carry home");
            return me.injury.returnHome?"Пополнение в крепости.":"Пополнение у безопасного знамени или в тылу.";
        }
        String id=Match.id(player);
        var patient=patient(match,offer.carryCommand().split(" ")[2]);
        var care=patient.injury.care;
        if(care.occupied(id)) {
            care.release(id);
            return "Перенос прекращён. Время раненого продолжает идти.";
        }
        if(!care.carry(id))return "Носилки заняты или идёт лечение.";
        var ward=match.map.point("hospital");
        return patient.name+(care.partner()==null?" • Тащите в одиночку":" • Взяли носилки вдвоём")
                +". Госпиталь "+ward.x()+", "+ward.z()+". /lb carry — отпустить.";
    }

    static ru.lastbahmut.core.Requests.Receipt confirmationReceipt(ServerLevel level, ServerPlayer player,
                                                                  Match match, Match.Member me) {
        var offer = prompt(level, player, match);
        if (offer.giveUpCommand().isEmpty())
            return new ru.lastbahmut.core.Requests.Receipt(ru.lastbahmut.core.Requests.Status.REPLY,
                    "Отказ доступен только раненому до госпитализации.");
        me.injury.request(offer.refusal(), match.time());
        var result = "На подтверждение есть "+(CONFIRM_TICKS/20)+" с. Без него продолжаем ждать помощь.";
        return new ru.lastbahmut.core.Requests.Receipt(ru.lastbahmut.core.Requests.Status.REPLY, result,
                "lastbahmut.04.care.confirmation", "", List.of(Integer.toString(CONFIRM_TICKS / 20)));
    }

    static String giveUp(ServerLevel level, ServerPlayer player, Match match, Match.Member me,String[] args) {
        if (args.length == 1) return confirmationReceipt(level, player, match, me).reply();
        var offer=prompt(level,player,match);
        if(offer.giveUpCommand().isEmpty())return "Отказ доступен только раненому до госпитализации.";
        if(args.length==2 && args[1].equals("cancel")) {
            me.injury.confirmation=null;
            return "Отказ отменён. Ждём помощь.";
        }
        if(!Triage.matches(args,offer.giveUpCommand()))return "Запросите отказ заново. "+offer.giveUpCost();
        expire(level,match,me,me.injury.care.lead());
        return "Вы отказались от эвакуации. Ожидайте пополнения.";
    }

    private static int slot(ServerPlayer player, Item item) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++)
            if (player.getInventory().getItem(i).is(item)) return i;
        return -1;
    }

    private static ServerPlayer online(ServerLevel level, Match match, String id) {
        if (id == null || !match.s.team.containsKey(id)) return null;
        var player = level.getPlayerByUUID(UUID.fromString(id));
        return player instanceof ServerPlayer ally && Participants.enrolled(ally) ? ally : null;
    }

    /** A casualty stays on the roster when its player goes offline. Only release the
     * departing player's work on others, including a dressing that has not been charged yet. */
    static void disconnect(Match match,String id,PassengerTrip stranded) {
        var member=match.s.team.get(id);
        if(member!=null && member.injury!=null)member.injury.confirmation=null;
        roster(match).map(e->e.getValue().injury).filter(w->w!=null).forEach(w->w.release(id,stranded));
        if(match.campaign!=null) {
            var rescue=match.campaign.rescue();
            for(var action:rescue.dressings())if(id.equals(action.player()))
                rescue.continueAid(action,false,match.time());
        }
    }

    /** While a stretcher is on board, passing a hospital does not buy a bed. */
    private static boolean transport(ServerLevel level, Match match, Injury wound) {
        FieldCare care = wound.care;
        if (care.lead() == null) return false;
        var lead = online(level, match, care.lead());
        if (lead==null) {
            if(awaitingBearer(match,care.lead()))return true;
            match.s.transport.cancelOnResume(match,care.lead());
            return false;
        }
        if(match.s.transport.aboard(lead)) {
            // A reconnected bearer may still be waiting for the saved seat to be projected.
            if(TransportService.mounted(lead))wound.anchor(lead);
            return true;
        }
        if (!reachable(level, lead, wound)) {
            care.release(care.lead());
            lead.sendSystemMessage(Component.translatable("lastbahmut.04.care.bearer_lost"));
            return false;
        }
        wound.anchor(lead);
        if (care.partner() != null && !reachable(level, online(level, match, care.partner()), wound)) {
            care.release(care.partner());
            lead.sendSystemMessage(Component.translatable("lastbahmut.04.care.partner_lost"));
        }
        if (care.partner() == null && level.getGameTime() % 5 == 0) {
            lead.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 8, 2, false, false, false));
            lead.setSprinting(false);
        }
        return false;
    }

    record Ambulance(String patient,String name,int remaining,List<Ward> wards) {}
    record Ward(String id,String title,int x,int z,int free,String blocked) {}

    /** A single bearer can take the stretcher on a dedicated ride. No bed is reserved or paid en route. */
    static Ambulance ambulance(Match match,ServerPlayer bearer) {
        if(match.campaign==null)return null;
        String id=Match.id(bearer);
        var target=roster(match).filter(e->{
            var patient=e.getValue();
            return patient.down>0 && patient.injury!=null && patient.injury.care!=null
                    && patient.injury.care.phase()==FieldCare.Phase.STABLE
                    && id.equals(patient.injury.care.lead()) && patient.injury.care.partner()==null
                    && reachable(bearer.serverLevel(),bearer,patient.injury);
        }).findFirst().orElse(null);
        if(target==null)return null;
        var beds=new HashSet<String>();
        roster(match).map(e->e.getValue().injury).filter(w->w!=null && w.care!=null && w.care.bed()!=null)
                .forEach(w->beds.add(w.care.bed()));
        var c=match.campaign;
        var supplies=c.logistics();
        c.rescue().reserveBeds(beds,match.time());
        var result=new java.util.ArrayList<Ward>();
        var field=c.rescue().field();
        if(field!=null) {
            int free=2-(int)beds.stream().filter(b->b.startsWith("field/")).count();
            String reason=!c.rescue().fieldOpen(supplies)?"Нет снабжения":free==0?"Все койки заняты":
                    supplies.available(field.store()).getOrDefault(ru.lastbahmut.economy.Depot.Item.BANDAGE,0)<1?
                            "Нет бинта":"";
            result.add(new Ward("field","Лазарет",field.x(),field.z()-5,free,reason));
        }
        for(String key:HOSPITALS) {
            var at=match.map.points().get(key);
            if(at==null || !friendly(match,key,at))continue;
            int free=6-(int)beds.stream().filter(b->b.startsWith(key+"/")).count();
            String reason=free==0?"Все койки заняты":Rescue.stocked(at,supplies)?"":"Нет припасов";
            String title=switch(key) {
                case "fieldHospital" -> "Полевой госпиталь";
                case "cityHospital" -> "Городской госпиталь";
                default -> "Госпиталь";
            };
            result.add(new Ward(key,title,at.x(),at.z()-10,free,reason));
        }
        var member=target.getValue();
        return new Ambulance(target.getKey(),member.name,member.down,result);
    }

    /** A boarding or dismount can move the bearer further than the on-foot reach in one tick. */
    static void anchorStretcher(Match match,ServerPlayer bearer) {
        String id=Match.id(bearer);
        roster(match).map(e->e.getValue().injury).filter(w->w!=null && w.care!=null && id.equals(w.care.lead()))
                .forEach(w->w.anchor(bearer));
    }

    private static boolean friendly(Match match,String id,BattleMap.Point site) {
        if (match.campaign == null) return true;
        return match.campaign.friendlyAt(site.x(),site.z()) && match.campaign.ready(id);
    }

    private static String hospitalAt(Match match, double x, double y, double z) {
        if(match.campaign!=null){
            var rescue=match.campaign.rescue();
            var f=rescue.field();
            if(f!=null && Math.hypot(f.x()+.5-x,f.z()+.5-z)<=4
                    && Math.abs(y-f.y())<1.5
                    && rescue.fieldOpen(match.campaign.logistics()))return "field";
        }
        for (String id : HOSPITALS) {
            var site = match.map.points().get(id);
            if (site != null && Math.abs(site.x() + .5 - x) <= 7 && Math.abs(site.z() + .5 - z) <= 7
                    && Math.abs(site.y() - y) < 1.5 && friendly(match,id,site)) return id;
        }
        return null;
    }

    private static boolean admit(ServerLevel level, Match match, Match.Member patient, ServerPlayer player,
                                 Set<String> occupied) {
        var wound = patient.injury;
        int previousPosition=wound.queuePosition;
        wound.queuePosition=0;
        wound.waitingForBed=false;
        boolean alreadyWaiting=wound.waitingForSupplies;
        wound.waitingForSupplies=false;
        if (!wound.care.canAdmit()) return false;
        String id = hospitalAt(match, wound.x, wound.y, wound.z);
        if (id == null) return false;
        boolean field=id.equals("field");
        var site = field?match.campaign.rescue().field().site():match.map.point(id);
        int earlier=0;
        if(match.campaign!=null && (field || id.equals("hospital")))
            earlier=match.campaign.rescue().waitingBefore(field,match.time()+patient.down);
        int capacity=field?2:6;
        int free=capacity;
        for(int i=0;i<capacity;i++)if(occupied.contains(id+"/"+i))free--;
        for (int index = 0; index < capacity && free>earlier; index++) {
            String bed = id + "/" + index;
            if (occupied.contains(bed)) continue;
            String lead=wound.care.lead(),partner=wound.care.partner();
            var supply=wound.care.admit(bed,occupied,()->{
                if(match.campaign==null)return match.mill!=null?Rescue.Supply.DRILL:Rescue.Supply.MISSING;
                var stores=match.campaign.logistics();
                return field?match.campaign.rescue().payField(stores):Rescue.payForBed(site,stores);
            });
            if(supply==Rescue.Supply.MISSING){
                wound.waitingForSupplies=true;
                if(!alreadyWaiting){
                    String reason=field?"Лазарету нужен бинт на складе №"+match.campaign.rescue().field().store():Rescue.SHORTAGE;
                    match.note(patient.name+" • "+reason);
                    message(player,reason);
                    message(online(level,match,lead),reason);
                    message(online(level,match,partner),reason);
                }
                return false;
            }
            String cost=supply==Rescue.Supply.DRILL?"":" • "+supply.label;
            if(match.campaign!=null)match.s.chronicle.admitted(lead,partner);
            wound.x = site.x() + .5 + (field ? (index==0?-2:2) : index < 3 ? -5.5 : 5.5);
            wound.y = site.y() + .6;
            wound.z = site.z() + .5 + (field?0:(index % 3 - 1) * 4);
            patient.down = MedicalStation.TREATMENT_TICKS;
            match.note(patient.name + (field?" в лазарете":" в госпитале")+cost);
            message(player, "Койка занята. Лечение займёт минуту"+cost);
            return true;
        }
        wound.queuePosition=queuePosition(match,patient,id)+earlier;
        wound.waitingForBed=true;
        if(player!=null && previousPosition!=wound.queuePosition)
            player.sendSystemMessage(Component.translatable("lastbahmut.04.care.queue",wound.queuePosition));
        return false;
    }

    private static int queuePosition(Match match,Match.Member patient,String ward) {
        var waiting=roster(match).filter(entry->{
            var other=entry.getValue();
            var injury=other.injury;
            return other.down>0 && injury!=null && injury.care!=null && injury.care.canAdmit()
                    && (injury.care.lead()==null || !match.s.transport.reserved(UUID.fromString(injury.care.lead())))
                    && ward.equals(hospitalAt(match,injury.x,injury.y,injury.z));
        }).sorted(Comparator.<Map.Entry<String,Match.Member>>comparingInt(e->e.getValue().down)
                .thenComparing(Map.Entry::getKey)).map(Map.Entry::getValue).toList();
        return waiting.indexOf(patient)+1;
    }

    private static boolean npcReachable(ServerLevel level, ServerPlayer player, double x,double y,double z) {
        var target = new Injury();
        target.x = x;
        target.y = y;
        target.z = z;
        return reachable(level,player,target);
    }

    private static void npcCare(ServerLevel level, Match match, Set<String> beds) {
        var rescue = match.campaign.rescue();
        rescue.beginPlayerCare();
        long next = match.time()+1;
        rescue.reserveBeds(beds,next);
        for (var action : rescue.dressings()) {
            var player = online(level,match,action.player());
            int bandage = npcReachable(level,player,action.x(),action.y(),action.z()) ? slot(player,Items.PAPER) : -1;
            if (rescue.continueAid(action,bandage >= 0,next)) {
                player.getInventory().removeItem(bandage,1);
                player.inventoryMenu.broadcastChanges();
                message(player,"№" + action.id() + " перевязан. Вызовите обоз через /lb rescue " + action.id());
            } else if (bandage < 0) message(player,"Перевязка прервана.");
        }
    }

    private static boolean respond(Match match,Match.Member member,ServerPlayer player) {
        var injury=member.injury;
        if(match.campaign==null || player==null || injury.care.phase()!=FieldCare.Phase.BLEEDING
                || injury.care.helper()!=null || injury.npcMedic==0 && injury.nextCall<=match.time()) {
            injury.npcMedic=0;
            injury.npcWork=0;
            return false;
        }
        var rescue=match.campaign.rescue();
        long now=match.time();
        long id=rescue.medicForPlayer(injury.npcMedic,injury.x,injury.y,injury.z,now,now+member.down);
        if(id==0) {
            if(injury.npcMedic!=0)player.sendSystemMessage(Component.translatable("lastbahmut.04.care.interrupted"));
            injury.npcMedic=0;
            injury.npcWork=0;
            return false;
        }
        if(injury.npcMedic==0) {
            injury.npcMedic=id;
            player.sendSystemMessage(Component.translatable("lastbahmut.04.care.responding",match.campaign.serviceRecord(id).name()));
        }
        if(!match.actors.canTreat(id,player)) {
            injury.npcWork=0;
            return false;
        }
        if(++injury.npcWork<60)return false;
        injury.npcWork=0;
        injury.npcMedic=0;
        if(rescue.completePlayerCare(id)) {
            member.down=injury.care.stabilizeByMedic();
            message(player,"Стабилизация завершена. До эвакуации восемь минут.");
            return true;
        }
        return false;
    }

    static void tick(ServerLevel level, Match match, List<ServerPlayer> players) {
        var patients = roster(match).filter(entry -> entry.getValue().down > 0)
                .sorted(Comparator.<Map.Entry<String, Match.Member>>comparingInt(e -> e.getValue().down)
                        .thenComparing(Map.Entry::getKey)).toList();
        var beds = new HashSet<String>();
        for (var entry : patients) {
            var care = injury(entry.getValue()).care;
            // A bed due for discharge is available for a last-tick admission in the same frame.
            if (care != null && care.bed() != null && entry.getValue().down > 1) beds.add(care.bed());
        }
        if (match.campaign != null) npcCare(level,match,beds);
        if (match.mill != null && !patients.isEmpty()) {
            for (var scripted : match.mill.patients()) {
                if (scripted.state() != MedicalStation.State.ACTIVE && scripted.state() != MedicalStation.State.DEAD) {
                    int bed = (scripted.id().charAt(0) == 'A' ? 0 : 3) + scripted.id().charAt(1) - '0';
                    beds.add("hospital/" + bed);
                }
            }
        }
        for (var entry : roster(match).toList()) {
            Match.Member member = entry.getValue();
            if (member.down > 0) continue;
            ServerPlayer player = online(level, match, entry.getKey());
            if (member.respawn > 0) {
                if (player != null) pin(level, player, injury(member));
                if (member.respawn > 1) member.respawn--;
                else if (player != null && (match.campaign == null || match.campaign.respawn())) {
                    var point=SoloFront.post(level,match,player,injury(member));
                    match.returns.arrived(match,member,point);
                    member.injury = new Injury();
                    Participants.spawn(level,player,point,member);
                    if (match.campaign!=null) Classes.reissue(player,match,member);
                } else if (player != null) member.respawn = 20;
            } else if (player != null && member.injury != null && member.injury.recoveryPercent > 0) {
                recover(level, player, member);
            }
        }
        for (var p : players) {
            var member = match.s.team.get(Match.id(p));
            if (member != null && member.down == 0 && member.respawn == 0 && member.fieldRevived
                    && hospitalAt(match, p.getX(), p.getY(), p.getZ()) != null) {
                member.fieldRevived = false;
                message(p, "Госпиталь посещён. Снова доступен полевой подъём.");
            }
        }
        for (var entry : patients)
            advance(level, match, entry.getValue(), online(level, match, entry.getKey()), beds);
        if (match.campaign != null) match.campaign.rescue().playerBeds(beds);
    }

    private static void advance(ServerLevel level, Match match, Match.Member member,
                                ServerPlayer player, Set<String> beds) {
        Injury wound = injury(member);
        if (wound.care == null) {
            // Previous save versions recorded the bleed-out timer without a physical anchor.
            wound.care = new FieldCare();
            if (player != null && player.level() == level) wound.anchor(player);
            else {
                var spawn = match.map.spawn(true);
                wound.x = spawn.x() + .5;
                wound.y = spawn.y();
                wound.z = spawn.z() + .5;
            }
        }
        var care = wound.care;
        boolean inTransit=transport(level, match, wound);
        if(inTransit) {
            wound.queuePosition=0;
            wound.waitingForBed=false;
            wound.waitingForSupplies=false;
        }
        if(respond(match,member,player)) {
            marker(level,member);
            if(player!=null)pin(level,player,wound);
            return;
        }
        if(player!=null && !member.fieldRevived && care.helper()==null && care.phase()==FieldCare.Phase.BLEEDING
                && SoloFront.aid(match,player,wound)) {
            member.down=0;
            finish(level,player,member,40);
            return;
        }
        var helper = online(level, match, care.helper());
        boolean revive = care.phase() == FieldCare.Phase.STABLE;
        boolean ready = reachable(level, helper, wound) && (!revive || medic(match.s.team.get(care.helper())));
        int item = ready ? slot(helper, revive ? Items.HONEY_BOTTLE : Items.PAPER) : -1;
        if(care.interruptRevive(member.down,item>=0))message(helper,"Подъём прерван. Мёд сохранён.");
        if (inTransit || !admit(level,match,member,player,beds)) {
            String bearer=care.lead();
            var progress = care.tick(member.down, item >= 0);
            member.down = progress.remaining();
            switch (progress.event()) {
                case INTERRUPTED -> {
                    if(helper!=null)helper.sendSystemMessage(Component.translatable("lastbahmut.04.care.interrupted"));
                    if(player!=null)player.sendSystemMessage(Component.translatable("lastbahmut.04.care.interrupted"));
                }
                case BANDAGED, REVIVED -> {
                    helper.getInventory().removeItem(item, 1);
                    helper.inventoryMenu.broadcastChanges();
                    if (revive) {
                        match.s.chronicle.revived(match.time(),Match.id(helper),member.name);
                        message(helper, member.name + " снова в строю.");
                        finish(level, player, member, 40);
                        return;
                    }
                    match.s.chronicle.dressed(Match.id(helper));
                    message(player, "Стабилизация завершена. До эвакуации восемь минут.");
                    var choices=Component.literal(member.name+" стабилизирован. ")
                            .append(Component.keybind("key.lastbahmut.carry")).append(" — перенести.");
                    if(match.s.team.get(Match.id(helper)).role().equals("medic") && !member.fieldRevived)
                        choices.append(" ").append(Component.keybind("key.lastbahmut.aid")).append(" — поднять за 1 мёд.");
                    helper.sendSystemMessage(choices);
                }
                case DISCHARGED -> {
                    finish(level, player, member, 100);
                    return;
                }
                case DIED -> {
                    expire(level,match,member,bearer);
                    return;
                }
                case NONE -> {
                    if (care.helper() != null && care.work() % 10 == 0) {
                        helper.displayClientMessage(Component.literal("✚ " + member.name + " • "
                                + Math.ceilDiv(care.work(), 20) + " с"), true);
                    }
                }
            }
        }
        marker(level, member);
        if (player != null) {
            pin(level, player, wound);
        }
    }

    private static void finish(ServerLevel level, ServerPlayer player, Match.Member member, int percent) {
        Injury wound = member.injury;
        discard(level, wound);
        wound.care = null;
        wound.recoveryPercent = percent;
        member.fieldRevived = percent != 100;
        if (player != null) recover(level, player, member);
    }

    private static void recover(ServerLevel level, ServerPlayer player, Match.Member member) {
        Injury wound = member.injury;
        pin(level, player, wound);
        player.setGameMode(GameType.ADVENTURE);
        player.setHealth(player.getMaxHealth() * wound.recoveryPercent / 100f);
        message(player, wound.recoveryPercent == 100 ? "Лечение завершено." : "Вас подняли. Здоровье восстановлено до 40%.");
        member.injury = new Injury();
    }

    private static void expire(ServerLevel level,Match match,Match.Member member,String bearer) {
        if(bearer!=null && match.s.transport.reserved(UUID.fromString(bearer))) {
            var lead=online(level,match,bearer);
            if(lead==null)match.s.transport.cancelOnResume(match,bearer);
            else match.s.transport.release(level,lead,match);
        }
        discard(level, member.injury);
        member.down = 0;
        member.injury.care = null;
        member.injury.nextCall=0;
        member.falls++;
        member.respawn = 20 * (match.campaign == null ? 15 : match.campaign.respawnSeconds());
        match.note(member.name + " погиб от ран.");
    }

    /** Spectator mode excludes the casualty from combat and objectives. Never let it become a free camera. */
    private static void pin(ServerLevel level, ServerPlayer player, Injury wound) {
        if (!player.isSpectator()) player.setGameMode(GameType.SPECTATOR);
        if (player.getCamera() != player) player.setCamera(player);
        if (player.isPassenger()) player.stopRiding();
        player.setDeltaMovement(Vec3.ZERO);
        if (player.level() != level || wound.distance(player) > .01)
            player.teleportTo(level, wound.x, wound.y, wound.z, player.getYRot(), player.getXRot());
    }

    static void hold(ServerLevel level, Match match) {
        for (var entry : match.s.team.entrySet()) {
            var member = entry.getValue();
            if (member.down <= 0 && member.respawn <= 0) continue;
            var player = online(level, match, entry.getKey());
            if (player != null && member.injury != null) pin(level, player, member.injury);
        }
    }

    private record Headline(String key,List<String> args) {
        static Headline of(String state,String... args) {
            return new Headline("lastbahmut.04.care.headline."+state,List.of(args));
        }
    }

    private static Headline headline(Match match,Match.Member member,boolean empty) {
        var wound=member.injury;
        if(member.respawn>0) {
            if(empty)return Headline.of("reserve_empty");
            if(match.campaign==null)return Headline.of("respawn");
            return Headline.of(wound!=null && wound.returnHome?"respawn_home":"respawn_post");
        }
        if(wound==null || wound.care==null)return Headline.of("bleeding");
        var care=wound.care;
        if(care.phase()==FieldCare.Phase.IN_BED)return Headline.of("treatment");
        if(care.phase()==FieldCare.Phase.STABLE && wound.waitingForSupplies)return Headline.of("supplies");
        if(care.phase()==FieldCare.Phase.STABLE && wound.queuePosition>0)
            return Headline.of("queue",Integer.toString(wound.queuePosition));
        if(wound.npcMedic!=0 && match.campaign!=null) {
            var medic=match.campaign.serviceRecord(wound.npcMedic);
            if(medic!=null)return wound.npcWork==0?Headline.of("approaching",medic.name()):
                    Headline.of("dressing",medic.name(),Integer.toString(Math.ceilDiv(60-wound.npcWork,20)));
        }
        String person=care.helper()!=null?care.helper():care.lead();
        var helper=person==null?null:match.s.team.get(person);
        if(helper==null)return Headline.of(care.phase()==FieldCare.Phase.BLEEDING?"bleeding":"evacuation");
        if(care.work()>0)return Headline.of(care.phase()==FieldCare.Phase.BLEEDING?"dressing":"reviving",
                helper.name,Integer.toString(Math.ceilDiv(care.work(),20)));
        int eta=match.s.transport.rideSeconds(person,match.time());
        if(eta==0)return Headline.of("unloading",helper.name);
        if(eta>0)return Headline.of("ride",helper.name,Integer.toString(eta));
        if(match.s.transport.reserved(UUID.fromString(person)))return Headline.of("calculating",helper.name);
        var partner=care.partner()==null?null:match.s.team.get(care.partner());
        return partner==null?Headline.of("carrying",helper.name):Headline.of("pair",helper.name,partner.name);
    }

    static String status(Match match,Match.Member member) {
        var wound=member.injury;
        if(member.respawn>0) {
            if(match.campaign!=null && match.campaign.reserve()==0)return "Пополнение · нет резерва · нужна смена";
            return "Пополнение · "+Board.time(member.respawn)+(match.campaign==null?"":wound!=null && wound.returnHome?
                    " · крепость":" · ближайший безопасный пост");
        }
        if(wound==null || wound.care==null)return "Ранение · "+Board.time(member.down);
        var care=wound.care;
        String person=care.helper()!=null?care.helper():care.lead();
        var helper=person==null?null:match.s.team.get(person);
        String label="Ранение · "+status(member);
        if(wound.npcMedic!=0 && match.campaign!=null) {
            var medic=match.campaign.serviceRecord(wound.npcMedic);
            if(medic!=null)return label+" · "+medic.name()+(wound.npcWork==0?" · идёт к вам":
                    " · "+Math.ceilDiv(60-wound.npcWork,20)+" с");
        }
        if(helper==null)return label;
        if(care.work()>0)return label+" · "+helper.name+" · "+Math.ceilDiv(care.work(),20)+" с";
        int eta=match.s.transport.rideSeconds(person,match.time());
        if(eta>=0)return label+" · "+helper.name+(eta==0?" · высадка":" · до остановки ≈ "+eta+" с");
        if(match.s.transport.reserved(UUID.fromString(person)))return label+" · "+helper.name+" · расчёт пути";
        var partner=care.partner()==null?null:match.s.team.get(care.partner());
        return label+(partner==null?" · несёт "+helper.name:" · несут "+helper.name+" и "+partner.name);
    }

    private static String status(Match.Member member) {
        var care = member.injury.care;
        String stage = switch (care.phase()) {
            case BLEEDING -> "§cДо перевязки";
            case STABLE -> member.injury.waitingForSupplies ? "§cГоспиталь без припасов" :
                    member.injury.queuePosition>0 ? "§eОчередь на койку №"+member.injury.queuePosition :
                    care.lead() == null ? "§eДо эвакуации" : "§eВ пути";
            case IN_BED -> "§aЛечение";
            default -> "";
        };
        return stage + " " + Board.time(member.down);
    }

    static void marks(Match match, List<Board.Mark> marks) {
        roster(match).map(Map.Entry::getValue).filter(member -> member.down > 0
                && member.injury != null && member.injury.care != null).forEach(member ->
                marks.add(new Board.Mark((int) member.injury.x, (int) member.injury.z,
                        "✚ " + member.name + " " + Board.time(member.down), 0xffff776e)));
    }

    private static void marker(ServerLevel level, Match.Member member) {
        Injury wound = member.injury;
        if (!level.isPositionEntityTicking(BlockPos.containing(wound.x, wound.y, wound.z))) return;
        Entity entity = wound.marker == null ? null : level.getEntity(wound.marker);
        if (entity == null || !entity.isAlive()) {
            var stand = EntityType.ARMOR_STAND.create(level);
            if (stand == null) return;
            CompoundTag tag = stand.saveWithoutId(new CompoundTag());
            tag.putBoolean("Marker", true);
            tag.putBoolean("Invisible", true);
            stand.load(tag);
            stand.addTag(Actors.ACTOR);
            stand.addTag(Actors.ALLY);
            stand.addTag(MARKER);
            stand.setNoGravity(true);
            stand.setInvulnerable(true);
            stand.setCustomNameVisible(true);
            stand.moveTo(wound.x, wound.y + .75, wound.z);
            if (!level.addFreshEntity(stand)) return;
            wound.marker = stand.getUUID();
            entity = stand;
        }
        entity.moveTo(wound.x, wound.y + .75, wound.z);
        entity.setCustomName(Component.literal("✚ " + member.name + " · " + status(member)));
        if (level.getGameTime() % 10 == 0)
            level.sendParticles(ParticleTypes.HEART, wound.x, wound.y + .5, wound.z, 1, .2, .1, .2, .01);
    }

    private static void discard(ServerLevel level, Injury wound) {
        if (wound == null || wound.marker == null) return;
        Entity marker = level.getEntity(wound.marker);
        if (marker != null && marker.getTags().contains(MARKER)) marker.discard();
        wound.marker = null;
    }

    static void clear(ServerLevel level, Match match) {
        roster(match).forEach(entry -> discard(level, entry.getValue().injury));
    }

    private static void message(ServerPlayer player, String text) {
        if (player != null) player.sendSystemMessage(Component.literal(text));
    }
}

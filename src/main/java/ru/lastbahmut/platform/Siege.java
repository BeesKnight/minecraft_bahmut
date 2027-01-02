package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Blueprint.Kind;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.intelligence.Observation;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.platform.map.MapBuilder;
import ru.lastbahmut.platform.FieldWorks.Site;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.siege.FixedFort;
import ru.lastbahmut.siege.FireControl;
import ru.lastbahmut.siege.FireSafety;
import ru.lastbahmut.siege.FireControl.Contact;
import ru.lastbahmut.siege.FireControl.Order;
import ru.lastbahmut.siege.FireControl.Round;
import ru.lastbahmut.siege.FireControl.Shot;
import ru.lastbahmut.siege.FireControl.Station;

/** FieldWorks owns this persistent state. All commands, crew checks and damage run on the server. */
final class Siege {
    private static final String USAGE="fire X Z [he|siege|smoke] [1–6] [0–300 с], cancel номер, status, clear.";
    private final FireControl control=new FireControl();
    private final BattleDamage terrain=new BattleDamage();
    BattleDamage damageLedger() { return terrain; }
    private final Map<Long,Long> checked=new HashMap<>();
    private final SiegeBunkers bunkers=new SiegeBunkers();
    private final MapPlan.YardProjection yard=new MapPlan.YardProjection();
    private long enemyReload, lastReport=-1;
    private int enemyHealth=Kind.GUN.maxHealth, enemyAmmo;
    private boolean deployed, captured;
    private final transient SiegeEffects effects=new SiegeEffects();
    private transient boolean attached;

    void clear() { effects.clear(); }
    int repairHands() { return terrain.repairHands(); }
    boolean smoke(double x,double z) { return terrain.smoke(x,z); }
    boolean crater(double x,double z) { return terrain.crater(x,z); }
    boolean hostileGun() { return !captured && deployed && enemyHealth>0; }
    boolean captured() { return captured; }
    static Blueprint trophyGun(Campaign c) {
        var pos=c.enemyBattery();
        return new Blueprint(Kind.GUN,pos.x(),pos.z(),0,1).at(c.navigation().map());
    }
    Site claim(ServerLevel level,Match m) {
        if(captured || !deployed || !m.campaign.batteryAccess(true))return null;
        var enemy=enemyGun(m.campaign);
        if(!SiegeTerrain.ready(level,enemy.x(),enemy.z(),3))return null;
        control.retire(enemy);
        var site=new Site(trophyGun(m.campaign));
        site.complete=true;
        site.trophy=true;
        site.health=enemyHealth;
        site.ammunition=enemyAmmo;
        site.nextShot=enemyReload;
        captured=true;
        enemyHealth=enemyAmmo=0;
        SiegeTerrain.deploy(level,enemy,false);
        return site;
    }
    void lose(ServerLevel level,Match m,Site site) {
        control.retire(site.plan);
        enemyAmmo=site.ammunition;
        enemyHealth=site.health;
        enemyReload=site.nextShot;
        captured=false;
        deployed=false;
        SiegeTerrain.deploy(level,site.plan,false);
    }

    /** A ram or sapper can assault the defenders' fortifications even outside an artillery mission. */
    boolean breach(ServerLevel level,Match m,int x,int z) {
        return breach(level,m,x,z,false);
    }

    boolean breach(ServerLevel level,Match m,int x,int z,boolean player) {
        var pos=new Shell.Position(x+.5,m.map.feet(x,z)+1,z+.5);
        var gate=BattleDamage.gate(m.map,pos.x(),pos.y(),pos.z());
        if (gate!=null && Math.abs(z-m.map.spawn(!player).z())<=38) {
            if (!SiegeTerrain.ready(level,x,z,12)) return false;
            int before=terrain.damage().size();
            SiegeTerrain.strike(level,m,terrain,pos,Round.HE);
            if (before==terrain.damage().size()) return false;
        } else {
            String id=FixedFort.nearest(m.map,pos.x(),pos.z());
            if (id==null || !bunkers.near(m,x,z)) return false;
            var p=m.map.point(id);
            boolean friendly=id.equals("bunker") || m.campaign.friendlyAt(p.x(),p.z());
            if (player==friendly) return false;
            if (!SiegeTerrain.ready(level,p.x(),p.z(),8)) return false;
            bunkers.hit(level,m,pos,150);
        }
        m.s.revision++;
        return true;
    }

    void validate(Match m) {
        if (m.campaign==null) return;
        long now=m.time();
        control.validate(m.map.width(),m.map.length(),now);
        terrain.validate(m.map,now);
        bunkers.validate(m,now);
        yard.validate(m.map,m.campaign.yardGunRemoved());
        m.campaign.navigation().yardGunRemoved(m.campaign.yardGunRemoved());
        if (enemyAmmo<0 || enemyAmmo>FireControl.MAGAZINE || enemyHealth<0 || enemyHealth>Kind.GUN.maxHealth
                || enemyReload<0 || enemyReload>now+FireControl.RELOAD || lastReport< -1 || lastReport>now
                || checked.size()>control.airborne()) throw new IllegalArgumentException("Состояние батареи повреждено.");
        for (Order o : control.orders()) {
            if (o.human()) UUID.fromString(o.owner());
            else if (!o.gun().equals(enemyGun(m.campaign))) throw new IllegalArgumentException("Неверное орудие осады.");
        }
        for (var repair : terrain.repairs()) UUID.fromString(repair.worker());
        var known = new HashSet<Long>();
        for (Shot shot : control.flights()) {
            known.add(shot.id());
            long tick=checked.getOrDefault(shot.id(),shot.path().launch());
            if (tick<shot.path().launch() || tick>now || tick>=shot.path().arrival())
                throw new IllegalArgumentException("Неверное время полёта.");
        }
        if (!known.containsAll(checked.keySet())) throw new IllegalArgumentException("Снаряд без траектории.");
        attach(m.campaign);
    }

    private void attach(Campaign c) {
        c.shellDamage(this::crater,this::smoke);
        attached=true;
    }

    private static boolean viable(Site site) {
        return site.plan.kind()==Kind.GUN && site.complete && site.health>0;
    }

    private static boolean operator(ServerPlayer p,Match m,Blueprint gun) {
        if (p==null || !p.isAlive() || p.isSpectator() || p.isPassenger() || m.s.transport.aboard(p)) return false;
        var member=m.s.team.get(Match.id(p));
        return member!=null && member.down==0 && member.respawn==0
                && p.distanceToSqr(gun.x()+.5,gun.feet(),gun.z()+.5)<=36;
    }

    record Batteries(List<Board.Gun> guns,List<Integer> allies) {}

    Batteries batteries(ServerPlayer p,Match m,List<Site> sites) {
        var guns=sites.stream().filter(Siege::viable).sorted(Comparator.comparingDouble(s -> s.distance(p))).toList();
        if(guns.isEmpty())return new Batteries(List.of(),List.of());
        var units=m.campaign.units();
        var positions=FireSafety.allies(units,m.campaign.convoys());
        String id=Match.id(p);
        var member=m.s.team.get(id);
        boolean active=member!=null && member.down==0 && member.respawn==0 && p.isAlive()
                && !p.isSpectator() && !p.isPassenger() && !m.s.transport.aboard(p);
        boolean remote=active && (m.lead(p) || member.role().equals("officer"));
        return new Batteries(guns.stream().map(s->{
            var order=control.at(s.plan);
            boolean local=operator(p,m,s.plan);
            boolean crew=local || FireSafety.crew(s.plan,units,new HashSet<>(),m.s.transport::embarked);
            boolean cancel=order!=null && order.human() && (m.lead(p) || order.owner().equals(id));
            int supply=m.campaign.logistics().accessibleBatch(s.plan.x(),s.plan.z(),
                    ru.lastbahmut.economy.Depot.Item.SHELLS,24);
            int refill=active && member.role().equals("engineer")?m.s.works.refill(p,m,s,supply):0;
            return new Board.Gun(s.key,s.plan,s.ammunition,s.nextShot,crew,
                    order==null && crew && (local || remote),order==null?0:order.id(),order==null?0:order.left(),
                    cancel,supply,refill);
        }).toList(),positions);
    }

    private boolean confirmed(ServerLevel level,ServerPlayer p,Match m,int x,int z) {
        return confirmed(level,p,Match.id(p),m,x,z);
    }

    private boolean confirmed(ServerLevel level,Match m,Order order) {
        if(order.human()) {
            var p=level.getServer().getPlayerList().getPlayer(UUID.fromString(order.owner()));
            return confirmed(level,p,order.owner(),m,order.x(),order.z());
        }
        var c=m.campaign;
        long now=m.time();
        return c.breachTargets().stream().anyMatch(r->r.x()==order.x() && r.z()==order.z()
                && r.delivered()<=now && now<r.expires())
                || c.enemyTargets().stream().anyMatch(r->r.x()==order.x() && r.z()==order.z()
                && r.due()<=now && now<r.expires() && (!c.enemyPreparation() || now-r.seen()<=1200));
    }

    private boolean confirmed(ServerLevel level,ServerPlayer p,String owner,Match m,int x,int z) {
        long now=m.time();
        if(FireSafety.reported(m.s.intel.visible(owner,now),m.campaign.reports(),now,x,z))return true;
        var member=m.s.team.get(owner);
        if(p==null || member==null || member.down>0 || member.respawn>0 || member.needsRestore
                || p.serverLevel()!=level || !p.isAlive() || p.isSpectator() || p.isPassenger()
                || m.s.transport.aboard(p))return false;
        Vec3 eye=p.getEyePosition(),target=new Vec3(x+.5,m.map.feet(x,z)+1.5,z+.5);
        int sightRange=m.campaign.sightRange(96);
        if (eye.distanceToSqr(target)>sightRange*sightRange || !m.campaign.visible(eye.x,eye.y,eye.z,target.x,target.y,target.z)
                || Observation.loadedFraction(eye.x,eye.z,target.x-eye.x,target.z-eye.z,
                (cx,cz)->level.getChunkSource().getChunkNow(cx,cz)!=null)<1) return false;
        var sight=new ClipContext(eye,target,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p);
        var hit=level.clip(sight);
        return hit.getType()==HitResult.Type.MISS || hit.getLocation().distanceToSqr(target)<=2.25;
    }

    private static boolean clear(ServerLevel level,Match m,Order order,List<Campaign.Unit> units) {
        if(!FireSafety.clear(order,units,m.campaign.convoys()))return false;
        if(!order.human() || order.round()==Round.SMOKE)return true;
        double margin=order.round().radius+5;
        for(var player:level.players()) {
            if(player.isAlive() && !player.isSpectator() && m.s.team.containsKey(Match.id(player))
                    && player.distanceToSqr(order.x()+.5,order.targetY(),order.z()+.5)<=margin*margin)return false;
        }
        return true;
    }

    String execute(ServerLevel level,ServerPlayer p,Match m,String[] args,List<Site> sites) {
        String id=Match.id(p);
        if (args.length==1 || args.length==2 && args[1].equals("status")) {
            var lines=new ArrayList<>(report(m.time()));
            sites.stream().filter(Siege::viable).sorted(Comparator.comparingDouble(s -> s.distance(p))).limit(5)
                    .forEach(s -> lines.add("Батарея "+s.plan.x()+" "+s.plan.z()+" • "+s.ammunition+"/6 • "
                            +(s.nextShot>m.time()?"перезарядка "+Math.ceilDiv(s.nextShot-m.time(),20)+" с":"готова")));
            return summary()+"\n"+String.join("\n",lines)+"\n"+USAGE;
        }
        if ((p.isPassenger() || m.s.transport.aboard(p)) && !args[1].equals("cancel"))
            return "Сначала высадитесь с повозки.";
        if (args.length==2 && args[1].equals("clear")) {
            String result=m.s.team.get(id).role().equals("engineer")?bunkers.assign(p,m,terrain):null;
            return result==null ? SiegeTerrain.assign(p,m,terrain) : result;
        }
        if (args.length>=2 && args[1].equals("cancel")) {
            if (args.length!=3) return "Укажите номер огневой задачи · /lb fire cancel номер";
            long order=Long.parseLong(args[2]);
            if (!control.cancel(order,id,m.lead(p))) return "Нет такой задачи или недостаточно прав.";
            String text="Отменена огневая задача №"+order+". Снаряды в полёте сохраняют курс.";
            m.note(text);
            return text;
        }
        if (args.length<3 || args.length>7) return USAGE;
        if (m.campaign.preparationLeft()>0) return "До начала наступления огонь запрещён.";
        int x=Integer.parseInt(args[1]), z=Integer.parseInt(args[2]);
        if (!inside(m,x,z)) return "Цель за пределами карты.";
        Round type=args.length>3 ? Round.parse(args[3]) : Round.HE;
        int count=args.length>4 ? Integer.parseInt(args[4]) : 1;
        int delay=args.length>5 ? Integer.parseInt(args[5]) : 0;
        int selected=args.length>6?Integer.parseInt(args[6]):0;
        if(args.length>6 && selected<=0)return "Укажите номер батареи.";
        boolean commander=m.lead(p) || m.s.team.get(id).role().equals("officer");
        var guns=sites.stream().filter(Siege::viable).sorted(Comparator.comparingDouble(s -> s.distance(p))).toList();
        var units=m.campaign.units();
        Site gun=null;
        for (var s : guns) {
            if(selected!=0 && s.key!=selected)continue;
            if(selected!=0 && control.at(s.plan)!=null)return "Эта батарея уже выполняет задачу.";
            if (operator(p,m,s.plan)) { gun=s; break; }
            if (!commander || control.at(s.plan)!=null || !FireSafety.crew(s.plan,units,new HashSet<>(),m.s.transport::embarked)) continue;
            try { Shell.fire(s.plan,x,z,m.time()); }
            catch (IllegalArgumentException outside) { continue; }
            gun=s;
            if (s.ammunition>=count) break;
        }
        if (gun==null) return commander ? "Нет батареи с двумя бойцами в нужном секторе. Подойдите к орудию на 6 блоков."
                : "Подойдите к исправному орудию на 6 блоков.";
        var mount=new Station(gun.plan,gun.ammunition,gun.nextShot,true,true);
        var o=control.schedule(mount,id,x,z,m.map.feet(x,z),type,count,delay,m.time(),confirmed(level,p,m,x,z));
        m.s.intel.tasked(x,z);
        String text="Огневая задача №"+o.id()+" • "+type.title+" × "+count+" по "+x+" "+z
                +" • начало через "+Math.ceilDiv(Math.max(o.due(),gun.nextShot)-m.time(),20)+" с.";
        m.note(text);
        return text;
    }

    private static boolean inside(Match m,int x,int z) {
        return x>=1 && z>=1 && x<m.map.width()-1 && z<m.map.length()-1;
    }
    private static Blueprint enemyGun(Campaign c) {
        var pos=c.enemyBattery();
        return new Blueprint(Kind.GUN,pos.x(),pos.z(),0,-1).at(c.navigation().map());
    }

    /** Only the enemy staff's delivered sightings are visible here. No reads of player positions. */
    private void planAttack(Match m, Blueprint gun, List<Campaign.Unit> units) {
        var c=m.campaign;
        long now=m.time();
        if (now%20!=0 || !hostileGun() || enemyReload>now || control.at(gun)!=null
                || !FireSafety.gunners(gun,units,new HashSet<>(),c.enemyGunners())) return;
        var reports=c.enemyTargets().stream().filter(r -> inside(m,r.x(),r.z()))
                .map(r -> new Contact(r.x(),r.z(),r.seen(),r.due(),r.expires(),r.strength())).toList();
        var target=c.enemyPreparation()?FireControl.target(gun,reports,now,lastReport,true):null;
        boolean support=false;
        if(target==null) {
            target=FireControl.target(gun,c.breachTargets(),now,lastReport);
            support=target!=null;
        }
        if(target==null)target=FireControl.target(gun,reports,now,lastReport);
        if (target==null) return;
        if (enemyAmmo==0) {
            int amount=Math.min(FireControl.MAGAZINE,c.enemyShells());
            if (amount<1 || !c.enemyFireMission(amount)) return;
            enemyAmmo=amount;
        }
        Round type=support || bunkers.near(m,target.x(),target.z()) ? Round.SIEGE : Round.HE;
        int count=support ? 1 : Math.min(enemyAmmo,target.strength()>=5 ? 3 : 2);
        control.schedule(new Station(gun,enemyAmmo,enemyReload,true,true),FireControl.ENEMY,
                target.x(),target.z(),m.map.feet(target.x(),target.z()),type,count,3,now,true);
        lastReport=target.seen();
    }

    /** The asset can leave while nobody is near the yard. Apply the saved decision on first load. */
    boolean projectYard(ServerLevel level,Match m) {
        if(m.campaign==null || !m.campaign.yardGunRemoved())return false;
        m.campaign.navigation().yardGunRemoved(true);
        return yard.project(m.map,(x,z)->level.getChunkSource().getChunkNow(x,z)!=null,cell->{
            var at=new BlockPos(cell.x(),cell.y(),cell.z());
            var current=level.getBlockState(at);
            // Preserve unrelated construction, existing damage and any writes already recorded by the ledger.
            if(current!=MapBuilder.state(cell.before()))return true;
            return Battlefield.write(level,at,MapBuilder.state(cell.after()),
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
        });
    }

    void tick(ServerLevel level, Match m, List<Site> sites, List<Shell> legacy) {
        var c=m.campaign;
        projectYard(level,m);
        if (!attached) attach(c);
        long now=m.time();
        if(m.s.profile.equals("long") && (now+1)%20==0) {
            var equipped=new HashSet<String>();
            var staff=new HashSet<String>();
            for(var p:level.players()) {
                var id=Match.id(p);
                var member=m.s.team.get(id);
                if(member==null)continue;
                if(p.getInventory().countItem(net.minecraft.world.item.Items.PAPER)>0)equipped.add(id);
                if(m.lead(p) || member.role().equals("officer") || member.role().equals("engineer")
                        || Recon.scout(member) && m.s.intel.latest(id,now+1)!=null)staff.add(id);
            }
            c.evidence(m.s.intel,terrain,equipped,staff);
        }
        if (legacy!=null && !legacy.isEmpty()) {
            // Version 0.2 has already checked every segment up to the preceding campaign tick.
            long first=control.airborne();
            control.migrate(legacy);
            for (var shot : control.flights().stream().skip(first).toList())
                checked.put(shot.id(),Math.clamp(now-1,shot.path().launch(),shot.path().arrival()-1));
        }
        terrain.expire(now);
        SiegeEffects.drift(level,terrain,now);
        SiegeTerrain.repair(level,m,terrain);
        bunkers.tick(level,m);
        var gun=enemyGun(c);
        if (!captured && !deployed && enemyHealth>0 && now%20==0) deployed=SiegeTerrain.deploy(level,gun,true);
        if (c.preparationLeft()==0 && (control.active()>0 || now%20==0)) {
            var units=c.units();
            planAttack(m,gun,units);
            var taken=new HashSet<Long>();
            var players=new HashSet<String>();
            for (var order : control.orders()) {
                Site site=null;
                Station mount;
                if (order.human()) {
                    for (var s : sites) if (s.plan.equals(order.gun()) && viable(s)) { site=s; break; }
                    if (site==null) {
                        control.retire(order.gun());
                        m.note("Огневая задача №"+order.id()+" снята. Орудие потеряно.");
                        continue;
                    }
                    boolean operator=false;
                    for (var p : level.players()) if (operator(p,m,site.plan) && players.add(Match.id(p))) {
                        operator=true;
                        break;
                    }
                    boolean crew=operator || FireSafety.crew(site.plan,units,taken,m.s.transport::embarked);
                    mount=new Station(site.plan,site.ammunition,site.nextShot,crew,true);
                } else {
                    mount=new Station(gun,enemyAmmo,enemyReload,FireSafety.gunners(gun,units,taken,c.enemyGunners()),hostileGun());
                }
                boolean ready=mount.crew() && mount.intact() && mount.ammunition()>0
                        && now>=order.due() && now>=mount.reload();
                boolean fresh=!ready || confirmed(level,m,order);
                boolean clear=!ready || !fresh || (order.human() && c.friendlyFire()) || clear(level,m,order,units);
                var shot=control.step(order.id(),mount,now,fresh,clear);
                if(!fresh && !order.human())control.retire(order.gun());
                if (shot==null) continue;
                if (site!=null) {
                    site.ammunition--;
                    site.nextShot=now+FireControl.RELOAD;
                    m.note("Огонь №"+order.id()+" • "+(order.rounds()-order.left()+1)+"/"+order.rounds()
                            +" • осталось "+site.ammunition+" сн.");
                } else {
                    enemyAmmo--;
                    enemyReload=now+FireControl.RELOAD;
                }
                SiegeEffects.launch(level,shot,order.gun());
            }
        }
        for (var shot : control.flights()) advance(level,m,shot,now);
    }

    private void advance(ServerLevel level,Match m,Shot shot,long now) {
        var path=shot.path();
        long last=checked.getOrDefault(shot.id(),path.launch());
        if (path.arrival()-now==20) SiegeTerrain.ready(level,path.targetX(),path.targetZ(),16);
        while (last<now) {
            var a=path.at(last);
            if (!SiegeTerrain.ready(level,a.x(),a.z(),3)) return;
            var hit=FireControl.trace(shot,last+1,p -> SiegeEffects.blocked(level,p),m.map::feet);
            if (hit!=null) {
                var at=hit.at();
                if (!SiegeTerrain.ready(level,at.x(),at.z(),16) || !control.claim(hit)) return;
                checked.remove(shot.id());
                effects.remove(shot.id());
                SiegeEffects.hit(level,m,terrain,hit);
                if (shot.round()!=Round.SMOKE) {
                    bunkers.hit(level,m,at,shot.round().structure);
                    var gun=enemyGun(m.campaign);
                    if (hostileGun() && Math.abs(at.y()-gun.feet()-1)<=5 && Math.hypot(at.x()-gun.x()-.5,at.z()-gun.z()-.5)<=5) {
                        enemyHealth=Math.max(0,enemyHealth-shot.round().structure);
                        if (enemyHealth==0) {
                            control.retire(gun);
                            enemyAmmo=0;
                            SiegeTerrain.deploy(level,gun,false);
                            m.note("Вражеская батарея уничтожена.");
                        }
                    }
                }
                return;
            }
            checked.put(shot.id(),++last);
        }
        effects.flight(level,shot,now);
    }

    String summary() {
        return "огневые задачи "+control.orders().stream().filter(Order::human).count()+" · в полёте "
                +control.flights().stream().filter(Shot::human).count();
    }

    List<String> report(long now) {
        var lines=new ArrayList<String>();
        for (var o : control.orders()) {
            if (!o.human()) continue;
            String status=switch(o.status()) {
                case READY -> "готово";
                case DELAYED -> "старт "+Math.max(0,Math.ceilDiv(o.due()-now,20))+" с";
                case RELOADING -> "перезарядка";
                case NO_CREW -> "нет расчёта";
                case NO_AMMO -> "нет снарядов";
                case DISABLED -> "неисправно";
                case NO_REPORT -> "нет свежих сведений";
                case ALLIES -> "свои в зоне огня";
            };
            lines.add("№"+o.id()+" "+o.round().title+" ×"+o.left()+" • "+o.x()+" "+o.z()+" • "+status);
        }
        return lines;
    }

    void marks(List<Board.Mark> marks,int x,int z,Campaign campaign) {
        for (var o : control.orders()) if (o.human() && marks.size()<180)
            marks.add(new Board.Mark(o.x(),o.z(),"Огонь №"+o.id(),0xffff9740,"work"));
        for (var d : terrain.damage()) if (marks.size()<180 && campaign!=null && campaign.showDamage(d,x,z))
            marks.add(new Board.Mark(d.x(),d.z(),d.title(),0xffd6924e,"work"));
        bunkers.marks(marks);
    }
}

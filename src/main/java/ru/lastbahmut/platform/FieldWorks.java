package ru.lastbahmut.platform;

import static ru.lastbahmut.maps.TerrainText.ru;
import java.util.ArrayList;
import java.util.HashSet;
import ru.lastbahmut.engineering.WorkOrder;
import ru.lastbahmut.engineering.roads.RoadNetwork;
import ru.lastbahmut.engineering.ConstructionWagon;
import ru.lastbahmut.engineering.ConstructionStock;
import ru.lastbahmut.engineering.Planner;
import ru.lastbahmut.engineering.Planner.Stake;
import ru.lastbahmut.engineering.FortGarrison;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.TeamSignals;
import ru.lastbahmut.maps.BattleMap.Point;
import net.minecraft.world.item.Items;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Blueprint.Kind;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.platform.map.MapBuilder;

/** Serialized in Match.State. World and player references may only live on the tick stack. */
final class FieldWorks {
    private static final int CAP = 512;
    private static final int REPAIR = 200;
    static final class Site {
        Blueprint plan;
        Construction progress;
        boolean complete, trophy;
        int health, ammunition, key, basic, steel;
        long nextShot;
        Site(Blueprint plan) { this.plan=plan; }
        double distance(ServerPlayer player) {
            return player.distanceToSqr(plan.x()+0.5,plan.feet(),plan.z()+0.5);
        }
    }

    private int nextOrder;

    private final List<Site> sites = new ArrayList<>();
    private final List<Shell> shells = new ArrayList<>();
    private final List<WorkOrder> jobs = new ArrayList<>();
    private final ConstructionStock stock=new ConstructionStock();
    private final java.util.Map<String,Stake> stakes=new java.util.HashMap<>();


    final TerrainWorks terrain=new TerrainWorks();
    private final transient TerrainSupply supply=new TerrainSupply();
    // Road sections share builders and wagon space with fortifications. RoadNetwork owns
    // geometry and transitions. Each remaining section has exactly one delivery reservation.
    private final List<WorkOrder> sections=new ArrayList<>();
    private final transient java.util.Map<Integer,String> terrainStatus=new java.util.HashMap<>();
    private final ConstructionCrew crew=new ConstructionCrew();

    int crewSize(){return crew.size();}
    boolean blockedApproach(int x,int z,long now){return crew.blockedApproach(x,z,now);}
    String crewStatus(int taskId){return terrainStatus.getOrDefault(taskId,ru("lastbahmut.01.crew.queue"));}
    boolean occupied(int x,int z){return sites.stream().anyMatch(s->s.plan.covers(x,z));}

    void supplyRoad(Match m,int roadId,int priority,String owner,List<RoadNetwork.Section> parts) {
        var pickup=m.campaign.logistics().store(0);
        for(var part:parts)sections.add(WorkOrder.section(++nextOrder,roadId,part.center().x(),part.center().z(),
                part.ticks(),priority,part.cost(),owner,0,pickup.x(),pickup.z()));
    }
    private WorkOrder shipment(int roadId) {
        for(var job:sections)if(job.road.order()==roadId)return job;
        throw new IllegalStateException("Missing road shipment");
    }
    void completeSection(int roadId) {
        var job=shipment(roadId);
        if(job.delivery!=null || job.unloaded!=job.cost)throw new IllegalStateException("Unpaid road");
        sections.remove(job);
    }
    void cancelRoad(Match m,int roadId) {
        var it=sections.iterator();
        while(it.hasNext()) {
            var job=it.next();
            if(job.road.order()!=roadId)continue;
            refund(m,job,job.delivery,job.road.x(),m.map.feet(job.road.x(),job.road.z()),job.road.z());
            crew.release(job.id);
            it.remove();
        }
        terrainStatus.remove(roadId);
    }
    /** A cancellation can split the bill between delivered stock and goods still in transit. */
    private ConstructionStock.Balance refund(Match m,WorkOrder job,ru.lastbahmut.engineering.MaterialDelivery parcel,
                                             int siteX,int siteY,int siteZ) {
        double x=job.unloaded==0?siteX+.5:job.dropX;
        double y=job.unloaded==0?siteY:job.dropY;
        double z=job.unloaded==0?siteZ+.5:job.dropZ;
        var wagon=crew.wagon;
        if(wagon.carries(job.id))
            return stock.cancel(m.campaign.logistics(),job,x,y,z,wagon.x(),wagon.y(),wagon.z());
        if(parcel!=null && parcel.picked())
            return stock.cancel(m.campaign.logistics(),job,x,y,z,parcel.x(),parcel.y(),parcel.z());
        return stock.cancel(m.campaign.logistics(),job,x,y,z,x,y,z);
    }

    private List<WorkOrder> deliveries() {
        if(sections.isEmpty())return jobs;
        var all=new ArrayList<>(jobs);
        all.addAll(sections);
        all.sort(WorkOrder.ORDER);
        return all;
    }
    private void checkSections() {
        int count=0;
        for(int id:terrain.roads.active()) {
            var pending=terrain.roads.remaining(id);
            int i=0;
            for(var job:sections)if(job.road.order()==id) {
                var section=pending.get(i++);
                if(job.site!=-2 || !job.paid || job.source!=0 || job.steel!=0 || job.cost!=section.cost()
                        || job.road.x()!=section.center().x() || job.road.z()!=section.center().z()
                        || job.total!=section.ticks()*10 || job.remaining!=job.total
                        || job.delivery==null && job.unloaded!=job.cost)
                    throw new IllegalStateException("Invalid road shipment");
            }
            if(i!=pending.size())throw new IllegalStateException("Incomplete road bill");
            count+=i;
        }
        if(count!=sections.size())throw new IllegalStateException("Orphaned road shipment");
    }
    final Siege siege=new Siege();

    void clear() {terrain.stop();crew.clear();siege.clear();}
    int builders(){return crew.size()+siege.repairHands()+(int)jobs.stream().filter(WorkOrder::duty).count();}
    List<ru.lastbahmut.economy.RearPlanner.Battery> batteries() {
        return sites.stream().filter(s->s.plan.kind()==Kind.GUN && s.complete && s.health>0)
                .map(s->new ru.lastbahmut.economy.RearPlanner.Battery(
                        s.key,s.plan.x(),s.plan.z(),s.ammunition)).toList();
    }

    /** Server candidates only. FieldSignals checks the sender's access and sight on every request. */
    public List<TeamSignals.Target> signalTargets() {
        var targets=new ArrayList<TeamSignals.Target>();
        for(var site:sites) {
            if(!site.complete || site.key<=0)continue;
            var plan=site.plan;
            var point=new Point(plan.x(),plan.feet(),plan.z());
            if(site.health<plan.kind().maxHealth)
                targets.add(new TeamSignals.Target(TeamSignals.Kind.REPAIR,TeamSignals.repairSite(site.key),point));
            if(plan.kind()==Kind.GUN && site.health>0 && site.ammunition<6)
                targets.add(new TeamSignals.Target(TeamSignals.Kind.SUPPLY,TeamSignals.supplyGun(site.key),point));
        }
        return List.copyOf(targets);
    }

    ru.lastbahmut.transport.PassengerTrip.Vehicle passengerVehicle(){return crew.wagon.passengerVehicle();}
    void restore(Match m) {
        prepareQueue();
        if(m.campaign!=null)terrain.restore(m);
        checkSections();
        var all=deliveries();
        if(all.stream().anyMatch(j->j.id<=0 || j.id>nextOrder || j.priority<1 || j.priority>5
                    || j.unloaded>0 && !(j.dropX>0 && j.dropX<m.map.width()
                        && j.dropY>0 && j.dropY==Math.rint(j.dropY)
                        && j.dropY<=ru.lastbahmut.maps.relief.Relief.MAX_Y_EXCLUSIVE-2
                        && j.dropZ>0 && j.dropZ<m.map.length()))
                || all.stream().map(j->j.id).distinct().count()!=all.size())
            throw new IllegalStateException("Invalid work queue");
        crew.validate(m.map);
        var carriers=new HashSet<Integer>();
        for(var job:all) if(job.delivery!=null) {
            int carrier=job.delivery.carrier();
            if(!job.paid || job.remaining>job.total || job.cost<=0 && job.steel<=0
                    || job.unloaded<0 || job.unloaded>=job.cost+job.steel
                    || job.remaining<job.materialLimit()
                    || job.road==null && (job.site<0 || job.site>=sites.size() || sites.get(job.site).complete)
                    || job.issued!=(job.delivery.picked()?job.cost+job.steel:job.unloaded+crew.wagon.amount(job.id))
                    || !job.delivery.valid(m.map,crew.size()) || carrier>=0 && (!carriers.add(carrier) || !crew.holds(job)))
                throw new IllegalStateException(ru("lastbahmut.01.crew.invalid_delivery"));
        }
        crew.wagon.validate(m.map,all,crew.size());
        if(m.campaign!=null)stock.validate(m.campaign.logistics(),m.map,all);
        for(var site:sites)if(site.key==0)site.key=++nextOrder;
        if(sites.size()>CAP || sites.stream().anyMatch(s->s.plan==null || s.key<1 || s.key>nextOrder
                || !s.plan.equals(s.plan.at(m.map))
                || s.progress!=null && (s.complete || !s.progress.valid(s.plan))
                || (s.trophy ? m.campaign==null || !s.complete || !s.plan.equals(Siege.trophyGun(m.campaign).at(m.map)) : s.plan.protects(m.map))
                || s.health<0 || s.health>s.plan.kind().maxHealth
                || s.ammunition<0 || s.ammunition>6 || s.basic<0 || s.steel<0 || s.basic+s.steel>30)
                || sites.stream().map(s->s.key).distinct().count()!=sites.size()
                || jobs.stream().filter(j->j.site<0).count()>1
                || jobs.stream().anyMatch(j->j.road!=null || j.site< -1 || j.site>=sites.size() || j.priority<1 || j.priority>5
                        || j.duty() && (j.site!=-1 || j.cost!=8 || !m.s.broken)))
            throw new IllegalStateException("Invalid construction ledger");
        for(int i=0;i<sites.size();i++)for(int k=0;k<i;k++) {
            var a=sites.get(i);
            var b=sites.get(k);
            if(!a.trophy && !b.trophy && !a.plan.intersects(b.plan) && Planner.blocksAccess(a.plan,b.plan))
                throw new IllegalStateException(ru("lastbahmut.01.crew.overlap"));
        }
        if(sites.stream().filter(s->s.trophy).count()!=(siege.captured()?1:0))
            throw new IllegalStateException(ru("lastbahmut.01.crew.duplicate"));
        siege.validate(m);
        SiegeTerrain.restore(m);
        if(m.campaign!=null)for(var site:sites) link(m,site);
    }

    /** Old saves stored two integer counters inside each finished field depot. Import once. */
    private static void link(Match m,Site site) {
        if(!site.complete)return;
        var plan=site.plan;
        int size=switch(plan.kind()) {
            case STORE->30;
            case FORT,BUNKER->8;
            default->0;
        };
        if(size==0)return;
        int d=plan.kind().radius+2;
        int x=Math.clamp(plan.x()-plan.forwardX()*d,2,m.map.width()-3);
        int z=Math.clamp(plan.z()-plan.forwardZ()*d,2,m.map.length()-3);
        m.campaign.logistics().field(site.key,x,z,size,site.health>0,site.basic,site.steel,plan.x(),plan.z());
        site.basic=site.steel=0;
    }
    boolean occupied(Blueprint b) {return sites.stream().anyMatch(s->s.plan.intersects(b));}
    void labor(ServerPlayer p,Match m,boolean active) {
        boolean held=active && m.active() && !m.s.paused && available(p.serverLevel(),p,m)
                && !m.s.transport.aboard(p) && !FieldUse.busy(p) && !p.isShiftKeyDown();
        crew.hold(Match.id(p),m.time(),held,()->{
            var hit=p.pick(p.blockInteractionRange(),1,false);
            if(!(hit instanceof net.minecraft.world.phys.BlockHitResult b)
                    || hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK)return 0;
            var at=b.getBlockPos();
            if(ru.lastbahmut.maps.Workstations.at(m.map,at.getX(),at.getY(),at.getZ())!=null)return -1;
            var selected=nearby(p,m).at(plots(),at.getX(),at.getY(),at.getZ());
            return selected==null?0:selected.id();
        });
    }
    private static boolean designer(ServerPlayer p,Match m) {
        return m.lead(p) || switch(m.s.team.get(Match.id(p)).role()) {
            case "engineer","officer" -> true;
            default -> false;
        };
    }
    private List<Planner.Plot> plots() {return plots(null);}

    private List<Planner.Plot> plots(FortGarrison defenders) {
        var active=new java.util.HashMap<Integer,WorkOrder>();
        for(var job:jobs)active.put(job.site,job);
        var plots=new ArrayList<Planner.Plot>();
        for(int i=0;i<sites.size();i++) {
            Site site=sites.get(i);
            WorkOrder job=active.get(i);
            String who=defenders!=null && site.complete && site.health>0?defenders.describe(site.plan):"";
            plots.add(new Planner.Plot(site.plan,job==null?0:job.id,site.health,job==null?100:job.percent(),site.complete,who));
        }
        return plots;
    }
    private ru.lastbahmut.api.FieldActions nearby(ServerPlayer p,Match m) {
        if(!m.active() || m.s.paused || m.s.transport.aboard(p) || !available(p.serverLevel(),p,m))
            return ru.lastbahmut.api.FieldActions.NONE;
        var id=Match.id(p);
        var member=m.s.team.get(id);
        var offers=new ArrayList<ru.lastbahmut.api.FieldActions.Job>();
        for(var job:jobs) {
            if(job.site<0)continue;
            var site=sites.get(job.site);
            if(site.distance(p)>64)continue;
            boolean shovel=site.plan.kind().cut() && !site.complete && job.remaining*5>job.total*3;
            String progress=job.fieldStatus(crew.wagon);
            offers.add(new ru.lastbahmut.api.FieldActions.Job(job.id,progress,shovel,job.workers.contains(id),
                    !site.complete || member.role().equals("engineer")));
        }
        return new ru.lastbahmut.api.FieldActions(Facilities.arrows(m,p),List.copyOf(offers));
    }

    Board.Workshop workshop(ServerPlayer p,Match m) {
        List<Board.Storage> stores=new ArrayList<>();
        var spawn=m.map.spawn(true);
        var c=m.campaign;
        stores.add(new Board.Storage(0,c.materials(),c.reinforced(),spawn.x(),spawn.z()));
        var network=c.logistics();
        for(var s:network.stores()) if(s.id()!=0 && s.open() && network.supplied(s.id())) {
            var available=network.available(s.id());
            stores.add(new Board.Storage(s.id(),available.getOrDefault(Item.MATERIAL,0),
                    available.getOrDefault(Item.REINFORCED,0),s.x(),s.z()));
        }
        int control=0;
        for(int i=0;i<m.map.flags().size();i++) {
            var flag=m.map.flags().get(i);
            if(c.friendlyAt(flag.x(),flag.z()))control|=1<<i;
        }
        var stake=stakes.get(Match.id(p));
        if(stake!=null && stake.expires()<=m.time())stake=null;
        FortGarrison defenders=null;
        if(!sites.isEmpty()) {
            var allies=new ArrayList<FortGarrison.Ally>();
            var level=p.serverLevel();
            for(var ally:level.players()) {
                if(!available(level,ally,m) || ally.isPassenger() || m.s.transport.aboard(ally)
                        || !Participants.enrolled(ally))continue;
                var member=m.s.team.get(Match.id(ally));
                if(!member.needsRestore)allies.add(new FortGarrison.Ally(member.name,ally.getX(),ally.getY(),ally.getZ()));
            }
            defenders=new FortGarrison(c.guardsAtWorks(),allies);
        }
        var batteries=siege.batteries(p,m,sites);
        return new Board.Workshop(plots(defenders),stores,crew.size(),c.reserve(),control,designer(p,m),c.preparationLeft()>0,
                siege.report(m.time()),batteries.guns(),nearby(p,m),stake,batteries.allies(),
                batteries.guns().isEmpty()?List.of():ru.lastbahmut.siege.FireSafety.evidence(
                        m.s.intel.visible(Match.id(p),m.time()),c.reports(),m.time()));
    }
    private String stock(ServerPlayer p,Match m,String[] args) {
        if(args.length!=4 || !designer(p,m))return ru("lastbahmut.01.crew.resupply");
        int store=Integer.parseInt(args[2]);
        var l=m.campaign.logistics();
        if(store==0 || !l.supplied(store))return ru("lastbahmut.01.crew.closed");
        boolean steel=args[3].equals("steel");
        if(!steel && !args[3].equals("basic"))return ru("lastbahmut.01.crew.choose");
        var item=steel?Item.REINFORCED:Item.MATERIAL;
        int order=l.order(Logistics.Mode.ONCE,0,store,item,5,5,2,Transport.PORTER,0,Logistics.Path.AUTO,null,15,"");
        return order<0?ru("lastbahmut.01.crew.supply_full"):ru("lastbahmut.01.crew.supply", order,store);
    }
    private String approve(ServerLevel level,ServerPlayer p,Match m,String[] args,boolean field) {
        if(!designer(p,m))return ru("lastbahmut.01.crew.approval");
        Planner.Stroke stroke=Planner.parse(args);
        int priority=Integer.parseInt(args[7]);
        int depot=args.length==9?Integer.parseInt(args[8]):0;
        var c=m.campaign;
        var l=c.logistics();
        if(!l.supplied(depot))return ru("lastbahmut.01.crew.cut");
        if(field && !stroke.accessible((x,z)->c.friendlyAt(x,z) && !c.withdrawal().closed(x,z)))
            return ru("lastbahmut.01.crew.check");
        var source=l.available(depot);
        var quote=Planner.quote(stroke,m.map,plots(),source.getOrDefault(Item.MATERIAL,0),
                source.getOrDefault(Item.REINFORCED,0),plan->{
            if(c.preparationLeft()>0 && plan.maxZ()>=Grid.depth(m.map.length()))return ru("lastbahmut.01.crew.locked");
            if(c.occupied(plan))return ru("lastbahmut.01.crew.units");
            if(Recon.intersects(m,plan))return ru("lastbahmut.01.crew.hq");
            if(!c.friendlyAt(plan.x(),plan.z()))return ru("lastbahmut.01.crew.control");
            return blocked(level,plan);
        });
        String refusal=quote.refusal(field);
        if(!refusal.isEmpty())return refusal;
        if(sites.size()+quote.accepted()>CAP)return ru("lastbahmut.01.crew.limit");
        var bill=new java.util.EnumMap<Item,Integer>(Item.class);
        if(quote.basic()>0)bill.put(Item.MATERIAL,quote.basic());
        if(quote.steel()>0)bill.put(Item.REINFORCED,quote.steel());
        var pickup=l.store(depot);
        if(pickup==null || !bill.isEmpty() && !l.reserve(depot,bill))return ru("lastbahmut.01.crew.materials");
        for(var part:quote.parts())if(part.allowed()){
            var job=new WorkOrder(++nextOrder,sites.size(),part.ticks(),priority,part.cost(),Match.id(p));
            job.steel=part.reinforced();
            job.prepaid(depot,pickup.x(),pickup.z());
            Site site=new Site(part.plan());
            site.key=job.id;
            sites.add(site);
            jobs.add(job);
        }
        jobs.sort(WorkOrder.ORDER);
        String report=ru("lastbahmut.01.crew.accepted", quote.accepted(),quote.parts().size(),quote.basic(),quote.steel());
        m.note(report+" X "+stroke.x()+" Z "+stroke.z());
        return report+(quote.reason().isBlank()?"":" "+quote.reason());
    }

    void marks(List<Board.Mark> out,int x,int z,ru.lastbahmut.campaign.Campaign campaign,Board.Workshop workshop) {
        siege.marks(out,x,z,campaign);
        for(var cargo:stock.returns().stream().limit(12).toList())out.add(new Board.Mark((int)cargo.x(),(int)cargo.z(),
                cargo.title(),0xffe6b874,"work"));
        if(crew.wagon.running())out.add(new ru.lastbahmut.api.Board.Mark((int)crew.wagon.x(),(int)crew.wagon.z(),
                ru("lastbahmut.01.crew.wagon_status", crew.wagon.status()),0xffe6b874,"work"));
        terrain.tasks().stream().limit(12).forEach(task ->
                out.add(new Board.Mark(task.x(),task.z(),taskName(task.id())+" · "+crewStatus(task.id()),0xffe6b874,"work")));
        var first=workshop.stake();
        if(first!=null)out.add(new Board.Mark(first.x(),first.z(),ru("lastbahmut.01.crew.stake"),0xfff3cf80,"work"));
        workshop.plots().stream().sorted(java.util.Comparator.comparingDouble(s ->
                Math.hypot(s.plan().x()-x,s.plan().z()-z))).limit(36).forEach(s -> {
            var plan=s.plan();
            String label=s.ready()?ru("lastbahmut.01.crew.health", plan.kind().title,s.health())
                    :ru("lastbahmut.01.crew.plan",plan.kind().title);
            if(!s.garrison().isEmpty())label+=" · "+s.garrison();
            out.add(new Board.Mark(plan.x(),plan.z(),label,s.ready()?0xff86d3d5:0xfff3cf80,"work"));
        });
    }

    String execute(ServerLevel level, ServerPlayer player, Match m, String[] args) {
        if (!m.active() || m.campaign==null || m.s.paused || m.campaign.paused() || m.campaign.finished())
            return ru("lastbahmut.01.crew.active");
        if (!available(level,player,m)) return ru("lastbahmut.01.crew.unavailable");
        prepareQueue();
        String kit=m.s.team.get(Match.id(player)).role();
        if(args.length==0) return ru("lastbahmut.01.crew.missing");
        try {
            return switch(args[0]) {
                case "build" -> build(level,player,m,args,kit);
                case "plan" -> approve(level,player,m,args,false);
                case "works" -> manage(level,player,m,args);
                case "road","clearance" -> terrain.execute(level,player,m,args);
                case "fire" -> siege.execute(level,player,m,args,sites);
                case "repair" -> args.length==1 ? repair(player,m,kit) : refill(player,m,kit,args);
                default -> ru("lastbahmut.01.crew.unknown");
            };
        } catch (NumberFormatException e) {
            return ru("lastbahmut.01.crew.integer");
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    private static boolean available(ServerLevel level,ServerPlayer p,Match m) {
        if (p==null || !p.isAlive() || p.isSpectator() || p.serverLevel()!=level) return false;
        var member=m.s.team.get(Match.id(p));
        return member!=null && member.down==0 && member.respawn==0;
    }

    private void prepareQueue() {
        for(var job:jobs) if(job.id==0) {
            Site site=job.site<0?null:sites.get(job.site);
            job.migrate(++nextOrder,site==null?600:site.complete?REPAIR:site.plan.kind().duration);
        }
        for(int i=1;i<jobs.size();i++) if(WorkOrder.ORDER.compare(jobs.get(i-1),jobs.get(i))>0) {
            jobs.sort(WorkOrder.ORDER);
            break;
        }
    }

    private String line(WorkOrder job) {
        Site site=job.site<0?null:sites.get(job.site);
        String label=site==null?(job.duty()?ru("lastbahmut.01.crew.duty"):ru("lastbahmut.01.crew.bridge")):
                site.complete?ru("lastbahmut.01.crew.repair",site.plan.kind().title):site.plan.kind().title;
        return ru("lastbahmut.01.crew.line", job.id,job.priority,label,job.percent(),job.progress());
    }

    List<String> queue(int count) {return queue(count,null);}

    private List<String> queue(int count,Match match) {
        prepareQueue();
        var out=new ArrayList<String>();
        var tasks=terrainQueue(match!=null);
        int i=0;
        for(var job:jobs) {
            while(i<tasks.size() && tasks.get(i).priority()<job.priority && out.size()<count)
                out.add(tasks.get(i++).label());
            if(out.size()>=count)break;
            String text=line(job);
            if(match!=null) {
                var plan=job.site<0?null:sites.get(job.site).plan;
                var bridge=match.map.point("bridge");
                text+=" · "+(plan==null?bridge.x():plan.x())+" "+(plan==null?bridge.z():plan.z());
            }
            out.add(text);
        }
        while(i<tasks.size() && out.size()<count)out.add(tasks.get(i++).label());
        return List.copyOf(out);
    }

    private record Row(int priority,String label) {}
    private String taskName(int id) {
        return ru(id<0?"lastbahmut.01.crew.clear":"lastbahmut.01.crew.road",Math.abs(id));
    }
    private int terrainCount() {return terrain.roads.active().size()+terrain.clearance.orders().size();}
    // Include suspended orders. In particular a sector under fire can have no reachable tasks.
    private List<Row> terrainQueue(boolean commands) {
        var rows=new ArrayList<Row>();
        for(int id:terrain.roads.active().stream().sorted().toList()) {
            var job=shipment(id);
            String label=taskName(id)+" · "+job.road.x()+" "+job.road.z()+" · "+crewStatus(id);
            if(commands)label+=" · /lb works road cancel "+terrain.roads.revision()+" "+id;
            rows.add(new Row(job.priority,label));
        }
        for(var order:terrain.clearance.orders()) {
            int id=-order.id();
            String label=taskName(id)+" · "+terrainStatus.getOrDefault(id,
                    ru("lastbahmut.01.clearance."+order.status().name().toLowerCase(java.util.Locale.ROOT)));
            if(commands && order.remaining()>0)
                label+=" · /lb works clearance cancel "+terrain.clearance.revision()+" "+order.id();
            rows.add(new Row(order.priority(),label));
        }
        rows.sort(java.util.Comparator.comparingInt(Row::priority));
        return rows;
    }

    int freeableCrew(Match m,ServerPlayer p) {
        if(!designer(p,m) || crew.size()==1 && crew.wagon.load()>0)return 0;
        return crew.size();
    }

    String releaseBuilder(ServerLevel level,ServerPlayer p,Match m,int next) {
        if(next<0 || next+1!=freeableCrew(m,p))return ru("lastbahmut.01.crew.changed");
        return manage(level,p,m,new String[]{"works","crew",Integer.toString(next)});
    }

    private String manage(ServerLevel level,ServerPlayer p,Match m,String[] args) {
        if(args.length>1 && (args[1].equals("road") || args[1].equals("clearance")))
            return terrain.execute(level,p,m,java.util.Arrays.copyOfRange(args,1,args.length));
        if(args.length==2 && (args[1].equals("shelter") || args[1].equals("resume"))) {
            if(!designer(p,m))return ru("lastbahmut.01.crew.lead");
            crew.recall(args[1].equals("shelter"));
            if(crew.recalled())terrain.stop();
            return ru.lastbahmut.maps.TerrainText.format(p.clientInformation().language(),
                    crew.recalled()?"lastbahmut.01.crew.shelter":"lastbahmut.01.crew.resume");
        }
        if(args.length==3 && args[1].equals("unmark")) {
            String id=Match.id(p);
            var first=stakes.get(id);
            if(first==null || first.expires()<=m.time() || first.expires()!=Long.parseLong(args[2]))
                return ru("lastbahmut.01.crew.new_stake");
            stakes.remove(id);
            return ru("lastbahmut.01.crew.removed");
        }
        if(args.length>1 && (args[1].equals("mark") || args[1].equals("dig")))
            return stake(level,p,m,args);
        if(args.length==3 && args[1].equals("crew")) {
            if(!designer(p,m))return ru("lastbahmut.01.crew.lead");
            int previous=crew.size();
            String result=crew.resize(Integer.parseInt(args[2]),m);
            if(crew.size()<previous)terrain.stop();
            for(var job:deliveries()) if(job.delivery!=null && job.delivery.carrier()>=crew.size()) {
                job.delivery.release();
                job.status=job.delivery.status();
            }
            return result;
        }
        if(args.length>1 && args[1].equals("load"))return stock(p,m,args);
        int count=jobs.size()+terrainCount();
        if(count==0) return ru("lastbahmut.01.crew.empty");
        if(args.length==1 || args.length==2 && args[1].matches("[0-9]+")) {
            int page=args.length==1?1:Integer.parseInt(args[1]);
            int pages=(count+5)/6;
            if(page<1 || page>pages) return ru("lastbahmut.01.crew.pages", pages);
            var out=new StringBuilder(ru("lastbahmut.01.crew.page", page,pages));
            for(var text:queue(page*6,m).subList((page-1)*6,Math.min(count,page*6)))
                out.append("\n").append(text);
            return out.toString();
        }
        boolean assist=args[1].equals("join"), priority=args[1].equals("priority");
        if(priority ? args.length!=4 : args.length>3 || !assist && !args[1].equals("cancel"))
            return ru("lastbahmut.01.crew.usage");
        int id=args.length>2?Integer.parseInt(args[2]):-1;
        if(args.length>2 && id<1) return ru("lastbahmut.01.crew.positive");
        String player=Match.id(p);
        WorkOrder selected=null;
        double nearest=Double.POSITIVE_INFINITY;
        for(var job:jobs) {
            if(id!=-1 && id!=job.id) continue;
            if(!assist) {
                if(!job.canManage(player,id!=-1 && m.lead(p))) continue;
                if(selected==null) selected=job;
                if(player.equals(job.owner)) { selected=job; break; }
            } else {
                var bridge=m.map.point("bridge");
                var site=job.site<0?null:sites.get(job.site);
                double distance=site==null?p.distanceToSqr(bridge.x()+.5,bridge.y(),bridge.z()+.5):site.distance(p);
                String kit=m.s.team.get(player).role();
                if ((site==null || site.complete) && !kit.equals("engineer"))continue;
                if(id==-1 && job.workers.contains(player)) continue;
                if(distance<nearest && distance<=(site==null?144:64)) {selected=job;nearest=distance;}
            }
        }
        if(selected==null) return assist?ru("lastbahmut.01.crew.unsuitable"):ru("lastbahmut.01.crew.missing_job");
        if(assist) return join(selected,p,m);
        if(priority) {
            selected.priority=WorkOrder.checkedPriority(Integer.parseInt(args[3]));
            jobs.sort(WorkOrder.ORDER);
            return ru("lastbahmut.01.crew.new_priority", line(selected));
        }
        boolean construction=selected.site>=0 && !sites.get(selected.site).complete;
        var partial=construction?sites.get(selected.site):null;
        if(partial!=null && partial.progress!=null && partial.progress.started() && busy(level,partial.plan))
            return ru("lastbahmut.01.crew.leave");
        var pickup=selected.delivery;
        if(!selected.cancel(jobs,sites,player,id!=-1 && m.lead(p),construction))
            return ru("lastbahmut.01.crew.finished");
        selected.releaseBridgeCrew(m.campaign);
        String result=selected.paid?ru("lastbahmut.01.crew.spent"):ru("lastbahmut.01.crew.no_charge");
        if(partial!=null && selected.source>=0) {
            var balance=refund(m,selected,pickup,partial.plan.x(),partial.plan.feet(),partial.plan.z());
            result=ru("lastbahmut.01.crew.return", balance.released(),balance.returning(),balance.spent());
        }
        crew.release(selected.id);
        if(partial!=null && partial.progress!=null)partial.progress.rollback(level);
        String text=ru("lastbahmut.01.crew.cancel", selected.id,result);
        m.note(text);
        return text;
    }

    private String stake(ServerLevel level,ServerPlayer p,Match m,String[] args) {
        boolean mark=args[1].equals("mark");
        if((mark?args.length!=6:args.length!=2) || !p.getMainHandItem().is(Items.IRON_SHOVEL)
                || FieldUse.busy(p) || p.isPassenger() || m.s.transport.aboard(p)
                || !p.onGround() || Math.abs(p.getY()-m.map.feet(p.getBlockX(),p.getBlockZ()))>.5)
            return ru("lastbahmut.01.crew.shovel");
        var ray=p.pick(p.blockInteractionRange(),1,false);
        if(!(ray instanceof net.minecraft.world.phys.BlockHitResult hit)
                || hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK
                || hit.getDirection()!=net.minecraft.core.Direction.UP || hit.getBlockPos().getY()+1!=m.map.feet(hit.getBlockPos().getX(),hit.getBlockPos().getZ()))
            return ru("lastbahmut.01.crew.top");
        var pos=hit.getBlockPos();
        int x=pos.getX(),z=pos.getZ();
        if(mark && (!p.isShiftKeyDown() || x!=Integer.parseInt(args[2]) || pos.getY()!=Integer.parseInt(args[3])
                || z!=Integer.parseInt(args[4])))return ru("lastbahmut.01.crew.moved");
        if(x<2 || z<2 || x>=m.map.width()-2 || z>=m.map.length()-2
                || !m.campaign.friendlyAt(x,z) || m.campaign.withdrawal().closed(x,z))
            return ru("lastbahmut.01.crew.friendly");
        String player=Match.id(p);
        stakes.entrySet().removeIf(e->e.getValue().expires()<=m.time() || !m.s.team.containsKey(e.getKey()));
        var first=stakes.get(player);
        if(mark && Long.parseLong(args[5])!=(first==null?0:first.expires()))
            return ru("lastbahmut.01.crew.moved");
        if(mark && first==null) {
            stakes.put(player,new Stake(x,z,m.time()+1200));
            return ru("lastbahmut.01.crew.mark", x,z);
        }
        boolean quick=!mark || first.x()==x && first.z()==z;
        int turn=Math.floorMod(p.getDirection().get2DDataValue()+2,4);
        var stroke=Planner.field(quick?x:first.x(),quick?z:first.z(),x,z,turn);
        if(!quick) {
            if(!designer(p,m))return ru("lastbahmut.01.crew.request");
            if(crew.size()==0)return ru("lastbahmut.01.crew.hire");
            int before=jobs.size();
            String reply=approve(level,p,m,stroke.command(3).split(" "),true);
            if(jobs.size()>before)stakes.remove(player);
            return reply;
        }
        if(sites.size()>=CAP)return ru("lastbahmut.01.crew.limit");
        var plan=stroke.plans().getFirst().at(m.map);
        if(occupied(plan))return ru("lastbahmut.01.crew.occupied");
        String denied=checkSection(level,p,m,plan,false);
        if(denied!=null)return denied;
        for(var cell:plan.cells(1)) {
            if(!m.campaign.friendlyAt(cell.x(),cell.z()) || m.campaign.withdrawal().closed(cell.x(),cell.z()))
                return ru("lastbahmut.01.crew.outside");
            var at=new BlockPos(cell.x(),cell.y(),cell.z());
            if(level.getBlockEntity(at)!=null || !level.getFluidState(at).isEmpty()
                    || cell.y()==plan.feet(cell.x(),cell.z())-3 && !level.getBlockState(at).isSolid())return ru("lastbahmut.01.crew.foundation");
        }
        var site=new Site(plan);
        site.key=++nextOrder;
        site.complete=true;
        site.health=plan.kind().maxHealth;
        sites.add(site);
        Construction.project(level,site,sites);
        stakes.remove(player);
        m.returns.action(m,m.s.team.get(player),ru.lastbahmut.core.ReturnWatch.Action.BUILD);
        return ru("lastbahmut.01.crew.dug", x,z);
    }

    private String build(ServerLevel level,ServerPlayer p,Match m,String[] args,String kit) {
        if(args.length<2 || args.length>4) return ru("lastbahmut.01.crew.types");
        String type=args[1];
        int priority=args.length>2?WorkOrder.checkedPriority(Integer.parseInt(args[2])):3;
        int count=args.length>3?Integer.parseInt(args[3]):1;
        if(!List.of("trench","wall","bunker","gun").contains(type))return ru("lastbahmut.01.crew.at_hq");
        var direction=p.getDirection();
        var plan=Blueprint.ahead(type,p.getBlockX(),p.getBlockZ(),direction.getStepX(),direction.getStepZ());
        if (!plan.kind().canBuild(kit)) return plan.kind()==Kind.GUN?ru("lastbahmut.01.crew.gun_role"):ru("lastbahmut.01.crew.bunker_role");
        if (!p.onGround() || p.getBlockY()!=m.map.feet(p.getBlockX(),p.getBlockZ())) return ru("lastbahmut.01.crew.ground");
        if(count<1 || count>8 || (count>1 && plan.kind()!=Kind.TRENCH)) return ru("lastbahmut.01.crew.trench_limit");
        int accepted=0;
        String reason="";
        for(int i=0;i<count;i++) {
            var section=plan.section(i);
            if(section.kind().cut())section=new Blueprint(section.kind(),section.x(),section.z(),section.forwardX(),section.forwardZ(),4);
            section=section.at(m.map);
            String denied=checkSection(level,p,m,section,count==1);
            if(denied!=null) {reason=denied; break;}
            var job=new WorkOrder(++nextOrder,sites.size(),section.kind().duration,priority,section.kind().cost,Match.id(p));
            job.steel=section.kind().reinforced();
            jobs.add(job);
            var site=new Site(section);
            site.key=job.id;
            sites.add(site);
            accepted++;
        }
        if(accepted==0) return reason;
        jobs.sort(WorkOrder.ORDER);
        m.note(ru("lastbahmut.01.crew.added", plan.kind().title,accepted,plan.x(),plan.z()));
        return ru("lastbahmut.01.crew.approved", accepted,count,priority,reason.isEmpty()?ru("lastbahmut.01.crew.range"):reason);
    }

    private String checkSection(ServerLevel level,ServerPlayer p,Match m,Blueprint plan,boolean allowJoin) {
        if(m.campaign.occupied(plan))return ru("lastbahmut.01.crew.squad");
        if (plan.protects(m.map)) return ru("lastbahmut.01.crew.protected");
        if(Recon.intersects(m,plan))return ru("lastbahmut.01.crew.headquarters");
        if (m.campaign.preparationLeft()>0 && plan.maxZ()>=Grid.depth(m.map.length())) return ru("lastbahmut.01.crew.rear");
        for (int i=0;i<sites.size();i++) {
            Site existing=sites.get(i);
            if (!plan.intersects(existing.plan)) {
                if(Planner.blocksAccess(plan,existing.plan))return ru("lastbahmut.01.crew.overlap");
                continue;
            }
            if (allowJoin && !existing.complete && existing.plan.kind()==plan.kind() && existing.distance(p)<=64) {
                for (WorkOrder job:jobs) if (job.site==i) return join(job,p,m);
            }
            return ru("lastbahmut.01.crew.overlap");
        }
        if (sites.size()>=CAP) return ru("lastbahmut.01.crew.limit");
        return blocked(level,plan);
    }

    private String join(WorkOrder job,ServerPlayer p,Match m) {
        String id=Match.id(p);
        if (job.workers.contains(id)) return ru("lastbahmut.01.crew.already_joined");
        // A missing teammate should not permanently consume one of the three work positions.
        if (job.workers.size()>=3) job.workers.removeIf(worker ->
                !available(p.serverLevel(),p.serverLevel().getServer().getPlayerList()
                        .getPlayer(java.util.UUID.fromString(worker)),m));
        if (job.workers.size()>=3) return ru("lastbahmut.01.crew.full");
        job.workers.add(id);
        return ru("lastbahmut.01.crew.joined", job.id);
    }

    private static boolean busy(ServerLevel level, Blueprint b) {
        int min=b.feet(),max=min;
        for(int x=b.minX();x<=b.maxX();x++)for(int z=b.minZ();z<=b.maxZ();z++) {
            min=Math.min(min,b.feet(x,z));
            max=Math.max(max,b.feet(x,z));
        }
        var area=new AABB(b.minX(),b.kind().cut()?min-2:min,b.minZ(),b.maxX()+1,max+5,b.maxZ()+1);
        return !level.getEntitiesOfClass(LivingEntity.class,area,e -> !e.isSpectator() && e.isAlive() && !e.getTags().contains("lb.builder")).isEmpty();
    }

    private String blocked(ServerLevel level,Blueprint b) {
        if (busy(level,b)) return ru("lastbahmut.01.crew.soldier");
        for(int x=b.minX(); x<=b.maxX(); x++) for(int z=b.minZ(); z<=b.maxZ(); z++) {
            if(terrain.reserved(x,z))return ru("lastbahmut.01.crew.street");
            var pos=new BlockPos(x,b.feet(x,z)-1,z);
            var ground=level.getBlockState(pos);
            if(b.kind().line()) {
                boolean junction=false;
                for(var s:sites)if(s.complete && s.plan.kind().cut() && s.plan.covers(x,z)) {
                    junction=true;
                    break;
                }
                if(junction) {
                    if(b.kind()==Kind.ROOF)for(int y=2;y<=4;y++)
                        if(!level.getBlockState(pos.above(y)).isAir())return ru("lastbahmut.01.crew.roof");
                    continue;
                }
                if(b.kind()==Kind.ROOF)return ru("lastbahmut.01.crew.ditch");
            }
            if(!ground.is(Blocks.GRASS_BLOCK) && !ground.is(Blocks.DIRT) && !ground.is(Blocks.SNOW_BLOCK) && !ground.is(Blocks.PODZOL)
                    && !ground.is(Blocks.COARSE_DIRT)) return ru("lastbahmut.01.crew.free_soil");
            if(b.kind().cut()) {
                var foot=pos.below(2);
                var subsoil=level.getBlockState(pos.below());
                if(!subsoil.is(Blocks.DIRT) && !subsoil.is(Blocks.STONE) && !subsoil.is(Blocks.SNOW_BLOCK)
                        && !subsoil.is(Blocks.ANDESITE))return ru("lastbahmut.01.crew.excavated");
                if(!level.getBlockState(foot).isSolid() || !level.getFluidState(foot).isEmpty()
                        || level.getBlockEntity(foot)!=null)return ru("lastbahmut.01.crew.foundation");
            }
            int rise=b.terraced()?Math.max(0,b.feet()-b.feet(x,z)):0;
            if(rise>0) {
                var footing=b.kind()==Kind.GUN?pos:pos.below();
                if(!level.getBlockState(footing).isSolid() || !level.getFluidState(footing).isEmpty()
                        || level.getBlockEntity(footing)!=null)return ru("lastbahmut.01.crew.foundation");
            }
            for(int y=1;y<=5+rise;y++) if (!level.getBlockState(pos.above(y)).isAir())
                return ru("lastbahmut.01.crew.obstacle");
        }
        return null;
    }

    int refill(ServerPlayer p,Match m,Site site,int supply) {
        if(supply<=0 || site.plan.kind()!=Kind.GUN || !site.complete || site.health!=Kind.GUN.maxHealth
                || site.distance(p)>64 || site.ammunition>=6 || m.campaign.withdrawal().closed(site.plan.x(),site.plan.z()))
            return 0;
        for(var job:jobs)if(job.site>=0 && sites.get(job.site)==site)return 0;
        return Math.min(6-site.ammunition,supply);
    }
    private String refill(ServerPlayer p,Match m,String kit,String[] args) {
        if(args.length!=4 || !args[1].equals("gun"))return "Укажите /lb repair gun номер количество";
        if(!kit.equals("engineer") || p.isPassenger() || m.s.transport.aboard(p))return "Нужен инженер на земле.";
        int key=Integer.parseInt(args[2]), amount=Integer.parseInt(args[3]);
        for(int i=0;i<sites.size();i++) {
            var site=sites.get(i);
            if(site.key!=key)continue;
            int supply=m.campaign.logistics().accessibleBatch(site.plan.x(),site.plan.z(),Item.SHELLS,24);
            if(amount<=0 || refill(p,m,site,supply)!=amount)
                return "Проверьте доступ, боекомплект и расстояние до орудия.";
            var job=new WorkOrder(++nextOrder,i,REPAIR,3,amount,Match.id(p));
            job.refill=amount;
            jobs.add(job);
            jobs.sort(WorkOrder.ORDER);
            return "Пополнение батареи №"+key+" · до "+amount+" снар. Держите топор и ПКМ у орудия.";
        }
        return "Нет такой батареи.";
    }

    private String repair(ServerPlayer p,Match m,String kit) {
        boolean engineer=kit.equals("engineer");
        var bridge=m.map.point("bridge");
        int selected=-2;
        if (m.s.broken && p.distanceToSqr(bridge.x()+0.5,bridge.y(),bridge.z()+0.5)<=144) selected=-1;
        else {
            if(!engineer)return ru("lastbahmut.01.crew.duty_bridge");
            double nearest=64.0;
            for (int i=0;i<sites.size();i++) {
                var s=sites.get(i);
                if (!s.complete || s.distance(p)>nearest) continue;
                if (s.health==s.plan.kind().maxHealth && (s.plan.kind()!=Kind.GUN || s.ammunition==6)) continue;
                selected=i;
                nearest=s.distance(p);
            }
        }
        if (selected==-2) return ru("lastbahmut.01.crew.intact");
        for (var job:jobs) if (job.site==selected) return engineer?join(job,p,m):ru("lastbahmut.01.crew.repairing", line(job));
        int cost=8;
        if (selected>=0) {
            var s=sites.get(selected);
            cost=s.health<s.plan.kind().maxHealth?1:6-s.ammunition;
        }
        WorkOrder job=new WorkOrder(++nextOrder,selected,selected==-1?600:REPAIR,3,cost,Match.id(p));
        if(!engineer && (m.campaign.withdrawal().closed(bridge.x(),bridge.z()) || !job.callBridgeCrew(m.campaign)))
            return ru("lastbahmut.01.crew.bridge_cost");
        if(selected>=0) {
            var site=sites.get(selected);
            if(site.health==site.plan.kind().maxHealth)job.refill=cost;
            if(site.health==0) {
                job.rebuild=true;
                job.total=job.remaining=site.plan.kind().duration*10;
                job.cost=site.plan.kind().cost;
                job.steel=site.plan.kind().reinforced();
            }
        }
        jobs.add(job);
        jobs.sort(WorkOrder.ORDER);
        return job.duty()?ru("lastbahmut.01.crew.bridge_time"):
                ru(selected==-1?"lastbahmut.01.crew.bridge_work":"lastbahmut.01.crew.service");
    }

    String claim(ServerLevel level,ServerPlayer p,Match m) {
        if(siege.captured())return ru("lastbahmut.01.crew.ours");
        var gun=Siege.trophyGun(m.campaign).at(m.map);
        if(p.distanceToSqr(gun.x()+.5,gun.feet(),gun.z()+.5)>36)return ru("lastbahmut.01.crew.battery_range");
        if(sites.size()>=CAP || occupied(gun) || busy(level,gun))return ru("lastbahmut.01.crew.battery_space");
        Site site=siege.claim(level,m);
        if(site==null)return ru("lastbahmut.01.crew.battery_need");
        site.plan=gun;
        site.key=++nextOrder;
        sites.add(site);
        Construction.project(level,site,sites);
        return ru("lastbahmut.01.crew.captured", site.key,site.health,site.ammunition);
    }
    private void loseBattery(ServerLevel level,Match m) {
        int i=0;
        while(i<sites.size() && !sites.get(i).trophy)i++;
        if(i==sites.size())throw new IllegalStateException(ru("lastbahmut.01.crew.lost_record"));
        Site site=sites.remove(i);
        siege.lose(level,m,site);
        int target=i;
        jobs.removeIf(job->job.site==target);
        for(var job:jobs)if(job.site>i)job.site--;
        m.note(ru("lastbahmut.01.crew.battery_lost"));
        m.s.revision++;
    }

    private static boolean restoreSpan(ServerLevel level,Match m) {
        if(!m.s.broken || m.campaign.bridgeOpen())return false;
        var b=m.map.point("bridge");
        int x=b.x(), z=b.z(), r=m.map.bridgeRadius();
        var area=new AABB(x-r,b.y()-1,z-r,x+r+1,b.y(),z+r+1);
        if(!level.getEntitiesOfClass(LivingEntity.class,area,e->!e.isSpectator() && e.isAlive()).isEmpty())return false;
        MapBuilder.setBridge(level,m.map,true);
        m.s.broken=false;
        return true;
    }

    private String perform(ServerLevel level,Match m,TerrainWorks.Task task) {
        if(crew.size()==0)return ru("lastbahmut.01.crew.hire");
        if(crew.recalled())return ru("lastbahmut.01.crew.shelter");
        int x=task.x(),z=task.z();
        if(m.campaign.withdrawal().closed(x,z))return ru("lastbahmut.01.crew.withdrawal");
        if(!m.campaign.friendlyAt(x,z))return ru("lastbahmut.01.crew.lost");
        if(crew.danger(m,x,z))return ru("lastbahmut.01.crew.alarm");
        if(blockedApproach(x,z,m.time()))return task.id()>0 && terrain.issue(task.id())!=RoadNetwork.Issue.NONE
                ?roadIssue(task.id()):ru("lastbahmut.01.crew.detour");
        int jobId=task.id();
        if(jobId>0) {
            var section=shipment(jobId);
            jobId=section.id;
            if(section.delivery!=null) {
                if(ConstructionWagon.needed(section,null))return crew.wagon.progress(section);
                crew.deliver(level,section,null,null,m);
                return section.progress();
            }
        }
        int worker=crew.reach(level,m,task,jobId);
        if(worker==-2)return ru("lastbahmut.01.crew.walking");
        if(worker<0)return blockedApproach(x,z,m.time())?ru("lastbahmut.01.crew.approach"):ru("lastbahmut.01.crew.busy");
        terrain.advance(level,m,task,worker);
        if(task.id()>0 && terrain.issue(task.id())!=RoadNetwork.Issue.NONE) {
            // Let the next job in the queue use this worker while the approach is blocked.
            crew.defer(worker,x,z,m.time());
            return roadIssue(task.id());
        }
        return ru("lastbahmut.01.crew.work");
    }
    private String roadIssue(int id) {
        return ru("lastbahmut.01.road."+terrain.issue(id).name().toLowerCase(java.util.Locale.ROOT));
    }
    private void runTerrain(ServerLevel level,Match m,TerrainWorks.Task task) {
        terrainStatus.put(task.id(),perform(level,m,task));
    }

    void tick(ServerLevel level,Match m) {
        if (m.campaign==null || !m.active() || m.s.paused || m.campaign.finished()) return;
        long now=m.time();
        if(siege.captured() && !m.campaign.batteryAccess(false))loseBattery(level,m);
        siege.tick(level,m,sites,shells);
        if(m.s.broken) m.campaign.bridgeWork(jobs.stream().anyMatch(j->j.site<0) ? null : ()->{
            if(!restoreSpan(level,m))return false;
            m.s.revision++;
            return true;
        });
        var plans=new java.util.HashMap<Blueprint,Integer>();
        var partial=new java.util.HashMap<Blueprint,List<Blueprint.Cell>>();
        for(var site:sites) {
            if(site.complete)plans.put(site.plan,site.health);
            else if(site.progress!=null && site.progress.started())partial.put(site.plan,site.progress.placed(site.plan));
        }
        if(siege.hostileGun()) {
            var enemy=m.campaign.enemyBattery();
            plans.put(new Blueprint(Kind.GUN,enemy.x(),enemy.z(),0,-1).at(m.map),Kind.GUN.maxHealth);
        }
        m.campaign.navigation().works(plans);
        m.campaign.navigation().construction(partial);
        stock.tick(m.campaign.logistics(),m.campaign.navigation(),m::note);
        if(now%200==0)for(int index=0;index<sites.size();index++) {
            Site s=sites.get(index);
            Kind kind=s.plan.kind();
            if(!s.complete || s.health<=0 || s.health>=kind.maxHealth || kind!=Kind.BUNKER && kind!=Kind.FORT)continue;
            int x=s.plan.x(),z=s.plan.z(),key=index;
            if(m.campaign.withdrawal().closed(x,z) || !m.campaign.friendlyAt(x,z) || !m.campaign.engineeringAt(x,z)
                    || jobs.stream().anyMatch(j->j.site==key) || busy(level,s.plan) || !m.campaign.fundWork(1,0))continue;
            s.health=Math.min(s.health+100,kind.maxHealth);
            Construction.project(level,s,sites);
            m.s.revision++;
        }
        prepareQueue();
        terrain.tick(level,m);
        terrainStatus.clear();
        var tasks=terrain.tasks();
        int pending=0;
        crew.begin(level,m,deliveries(),sites);
        var assigned=new HashSet<String>();
        var it=jobs.iterator();
        while(it.hasNext()) {
            WorkOrder job=it.next();
            while(pending<tasks.size() && tasks.get(pending).priority()<job.priority)
                runTerrain(level,m,tasks.get(pending++));
            var bridge=m.map.point("bridge");
            Site site=job.site<0?null:sites.get(job.site);
            int x=site==null?bridge.x():site.plan.x(),z=site==null?bridge.z():site.plan.z();
            int y=site==null?bridge.y():site.plan.feet();
            if(m.campaign.withdrawal().closed(x,z)) { job.status=ru("lastbahmut.01.crew.withdrawal"); continue; }
            var available=new ArrayList<String>(3);
            var engineers=new HashSet<String>();
            boolean digging=site!=null && site.plan.kind().cut() && !site.complete &&
                    job.remaining*5>job.total*3;
            boolean needsEngineer=site==null || site.complete;
            if(!needsEngineer && site.progress==null)site.progress=new Construction();
            for (String id:job.workers) {
                if(!(level.getEntity(java.util.UUID.fromString(id)) instanceof ServerPlayer p))continue;
                if (!available(level,p,m) || p.distanceToSqr(x+0.5,y,z+0.5)>(site==null?144:64)) continue;
                if(!crew.working(id,now,job.id) || FieldUse.busy(p) || p.isShiftKeyDown()
                        || !p.getMainHandItem().is(digging?Items.IRON_SHOVEL:Items.IRON_AXE))continue;
                if(needsEngineer && !m.s.team.get(id).role().equals("engineer"))continue;
                available.add(id);
                if(m.s.team.get(id).role().equals("engineer")) engineers.add(id);
            }
            available.removeIf(assigned::contains);
            if(job.duty())available.add("crew-bridge");
            boolean alarm=crew.danger(m,x,z);
            if(job.delivery!=null && crew.size()>0 && job.remaining<=job.materialLimit()) {
                if(crew.recalled())job.status=ru("lastbahmut.01.crew.shelter");
                else if(alarm)job.status=ru("lastbahmut.01.crew.halt");
                else if(!m.campaign.friendlyAt(x,z))job.status=ru("lastbahmut.01.crew.lost");
                else if(!crew.wagon.carries(job.id) && !job.delivery.picked()
                        && !m.campaign.logistics().supplied(job.delivery.depot()))
                    job.status=ru("lastbahmut.01.crew.access",job.delivery.depot());
                else if(ru.lastbahmut.engineering.ConstructionWagon.needed(job,site.plan))
                    job.status=crew.wagon.progress(job);
                else crew.deliver(level,job,site.plan,site.progress.next(site.plan),m);
                continue;
            }
            // The engineer approves a repair. Hired builders can then work at its edge.
            // Shell loading and the bridge retain their own specialist rules.
            boolean routed=site!=null && job.refill==0 && !alarm && m.campaign.friendlyAt(x,z)
                    && crew.assign(level,job.id,site.plan,site.complete
                            ?new Blueprint.Cell(x,y,z,Blueprint.Material.TIMBER,0)
                            :site.progress.next(site.plan),digging,available,m);
            if(available.isEmpty()) {
                job.status=alarm?ru("lastbahmut.01.crew.alarm"):routed?ru("lastbahmut.01.crew.walking")
                        :crew.recalled()?ru("lastbahmut.01.crew.shelter")
                        :digging?ru("lastbahmut.01.crew.dig"):ru("lastbahmut.01.crew.build");
                continue;
            }
            if(!needsEngineer && (Construction.overlaps(site,sites) || busy(level,site.plan))) {
                job.status=ru("lastbahmut.01.crew.vacate");
                continue;
            }
            if(site!=null && (!needsEngineer && !site.progress.started() || needsEngineer && (!job.paid || job.remaining==0))) {
                var reason=site.complete?(busy(level,site.plan)?ru("lastbahmut.01.crew.vacate"):null):blocked(level,site.plan);
                if(reason!=null) {
                    job.status=reason;
                    continue;
                }
            }
            int before=job.remaining;
            if(job.delivery!=null && crew.size()==0) {
                if(!ConstructionStock.issue(m.campaign.logistics(),job,job.cost+job.steel)) {
                    job.status=ru("lastbahmut.01.crew.isolated");
                    continue;
                }
                job.unload(job.issued-job.unloaded,x+.5,y,z+.5);
            }
            if(!job.paid && job.refill>0) {
                int availableShells=job.refill;
                while(availableShells>0 && !m.campaign.logistics().takeNear(x,z,Item.SHELLS,availableShells,24))
                    availableShells--;
                if(availableShells==0) {
                    job.status=ru("lastbahmut.01.crew.shells");
                    continue;
                }
                job.refill=availableShells;
                job.paid=true;
            }
            if(!job.paid && !m.campaign.fundWork(job.cost,job.steel)) {
                job.status=ru("lastbahmut.01.crew.bill", job.cost,job.steel);
                continue;
            }
            if(!job.paid && !needsEngineer && job.cost+job.steel>0) {
                job.source=0;
                job.issued=job.unloaded=job.cost+job.steel;
                job.dropX=x+.5;
                job.dropY=y;
                job.dropZ=z+.5;
            }
            if(!job.paid && needsEngineer && job.refill==0 && m.s.hamlet.takeTools()) {
                job.total=job.remaining=Math.ceilDiv(job.total,2);
                m.note(ru("lastbahmut.01.crew.tools"));
            }
            job.paid=true;
            boolean finished=job.advance(available,engineers,assigned,ignored->true);
            if(!needsEngineer) {
                crew.strike(level,job.id,site.progress.next(site.plan),digging);
                boolean built=site.progress.advance(level,site,sites,job);
                if(finished && !built)continue;
            }
            if(before>job.remaining && now%10==0) {
                if(needsEngineer)level.sendParticles(ParticleTypes.CRIT,x+0.5,y+.5,z+0.5,4,0.4,0.4,0.4,0.1);
                if(now%20==0) for(String id:available) {
                    if(id.startsWith("crew-"))continue;
                    var worker=level.getServer().getPlayerList().getPlayer(java.util.UUID.fromString(id));
                    if(worker!=null) worker.displayClientMessage(Component.literal(line(job)),true);
                }
            }
            if(!finished) continue;
            if(site==null) {
                if(!restoreSpan(level,m)) {
                    job.status=ru("lastbahmut.01.crew.span");
                    continue;
                }
                m.campaign.bridge(true);
                job.releaseBridgeCrew(m.campaign);
                m.note(ru("lastbahmut.01.crew.restored"));
            } else {
                if(site.complete && busy(level,site.plan)){job.status=ru("lastbahmut.01.crew.vacate");continue;}
                if (!site.complete || job.rebuild) {
                    site.complete=true;
                    site.health=site.plan.kind().maxHealth;
                    if (site.plan.kind()==Kind.GUN)site.ammunition=job.rebuild?0:6;
                } else if(job.refill>0) {
                    site.ammunition=Math.min(6,site.ammunition+job.refill);
                } else if (site.health<site.plan.kind().maxHealth) {
                    site.health=Math.min(site.health+100,site.plan.kind().maxHealth);
                }
                if(needsEngineer)Construction.project(level,site,sites);
                link(m,site);
                site.progress=null;
                m.note(ru("lastbahmut.01.crew.built", site.plan.kind().title,x,z));
            }
            level.playSound(null,x,y,z,SoundEvents.ANVIL_USE,SoundSource.BLOCKS,0.6f,1);
            it.remove();
            m.s.revision++;
        }
        while(pending<tasks.size())runTerrain(level,m,tasks.get(pending++));
        if(supply.tick(m.campaign))m.s.revision++;
        crew.project(level,m);
    }

    boolean impact(ServerLevel level,Match m,Shell.Position pos,int damage) {
        double x=pos.x(),y=pos.y(),z=pos.z();
        boolean hit=false;
        if(Math.abs(y-m.map.feet((int)x,(int)z)-1)<=5 && damage>0)Recon.damage(m,x,z);
        for(var site:sites) {
            if(!site.complete || site.health<=0 || Math.abs(y-site.plan.feet()-1)>5) continue;
            if(Math.hypot(site.plan.x()+0.5-x,site.plan.z()+0.5-z)>site.plan.kind().radius+3) continue;
            hit=true;
            int before=site.health;
            site.health=Math.max(0,site.health-damage);
            if(site.health==0 && site.plan.kind().cut() && busy(level,site.plan)) site.health=1;
            if(site.health==0 && site.plan.kind()==Kind.GUN) site.ammunition=0;
            if(site.health==0) {
                site.basic=site.steel=0;
                link(m,site);
                int index=sites.indexOf(site);
                jobs.removeIf(job->job.site==index);
            }
            Construction.project(level,site,sites);
            var kind=site.plan.kind();
            if ((kind==Kind.BUNKER || kind==Kind.FORT || kind==Kind.STORE)
                    && (site.health==0 || before>kind.maxHealth/2 && site.health<=kind.maxHealth/2))
                SiegeEffects.collapse(level,site.plan,site.health>0);
        }
        if(hit)m.s.revision++;
        return hit;
    }
    String summary() {
        int guns=0,rounds=0;
        for(var site:sites) if(site.complete && site.plan.kind()==Kind.GUN && site.health>0) {
            guns++;
            rounds+=site.ammunition;
        }
        return ru("lastbahmut.01.crew.summary", jobs.size()+terrainCount(),guns,rounds,siege.summary());
    }
}

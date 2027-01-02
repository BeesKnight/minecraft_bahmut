package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashSet;
import ru.lastbahmut.engineering.WorkOrder;
import ru.lastbahmut.engineering.ConstructionStock;
import ru.lastbahmut.engineering.Planner;
import ru.lastbahmut.engineering.Planner.Stake;
import ru.lastbahmut.engineering.FortGarrison;
import ru.lastbahmut.api.Board;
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
            return player.distanceToSqr(plan.x()+0.5,64,plan.z()+0.5);
        }
    }

    private int nextOrder;

    private final List<Site> sites = new ArrayList<>();
    private final List<Shell> shells = new ArrayList<>();
    private final List<WorkOrder> jobs = new ArrayList<>();
    private final ConstructionStock stock=new ConstructionStock();
    private final java.util.Map<String,Stake> stakes=new java.util.HashMap<>();


    private final ConstructionCrew crew=new ConstructionCrew();
    final Siege siege=new Siege();

    void clear() {crew.clear();siege.clear();}
    int builders(){return crew.size()+siege.repairHands()+(int)jobs.stream().filter(WorkOrder::duty).count();}
    ru.lastbahmut.transport.PassengerTrip.Vehicle passengerVehicle(){return crew.wagon.passengerVehicle();}
    void restore(Match m) {
        prepareQueue();
        var carriers=new HashSet<Integer>();
        for(var job:jobs) if(job.delivery!=null) {
            int carrier=job.delivery.carrier();
            if(!job.paid || job.remaining>job.total || job.cost<=0 && job.steel<=0
                    || job.unloaded<0 || job.unloaded>=job.cost+job.steel
                    || job.remaining<job.materialLimit()
                    || job.site<0 || job.site>=sites.size() || sites.get(job.site).complete
                    || !job.delivery.valid(m.map,crew.size()) || carrier>=0 && !carriers.add(carrier))
                throw new IllegalStateException("Неверная запись о доставке материалов");
        }
        crew.wagon.validate(m.map,jobs,crew.size());
        if(m.campaign!=null)stock.validate(m.campaign.logistics(),m.map,jobs);
        for(var site:sites)if(site.key==0)site.key=++nextOrder;
        if(sites.size()>CAP || sites.stream().anyMatch(s->s.plan==null || s.key<1 || s.key>nextOrder
                || s.progress!=null && (s.complete || !s.progress.valid(s.plan))
                || (s.trophy ? m.campaign==null || !s.complete || !s.plan.equals(Siege.trophyGun(m.campaign)) : s.plan.protects(m.map))
                || s.health<0 || s.health>s.plan.kind().maxHealth
                || s.ammunition<0 || s.ammunition>6 || s.basic<0 || s.steel<0 || s.basic+s.steel>30)
                || sites.stream().map(s->s.key).distinct().count()!=sites.size()
                || jobs.stream().filter(j->j.site<0).count()>1
                || jobs.stream().anyMatch(j->j.site< -1 || j.site>=sites.size() || j.priority<1 || j.priority>5
                        || j.duty() && (j.site!=-1 || j.cost!=8 || !m.s.broken)))
            throw new IllegalStateException("Invalid construction ledger");
        if(sites.stream().filter(s->s.trophy).count()!=(siege.captured()?1:0))
            throw new IllegalStateException("Дублирование батареи");
        siege.validate(m);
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
        if(args.length!=4 || !designer(p,m))return "Пополнение склада доступно командиру или инженеру.";
        int store=Integer.parseInt(args[2]);
        var l=m.campaign.logistics();
        if(store==0 || !l.supplied(store))return "Полевой склад закрыт или отрезан.";
        boolean steel=args[3].equals("steel");
        if(!steel && !args[3].equals("basic"))return "Укажите basic или steel.";
        var item=steel?Item.REINFORCED:Item.MATERIAL;
        int order=l.order(Logistics.Mode.ONCE,0,store,item,5,5,2,Transport.PORTER,0,Logistics.Path.AUTO,null,15,"");
        return order<0?"Очередь снабжения заполнена.":"Заявка №"+order+" · носильщик доставит 5 ед. на склад №"+store;
    }
    private String approve(ServerLevel level,ServerPlayer p,Match m,String[] args,boolean field) {
        if(!designer(p,m))return "Утверждает ведущий, офицер или инженер.";
        Planner.Stroke stroke=Planner.parse(args);
        int priority=Integer.parseInt(args[7]);
        int depot=args.length==9?Integer.parseInt(args[8]):0;
        var c=m.campaign;
        var l=c.logistics();
        if(!l.supplied(depot))return "Склад закрыт или отрезан.";
        if(field && !stroke.accessible((x,z)->c.friendlyAt(x,z) && !c.withdrawal().closed(x,z)))
            return "Проверьте снабжение и контроль по всей линии.";
        var source=l.available(depot);
        var quote=Planner.quote(stroke,m.map,plots(),source.getOrDefault(Item.MATERIAL,0),
                source.getOrDefault(Item.REINFORCED,0),plan->{
            if(c.preparationLeft()>0 && plan.maxZ()>=Grid.depth(m.map.length()))return "Сектор подготовки закрыт";
            if(c.occupied(plan))return "На участке отряд";
            if(Recon.intersects(m,plan))return "На участке штаб";
            if(!c.friendlyAt(plan.x(),plan.z()))return "Нужен контроль участка и снабжение";
            return blocked(level,plan);
        });
        String refusal=quote.refusal(field);
        if(!refusal.isEmpty())return refusal;
        if(sites.size()+quote.accepted()>CAP)return "Достигнут предел полевых объектов.";
        var bill=new java.util.EnumMap<Item,Integer>(Item.class);
        if(quote.basic()>0)bill.put(Item.MATERIAL,quote.basic());
        if(quote.steel()>0)bill.put(Item.REINFORCED,quote.steel());
        var pickup=l.store(depot);
        if(pickup==null || !bill.isEmpty() && !l.reserve(depot,bill))return "Не хватает материалов.";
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
        String report="Принято секций "+quote.accepted()+"/"+quote.parts().size()+" · бронь "+quote.basic()+" + "+quote.steel()+" усил.";
        m.note(report+" X "+stroke.x()+" Z "+stroke.z());
        return report+(quote.reason().isBlank()?"":" "+quote.reason());
    }

    void marks(List<Board.Mark> out,int x,int z,ru.lastbahmut.campaign.Campaign campaign,Board.Workshop workshop) {
        siege.marks(out,x,z,campaign);
        for(var cargo:stock.returns().stream().limit(12).toList())out.add(new Board.Mark((int)cargo.x(),(int)cargo.z(),
                cargo.title(),0xffe6b874,"work"));
        if(crew.wagon.running())out.add(new ru.lastbahmut.api.Board.Mark((int)crew.wagon.x(),(int)crew.wagon.z(),
                "Строительная повозка · "+crew.wagon.status(),0xffe6b874,"work"));
        var first=workshop.stake();
        if(first!=null)out.add(new Board.Mark(first.x(),first.z(),"Начало окопа",0xfff3cf80,"work"));
        workshop.plots().stream().sorted(java.util.Comparator.comparingDouble(s ->
                Math.hypot(s.plan().x()-x,s.plan().z()-z))).limit(36).forEach(s -> {
            var plan=s.plan();
            String label=plan.kind().title+(s.ready()?" · "+s.health()+" прочн.":" · план");
            if(!s.garrison().isEmpty())label+=" · "+s.garrison();
            out.add(new Board.Mark(plan.x(),plan.z(),label,s.ready()?0xff86d3d5:0xfff3cf80,"work"));
        });
    }

    String execute(ServerLevel level, ServerPlayer player, Match m, String[] args) {
        if (!m.active() || m.campaign==null || m.s.paused || m.campaign.paused() || m.campaign.finished())
            return "Полевые работы доступны в действующей кампании.";
        if (!available(level,player,m)) return "Строительство и огонь сейчас недоступны.";
        prepareQueue();
        String kit=m.s.team.get(Match.id(player)).role();
        if(args.length==0) return "Не указан вид работ.";
        try {
            return switch(args[0]) {
                case "build" -> build(level,player,m,args,kit);
                case "plan" -> approve(level,player,m,args,false);
                case "works" -> manage(level,player,m,args);
                case "fire" -> siege.execute(level,player,m,args,sites);
                case "repair" -> args.length==1 ? repair(player,m,kit) : refill(player,m,kit,args);
                default -> "Неизвестный приказ строителям.";
            };
        } catch (NumberFormatException e) {
            return "Укажите целые числа.";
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
        String label=site==null?(job.duty()?"Мост · дежурная бригада":"Мост"):(site.complete?"Ремонт ":"")+site.plan.kind().title;
        return "№"+job.id+" П"+job.priority+" "+label+" "+job.percent()+"% · "+job.progress();
    }

    List<String> queue(int count) {
        prepareQueue();
        return jobs.stream().limit(count).map(this::line).toList();
    }

    int freeableCrew(Match m,ServerPlayer p) {
        if(!designer(p,m) || crew.size()==1 && crew.wagon.load()>0)return 0;
        return crew.size();
    }

    String releaseBuilder(ServerLevel level,ServerPlayer p,Match m,int next) {
        if(next<0 || next+1!=freeableCrew(m,p))return "Бригада уже изменилась.";
        return manage(level,p,m,new String[]{"works","crew",Integer.toString(next)});
    }

    private String manage(ServerLevel level,ServerPlayer p,Match m,String[] args) {
        if(args.length==3 && args[1].equals("unmark")) {
            String id=Match.id(p);
            var first=stakes.get(id);
            if(first==null || first.expires()<=m.time() || first.expires()!=Long.parseLong(args[2]))
                return "Метка изменилась. Проверьте карту.";
            stakes.remove(id);
            return "Начало окопа снято.";
        }
        if(args.length>1 && (args[1].equals("mark") || args[1].equals("dig")))
            return stake(level,p,m,args);
        if(args.length==3 && args[1].equals("crew")) {
            if(!designer(p,m))return "Назначает командир или инженер.";
            String result=crew.resize(Integer.parseInt(args[2]),m);
            for(var job:jobs) if(job.delivery!=null && job.delivery.carrier()>=crew.size()) {
                job.delivery.release();
                job.status=job.delivery.status();
            }
            return result;
        }
        if(args.length>1 && args[1].equals("load"))return stock(p,m,args);
        if(jobs.isEmpty()) return "Нет незавершённых работ.";
        if(args.length==1 || args.length==2 && args[1].matches("[0-9]+")) {
            int page=args.length==1?1:Integer.parseInt(args[1]);
            int pages=(jobs.size()+5)/6;
            if(page<1 || page>pages) return "Страницы от 1 до "+pages+".";
            var out=new StringBuilder("Работы · "+page+"/"+pages);
            for(var job:jobs.subList((page-1)*6,Math.min(jobs.size(),page*6))) {
                var plan=job.site<0?null:sites.get(job.site).plan;
                var bridge=m.map.point("bridge");
                out.append("\n").append(line(job)).append(" · ").append(plan==null?bridge.x():plan.x())
                        .append(" ").append(plan==null?bridge.z():plan.z());
            }
            return out.toString();
        }
        boolean assist=args[1].equals("join"), priority=args[1].equals("priority");
        if(priority ? args.length!=4 : args.length>3 || !assist && !args[1].equals("cancel"))
            return "works [страница], join [номер], cancel [номер], priority номер 1–5.";
        int id=args.length>2?Integer.parseInt(args[2]):-1;
        if(args.length>2 && id<1) return "Номер работы должен быть положительным.";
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
                double distance=site==null?p.distanceToSqr(bridge.x()+.5,64,bridge.z()+.5):site.distance(p);
                String kit=m.s.team.get(player).role();
                if ((site==null || site.complete) && !kit.equals("engineer"))continue;
                if(id==-1 && job.workers.contains(player)) continue;
                if(distance<nearest && distance<=(site==null?144:64)) {selected=job;nearest=distance;}
            }
        }
        if(selected==null) return assist?"Нет подходящей работы рядом для вашего класса.":"Работа не найдена или нет прав.";
        if(assist) return join(selected,p,m);
        if(priority) {
            selected.priority=WorkOrder.checkedPriority(Integer.parseInt(args[3]));
            jobs.sort(WorkOrder.ORDER);
            return "Приоритет изменён. "+line(selected);
        }
        boolean construction=selected.site>=0 && !sites.get(selected.site).complete;
        var partial=construction?sites.get(selected.site):null;
        if(partial!=null && partial.progress!=null && partial.progress.started() && busy(level,partial.plan))
            return "Попросите бойцов освободить стройку перед отменой.";
        var pickup=selected.delivery;
        if(!selected.cancel(jobs,sites,player,id!=-1 && m.lead(p),construction))
            return "Эту работу уже завершили или отменили.";
        selected.releaseBridgeCrew(m.campaign);
        String result=selected.paid?" Вложенные материалы израсходованы.":" Списаний нет.";
        if(partial!=null && selected.source>=0) {
            double x=partial.plan.x()+.5,z=partial.plan.z()+.5;
            boolean wagon=crew.wagon.carries(selected.id);
            var balance=stock.cancel(m.campaign.logistics(),selected,x,z,
                    wagon?crew.wagon.x():pickup==null?x:pickup.x(),wagon?crew.wagon.z():pickup==null?z:pickup.z());
            result=" Снято с брони "+balance.released()+" · в обратном пути "+balance.returning()
                    +" · уложено "+balance.spent();
        }
        crew.release(selected.id);
        if(partial!=null && partial.progress!=null)partial.progress.rollback(level);
        String text="Отменена работа №"+selected.id+"."+result;
        m.note(text);
        return text;
    }

    private String stake(ServerLevel level,ServerPlayer p,Match m,String[] args) {
        boolean mark=args[1].equals("mark");
        if((mark?args.length!=6:args.length!=2) || !p.getMainHandItem().is(Items.IRON_SHOVEL)
                || FieldUse.busy(p) || p.isPassenger() || m.s.transport.aboard(p)
                || !p.onGround() || Math.abs(p.getY()-64)>.5)
            return "Встаньте на поверхность с железной лопатой.";
        var ray=p.pick(p.blockInteractionRange(),1,false);
        if(!(ray instanceof net.minecraft.world.phys.BlockHitResult hit)
                || hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK
                || hit.getDirection()!=net.minecraft.core.Direction.UP || hit.getBlockPos().getY()!=63)
            return "Укажите верхнюю грань грунта.";
        var pos=hit.getBlockPos();
        int x=pos.getX(),z=pos.getZ();
        if(mark && (!p.isShiftKeyDown() || x!=Integer.parseInt(args[2]) || pos.getY()!=Integer.parseInt(args[3])
                || z!=Integer.parseInt(args[4])))return "Метка изменилась. Укажите точку заново.";
        if(x<2 || z<2 || x>=m.map.width()-2 || z>=m.map.length()-2
                || !m.campaign.friendlyAt(x,z) || m.campaign.withdrawal().closed(x,z))
            return "Выберите снабжаемый участок своего фронта.";
        String player=Match.id(p);
        stakes.entrySet().removeIf(e->e.getValue().expires()<=m.time() || !m.s.team.containsKey(e.getKey()));
        var first=stakes.get(player);
        if(mark && Long.parseLong(args[5])!=(first==null?0:first.expires()))
            return "Метка изменилась. Укажите точку заново.";
        if(mark && first==null) {
            stakes.put(player,new Stake(x,z,m.time()+1200));
            return "Начало "+x+" / "+z+" · повторите здесь для укрытия или на конце прямой линии.";
        }
        boolean quick=!mark || first.x()==x && first.z()==z;
        int turn=Math.floorMod(p.getDirection().get2DDataValue()+2,4);
        var stroke=Planner.field(quick?x:first.x(),quick?z:first.z(),x,z,turn);
        if(!quick) {
            if(!designer(p,m))return "Запрос бригаде отдаёт командир, офицер или инженер.";
            if(crew.size()==0)return "Сначала назначьте бригаду в штабе.";
            int before=jobs.size();
            String reply=approve(level,p,m,stroke.command(3).split(" "),true);
            if(jobs.size()>before)stakes.remove(player);
            return reply;
        }
        if(sites.size()>=CAP)return "Достигнут предел полевых объектов.";
        var plan=stroke.plans().getFirst();
        if(occupied(plan))return "Место уже занято.";
        String denied=checkSection(level,p,m,plan,false);
        if(denied!=null)return denied;
        for(var cell:plan.cells(1)) {
            if(!m.campaign.friendlyAt(cell.x(),cell.z()) || m.campaign.withdrawal().closed(cell.x(),cell.z()))
                return "Укрытие выходит за пределы своего участка.";
            var at=new BlockPos(cell.x(),cell.y(),cell.z());
            if(level.getBlockEntity(at)!=null || !level.getFluidState(at).isEmpty()
                    || cell.y()==61 && !level.getBlockState(at).isSolid())return "Под укрытием нет опоры.";
        }
        var site=new Site(plan);
        site.key=++nextOrder;
        site.complete=true;
        site.health=plan.kind().maxHealth;
        sites.add(site);
        Construction.project(level,site,sites);
        stakes.remove(player);
        m.returns.action(m,m.s.team.get(player),ru.lastbahmut.core.ReturnWatch.Action.BUILD);
        return "Укрытие готово · "+x+" / "+z;
    }

    private String build(ServerLevel level,ServerPlayer p,Match m,String[] args,String kit) {
        if(args.length<2 || args.length>4) return "Укажите trench, wall, bunker или gun.";
        String type=args[1];
        int priority=args.length>2?WorkOrder.checkedPriority(Integer.parseInt(args[2])):3;
        int count=args.length>3?Integer.parseInt(args[3]):1;
        if(!List.of("trench","wall","bunker","gun").contains(type))return "Этот объект размещают через штаб.";
        var direction=p.getDirection();
        var plan=Blueprint.ahead(type,p.getBlockX(),p.getBlockZ(),direction.getStepX(),direction.getStepZ());
        if (!plan.kind().canBuild(kit)) return plan.kind()==Kind.GUN?"Орудие строит инженер или сапёр.":"Для бункера нужен инженер.";
        if (!p.onGround() || p.getBlockY()!=64) return "Встаньте на ровную землю на высоте 64.";
        if(count<1 || count>8 || (count>1 && plan.kind()!=Kind.TRENCH)) return "Только окоп строится линией до 8 секций.";
        int accepted=0;
        String reason="";
        for(int i=0;i<count;i++) {
            var section=plan.section(i);
            if(section.kind().cut())section=new Blueprint(section.kind(),section.x(),section.z(),section.forwardX(),section.forwardZ(),4);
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
        m.note(plan.kind().title+" · в очереди "+accepted+" у "+plan.x()+" "+plan.z());
        return "Добавлено "+accepted+"/"+count+" · П"+priority+". "+(reason.isEmpty()?"Работайте в радиусе 8 блоков.":reason);
    }

    private String checkSection(ServerLevel level,ServerPlayer p,Match m,Blueprint plan,boolean allowJoin) {
        if(m.campaign.occupied(plan))return "На участке отряд.";
        if (plan.protects(m.map)) return "Нельзя перекрывать дорогу, цель, границу или вход.";
        if(Recon.intersects(m,plan))return "На участке штаб.";
        if (m.campaign.preparationLeft()>0 && plan.maxZ()>=Grid.depth(m.map.length())) return "До наступления стройте в тылу.";
        for (int i=0;i<sites.size();i++) {
            Site existing=sites.get(i);
            if (!plan.intersects(existing.plan)) continue;
            if (allowJoin && !existing.complete && existing.plan.kind()==plan.kind() && existing.distance(p)<=64) {
                for (WorkOrder job:jobs) if (job.site==i) return join(job,p,m);
            }
            return "Чертёж пересекает другую секцию.";
        }
        if (sites.size()>=CAP) return "Достигнут предел полевых объектов.";
        return blocked(level,plan);
    }

    private String join(WorkOrder job,ServerPlayer p,Match m) {
        String id=Match.id(p);
        if (job.workers.contains(id)) return "Вы уже работаете на этой секции.";
        // A missing teammate should not permanently consume one of the three work positions.
        if (job.workers.size()>=3) job.workers.removeIf(worker ->
                !available(p.serverLevel(),p.serverLevel().getServer().getPlayerList()
                        .getPlayer(java.util.UUID.fromString(worker)),m));
        if (job.workers.size()>=3) return "Участок уже занят тремя бойцами.";
        job.workers.add(id);
        return "Вы в бригаде на работе №"+job.id+".";
    }

    private static boolean busy(ServerLevel level, Blueprint b) {
        int height=5;
        var area=new AABB(b.minX(),b.kind().cut()?62:64,b.minZ(),b.maxX()+1,64+height,b.maxZ()+1);
        return !level.getEntitiesOfClass(LivingEntity.class,area,e -> !e.isSpectator() && e.isAlive() && !e.getTags().contains("lb.builder")).isEmpty();
    }

    private String blocked(ServerLevel level,Blueprint b) {
        if (busy(level,b)) return "Место занято бойцом.";
        for(int x=b.minX(); x<=b.maxX(); x++) for(int z=b.minZ(); z<=b.maxZ(); z++) {
            var pos=new BlockPos(x,63,z);
            var ground=level.getBlockState(pos);
            if(b.kind().line()) {
                boolean junction=false;
                for(var s:sites)if(s.complete && s.plan.kind().cut() && s.plan.covers(x,z)) {
                    junction=true;
                    break;
                }
                if(junction) {
                    if(b.kind()==Kind.ROOF && !level.getBlockState(pos.above(2)).isAir())return "Перекрытие занято.";
                    continue;
                }
                if(b.kind()==Kind.ROOF)return "Нет траншеи.";
            }
            if(!ground.is(Blocks.GRASS_BLOCK) && !ground.is(Blocks.DIRT) && !ground.is(Blocks.SNOW_BLOCK) && !ground.is(Blocks.PODZOL)
                    && !ground.is(Blocks.COARSE_DIRT)) return "Выберите свободный участок грунта.";
            if(b.kind().cut()) {
                var foot=pos.below(2);
                if(!level.getBlockState(pos.below()).is(Blocks.DIRT))return "Грунт уже вскрыт или укреплён.";
                if(!level.getBlockState(foot).isSolid() || !level.getFluidState(foot).isEmpty()
                        || level.getBlockEntity(foot)!=null)return "Под укрытием нет опоры.";
            }
            for(int y=1;y<=5;y++) if (!level.getBlockState(pos.above(y)).isAir())
                return "На участке есть препятствие.";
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
        if (m.s.broken && p.distanceToSqr(bridge.x()+0.5,64,bridge.z()+0.5)<=144) selected=-1;
        else {
            if(!engineer)return "Дежурная бригада чинит только мост. Подойдите к пролёту на 12 блоков.";
            double nearest=64.0;
            for (int i=0;i<sites.size();i++) {
                var s=sites.get(i);
                if (!s.complete || s.distance(p)>nearest) continue;
                if (s.health==s.plan.kind().maxHealth && (s.plan.kind()!=Kind.GUN || s.ammunition==6)) continue;
                selected=i;
                nearest=s.distance(p);
            }
        }
        if (selected==-2) return "Рядом нет повреждений или батарей с неполным боекомплектом.";
        for (var job:jobs) if (job.site==selected) return engineer?join(job,p,m):"Уже ремонтируют · "+line(job);
        int cost=8;
        if (selected>=0) {
            var s=sites.get(selected);
            cost=s.health<s.plan.kind().maxHealth?1:6-s.ammunition;
        }
        WorkOrder job=new WorkOrder(++nextOrder,selected,selected==-1?600:REPAIR,3,cost,Match.id(p));
        if(!engineer && (m.campaign.withdrawal().closed(bridge.x(),bridge.z()) || !job.callBridgeCrew(m.campaign)))
            return "Для ремонта моста нужны 8 материалов, 1 свободный рабочий и доступ к пролёту.";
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
        return job.duty()?"Мост · дежурная бригада · 8 материалов · 60 с":
                (selected==-1?"Восстанавливаем мост. ":"Обслуживаем объект. ")+"Оставайтесь рядом.";
    }

    String claim(ServerLevel level,ServerPlayer p,Match m) {
        if(siege.captured())return "Батарея уже наша";
        var gun=Siege.trophyGun(m.campaign);
        if(p.distanceToSqr(gun.x()+.5,64,gun.z()+.5)>36)return "Подойдите к батарее на шесть блоков";
        if(sites.size()>=CAP || occupied(gun) || busy(level,gun))return "Освободите место вокруг батареи";
        Site site=siege.claim(level,m);
        if(site==null)return "Нужны контроль сектора, снабжение и осмотр знамени";
        site.key=++nextOrder;
        sites.add(site);
        Construction.project(level,site,sites);
        return "Трофейная батарея №"+site.key+" · прочность "+site.health+" · снаряды "+site.ammunition;
    }
    private void loseBattery(ServerLevel level,Match m) {
        int i=0;
        while(i<sites.size() && !sites.get(i).trophy)i++;
        if(i==sites.size())throw new IllegalStateException("Утеряна запись батареи");
        Site site=sites.remove(i);
        siege.lose(level,m,site);
        int target=i;
        jobs.removeIf(job->job.site==target);
        for(var job:jobs)if(job.site>i)job.site--;
        m.note("Контроль над трофейной батареей потерян");
        m.s.revision++;
    }

    private static boolean restoreSpan(ServerLevel level,Match m) {
        if(!m.s.broken || m.campaign.bridgeOpen())return false;
        var b=m.map.point("bridge");
        int x=b.x(), z=b.z(), r=m.map.bridgeRadius();
        var area=new AABB(x-r,63,z-r,x+r+1,64,z+r+1);
        if(!level.getEntitiesOfClass(LivingEntity.class,area,e->!e.isSpectator() && e.isAlive()).isEmpty())return false;
        MapBuilder.setBridge(level,m.map,true);
        m.s.broken=false;
        return true;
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
            plans.put(new Blueprint(Kind.GUN,enemy.x(),enemy.z(),0,-1),Kind.GUN.maxHealth);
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
        crew.begin(level,m,jobs,sites);
        if(jobs.isEmpty()){crew.project(level,m);return;}
        var assigned=new HashSet<String>();
        var it=jobs.iterator();
        while(it.hasNext()) {
            WorkOrder job=it.next();
            var bridge=m.map.point("bridge");
            Site site=job.site<0?null:sites.get(job.site);
            int x=site==null?bridge.x():site.plan.x(),z=site==null?bridge.z():site.plan.z();
            if(m.campaign.withdrawal().closed(x,z)) { job.status="Отход базы"; continue; }
            var available=new ArrayList<String>(3);
            var engineers=new HashSet<String>();
            boolean digging=site!=null && site.plan.kind().cut() && !site.complete &&
                    job.remaining*5>job.total*3;
            boolean needsEngineer=site==null || site.complete;
            if(!needsEngineer && site.progress==null)site.progress=new Construction();
            for (String id:job.workers) {
                if(!(level.getEntity(java.util.UUID.fromString(id)) instanceof ServerPlayer p))continue;
                if (!available(level,p,m) || p.distanceToSqr(x+0.5,64,z+0.5)>(site==null?144:64)) continue;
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
                if(alarm)job.status="Тревога · доставка приостановлена";
                else if(!m.campaign.friendlyAt(x,z))job.status="Нет контроля стройки";
                else if(!crew.wagon.carries(job.id) && !job.delivery.picked()
                        && !m.campaign.logistics().supplied(job.delivery.depot()))
                    job.status="Нет доступа к складу №"+job.delivery.depot();
                else if(ru.lastbahmut.engineering.ConstructionWagon.needed(job,site.plan))
                    job.status=crew.wagon.progress(job);
                else crew.deliver(level,job,site.plan,site.progress.next(site.plan),m);
                continue;
            }
            boolean routed=!needsEngineer && !alarm && m.campaign.friendlyAt(x,z)
                    && crew.assign(level,job.id,site.plan,site.progress.next(site.plan),digging,available,m);
            if(available.isEmpty()) {
                job.status=alarm?"Тревога":routed?"Бригада идёт":digging?"Лопата · держите ПКМ":"Топор · держите ПКМ";
                continue;
            }
            if(!needsEngineer && (Construction.overlaps(site,sites) || busy(level,site.plan))) {
                job.status="Освободите участок";
                continue;
            }
            if(site!=null && (!needsEngineer && !site.progress.started() || needsEngineer && (!job.paid || job.remaining==0))) {
                var reason=site.complete?(busy(level,site.plan)?"Освободите участок":null):blocked(level,site.plan);
                if(reason!=null) {
                    job.status=reason;
                    continue;
                }
            }
            int before=job.remaining;
            if(job.delivery!=null && crew.size()==0) {
                if(!ConstructionStock.issue(m.campaign.logistics(),job,job.cost+job.steel)) {
                    job.status="Склад отрезан";
                    continue;
                }
                job.unloaded=job.issued;
                job.delivery=null;
            }
            if(!job.paid && job.refill>0) {
                int availableShells=job.refill;
                while(availableShells>0 && !m.campaign.logistics().takeNear(x,z,Item.SHELLS,availableShells,24))
                    availableShells--;
                if(availableShells==0) {
                    job.status="Нужны снаряды на складе в радиусе 24 блоков";
                    continue;
                }
                job.refill=availableShells;
                job.paid=true;
            }
            if(!job.paid && !m.campaign.fundWork(job.cost,job.steel)) {
                job.status="Нужно "+job.cost+" + "+job.steel+" усил.";
                continue;
            }
            if(!job.paid && !needsEngineer && job.cost+job.steel>0) {
                job.source=0;
                job.issued=job.unloaded=job.cost+job.steel;
            }
            if(!job.paid && needsEngineer && job.refill==0 && m.s.hamlet.takeTools()) {
                job.total=job.remaining=Math.ceilDiv(job.total,2);
                m.note("Инструменты хутора · ремонт вдвое быстрее");
            }
            job.paid=true;
            boolean finished=job.advance(available,engineers,assigned,ignored->true);
            if(!needsEngineer) {
                crew.strike(level,job.id,site.progress.next(site.plan),digging);
                boolean built=site.progress.advance(level,site,sites,job);
                if(finished && !built)continue;
            }
            if(before>job.remaining && now%10==0) {
                if(needsEngineer)level.sendParticles(ParticleTypes.CRIT,x+0.5,64.5,z+0.5,4,0.4,0.4,0.4,0.1);
                if(now%20==0) for(String id:available) {
                    if(id.startsWith("crew-"))continue;
                    var worker=level.getServer().getPlayerList().getPlayer(java.util.UUID.fromString(id));
                    if(worker!=null) worker.displayClientMessage(Component.literal(line(job)),true);
                }
            }
            if(!finished) continue;
            if(site==null) {
                if(!restoreSpan(level,m)) {
                    job.status="Освободите пролёт";
                    continue;
                }
                m.campaign.bridge(true);
                job.releaseBridgeCrew(m.campaign);
                m.note("Мост восстановлен.");
            } else {
                if(site.complete && busy(level,site.plan)){job.status="Освободите участок";continue;}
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
                m.note(site.plan.kind().title+" · готово "+x+" "+z);
            }
            level.playSound(null,x,64,z,SoundEvents.ANVIL_USE,SoundSource.BLOCKS,0.6f,1);
            it.remove();
            m.s.revision++;
        }
        crew.project(level,m);
    }

    boolean impact(ServerLevel level,Match m,Shell.Position pos,int damage) {
        double x=pos.x(),y=pos.y(),z=pos.z();
        boolean hit=false;
        if(Math.abs(y-65)<=5 && damage>0)Recon.damage(m,x,z);
        for(var site:sites) {
            if(!site.complete || site.health<=0 || Math.abs(y-65)>5) continue;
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
        return "Стройки "+jobs.size()+" · орудия "+guns+" · снаряды "+rounds+" · "+siege.summary();
    }
}

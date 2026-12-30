package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashSet;
import ru.lastbahmut.engineering.WorkOrder;
import ru.lastbahmut.engineering.Planner;
import ru.lastbahmut.api.Board;
import net.minecraft.world.item.Items;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Blueprint.Kind;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.platform.map.MapBuilder;

/** Serialized in Match.State. World and player references may only live on the tick stack. */
final class FieldWorks {
    private static final int CAP = 512;
    private static final int REPAIR = 200;
    private static final int WRITE = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    static final class Site {
        Blueprint plan;
        boolean complete;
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


    private final ConstructionCrew crew=new ConstructionCrew();
    final Siege siege=new Siege();

    void clear() {crew.clear();siege.clear();}
    int builders(){return crew.size();}
    void restore(Match m) {
        prepareQueue();
        for(var site:sites)if(site.key==0)site.key=++nextOrder;
        if(sites.size()>CAP || sites.stream().anyMatch(s->s.plan==null || s.key<1 || s.key>nextOrder
                || s.plan.protects(m.map) || s.health<0 || s.health>s.plan.kind().maxHealth
                || s.ammunition<0 || s.ammunition>6 || s.basic<0 || s.steel<0 || s.basic+s.steel>30)
                || sites.stream().map(s->s.key).distinct().count()!=sites.size()
                || jobs.stream().anyMatch(j->j.site< -1 || j.site>=sites.size() || j.priority<1 || j.priority>5))
            throw new IllegalStateException("Invalid construction ledger");
        siege.validate(m);
    }
    boolean occupied(Blueprint b) {return sites.stream().anyMatch(s->s.plan.intersects(b));}
    void labor(ServerPlayer p,Match m,boolean active) {
        crew.hold(Match.id(p),m.time(),active && m.active() && !m.s.paused && m.s.team.containsKey(Match.id(p)));
    }
    private static boolean designer(ServerPlayer p,Match m) {
        return m.lead(p) || switch(m.s.team.get(Match.id(p)).kit) {
            case "engineer","officer" -> true;
            default -> false;
        };
    }
    private List<Planner.Plot> plots() {
        var active=new java.util.HashMap<Integer,WorkOrder>();
        for(var job:jobs)active.put(job.site,job);
        var plots=new ArrayList<Planner.Plot>();
        for(int i=0;i<sites.size();i++) {
            Site site=sites.get(i);
            WorkOrder job=active.get(i);
            plots.add(new Planner.Plot(site.plan,job==null?0:job.id,site.health,job==null?100:job.percent(),site.complete));
        }
        return plots;
    }
    Board.Workshop workshop(ServerPlayer p,Match m) {
        List<Board.Storage> stores=new ArrayList<>();
        var spawn=m.map.spawn(true);
        var c=m.campaign;
        stores.add(new Board.Storage(0,c.materials(),c.reinforced(),spawn.x(),spawn.z()));
        for(var s:sites)if(s.complete && s.health>0 && s.plan.kind()==Kind.STORE)
            stores.add(new Board.Storage(s.key,s.basic,s.steel,s.plan.x(),s.plan.z()));
        int control=0;
        for(int i=0;i<3*m.map.sectors();i++)if(c.friendlyAt(70+180*(i%3),100+200*(i/3)))control|=1<<i;
        return new Board.Workshop(plots(),stores,crew.size(),c.reserve(),control,designer(p,m),c.preparationLeft()>0,
                siege.report(m.time()),siege.batteries(p,m,sites));
    }
    private Site storage(int key) {
        for(var site:sites)if(site.key==key && site.complete && site.health>0 && site.plan.kind()==Kind.STORE)return site;
        throw new IllegalArgumentException("Полевой склад недоступен.");
    }
    private String stock(ServerPlayer p,Match m,String[] args) {
        if(args.length!=4 || !designer(p,m))return "Пополнение склада доступно командиру или инженеру.";
        Site store=storage(Integer.parseInt(args[2]));
        if(!m.campaign.friendlyAt(store.plan.x(),store.plan.z()))return "Склад отрезан.";
        int room=30-store.basic-store.steel;
        int n=Math.min(5,room);
        if(n==0)return "Склад заполнен.";
        boolean steel=args[3].equals("steel");
        if(!steel && !args[3].equals("basic"))return "Укажите basic или steel.";
        if(!m.campaign.fundWork(steel?0:n,steel?n:0))return "Недостаточно материалов в тылу.";
        if(steel)store.steel+=n;
        else store.basic+=n;
        return "Запас склада №"+store.key+" · "+store.basic+" + "+store.steel+" усил.";
    }
    private String approve(ServerLevel level,ServerPlayer p,Match m,String[] args) {
        if(!designer(p,m))return "Утверждает ведущий, офицер или инженер.";
        Planner.Stroke stroke=Planner.parse(args);
        int priority=Integer.parseInt(args[7]);
        int depot=args.length==9?Integer.parseInt(args[8]):0;
        Site source=depot==0?null:storage(depot);
        if(source!=null && !m.campaign.friendlyAt(source.plan.x(),source.plan.z()))return "Полевой склад отрезан.";
        var c=m.campaign;
        var quote=Planner.quote(stroke,m.map,plots(),source==null?c.materials():source.basic,
                source==null?c.reinforced():source.steel,plan->{
            if(c.preparationLeft()>0 && plan.maxZ()>=400)return "Сектор подготовки закрыт";
            if(Recon.intersects(m,plan))return "На участке штаб";
            if(!c.friendlyAt(plan.x(),plan.z()))return "Нужен контроль участка и снабжение";
            return blocked(level,plan);
        });
        if(quote.accepted()==0)return quote.reason()+". Секции не приняты.";
        if(sites.size()+quote.accepted()>CAP)return "Достигнут предел полевых объектов.";
        if(source==null) {
            if(!c.fundWork(quote.basic(),quote.steel()))return "Не хватает материалов.";
        } else {
            source.basic-=quote.basic();
            source.steel-=quote.steel();
        }
        for(var part:quote.parts())if(part.allowed()){
            var job=new WorkOrder(++nextOrder,sites.size(),part.ticks(),priority,part.cost(),Match.id(p));
            job.paid=true;
            job.steel=part.reinforced();
            Site site=new Site(part.plan());
            site.key=job.id;
            sites.add(site);
            jobs.add(job);
        }
        jobs.sort(WorkOrder.ORDER);
        String report="Принято секций "+quote.accepted()+"/"+quote.parts().size()+" · расход "+quote.basic()+" + "+quote.steel()+" усил.";
        m.note(report+" X "+stroke.x()+" Z "+stroke.z());
        return report+(quote.reason().isBlank()?"":" "+quote.reason());
    }

    void marks(List<ru.lastbahmut.api.Board.Mark> out,int x,int z) {
        siege.marks(out);
        sites.stream().filter(s->s.plan!=null).sorted(java.util.Comparator.comparingDouble(s ->
                Math.hypot(s.plan.x()-x,s.plan.z()-z))).limit(36).forEach(s -> {
            var plan=s.plan;
            String label=plan.kind().title+(s.complete?" · "+s.health+" прочн.":" · план");
            out.add(new ru.lastbahmut.api.Board.Mark(plan.x(),plan.z(),label,
                    s.complete?0xff86d3d5:0xfff3cf80,"work"));
        });
    }

    String execute(ServerLevel level, ServerPlayer player, Match m, String[] args) {
        if (!m.active() || m.campaign==null || m.s.paused || m.campaign.paused() || m.campaign.finished())
            return "Полевые работы доступны в действующей кампании.";
        if (!available(level,player,m)) return "Строительство и огонь сейчас недоступны.";
        prepareQueue();
        String kit=m.s.team.get(Match.id(player)).kit;
        if(args.length==0) return "Не указан вид работ.";
        try {
            return switch(args[0]) {
                case "build" -> build(level,player,m,args,kit);
                case "plan" -> approve(level,player,m,args);
                case "works" -> manage(player,m,args);
                case "fire" -> siege.execute(level,player,m,args,sites);
                case "repair" -> args.length==1 ? repair(player,m,kit) : "Встаньте рядом с местом ремонта.";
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
        String label=site==null?"Мост":(site.complete?"Ремонт ":"")+site.plan.kind().title;
        return "№"+job.id+" П"+job.priority+" "+label+" "+job.percent()+"% · "+
                (job.status==null?"В очереди":job.status);
    }

    List<String> queue(int count) {
        prepareQueue();
        return jobs.stream().limit(count).map(this::line).toList();
    }

    private String manage(ServerPlayer p,Match m,String[] args) {
        if(args.length==3 && args[1].equals("crew"))return designer(p,m)?
                crew.resize(Integer.parseInt(args[2]),m):"Назначает командир или инженер.";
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
                String kit=m.s.team.get(player).kit;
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
        if(!selected.cancel(jobs,sites,player,id!=-1 && m.lead(p),construction))
            return "Эту работу уже завершили или отменили.";
        String text="Отменена работа №"+selected.id+".";
        m.note(text);
        return text+(selected.paid?" Вложенные материалы израсходованы.":" Списаний нет.");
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
        if (plan.protects(m.map)) return "Нельзя перекрывать дорогу, цель, границу или вход.";
        if(Recon.intersects(m,plan))return "На участке штаб.";
        if (m.campaign.preparationLeft()>0 && plan.maxZ()>=400) return "До наступления стройте в тылу.";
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
        int height=4;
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
            if(b.kind().cut() && !level.getBlockState(pos.below()).is(Blocks.DIRT))
                return "Грунт уже вскрыт или укреплён.";
            for(int y=1;y<=4;y++) if (!level.getBlockState(pos.above(y)).isAir())
                return "На участке есть препятствие.";
        }
        return null;
    }

    private String repair(ServerPlayer p,Match m,String kit) {
        if (!kit.equals("engineer")) return "Ремонт и подвоз снарядов выполняет инженер.";
        var bridge=m.map.point("bridge");
        int selected=-2;
        if (m.s.broken && p.distanceToSqr(bridge.x()+0.5,64,bridge.z()+0.5)<=144) selected=-1;
        else {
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
        for (var job:jobs) if (job.site==selected) return join(job,p,m);
        int cost=8;
        if (selected>=0) {
            var s=sites.get(selected);
            cost=s.health<s.plan.kind().maxHealth?1:6-s.ammunition;
        }
        WorkOrder job=new WorkOrder(++nextOrder,selected,selected==-1?600:REPAIR,3,cost,Match.id(p));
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
        return (selected==-1?"Восстанавливаем мост. ":"Обслуживаем объект. ")+"Оставайтесь рядом.";
    }

    void tick(ServerLevel level,Match m) {
        if (m.campaign==null || !m.active() || m.s.paused || m.campaign.finished()) return;
        long now=m.time();
        siege.tick(level,m,sites,shells);
        crew.begin();
        if(jobs.isEmpty()){crew.project(level,m);return;}
        prepareQueue();
        var assigned=new HashSet<String>();
        var it=jobs.iterator();
        while(it.hasNext()) {
            WorkOrder job=it.next();
            var bridge=m.map.point("bridge");
            Site site=job.site<0?null:sites.get(job.site);
            int x=site==null?bridge.x():site.plan.x(),z=site==null?bridge.z():site.plan.z();
            var available=new ArrayList<String>(3);
            var engineers=new HashSet<String>();
            boolean digging=site!=null && site.plan.kind().cut() && !site.complete &&
                    (site.plan.kind()==Kind.TRENCH || job.remaining*5>job.total*3);
            boolean needsEngineer=site==null || site.complete;
            for (String id:job.workers) {
                var p=level.getServer().getPlayerList().getPlayer(java.util.UUID.fromString(id));
                if (!available(level,p,m) || p.distanceToSqr(x+0.5,64,z+0.5)>(site==null?144:64)) continue;
                if(!crew.working(id,now) || !p.getMainHandItem().is(digging?Items.IRON_SHOVEL:Items.IRON_AXE))continue;
                if(needsEngineer && !m.s.team.get(id).kit.equals("engineer"))continue;
                available.add(id);
                if(m.s.team.get(id).kit.equals("engineer")) engineers.add(id);
            }
            available.removeIf(assigned::contains);
            boolean alarm=crew.danger(m,x,z);
            boolean routed=!needsEngineer && !alarm && m.campaign.friendlyAt(x,z)
                    && crew.assign(job.id,site.plan,x,z,available,m);
            if(available.isEmpty()) {
                job.status=alarm?"Тревога":routed?"Бригада идёт":digging?"Лопата · держите ПКМ":"Топор · держите ПКМ";
                continue;
            }
            if((!job.paid || job.remaining==0) && site!=null) {
                var reason=site.complete?(busy(level,site.plan)?"Освободите участок":null):blocked(level,site.plan);
                if(reason!=null) {
                    job.status=reason;
                    continue;
                }
            }
            int before=job.remaining;
            if(!job.paid && !m.campaign.fundWork(job.cost,job.steel)) {
                job.status="Нужно "+job.cost+" + "+job.steel+" усил.";
                continue;
            }
            job.paid=true;
            boolean finished=job.advance(available,engineers,assigned,ignored->true);
            if(before>job.remaining && now%10==0) {
                level.sendParticles(ParticleTypes.CRIT,x+0.5,64.5,z+0.5,4,0.4,0.4,0.4,0.1);
                if(now%20==0) for(String id:available) {
                    if(id.startsWith("crew-"))continue;
                    var worker=level.getServer().getPlayerList().getPlayer(java.util.UUID.fromString(id));
                    if(worker!=null) worker.displayClientMessage(Component.literal(line(job)),true);
                }
            }
            if(!finished) continue;
            if(site==null) {
                var area=new AABB(x-4,63,z-4,x+5,64,z+5);
                if(!level.getEntitiesOfClass(LivingEntity.class,area,e->!e.isSpectator() && e.isAlive()).isEmpty()) {
                    job.status="Освободите пролёт";
                    continue;
                }
                MapBuilder.setBridge(level,m.map,true);
                m.s.broken=false;
                m.campaign.bridge(true);
                m.note("Мост восстановлен.");
            } else {
                String reason=site.complete?(busy(level,site.plan)?"Освободите участок":null):blocked(level,site.plan);
                if(reason!=null) { job.status=reason; continue; }
                if (!site.complete || job.rebuild) {
                    site.complete=true;
                    site.health=site.plan.kind().maxHealth;
                    if (site.plan.kind()==Kind.GUN) site.ammunition=6;
                } else if(job.refill>0) {
                    site.ammunition=Math.min(6,site.ammunition+job.refill);
                } else if (site.health<site.plan.kind().maxHealth) {
                    site.health=Math.min(site.health+100,site.plan.kind().maxHealth);
                } else if(site.plan.kind()==Kind.GUN) site.ammunition=6;
                project(level,site);
                m.note(site.plan.kind().title+" · готово "+x+" "+z);
            }
            level.playSound(null,x,64,z,SoundEvents.ANVIL_USE,SoundSource.BLOCKS,0.6f,1);
            it.remove();
            m.s.revision++;
        }
        crew.project(level,m);
    }

    private void project(ServerLevel level,Site site) {
        for(var cell:site.plan.cells(site.health)) {
            if(site.plan.kind().cut()) {
                boolean shared=false;
                for(var other:sites)if(other!=site && other.complete && other.health>0 && other.plan.kind().cut()
                        && other.plan.covers(cell.x(),cell.z())){shared=true;break;}
                if(shared) {
                    if(site.health==0)continue;
                    // A crossing must open the existing parapet regardless of which cut was built first.
                    if(cell.y()==63) {
                        var lip=new BlockPos(cell.x(),64,cell.z());
                        if(level.getBlockState(lip).is(Blocks.PACKED_MUD))
                            level.setBlock(lip,Blocks.AIR.defaultBlockState(),WRITE);
                    }
                    if(cell.y()>=64)continue;
                }
            }
            BlockState block=switch(cell.tile()) {
                case EMPTY -> Blocks.AIR.defaultBlockState();
                case BAG -> Blocks.PACKED_MUD.defaultBlockState();
                case CONCRETE -> Blocks.LIGHT_GRAY_CONCRETE.defaultBlockState();
                case BRICK -> Blocks.STONE_BRICKS.defaultBlockState();
                case CRACKED -> Blocks.CRACKED_STONE_BRICKS.defaultBlockState();
                case STEEL -> Blocks.IRON_BLOCK.defaultBlockState();
                case TIMBER -> Blocks.SPRUCE_PLANKS.defaultBlockState();
                case BARREL -> Blocks.POLISHED_DEEPSLATE.defaultBlockState();
                case LAMP -> Blocks.SEA_LANTERN.defaultBlockState();
            };
            level.setBlock(new BlockPos(cell.x(),cell.y(),cell.z()),block,WRITE);
        }
        var plan=site.plan;
        if(plan.kind().cut() && plan.length()>0 && site.health>0)exitLadder(level,plan);
    }

    /** A continuous two-block cut needs an exit even before its neighbours are completed. */
    private static void exitLadder(ServerLevel level,Blueprint plan) {
        var face=Direction.fromDelta(plan.forwardX(),0,plan.forwardZ());
        var ladder=Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING,face);
        for(int i=0;i<plan.size();i++) {
            int along=i-plan.size()/2;
            var lower=new BlockPos(plan.x()+along*plan.forwardZ(),62,plan.z()-along*plan.forwardX());
            if(!level.getBlockState(lower).isAir() || !level.getBlockState(lower.above()).isAir())continue;
            if(!ladder.canSurvive(level,lower) || !ladder.canSurvive(level,lower.above()))continue;
            level.setBlock(lower,ladder,WRITE);
            level.setBlock(lower.above(),ladder,WRITE);
            return;
        }
    }

    boolean impact(ServerLevel level,Match m,Shell.Position pos,int damage) {
        double x=pos.x(),y=pos.y(),z=pos.z();
        boolean hit=false;
        if(Math.abs(y-65)<=5 && damage>0)Recon.damage(m,x,z);
        for(var site:sites) {
            if(!site.complete || site.health<=0 || Math.abs(y-65)>5) continue;
            if(Math.hypot(site.plan.x()+0.5-x,site.plan.z()+0.5-z)>site.plan.kind().radius+3) continue;
            hit=true;
            site.health=Math.max(0,site.health-damage);
            if(site.health==0 && site.plan.kind().cut() && busy(level,site.plan)) site.health=1;
            if(site.health==0 && site.plan.kind()==Kind.GUN) site.ammunition=0;
            if(site.health==0) {
                site.basic=site.steel=0;
                int index=sites.indexOf(site);
                jobs.removeIf(job->job.site==index);
            }
            project(level,site);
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

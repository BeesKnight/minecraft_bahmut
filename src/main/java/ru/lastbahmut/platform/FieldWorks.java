package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashSet;
import ru.lastbahmut.engineering.WorkOrder;
import java.util.List;

import net.minecraft.core.BlockPos;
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
    private static final int RELOAD = 240;
    private static final int REPAIR = 200;
    private static final int WRITE = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final class Site {
        Blueprint plan;
        boolean complete;
        int health, ammunition;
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

    void marks(List<ru.lastbahmut.api.Board.Mark> out,int x,int z) {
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
                case "works" -> manage(player,m,args);
                case "fire" -> args.length==3 ? fire(level,player,m,Integer.parseInt(args[1]),Integer.parseInt(args[2]))
                        : "Укажите координаты X Z.";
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
                if ((site==null || site.complete) ? !kit.equals("engineer") : !site.plan.kind().canBuild(kit)) continue;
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
            jobs.add(job);
            sites.add(new Site(section));
            accepted++;
        }
        if(accepted==0) return reason;
        jobs.sort(WorkOrder.ORDER);
        m.note(plan.kind().title+" · в очереди "+accepted+" у "+plan.x()+" "+plan.z());
        return "Добавлено "+accepted+"/"+count+" · П"+priority+". "+(reason.isEmpty()?"Работайте в радиусе 8 блоков.":reason);
    }

    private String checkSection(ServerLevel level,ServerPlayer p,Match m,Blueprint plan,boolean allowJoin) {
        if (plan.protects(m.map)) return "Нельзя перекрывать дорогу, цель, границу или вход.";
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
        int height=b.kind()==Kind.BUNKER?4:2;
        var area=new AABB(b.minX(),b.kind()==Kind.TRENCH?62:64,b.minZ(),b.maxX()+1,64+height,b.maxZ()+1);
        return !level.getEntitiesOfClass(LivingEntity.class,area,e -> !e.isSpectator() && e.isAlive()).isEmpty();
    }

    private static String blocked(ServerLevel level,Blueprint b) {
        if (busy(level,b)) return "Место занято бойцом.";
        for(int x=b.minX(); x<=b.maxX(); x++) for(int z=b.minZ(); z<=b.maxZ(); z++) {
            var pos=new BlockPos(x,63,z);
            var ground=level.getBlockState(pos);
            if(!ground.is(Blocks.GRASS_BLOCK) && !ground.is(Blocks.DIRT) && !ground.is(Blocks.PODZOL)
                    && !ground.is(Blocks.COARSE_DIRT)) return "Выберите свободный участок грунта.";
            if(b.kind()==Kind.TRENCH && !level.getBlockState(pos.below()).is(Blocks.DIRT))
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
        if(selected>=0 && sites.get(selected).health==sites.get(selected).plan.kind().maxHealth) job.refill=cost;
        jobs.add(job);
        jobs.sort(WorkOrder.ORDER);
        return (selected==-1?"Восстанавливаем мост. ":"Обслуживаем объект. ")+"Оставайтесь рядом.";
    }

    private String fire(ServerLevel level,ServerPlayer p,Match m,int x,int z) {
        if (m.campaign.preparationLeft()>0) return "До начала наступления огонь запрещён.";
        if (x<1 || z<1 || x>=m.map.width()-1 || z>=m.map.length()-1) return "Цель за пределами карты.";
        Site gun=null;
        for(var site:sites) if(site.plan.kind()==Kind.GUN && site.complete && site.health>0 && site.distance(p)<=36
                && (gun==null || site.distance(p)<gun.distance(p))) gun=site;
        if (gun==null) return "Подойдите к исправному орудию на 6 блоков.";
        if (gun.nextShot>m.time()) return "Перезарядка · "+((gun.nextShot-m.time()+19)/20)+" с.";
        if (gun.ammunition==0) return "Нет снарядов. Инженер пополнит их командой repair.";
        var shell=Shell.fire(gun.plan,x,z,m.time());
        boolean reported=m.s.intel.visible(Match.id(p),m.time()).stream().anyMatch(spot ->
            !spot.label().startsWith("Со слов") && spot.expires()>m.time()
                    && Math.abs(spot.x()-x)<=5 && Math.abs(spot.z()-z)<=5);
        if (!reported && !observed(level,p,x,z)) return "Нужна прямая видимость до 96 блоков или актуальная разведка.";
        shells.add(shell);
        gun.ammunition--;
        gun.nextShot=m.time()+RELOAD;
        level.sendParticles(ParticleTypes.FLASH,gun.plan.x()+0.5,66.5,gun.plan.z()+0.5,1,0,0,0,0);
        level.playSound(null,gun.plan.x(),66,gun.plan.z(),SoundEvents.GENERIC_EXPLODE.value(),SoundSource.BLOCKS,3,0.65f);
        return "Огонь по "+x+" "+z+". Осталось снарядов — "+gun.ammunition+".";
    }

    private static boolean observed(ServerLevel level,ServerPlayer p,int x,int z) {
        var eye=p.getEyePosition();
        var target=new net.minecraft.world.phys.Vec3(x+0.5,65.5,z+0.5);
        if (eye.distanceToSqr(target)>96*96 || level.getChunkSource().getChunkNow(x>>4,z>>4)==null) return false;
        var sight=new net.minecraft.world.level.ClipContext(eye,target,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,p);
        return level.clip(sight).getType()==net.minecraft.world.phys.HitResult.Type.MISS;
    }

    void tick(ServerLevel level,Match m) {
        if (m.campaign==null || !m.active() || m.s.paused || m.campaign.finished()) return;
        long now=m.time();
        shells.removeIf(shot -> advance(level,m,shot,now));
        if(jobs.isEmpty()) return;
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
            for (String id:job.workers) {
                var p=level.getServer().getPlayerList().getPlayer(java.util.UUID.fromString(id));
                if (!available(level,p,m) || p.distanceToSqr(x+0.5,64,z+0.5)>(site==null?144:64)) continue;
                available.add(id);
                if(m.s.team.get(id).kit.equals("engineer")) engineers.add(id);
            }
            if(available.isEmpty()) {
                job.status=job.workers.isEmpty()?"Нужна бригада":"Подойдите к участку";
                continue;
            }
            available.removeIf(assigned::contains);
            if(available.isEmpty()) {
                job.status="Бригада занята";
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
            boolean finished=job.advance(available,engineers,assigned,m.campaign::spendMaterial);
            if(before>job.remaining && now%10==0) {
                level.sendParticles(ParticleTypes.CRIT,x+0.5,64.5,z+0.5,4,0.4,0.4,0.4,0.1);
                if(now%20==0) for(String id:available) {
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
                if (!site.complete) {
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
    }

    private static void project(ServerLevel level,Site site) {
        for(var cell:site.plan.cells(site.health)) {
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
    }

    private boolean advance(ServerLevel level,Match m,Shell shot,long now) {
        if (now<=shot.launch()) return false;
        // Sample the segment rather than only testing the end. Fast projectiles cannot skip a one-block wall.
        for(int step=1;step<=6;step++) {
            var pos=shot.at(now-1+step/6.0);
            var block=BlockPos.containing(pos.x(),pos.y(),pos.z());
            if (!level.getBlockState(block).getCollisionShape(level,block).isEmpty()
                    || (now>=shot.arrival() && step==6)) {
                hit(level,m,pos);
                return true;
            }
        }
        var pos=shot.at(now);
        level.sendParticles(ParticleTypes.LARGE_SMOKE,pos.x(),pos.y(),pos.z(),3,0.03,0.03,0.03,0.01);
        level.sendParticles(ParticleTypes.FLAME,pos.x(),pos.y(),pos.z(),1,0,0,0,0);
        if (shot.arrival()-now==12) level.playSound(null,shot.targetX(),67,shot.targetZ(),
                SoundEvents.FIREWORK_ROCKET_BLAST_FAR,SoundSource.BLOCKS,1,1.8f);
        return false;
    }

    private void hit(ServerLevel level,Match m,Shell.Position pos) {
        double x=pos.x(),y=pos.y(),z=pos.z();
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER,x,y,z,1,0,0,0,0);
        level.playSound(null,x,y,z,SoundEvents.GENERIC_EXPLODE.value(),SoundSource.BLOCKS,3,1);
        // Controlled blast. No vanilla terrain explosion, fire, item drops or edits to objectives.
        var area=new AABB(x-6,y-6,z-6,x+6,y+6,z+6);
        var projected=new java.util.HashSet<Long>();
        for(var mob:level.getEntitiesOfClass(LivingEntity.class,area,e->e.getTags().contains(Actors.ENEMY))) {
            projected.add(mob.getPersistentData().getLong("lbUnit"));
            double distance=Math.sqrt(mob.distanceToSqr(x,y,z));
            if(distance<6) mob.hurt(level.damageSources().explosion(null,null),(float)(25*(1-distance/6)));
        }
        if(Math.abs(y-64)<6) m.campaign.shell(x,z,projected);
        for(var site:sites) {
            if(!site.complete || site.health<=0 || Math.abs(y-65)>5) continue;
            if(Math.hypot(site.plan.x()+0.5-x,site.plan.z()+0.5-z)>site.plan.kind().radius+3) continue;
            site.health=Math.max(0,site.health-150);
            if(site.health==0 && site.plan.kind()==Kind.TRENCH && busy(level,site.plan)) site.health=1;
            if(site.health==0 && site.plan.kind()==Kind.GUN) site.ammunition=0;
            project(level,site);
        }
        var bridge=m.map.point("bridge");
        if (!m.s.broken && Math.abs(y-64)<4 && Math.abs(x-bridge.x()-0.5)<=5 && Math.abs(z-bridge.z()-0.5)<=5) {
            MapBuilder.setBridge(level,m.map,false);
            m.s.broken=true;
            m.campaign.bridge(false);
            m.note("Пролёт моста разрушен. Открыт западный объезд.");
        }
        m.s.revision++;
    }

    String summary() {
        int guns=0,rounds=0;
        for(var site:sites) if(site.complete && site.plan.kind()==Kind.GUN && site.health>0) {
            guns++;
            rounds+=site.ammunition;
        }
        return "Стройки "+jobs.size()+" · орудия "+guns+" · снаряды "+rounds+" · в полёте "+shells.size();
    }
}

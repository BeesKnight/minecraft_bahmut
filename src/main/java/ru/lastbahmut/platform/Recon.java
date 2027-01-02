package ru.lastbahmut.platform;

import ru.lastbahmut.maps.Grid;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.TeamSignals;
import ru.lastbahmut.core.Requests.Receipt;
import ru.lastbahmut.core.Requests.Status;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.intelligence.Dispatch;
import ru.lastbahmut.intelligence.Observation;
import ru.lastbahmut.intelligence.Observation.Target;
import ru.lastbahmut.intelligence.PostOffice;
import ru.lastbahmut.intelligence.PostOffice.Loft;
import ru.lastbahmut.intelligence.PostOffice.Point;
import ru.lastbahmut.maps.BattleMap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Server-side optics, address-bound HQ maps and delivery receipts. */
final class Recon {
    private static final int RANGE = 96;
    private static final Map<Match,PigeonModels> MODELS = new WeakHashMap<>();
    private record Landmark(String id, String label, int x, int z, int height) {}
    private static final List<Landmark> LANDMARKS = List.of(
            new Landmark("passWest","Башня перевала",3,3,7),
            new Landmark("passEast","Башня перевала",3,3,7),
            new Landmark("enemyBunker","Бункер",7,6,5),
            new Landmark("stronghold","Бункер",7,6,5),
            new Landmark("outworks","Бункер",7,6,5),
            new Landmark("lineWest","Бункер",7,6,5),
            new Landmark("lineEast","Бункер",7,6,5),
            new Landmark("gunWest","Батарея",3,5,3),
            new Landmark("gunEast","Батарея",3,5,3),
            new Landmark("camp","Лагерь",4,4,6),
            new Landmark("citadel","Штаб",43,37,18));

    static boolean scout(Match.Member me) {
        return me.role().equals("scout") || me.role().equals("sniper");
    }

    private static boolean fit(ServerLevel level, ServerPlayer player, Match m) {
        var me=m.s.team.get(Match.id(player));
        return me != null && player.serverLevel() == level && player.isAlive() && !player.isSpectator()
                && me.down == 0 && me.respawn == 0 && !m.s.transport.aboard(player);
    }

    private static Point here(ServerPlayer p) { return new Point(p.getX(),p.getY(),p.getZ()); }

    /** Field signals refer only to a currently visible enemy projection, never a remote unit or a stale mark. */
    static List<TeamSignals.Target> contacts(Match m, ServerPlayer player) {
        var level = player.serverLevel();
        if (!level.dimension().equals(MatchServer.FRONT) || m.campaign == null || !m.active()
                || m.s.paused || m.s.stalled || !fit(level,player,m)
                || m.campaign.operationWing(Match.id(player)) == 0) return List.of();
        var result = new ArrayList<TeamSignals.Target>();
        var eye = player.getEyePosition();
        for (var enemy : level.getEntitiesOfClass(LivingEntity.class,player.getBoundingBox().inflate(12),
                e -> e.isAlive() && !e.isSpectator() && e.getTags().contains(Actors.ACTOR)
                        && e.getTags().contains(Actors.ENEMY) && !e.isInvisibleTo(player))) {
            long id = enemy.getPersistentData().getLong("lbUnit");
            if (id <= 0 || player.distanceToSqr(enemy) > 144 || m.s.transport.embarked(id)
                    || !player.hasLineOfSight(enemy)
                    || !m.campaign.visible(eye.x,eye.y,eye.z,enemy.getX(),enemy.getEyeY(),enemy.getZ())) continue;
            var point = m.campaign.contactTarget(id);
            if (point == null || point.x() != enemy.getBlockX() || point.y() != enemy.getBlockY()
                    || point.z() != enemy.getBlockZ()) continue;
            double dx = player.getX()-point.x()-.5, dy = player.getBlockY()-point.y(), dz = player.getZ()-point.z()-.5;
            if (dx*dx+dy*dy+dz*dz > 144) continue;
            result.add(new TeamSignals.Target(TeamSignals.Kind.CONTACT,id,point));
        }
        result.sort(java.util.Comparator.comparingDouble((TeamSignals.Target target) -> {
            var point = target.point();
            return player.distanceToSqr(point.x()+.5,point.y(),point.z()+.5);
        }).thenComparingLong(TeamSignals.Target::id));
        return List.copyOf(result);
    }

    static TeamSignals.Target contact(Match m, ServerPlayer player, long targetId) {
        if (targetId < 0) return null;
        return contacts(m,player).stream().filter(target -> targetId == 0 || target.id() == targetId)
                .findFirst().orElse(null);
    }

    static PostOffice office(Match m) {
        var office = m.s.intel.office();
        var home = m.map.spawn(true);
        office.start(new Point(home.x() + .5,home.y(),home.z() + .5));
        return office;
    }

    static void clear(Match m) {
        PigeonModels models = MODELS.remove(m);
        if (models != null) models.clear();
        m.s.intel.focus.forgetOffline(Long.MAX_VALUE);
    }

    static void damage(Match m, double x, double z) {
        if (m.map == null || !m.active() || m.s.paused) return;
        int id = office(m).damage(x,z);
        if (id > 0) m.note("Попадание в штаб №" + id + " · голубятне нужен ремонт.");
    }

    static boolean intersects(Match m,Blueprint plan) {
        for(var loft:office(m).lofts()){
            var at=loft.stand();
            if(plan.intersects(new Blueprint(Blueprint.Kind.GUN,(int)at.x(),(int)at.z(),0,1)))return true;
        }
        return false;
    }

    private static Target aim(ServerLevel level, ServerPlayer player, Match m) {
        var eye = player.getEyePosition();
        var delta = player.getLookAngle().scale(m.campaign==null ? RANGE : m.campaign.sightRange(RANGE));
        double visible = Observation.loadedFraction(eye.x,eye.z,delta.x,delta.z,
                (x,z) -> level.getChunkSource().getChunkNow(x,z) != null);
        if (visible <= 0) return null;
        delta = delta.scale(visible);
        var block = level.clip(new ClipContext(eye,eye.add(delta),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,player));
        var end = block.getLocation();
        var entity = ProjectileUtil.getEntityHitResult(player,eye,end,
                player.getBoundingBox().expandTowards(end.subtract(eye)).inflate(1.0),
                e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator(),eye.distanceToSqr(end));
        if (entity != null) {
            var e = entity.getEntity();
            if (!e.getTags().contains(Actors.ENEMY) || e.isInvisibleTo(player)
                    || m.campaign != null && !m.campaign.visible(eye.x,eye.y,eye.z,e.getX(),e.getEyeY(),e.getZ())) return null;
            var data = e.getPersistentData();
            boolean wagon = data.contains("lbConvoy");
            boolean commander = m.campaign != null && data.contains("lbUnit")
                    && m.campaign.isCommander(data.getLong("lbUnit"));
            String label = wagon ? "Обоз" : e.getTags().contains("lb.general") ? "Генерал" :
                    commander || e.getTags().contains("lb.commander") || e.getTags().contains("lb.officer") ? "Командир" :
                    e.getTags().contains("lb.battery") && !vacated(m,e.getBlockX(),e.getBlockZ()) ? "Батарея" : "Пехота";
            String key = wagon ? "wagon:" + data.getLong("lbConvoy") :
                    data.contains("lbUnit") ? "unit:" + data.getLong("lbUnit") : e.getUUID().toString();
            return new Target(key,label,e.getBlockX(),e.getBlockZ());
        }
        if (block.getType() != HitResult.Type.BLOCK || m.campaign == null) return null;
        var hit = block.getBlockPos();
        // level.clip already hit the nearest collider. A wall is not a walkable unit position.
        if (!m.campaign.clearAir(eye.x,eye.z,end.x,end.z)) return null;
        return landmark(m,hit);
    }

    private static boolean vacated(Match m,int x,int z) {
        if(m.campaign==null || !m.campaign.yardGunRemoved())return false;
        var west=m.map.point("gunWest");
        return Math.abs(x-west.x())<=3 && Math.abs(z-west.z())<=6;
    }

    static Target landmark(Match m,BlockPos hit) {
        if(m.campaign==null)return null;
        var battery = m.campaign.enemyBattery();
        if (Math.abs(hit.getX()-battery.x()) <= 2 && Math.abs(hit.getZ()-battery.z()) <= 2
                && hit.getY() >= 64 && hit.getY() <= 66 && m.s.works.siege.hostileGun())
            return new Target("site:enemyBattery","Батарея",battery.x(),battery.z());
        for (Landmark landmark : LANDMARKS) {
            var site = m.map.points().get(landmark.id);
            if (site == null || landmark.id.equals("gunWest") && m.campaign.yardGunRemoved()) continue;
            int dx = Math.abs(hit.getX() - site.x()), dz = Math.abs(hit.getZ() - site.z());
            int dy = hit.getY() - site.y();
            if (dx > landmark.x || dz > landmark.z || dy < 0 || dy >= landmark.height) continue;
            if (landmark.id.equals("citadel")) {
                boolean tower = (Math.abs(dx - 40) <= 3 || Math.abs(dx - 9) <= 3) && Math.abs(dz - 34) <= 3;
                if (!tower && !(dy < 8 && (dx == 40 && dz <= 34 || dz == 34 && dx <= 40))) continue;
            }
            return new Target("site:" + landmark.id,landmark.label,site.x(),site.z());
        }
        return null;
    }

    private static boolean optics(ServerPlayer p) {
        return p.isUsingItem() && p.getUseItem().is(Items.SPYGLASS);
    }

    private static boolean clerk(Match m) {
        return m.campaign!=null && (m.campaign.solo()!=null || m.s.backupClerk);
    }
    private static boolean onDuty(Match m) {
        return clerk(m) && m.campaign.rations()>0 && office(m).get(PostOffice.BASE).active();
    }
    private static int destination(ServerLevel level,Match m,ServerPlayer sender) {
        var staff=new ArrayList<Point>();
        for(var p:level.players())if(fit(level,p,m))staff.add(here(p));
        if(onDuty(m))staff.add(office(m).get(PostOffice.BASE).at());
        return office(m).destination(here(sender),staff);
    }

    static void tick(ServerLevel level, Match m, List<ServerPlayer> players) {
        if (!m.active() || m.s.paused) return;
        long now = m.time();
        Dispatch post = m.s.intel;
        PostOffice office = office(m);
        Map<String,Point> online = new HashMap<>();
        for (var p : players) {
            String id = Match.id(p);
            var me = m.s.team.get(id);
            if (!fit(level,p,m)) continue;
            online.put(id,here(p));
            if (!scout(me) || !optics(p)) continue;
            Target target = aim(level,p,m);
            var progress = post.focus.watch(id,target,now);
            if (target == null) continue;
            if (progress.complete()) {
                var mark = post.record(id,target.key(),target.label(),target.x(),target.z(),now);
                p.sendSystemMessage(Component.translatable("lastbahmut.06.report.personal",mark.id(),
                        Component.translatable("lastbahmut.06."+targetKey(mark)),mark.x(),mark.z(),mark.id()));
            } else if (progress.held() <= progress.needed() && progress.held() % 4 == 1) {
                p.displayClientMessage(Component.translatable("lastbahmut.06.report.identifying",
                        progress.held() * 100 / progress.needed()),true);
            }
        }
        post.focus.forgetOffline(now);
        if (m.campaign != null && now % 20 == 0) {
            var lost = office.attack(exposed(m,online),now);
            for (int id : lost) m.note("Штаб №" + id + " потерял голубятню. Нужен ремонт.");
        }
        // The duty clerk receives mail only. It never counts as a scout or a defender.
        if(onDuty(m)) {
            online.put("@clerk",office.get(PostOffice.BASE).at());
            if(now%20==0) {
                var added=post.transcribe(now,()->m.campaign.spendRations(1));
                if(!added.isEmpty()) {
                    informCommand(m,added);
                    m.note("Дежурный опубликовал донесение №"+added.getFirst().id()+" · 1 паёк");
                }
            }
        }
        boolean storm = m.campaign != null && m.map.id().equals("long")
                ? m.campaign.weather().now() == ru.lastbahmut.campaign.Winter.Weather.BLIZZARD
                : level.isThundering();
        for (var mail : post.advance(now,online,storm)) {
            if (mail.approved()) informCommand(m,mail.items());
            else if(mail.address()>0)for(var spot:mail.items())m.s.chronicle.received(spot.author());
            for (var p : players) {
                String key = Match.id(p);
                Point point = online.get(key);
                if (point == null) continue;
                if (mail.address() == 0) {
                    if (key.equals(mail.returnTo())) p.sendSystemMessage(Component.translatable("lastbahmut.06.report.returned"));
                } else if (office.get(mail.address()).near(point)) {
                    p.sendSystemMessage(Component.translatable(mail.approved()
                            ?"lastbahmut.06.report.updated":"lastbahmut.06.report.delivered",
                            mail.address(),mail.items().size()));
                }
            }
        }
        if (now % 2 == 0 && !players.isEmpty()) MODELS.computeIfAbsent(m,key -> new PigeonModels())
                .update(level,office,players,now);
    }

    private static void informCommand(Match m, List<Dispatch.Spot> changes) {
        if (m.campaign != null) for (var s : changes) if (s.confirmed(m.time()))
            m.campaign.intelligence(m.s.intel,s);
    }

    private static Set<Integer> exposed(Match m, Map<String,Point> online) {
        var sites = office(m).lofts();
        var result = new HashSet<Integer>();
        var units = m.campaign.units();
        for (var site : sites) {
            boolean enemy = false, friendly = online.values().stream().anyMatch(at -> at.distance(site.at()) <= 6);
            for (var unit : units) {
                if (friendly) break;
                double dx = unit.x()-site.at().x(), dy = unit.y()-site.at().y(), dz = unit.z()-site.at().z();
                if (dx*dx + dy*dy + dz*dz > 36 || unit.health() <= 0 || m.s.transport.embarked(unit.id())) continue;
                if (unit.human()) friendly = true;
                else enemy = true;
            }
            if (enemy && !friendly) result.add(site.id());
        }
        return result;
    }

    private static Set<Long> selection(String[] args, int index) {
        Set<Long> result = new LinkedHashSet<>();
        if (args.length > index) for (String token : args[index].split(",",-1)) {
            long id = Long.parseLong(token);
            if (id <= 0 || !result.add(id)) throw new IllegalArgumentException("Нужны разные номера меток.");
        }
        return result;
    }

    private static boolean atTable(ServerLevel level,ServerPlayer player,Dispatch post,Loft site) {
        if(site==null || player.isPassenger() || !post.atTable(site.id(),here(player)))return false;
        var table=Dispatch.table(site);
        var hit=level.clip(new ClipContext(player.getEyePosition(),
                new net.minecraft.world.phys.Vec3(table.x(),table.y(),table.z()),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,player));
        return hit.getType()==HitResult.Type.MISS;
    }

    // Dispatch currently uses the canonical observation labels for lifetime and identity.
    // Only these server-defined types may select a translation. Never evaluate player notes.
    private static String targetKey(Dispatch.Spot spot) {
        return "report."+switch(spot.label()) {
            case "Обоз" -> "wagon";
            case "Генерал" -> "general";
            case "Командир" -> "commander";
            case "Батарея" -> "battery";
            case "Пехота" -> "infantry";
            case "Башня перевала" -> "tower";
            case "Бункер" -> "bunker";
            case "Лагерь" -> "camp";
            case "Штаб" -> "hq";
            case "Со слов" -> "hearsay";
            default -> "mark";
        };
    }

    static Receipt report(ServerLevel level,ServerPlayer player,Match m,String[] a) {
        String id=Match.id(player);
        if(!m.active() || m.s.paused || !fit(level,player,m) || !scout(m.s.team.get(id)))
            return Receipt.translated("report.unavailable","Разведка сейчас недоступна.");
        Dispatch post=m.s.intel;
        long now=m.time();
        var latest=post.latest(id,now);
        if(a.length!=3 || latest==null || latest.id()!=Long.parseLong(a[1]))
            return Receipt.translated("report.changed","Метка изменилась или уже отправлена.");
        int target=destination(level,m,player);
        if(target==0 || target!=Integer.parseInt(a[2]))
            return Receipt.translated("report.destination","Адресат изменился. Проверьте голубятню.");
        try {
            post.dispatch(id,Set.of(latest.id()),"",now,here(player));
        } catch(IllegalArgumentException ex) {
            return Receipt.translated("report.busy","Отправить доклад сейчас нельзя. Проверьте голубятню.");
        }
        int birds=post.available(id,now);
        return new Receipt(Status.REPLY,"Голубь отправлен · "+latest.label()+" → штаб №"+target+" · свободно "+birds+"/4",
                "report.sent",targetKey(latest),List.of(""+target,""+birds));
    }

    static String execute(ServerLevel level, ServerPlayer player, Match m, String[] a) {
        String id = Match.id(player);
        var me = m.s.team.get(id);
        if (!m.active() || m.s.paused || !fit(level,player,m)) return "Разведка сейчас недоступна.";
        Dispatch post = m.s.intel;
        long now = m.time();
        PostOffice office = office(m);
        try {
            if (a[0].equals("loft")) return loft(level,player,m,a);
            if(a[0].equals("clerk")) {
                if(m.campaign==null || m.campaign.solo()!=null || !m.lead(player)
                        || a.length!=2 || !Set.of("on","off").contains(a[1]))return "Дежурного назначает командующий.";
                m.s.backupClerk=a[1].equals("on");
                return m.s.backupClerk?"Дежурный в штабе №1 · 1 паёк за метку":"Снова публикуйте письма за столом.";
            }
            if(a[0].equals("support") && a.length==2) {
                if(m.campaign==null || m.campaign.preparationLeft()>0)return "Огонь доступен после сигнала.";
                return post.request(id,Long.parseLong(a[1]),now)?"Заявка на минуту. Расчёт должен подтвердить огонь.":
                        "Нужна свежая опубликованная метка без активной заявки.";
            }
            if (a[0].equals("publish")) {
                var table = office.local(here(player),true);
                if (table == null) return "Подойдите к действующему штабу на 16 блоков.";
                if (!table.active() && !atTable(level,player,post,table))return "Подойдите к доступному почтовому столу.";
                Set<Integer> addresses = new LinkedHashSet<>();
                int first = 1;
                if (a.length > 1 && a[1].equals("all")) {
                    for (Loft site : office.lofts()) if (site.active()) addresses.add(site.id());
                    first = 2;
                } else if (a.length > 1 && a[1].equals("to")) {
                    if (a.length < 3) return "Укажите адрес штаба и номера меток.";
                    for (String code : a[2].split(",",-1)) addresses.add(Integer.parseInt(code));
                    first = 3;
                } else addresses.add(table.id());
                if (a.length > first + 1) return "Укажите номера меток через запятую.";
                var result = post.publishAt(table.id(),addresses,now,selection(a,first),here(player));
                informCommand(m,result.added());
                if (result.added().isEmpty() && result.relays() == 0) return "Нет новых сведений для этих адресов.";
                return "Штаб №" + table.id() + " · новых меток " + result.added().size()
                        + " · отправлено копий " + result.relays();
            }
            if (a[0].equals("spot") && a.length == 4 && a[1].equals("word")) {
                int x = Integer.parseInt(a[2]), z = Integer.parseInt(a[3]);
                if (x < 0 || z < 0 || x >= m.map.width() || z >= m.map.length()) return "Точка вне карты.";
                int cx = x / 20, cz = z / 20;
                post.record(id,"word:" + cx + ":" + cz,"Со слов",Math.min(cx * 20 + 10,m.map.width() - 1),
                        Math.min(cz * 20 + 10,m.map.length() - 1),now);
                return "Личная пометка со слов на одну минуту. Точность до квадрата 20 × 20.";
            }
            if (!scout(me)) return "Нужен разведчик или снайпер.";
            if (a[0].equals("dispatch")) {
                if(a.length>=2 && a[1].equals("hand")) {
                    var table=office.local(here(player),true);
                    if(a.length!=4 || !atTable(level,player,post,table) || table.id()!=Integer.parseInt(a[2]))
                        return "Подойдите на 4 блока к выбранному почтовому столу без преград.";
                    int delivered=post.hand(id,selection(a,3),table.id(),here(player),now);
                    for(int i=0;i<delivered;i++)m.s.chronicle.received(id);
                    return "Передано лично · штаб №"+table.id()+" · меток "+delivered+". Осталось опубликовать.";
                }
                String note = a.length > 2 ? String.join(" ",Arrays.copyOfRange(a,2,a.length)) : "";
                int n = post.dispatch(id,selection(a,1),note,now,here(player));
                return "Голубь отправлен · меток " + n + " · свободно " + post.available(id,now) + "/4.";
            }
            if (!a[0].equals("spot")) return "Неизвестный приказ разведки.";
            if (!optics(player)) return "Смотрите в подзорную трубу и держите прицел на противнике до опознания.";
            return aim(level,player,m) == null ? "Нет видимой цели в пределах 96 блоков." :
                    "Держите цель в прицеле до появления личной метки.";
        } catch (NumberFormatException e) {
            return "Проверьте номера меток или координаты.";
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    private static String loft(ServerLevel level, ServerPlayer p, Match m, String[] a) {
        String id = Match.id(p);
        var office = office(m);
        var at = here(p);
        String op = a.length > 1 ? a[1] : "list";
        if (a.length > 2) return "Укажите одно действие с голубятней.";
        if (op.equals("list")) {
            List<String> lines = new ArrayList<>();
            for (Loft site : office.lofts()) lines.add("№" + site.id() + " · " + (int)site.at().x() + " "
                    + (int)site.at().z() + (site.active() ? "" : " закрыт"));
            return "Ваша карта №" + office.address(id) + " · " + String.join(" / ",lines);
        }
        if (op.equals("bind")) {
            office.bind(id,at);
            return "Вы прикреплены к карте штаба №" + office.address(id) + ".";
        }
        if (op.equals("train")) {
            if (m.s.intel.available(id,m.time()) == 0) return "Все четыре голубя в пути.";
            double yaw = Math.toRadians(p.getYRot());
            var turn = new Point(at.x() - 24 * Math.sin(yaw),at.y(),at.z() + 24 * Math.cos(yaw));
            if (turn.x() < 1 || turn.z() < 1 || turn.x() >= m.map.width()-1 || turn.z() >= m.map.length()-1)
                return "Повернитесь в сторону поля.";
            office.train(id,at,turn,m.time());
            return "Учебный вылет на 24 блока. Голубь вернётся к вам.";
        }
        String kit = m.s.team.get(id).role();
        if (!m.lead(p) && !kit.equals("engineer") && !kit.equals("officer"))
            return "Нужен инженер, офицер или командующий.";
        if (op.equals("build")) return buildLoft(level,p,m);
        Loft local = office.local(at,true);
        if (local == null) return "Подойдите к штабу на 16 блоков.";
        if (op.equals("close")) {
            if (!m.lead(p)) return "Закрыть голубятню может командующий.";
            office.active(local.id(),false);
            return "Голубятня №" + local.id() + " закрыта. Входящие рейсы перенаправлены.";
        }
        if (op.equals("repair")) {
            if (m.campaign != null && m.campaign.units().stream().anyMatch(u -> !u.human() && u.health()>0
                    && !m.s.transport.embarked(u.id()) && new Point(u.x(),u.y(),u.z()).distance(local.at()) <= 6))
                return "Сначала отбейте штаб.";
            office.active(local.id(),true);
            return "Голубятня №" + local.id() + " снова принимает почту.";
        }
        return "Действия · list, train, build, bind, close, repair.";
    }

    private static String buildLoft(ServerLevel level, ServerPlayer p, Match m) {
        if (m.campaign == null) return "Полевые штабы разворачиваются в кампании.";
        if (!p.onGround() || p.getBlockY() != 64) return "Встаньте на ровную поверхность на высоте 64.";
        var dir = p.getDirection();
        int x = p.getBlockX() + 4 * dir.getStepX(), z = p.getBlockZ() + 4 * dir.getStepZ();
        var site = new Point(x + .5,64,z + .5);
        var office = office(m);
        office.checkSite(site);
        // The same protected corridors and 5x5 clearance as a field gun.
        var lot=new Blueprint(Blueprint.Kind.GUN,x,z,0,1);
        if (lot.protects(m.map) || m.s.works.occupied(lot))
            return "Отойдите от дороги, цели или края карты.";
        if(!m.campaign.friendlyAt(x,z))return "Для голубятни нужен свой снабжаемый участок.";
        if (m.campaign.preparationLeft() > 0 && z + 2 >= Grid.depth(m.map.length())) return "До наступления стройте в тылу.";
        for (int i = x-2; i <= x+2; i++) for (int j = z-2; j <= z+2; j++) {
            var floor = new BlockPos(i,63,j);
            var chunk = level.getChunkSource().getChunkNow(i >> 4,j >> 4);
            if (chunk == null || !chunk.getBlockState(floor).isCollisionShapeFullBlock(level,floor))
                return "Для стола и голубятни нужна ровная площадка 5 × 5.";
            for (int h = 1; h <= 5; h++) if (!chunk.getBlockState(floor.above(h)).isAir())
                return "Уберите препятствия над площадкой 5 × 5.";
        }
        if (!level.getEntitiesOfClass(LivingEntity.class,new AABB(x-2,64,z-2,x+3,69,z+3),
                e -> e.isAlive() && !e.isSpectator()).isEmpty()) return "На площадке штаба стоит боец.";
        if (!m.campaign.spendMaterial(12)) return "Для штаба нужно 12 стройматериалов.";
        Loft created = office.build(site);
        m.note("Развёрнут штаб №" + created.id() + " · " + x + " " + z);
        return "Штаб №" + created.id() + " готов. Для смены карты используйте /lb loft bind.";
    }

    static int received(ServerPlayer p, Match m) {
        if (m.map == null || !m.s.team.containsKey(Match.id(p))) return 0;
        return m.s.intel.received(office(m).address(Match.id(p)),m.time());
    }

    static void marks(ServerPlayer p, Match m, List<Board.Mark> marks) {
        if (m.map == null || !m.s.team.containsKey(Match.id(p))) return;
        var office = office(m);
        for (Loft site : office.lofts()) {
            String state = !site.active() ? " · нет связи" : office.underAttack(site.id()) ? " · под атакой" : "";
            if (office.address(Match.id(p)) == site.id()) state += " · ваш";
            marks.add(new Board.Mark((int)site.at().x(),(int)site.at().z(),"Штаб №" + site.id() + state,
                    site.active() ? 0xff70d9bf : 0xff9b988b,"loft"));
        }
        String id = Match.id(p);
        for (var bird : office.birds()) if (bird.owner().equals(id)) {
            String label = switch (bird.stage()) {
                case OUT -> "Голубь · к штабу №" + bird.destination();
                case PERCHED -> "Голубь · ждёт у штаба №" + bird.destination();
                case RECALL -> "Голубь · возврат письма";
                case WAIT -> "Голубь · нет связи";
                case TRAIN -> "Голубь · учебный полёт";
                default -> "Голубь · домой";
            };
            marks.add(new Board.Mark((int)bird.at().x(),(int)bird.at().z(),label,0xffffefc1,"pigeon"));
        }
    }

    static Board.Post mail(ServerLevel front, ServerPlayer player, Match m) {
        String id = Match.id(player);
        var me = m.s.team.get(id);
        if (m.map == null || me == null) return Board.Post.EMPTY;
        long now = m.time();
        Dispatch post = m.s.intel;
        List<Board.Letter> entries=new ArrayList<>();
        PostOffice office = office(m);
        Loft site = fit(front,player,m) ? office.local(here(player),true) : null;
        Loft bound = office.get(office.address(id));
        String where = site == null ? "до своего " + (int)here(player).distance(bound.at()) + " м" :
                "стол №" + site.id() + (site.active() ? "" : " закрыт");
        String status="Голуби " + post.available(id,now) + "/4 · карта №" + bound.id() + " · " + where;
        for(var s:post.personal(id,now).reversed()){
            var state=post.status(s,now);
            entries.add(letter(s,now,state,m.map,"",state.equals("Личная")?1:0));
        }
        boolean hand=atTable(front,player,post,site);
        boolean here=site!=null && (site.active() || hand);
        if(site!=null && !site.active() && office.damaged(site.id())) {
            var desk=Dispatch.table(site);
            status+=hand?" · только местная карта":" · почтовый стол "+(int)desk.x()+" / "+(int)desk.z();
        }
        if(here) {
            for(var s:post.inbox(site.id(),now).reversed()) {
                var author=m.s.team.get(s.author());
                entries.add(letter(s,now,s.expires()>now?"Штаб":"Устарело",m.map,
                        author==null?"Патруль":author.name,2));
            }
            for(var s:post.published(site.id(),now).reversed())
                entries.add(letter(s,now,"Карта №"+site.id(),m.map,"",2));
        }
        var latest=scout(me) && fit(front,player,m)?post.latest(id,now):null;
        int to=latest==null?0:destination(front,m,player);
        int birds=post.available(id,now);
        var report=latest==null?null:new Board.Report("lastbahmut.06."+targetKey(latest),
                latest.x(),latest.z(),birds);
        if(clerk(m))status+=onDuty(m)?" · дежурный №1, 20 с и 1 паёк":" · дежурный ждёт паёк или ремонт";
        return new Board.Post(status,here,office.lofts().stream().filter(Loft::active).map(Loft::id).toList(),
                entries.stream().limit(120).toList(),latest==null || birds==0?0:latest.id(),to,report,clerk(m),
                m.active() && m.campaign!=null && m.campaign.solo()==null && m.lead(player),
                post.published(bound.id(),now).reversed().stream().filter(s->s.confirmed(now))
                        .map(s->new Dispatch.Call(s.id(),s.x(),s.z(),s.seen(),s.expires(),s.label())).toList(),
                post.requests(id,now),hand && scout(me)?site.id():0);
    }

    private static Board.Letter letter(Dispatch.Spot s,long now,String state,BattleMap map,String author,int action) {
        int x=s.x(),z=s.z();
        if(s.expires()<=now) {
            x=Math.min(x/20*20+10,map.width()-1);
            z=Math.min(z/20*20+10,map.length()-1);
            action=0;
        }
        String label="№"+s.id()+" · "+state+" · "+s.label()+" "+x+" "+z+" · "+((now-s.seen())/20)+" с";
        if(!author.isEmpty())label+=" · "+author;
        return new Board.Letter(s.id(),label,s.note(),action);
    }
}

package ru.lastbahmut.platform;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import ru.lastbahmut.intelligence.Dispatch;
import ru.lastbahmut.intelligence.Observation.Target;
import ru.lastbahmut.maps.BattleMap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Server-side optics and the single allied field post at the starting HQ. */
final class Recon {
    private static final int RANGE = 96;
    private record Landmark(String id, String label, int x, int z, int height) {}
    private static final List<Landmark> LANDMARKS = List.of(
            new Landmark("enemyBunker","Бункер",7,6,5),
            new Landmark("stronghold","Бункер",7,6,5),
            new Landmark("outworks","Бункер",7,6,5),
            new Landmark("lineWest","Бункер",7,6,5),
            new Landmark("lineEast","Бункер",7,6,5),
            new Landmark("gunWest","Батарея",3,5,3),
            new Landmark("gunEast","Батарея",3,5,3),
            new Landmark("camp","Лагерь",4,4,6),
            new Landmark("citadel","Штаб",43,37,18));

    private static boolean scout(Match.Member me) {
        return me.kit.equals("scout") || me.kit.equals("sniper");
    }

    private static boolean fit(ServerLevel level, ServerPlayer player, Match.Member me) {
        return me != null && player.serverLevel() == level && player.isAlive() && !player.isSpectator()
                && me.down == 0 && me.respawn == 0;
    }

    private static double distance(ServerPlayer player, Match m) {
        BattleMap.Point h = m.map.spawn(true);
        return Math.sqrt(player.distanceToSqr(h.x(),h.y(),h.z()));
    }

    private static Target aim(ServerLevel level, ServerPlayer player, Match m) {
        var eye = player.getEyePosition();
        var delta = player.getLookAngle().scale(RANGE);
        var block = level.clip(new ClipContext(eye,eye.add(delta),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,player));
        var end = block.getLocation();
        var entity = ProjectileUtil.getEntityHitResult(player,eye,end,
                player.getBoundingBox().expandTowards(end.subtract(eye)).inflate(1.0),
                e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator(),eye.distanceToSqr(end));
        if (entity != null) {
            var e = entity.getEntity();
            if (!e.getTags().contains(Actors.ENEMY) || e.isInvisibleTo(player)) return null;
            var data = e.getPersistentData();
            boolean wagon = data.contains("lbConvoy");
            boolean commander = m.campaign != null && data.contains("lbUnit")
                    && m.campaign.isCommander(data.getLong("lbUnit"));
            String label = wagon ? "Обоз" : e.getTags().contains("lb.general") ? "Генерал" :
                    commander || e.getTags().contains("lb.commander") ? "Командир" :
                    e.getTags().contains("lb.battery") ? "Батарея" : "Пехота";
            String key = wagon ? "wagon:" + data.getLong("lbConvoy") :
                    data.contains("lbUnit") ? "unit:" + data.getLong("lbUnit") : e.getUUID().toString();
            return new Target(key,label,e.getBlockX(),e.getBlockZ());
        }
        if (block.getType() != HitResult.Type.BLOCK || m.campaign == null) return null;
        var hit = block.getBlockPos();
        for (Landmark landmark : LANDMARKS) {
            var site = m.map.points().get(landmark.id);
            if (site == null) continue;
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

    static void tick(ServerLevel level, Match m, List<ServerPlayer> players) {
        if (!m.active() || m.s.paused) return;
        long now = m.time();
        Dispatch post = m.s.intel;
        List<ServerPlayer> staff = new ArrayList<>();
        for (var p : players) {
            String id = Match.id(p);
            var me = m.s.team.get(id);
            if (!fit(level,p,me)) continue;
            if (distance(p,m) <= 16) staff.add(p);
            if (!scout(me) || !optics(p)) continue;
            Target target = aim(level,p,m);
            var progress = post.focus.watch(id,target,now);
            if (target == null) continue;
            if (progress.complete()) {
                var mark = post.record(id,target.key(),target.label(),target.x(),target.z(),now);
                p.sendSystemMessage(Component.literal("Личная метка №" + mark.id() + " · " + mark.label()
                        + " " + mark.x() + " " + mark.z() + " · /lb dispatch " + mark.id()));
            } else if (progress.held() <= progress.needed() && progress.held() % 4 == 1) {
                p.displayClientMessage(Component.literal("Опознание · " +
                        progress.held() * 100 / progress.needed() + "%"),true);
            }
        }
        post.focus.forgetOffline(now);
        int delivered = post.tick(now,!staff.isEmpty());
        if (delivered > 0) for (var p : staff)
            p.sendSystemMessage(Component.literal("Почта штаба · доставлено меток " + delivered + " · /lb publish"));
    }

    private static Set<Long> selection(String[] args) {
        Set<Long> result = new LinkedHashSet<>();
        if (args.length > 1) for (String token : args[1].split(",",-1)) {
            long id = Long.parseLong(token);
            if (id <= 0 || !result.add(id)) throw new IllegalArgumentException("Нужны разные номера меток.");
        }
        return result;
    }

    static String execute(ServerLevel level, ServerPlayer player, Match m, String[] a) {
        String id = Match.id(player);
        var me = m.s.team.get(id);
        if (!m.active() || m.s.paused || !fit(level,player,me)) return "Разведка сейчас недоступна.";
        Dispatch post = m.s.intel;
        long now = m.time();
        try {
            if (a[0].equals("publish")) {
                if (a.length > 2) return "Укажите номера через запятую.";
                if (distance(player,m) > 16) return "Подойдите к стартовому штабу на 16 блоков.";
                var published = post.publish(now,selection(a));
                if (m.campaign != null) for (var mark : published)
                    m.campaign.intelligence(mark.x(),mark.z(),mark.seen());
                return published.isEmpty() ? "Нет свежих донесений для публикации." :
                        "Опубликовано меток · " + published.size();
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
                String note = a.length > 2 ? String.join(" ",Arrays.copyOfRange(a,2,a.length)) : "";
                int n = post.dispatch(id,selection(a),note,now,distance(player,m),level.isThundering());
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

    static List<String> mail(ServerPlayer player, Match m) {
        String id = Match.id(player);
        var me = m.s.team.get(id);
        if (m.map == null || me == null) return List.of();
        long now = m.time();
        Dispatch post = m.s.intel;
        List<String> lines = new ArrayList<>();
        boolean hq = player.serverLevel().dimension().equals(MatchServer.FRONT)
                && fit(player.serverLevel(),player,me) && distance(player,m) <= 16;
        lines.add("Голуби " + post.available(id,now) + "/4 · " + (hq ? "У стола штаба" : "До штаба " + (int)distance(player,m) + " м"));
        if (hq) for (var s : post.inbox(now).reversed()) {
            var author = m.s.team.get(s.author());
            lines.add(entry(s,now,s.expires() > now ? "Штаб" : "Устарело",m.map) +
                    " · " + (author == null ? "Патруль" : author.name));
            if (!s.note().isEmpty()) lines.add("   " + s.note());
        }
        for (var s : post.personal(id,now).reversed())
            lines.add(entry(s,now,post.status(s,now),m.map));
        if (lines.size() == 1) lines.add("Держите цель в подзорной трубе от 2 до 8 с.");
        return List.copyOf(lines);
    }

    private static String entry(Dispatch.Spot s, long now, String state, BattleMap map) {
        int x = s.x(), z = s.z();
        if (s.expires() <= now) {
            x = Math.min(x / 20 * 20 + 10,map.width() - 1);
            z = Math.min(z / 20 * 20 + 10,map.length() - 1);
        }
        return "№" + s.id() + " · " + state + " · " + s.label() + " " + x + " " + z +
                " · " + ((now - s.seen()) / 20) + " с назад";
    }
}

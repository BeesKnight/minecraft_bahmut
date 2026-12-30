package ru.lastbahmut.platform;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.platform.map.MapBuilder;

import java.util.*;

final class Orders {
    private static final Set<String> PROFILES = Set.of("mill","blitz","normal","long");
    private static final Set<String> VARIANTS = Set.of("normal","close-entry","break-bridge","raid");
    static final List<String> CHANNELS = List.of("all","hq","intel","supply","engineer","guns","west","center","east","sos");

    static String execute(ServerLevel level, ServerPlayer player, Match m, String line) {
        String[] a = line.trim().split("\\s+");
        String action = a[0];
        String key = Match.id(player);
        var s = m.s;
        var me = s.team.get(key);
        boolean lead = m.lead(player);
        if (action.equals("create")) {
            if (!lead || s.phase != Match.Phase.EMPTY) return "Создание доступно ведущему в новом мире.";
            String profile = arg(a,1);
            if (!PROFILES.contains(profile)) return "Карты — mill, blitz, normal, long.";
            boolean mill = profile.equals("mill");
            String variant = mill && a.length >= 3 ? a[2] : "normal";
            if (!VARIANTS.contains(variant)) return "Ожидается normal, close-entry, break-bridge или raid.";
            int difficulty = !mill && a.length >= 3 ? number(a,2,0,3) : 1;
            s.combat = variant.equals("raid");
            m.build(profile, s.combat ? "normal" : variant, difficulty, a.length >= 4 && a[3].equals("mobs"), player);
            return "Готовим карту «" + Board.title(profile) + "». Прогресс виден в штабе.";
        }
        if (action.equals("leave")) {
            if (me != null) {
                if (m.active() && Participants.enrolled(player)) Participants.stash(player,me);
                s.team.remove(key);
                me.ready = false;
                s.departed.put(key,me);
                if (key.equals(s.leader) && !s.team.isEmpty()) s.leader = s.team.keySet().iterator().next();
            }
            Participants.leave(player);
            return "Вы вышли из отряда.";
        }
        if (s.phase == Match.Phase.EMPTY || s.phase == Match.Phase.BUILDING) return "Карта ещё не готова.";
        if (action.equals("join")) {
            if (me != null) return "Вы уже в отряде.";
            if (s.phase == Match.Phase.FINISHED) return "Матч завершён.";
            if (s.team.size() >= 12) return "Все 12 мест заняты.";
            if (player.isPassenger() || player.isSleeping() || !player.isAlive()) return "Встаньте на землю перед входом.";
            var old = s.departed.remove(key);
            if (old == null && m.campaign != null && !m.campaign.admitReinforcement())
                return s.paused ? "Дождитесь снятия паузы." : "Нет свободного резерва.";
            me = old == null ? new Match.Member(player.getGameProfile().getName()) : old;
            s.team.put(key,me);
            int down = me.down, respawn = me.respawn;
            boolean revived = me.fieldRevived;
            Participants.enter(level, player, m, me);
            if (m.active() && old != null) Participants.unstash(player,me);
            me.down = down;
            me.respawn = respawn;
            me.fieldRevived = revived;
            if (down > 0 || respawn > 0) player.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
            return "Добро пожаловать. Откройте штаб клавишей B.";
        }
        if (action.equals("save") && lead) return "Контрольная точка сохранена.";
        if (action.equals("pause") && lead && m.active()) {
            s.paused = !s.paused;
            if (m.campaign != null) m.campaign.pause(s.paused);
            return s.paused ? "Кампания на паузе." : "Кампания продолжается.";
        }
        if (action.equals("lead") && lead) {
            for (var entry : s.team.entrySet()) if (entry.getValue().name.equalsIgnoreCase(arg(a,1))) {
                s.leader = entry.getKey();
                return "Командование передано " + entry.getValue().name;
            }
            return "Такого бойца нет в отряде.";
        }
        if (me == null || player.serverLevel() != level) return "Сначала вступите в отряд.";
        if (action.equals("kit") && s.phase == Match.Phase.LOBBY) {
            String kit = arg(a,1);
            if (!Board.KITS.contains(kit)) return "Неизвестный класс.";
            me.kit = kit;
            me.ready = false;
            Participants.equip(player,kit);
            return "Выбран класс «" + Board.ROLES.get(Board.KITS.indexOf(kit)) + "».";
        }
        if (action.equals("ready") && s.phase == Match.Phase.LOBBY) {
            me.ready = a.length==1 ? !me.ready : switch (a[1]) {
                case "yes" -> true;
                case "no" -> false;
                default -> throw new IllegalArgumentException("Invalid ready state");
            };
            return me.ready ? "Готовность подтверждена." : "Готовность снята.";
        }
        if (action.equals("start") && lead && s.phase == Match.Phase.LOBBY) {
            if (s.team.values().stream().anyMatch(member -> !member.ready)) return "Дождитесь готовности команды.";
            m.start();
            return "Операция началась!";
        }
        if (action.equals("replay") && s.phase == Match.Phase.FINISHED && m.mill != null && lead) {
            String variant = arg(a,1);
            if (!VARIANTS.contains(variant)) return "Неизвестный сценарий.";
            m.actors.clear();
            m.scene.clear();
            Medics.clear(level,m);
            s.team.values().forEach(v -> { v.injury=new Medics.Injury(); v.ready=false; v.down=0; v.respawn=0; });
            s.departed.clear();
            s.scene = new MillScene.State();
            m.scene = new MillScene(s.scene);
            s.combat = variant.equals("raid");
            s.variant = s.combat ? "normal" : variant;
            s.broken = false;
            m.mill = null;
            MapBuilder.setBridge(level,m.map,true);
            s.phase = Match.Phase.LOBBY;
            for (var p : level.players()) {
                var member = s.team.get(Match.id(p));
                if (member == null) continue;
                member.ready = false;
                Participants.spawn(level,p,m.map.spawn(true),member);
            }
            return "Полигон готов к повторному запуску.";
        }
        if (action.equals("channel")) {
            if (!CHANNELS.contains(arg(a,1))) return "Нет такого канала.";
            me.channel = a[1];
            return "Рация · " + me.channel;
        }
        if (action.equals("radio")) {
            String text = line.substring(5).strip();
            if (text.isBlank() || text.contains("§")) return "Введите сообщение.";
            for (var p : level.players()) {
                var member = s.team.get(Match.id(p));
                if (member != null && (member.channel.equals(me.channel) || me.channel.equals("sos")))
                    p.sendSystemMessage(Component.literal("§6[" + me.channel + "] §f" + me.name + " » " + text));
            }
            return "Передано в эфир.";
        }
        if (!m.active() || s.paused) return "Операция не идёт.";
        if (action.equals("giveup")) return Medics.giveUp(level,player,m,me);
        if (action.equals("carry")) return Medics.carry(level,player,m,me);
        if (me.down > 0 || me.respawn > 0) return "Вы временно выбыли из боя.";
        if (action.equals("aid")) return Medics.help(level,player,m,me);
        if (action.equals("spot")) return observe(level,player,m,me);
        if (action.equals("publish")) {
            var hq = m.map.spawn(true);
            if (player.distanceToSqr(hq.x(),hq.y(),hq.z()) > 16*16) return "Подойдите к штабу на старте.";
            return "Опубликовано донесений — " + s.intel.publish(m.time());
        }
        if (m.mill != null) {
            if (!lead) return "Изменять план эвакуации может командующий.";
            var mill = m.mill;
            boolean changed = switch (action) {
                case "close-entry" -> mill.closeEntry();
                case "break" -> mill.breakBridge();
                case "repair" -> mill.repairBridge();
                case "urgent" -> mill.urgentExit();
                case "send" -> mill.depart(arg(a,1).toUpperCase(Locale.ROOT));
                case "cancel" -> mill.cancel();
                case "resume" -> mill.resume();
                case "limit" -> mill.setBoxLimit(number(a,1,0,20));
                case "priority" -> mill.setPriority(arg(a,1).toUpperCase(Locale.ROOT));
                case "cover" -> mill.setCover(!mill.view().cover());
                case "link" -> mill.setRadio(!mill.view().radio());
                default -> false;
            };
            return changed ? "Приказ принят." : "Изменение недоступно. Проверьте связь и состояние колонны.";
        }
        var c = m.campaign;
        if (action.equals("skip") && lead && !net.neoforged.fml.loading.FMLEnvironment.production
                && (player.hasPermissions(2) || !level.getServer().isDedicatedServer())) {
            c.skipPreparation();
            return "Подготовка завершена.";
        }
        return switch (action) {
            case "recruit" -> c.recruit(key,number(a,1,3,16));
            case "disband" -> c.demobilize(key,number(a,1,1,Integer.MAX_VALUE));
            case "order" -> c.order(key,number(a,1,0,Integer.MAX_VALUE),arg(a,2),
                    number(a,3,0,m.map.width()-1),number(a,4,0,m.map.length()-1));
            case "work" -> lead ? c.workforce(arg(a,1),number(a,2,0,64)) : "Нет полномочий.";
            case "stock" -> c.stock();
            case "build","fire","repair","works" -> s.works.execute(level,player,m,a);
            case "inspect" -> me.kit.equals("engineer") ? c.inspect(key,player.getX(),player.getZ()) : "Для осмотра нужен инженер.";
            case "salvage" -> c.salvage(key,player.getX(),player.getZ());
            default -> "Нет такого приказа. Откройте штаб клавишей B.";
        };
    }

    private static String observe(ServerLevel level, ServerPlayer player, Match m, Match.Member me) {
        if (!me.kit.equals("scout") && !me.kit.equals("sniper")) return "Нужен разведчик или снайпер.";
        var eye = player.getEyePosition();
        var ray = player.getLookAngle().scale(96);
        var result = ProjectileUtil.getEntityHitResult(player,eye,eye.add(ray),
                player.getBoundingBox().expandTowards(ray).inflate(1.0),
                e -> e instanceof LivingEntity && e.getTags().contains(Actors.ENEMY),96*96);
        if (result == null || !player.hasLineOfSight(result.getEntity())) return "Наведите прицел на противника.";
        var target = result.getEntity().blockPosition();
        var home = m.map.spawn(true);
        boolean sent = m.s.intel.send(Match.id(player),"Пехота",target.getX(),target.getZ(),m.time(),
                Math.sqrt(player.distanceToSqr(home.x(),home.y(),home.z())),level.isThundering());
        return sent ? "Голубь отправлен в штаб." : "Все голуби в пути или почтовый ящик полон.";
    }
    private static String arg(String[] a, int i) {
        if (i >= a.length) throw new IllegalArgumentException("Недостаточно параметров.");
        return a[i];
    }
    private static int number(String[] a, int i, int min, int max) {
        int n = Integer.parseInt(arg(a,i));
        if (n < min || n > max) throw new IllegalArgumentException("Вне диапазона");
        return n;
    }
}

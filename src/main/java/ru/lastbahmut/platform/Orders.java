package ru.lastbahmut.platform;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.core.Requests.Receipt;
import ru.lastbahmut.core.Requests.Status;
import static ru.lastbahmut.core.Requests.Receipt.translated;
import ru.lastbahmut.platform.map.MapBuilder;

import java.util.*;

final class Orders {
    private static final Set<String> PROFILES = Set.of("mill","blitz","normal","long");
    private static final Set<String> VARIANTS = Set.of("normal","close-entry","break-bridge","raid");
    static final List<String> CHANNELS = List.of("all","hq","intel","supply","engineer","guns","west","center","east","sos");

    static boolean lastReserve(Match m,ServerPlayer player) {
        var me=m.s.team.get(Match.id(player));
        if(m.campaign==null || m.campaign.reserve()!=0 || me==null || me.respawn<=0)return false;
        for(var p:player.serverLevel().players()) {
            var v=m.s.team.get(Match.id(p));
            if(v!=null && v.down==0 && v.respawn==0 && p.isAlive() && !p.isSpectator())return false;
        }
        return true;
    }

    static boolean yardEngineer(Match m,ServerPlayer p) {
        var member=m.s.team.get(Match.id(p));
        return member!=null && member.role().equals("engineer") && member.down==0 && member.respawn==0
                && p.isAlive() && !p.isSpectator() && !p.isPassenger() && !m.s.transport.aboard(p)
                && Math.abs(p.getY()-64)<=2;
    }

    private static String yard(Match m,ServerPlayer p,String[] a) {
        if(!yardEngineer(m,p))return "Нужен инженер на земле у западного орудия или знамени.";
        if(a.length>=2 && (a[1].equals("confirm") || a[1].equals("cancel")) && a.length==3
                || a.length==2 && (a[1].equals("haul") || a[1].equals("disable")))
            return m.campaign.yardOrder(Match.id(p),p.getX(),p.getZ(),a[1],a.length==3?Long.parseLong(a[2]):0);
        return "Укажите /lb yard haul или /lb yard disable, затем подтвердите по номеру.";
    }

    static String execute(ServerLevel level, ServerPlayer player, Match m, String line) {
        return issue(level,player,m,line).reply();
    }

    static Receipt issue(ServerLevel level, ServerPlayer player, Match m, String line) {
        String[] a = line.trim().split("\\s+");
        String action = a[0];
        String key = Match.id(player);
        var s = m.s;
        var me = s.team.get(key);
        boolean lead = m.lead(player);
        if (action.equals("create")) {
            if (!lead || s.phase != Match.Phase.EMPTY) return translated("lobby.create.denied","Создание доступно ведущему в новом мире.");
            String profile = arg(a,1);
            if (!PROFILES.contains(profile)) return translated("lobby.create.profiles","Карты — mill, blitz, normal, long.");
            boolean mill = profile.equals("mill");
            String variant = mill && a.length >= 3 ? a[2] : "normal";
            if (!VARIANTS.contains(variant)) return translated("lobby.create.variants","Ожидается normal, close-entry, break-bridge или raid.");
            int difficulty = !mill && a.length >= 3 ? number(a,2,0,3) : 1;
            s.combat = variant.equals("raid");
            m.build(profile, s.combat ? "normal" : variant, difficulty, a.length >= 4 && a[3].equals("mobs"), player);
            return new Receipt(Status.REPLY,"Готовим карту «" + Board.title(profile) + "». Прогресс виден в штабе.","lobby.create","map."+profile);
        }
        if (action.equals("leave")) {
            if (!m.leaveLobby(key) && me != null) {
                if(m.campaign!=null)m.campaign.forgetChoices(key);
                s.transport.disconnect(level,player,m);
                if (m.active() && Participants.enrolled(player)) Participants.stash(player,me);
                if(m.campaign!=null) m.campaign.logistics().dismiss(key);
                me.field=null;
                me.breakPosition=null;
                me.needsRestore=false;
                s.team.remove(key);
                if(m.campaign!=null)m.campaign.roster(s.team.keySet());
                me.ready = false;
                s.departed.put(key,me);
                if (key.equals(s.deputy)) s.deputy="";
                if (key.equals(s.leader) && !s.team.isEmpty() && !m.active())
                    s.leader=s.team.containsKey(s.deputy)?s.deputy:s.team.keySet().iterator().next();
            }
            Participants.leave(player);
            return translated("lobby.leave","Вы вышли из отряда.");
        }
        if (s.phase == Match.Phase.EMPTY || s.phase == Match.Phase.BUILDING) return translated("lobby.preparing","Карта ещё не готова.");
        if (action.equals("join")) {
            if(me!=null && me.needsRestore && !Participants.enrolled(player) && player.isAlive()
                    && !player.isSleeping() && !player.isPassenger()) {
                int down=me.down,respawn=me.respawn;
                boolean revived=me.fieldRevived;
                Participants.enter(level,player,m,me);
                me.down=down;
                me.respawn=respawn;
                me.fieldRevived=revived;
                Participants.reconcile(level,player,me);
                if(!me.needsRestore && m.active() && m.campaign!=null)m.campaign.reconnected(key);
                TruceLine.check(level,m,player);
                return translated("lobby.restored","Позиция в матче восстановлена.");
            }
            if (me != null) return translated("lobby.already","Вы уже в отряде.");
            if (s.phase == Match.Phase.FINISHED) return translated("lobby.finished","Матч завершён.");
            if (s.team.size() >= 12) return translated("lobby.full","Все 12 мест заняты.");
            if (player.isPassenger() || player.isSleeping() || !player.isAlive()) return translated("lobby.ground","Встаньте на землю перед входом.");
            var old = s.departed.remove(key);
            if (old == null && m.campaign != null && !m.campaign.admitReinforcement())
                return s.paused ? translated("lobby.paused","Дождитесь снятия паузы.") : translated("lobby.no_reserve","Нет свободного резерва.");
            me = old == null ? new Match.Member(player.getGameProfile().getName()) : old;
            if(me.number==0)me.number=++s.nextMember;
            s.team.put(key,me);
            if(s.phase==Match.Phase.LOBBY && s.leader.isEmpty())s.leader=key;
            if(m.campaign!=null && m.campaign.solo()!=null &&
                    (s.team.size()>1 || !m.campaign.solo().owns(key)))m.campaign.solo(null);
            if(m.campaign!=null) {
                m.campaign.roster(s.team.keySet());
                m.campaign.reconnected(key);
            }
            int down = me.down, respawn = me.respawn;
            boolean revived = me.fieldRevived;
            Participants.enter(level, player, m, me);
            if (m.active() && old != null) Participants.unstash(player,me);
            if (old==null && m.campaign!=null) Classes.reissue(player,m,me);
            me.down = down;
            me.respawn = respawn;
            me.fieldRevived = revived;
            if (down > 0 || respawn > 0) player.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
            return translated("lobby.welcome","Добро пожаловать. Откройте штаб через /lb.");
        }
        if (action.equals("save") && lead) return translated("lobby.saved","Контрольная точка сохранена.");
        if(s.stalled) {
            if(!lead)return translated("lobby.host_only","Решение о завершении принимает ведущий");
            if(action.equals("recover"))return new Receipt(Status.REPLY,m.recover(level));
            if(action.equals("close")) {
                s.stalled=false;
                s.stopped=true;
                s.phase=Match.Phase.FINISHED;
                s.returnIn=1200;
                return translated("lobby.closed","Партия закрыта без результата");
            }
            return translated("lobby.stalled","Нет сил для продолжения · /lb recover или /lb close");
        }
        if (action.equals("pause") && !lead) return translated("lobby.pause_denied","Только ведущий может управлять паузой.");
        if (action.equals("pause") && lead && m.active()) {
            boolean pause=switch(line) {
                case "pause" -> !s.paused;
                case "pause on" -> true;
                case "pause off" -> false;
                default -> throw new IllegalArgumentException("pause on/off");
            };
            if(s.paused==pause)return pause?translated("lobby.already_paused","Перерыв уже начался."):translated("lobby.already_active","Матч уже идёт.");
            s.paused=pause;
            s.team.values().forEach(member->member.breakPosition=null);
            if(pause)level.players().forEach(p->MatchServer.holdPosition(m,p));
            if(m.campaign!=null) {
                m.campaign.pause(pause);
                s.checkAttendance=!pause;
            }
            return pause ? translated("lobby.pause","Перерыв · партия сохранена. Можно выйти из игры.") : translated("lobby.resume","Кампания продолжается.");
        }
        if ((action.equals("lead") || action.equals("deputy")) && lead) {
            for (var entry : s.team.entrySet()) if (entry.getValue().name.equalsIgnoreCase(arg(a,1))) {
                if(action.equals("deputy")) {
                    if(entry.getKey().equals(s.leader))return translated("lobby.already_leader","Командующий уже руководит операцией.");
                    s.deputy=entry.getKey();
                    if(m.campaign!=null)m.campaign.commanders(s.leader,s.deputy);
                    String text="Заместитель — "+entry.getValue().name;
                    m.note(text);
                    return new Receipt(Status.REPLY,text);
                }
                s.leader = entry.getKey();
                if(s.leader.equals(s.deputy))s.deputy="";
                if(m.campaign!=null)m.campaign.commanders(s.leader,s.deputy);
                String text="Командование передано " + entry.getValue().name;
                m.note(text);
                return new Receipt(Status.REPLY,text);
            }
            return translated("lobby.not_found","Такого бойца нет в отряде.");
        }
        if (me == null || player.serverLevel() != level) return translated("lobby.join_first","Сначала вступите в отряд.");
        if (action.equals("kit") && s.phase == Match.Phase.LOBBY) {
            String kit = arg(a,1);
            if (!Board.KITS.contains(kit)) return translated("lobby.unknown_kit","Неизвестный класс.");
            me.kit = kit;
            me.ready = false;
            Participants.equip(player,kit);
            return new Receipt(Status.REPLY,"Выбран класс «" + Board.ROLES.get(Board.KITS.indexOf(kit)) + "».","lobby.kit","kit."+kit);
        }
        if (action.equals("ready") && s.phase == Match.Phase.LOBBY) {
            me.ready = a.length==1 ? !me.ready : switch (a[1]) {
                case "yes" -> true;
                case "no" -> false;
                default -> throw new IllegalArgumentException("Invalid ready state");
            };
            return me.ready ? translated("lobby.ready","Готовность подтверждена.") : translated("lobby.unready","Готовность снята.");
        }
        if (action.equals("start") && lead && s.phase == Match.Phase.LOBBY) {
            if (s.team.values().stream().anyMatch(member -> !member.ready)) return translated("lobby.wait_team","Дождитесь готовности команды.");
            m.start();
            return translated("lobby.start","Операция началась!");
        }
        if(line.equals("replay campaign") && lead && s.phase==Match.Phase.FINISHED && m.campaign!=null) {
            m.replay(level);
            return translated("lobby.reset","Возвращаемся в лобби. Идёт восстановление карты.");
        }
        if (action.equals("replay") && s.phase == Match.Phase.FINISHED && m.mill != null && lead) {
            String variant = arg(a,1);
            if (!VARIANTS.contains(variant)) return translated("lobby.variant","Неизвестный сценарий.");
            m.actors.clear();
            m.scene.clear();
            Medics.clear(level,m);
            s.team.values().forEach(v -> { v.injury=new Medics.Injury(); v.ready=false; v.down=0; v.respawn=0; });
            s.departed.clear();
            Recon.clear(m);
            s.intel=new ru.lastbahmut.intelligence.Dispatch();
            s.scene = new MillScene.State();
            m.scene = new MillScene(s.scene);
            s.combat = variant.equals("raid");
            s.variant = s.combat ? "normal" : variant;
            s.broken = false;
            m.mill = null;
            MapBuilder.setBridge(level,m.map,true);
            s.phase = Match.Phase.LOBBY;
            // A disconnected fighter kept their life until the end of the last round,
            // but must not occupy a place in the next departure.
            for(var id:List.copyOf(s.team.keySet()))
                if(level.players().stream().noneMatch(p->id.equals(Match.id(p))))m.leaveLobby(id);
            if(!s.team.containsKey(s.leader))m.leaveLobby(s.leader);
            for (var p : level.players()) {
                var member = s.team.get(Match.id(p));
                if (member == null) continue;
                member.ready = false;
                Participants.spawn(level,p,m.map.spawn(true),member);
            }
            return translated("lobby.training","Полигон готов к повторному запуску.");
        }
        if (action.equals("channel")) {
            if (!CHANNELS.contains(arg(a,1))) return translated("lobby.unknown_channel","Нет такого канала.");
            me.channel = a[1];
            return new Receipt(Status.REPLY,"Рация · " + me.channel,"lobby.channel","radio.channel."+me.channel);
        }
        if (action.equals("radio")) {
            String text = line.substring(5).strip();
            if (text.isBlank() || text.contains("§")) return translated("lobby.empty_message","Введите сообщение.");
            for (var p : level.players()) {
                var member = s.team.get(Match.id(p));
                if (member != null && (member.channel.equals(me.channel) || me.channel.equals("sos") || Stations.hears(p.getUUID(),me.channel)))
                    p.sendSystemMessage(Component.literal("§6[" + me.channel + "] §f" + me.name + " » " + text));
            }
            return translated("lobby.sent","Передано в эфир.");
        }
        if (!m.active() || s.paused) return translated("lobby.inactive","Операция не идёт.");
        if (action.equals("signal") && m.campaign!=null) return FieldSignals.issue(m,player,line,a);
        if (action.equals("offer")) {
            if (a.length!=2 || me.needsRestore || player.isUsingItem() || player.isSpectator()
                    || player.serverLevel()!=level || !player.isAlive() || m.campaign==null || s.stalled)
                return translated("offer.refused","Посадка сейчас недоступна.");
            var booking=me.offers().consume(java.util.UUID.fromString(a[1]),s.campaignId,s.revision,m.time());
            if (booking.isEmpty())return translated("offer.expired","Выберите рейс заново.");
            if (s.transport.aboard(player))return translated("offer.refused","Посадка сейчас недоступна.");
            TransportService.command(level,player,m,booking.get().split(" "));
            return s.transport.aboard(player)?translated("offer.boarded","Место занято. Вы в повозке.")
                    : translated("offer.refused","Посадка сейчас недоступна.");
        }
        if(action.equals("works") && a.length>1 && Set.of("inspect","accept","cancel-offer").contains(a[1]))
            return WorkOffers.execute(level,player,m,a);
        if(action.equals("reportmark"))return Recon.report(level,player,m,a);
        if(action.equals("giveup") && a.length==1)return Medics.confirmationReceipt(level,player,m,me);
        return new Receipt(Status.REPLY,field(level,player,m,line,a,lead));
    }

    private static String field(ServerLevel level, ServerPlayer player, Match m, String line, String[] a, boolean lead) {
        String action=a[0];
        String key=Match.id(player);
        var s=m.s;
        var me=s.team.get(key);
        if(action.equals("signal") && (a.length==2 || a.length>2 && a[1].equals("done"))) {
            if(me.respawn>0 || !player.isAlive() || player.isSpectator() && me.down==0 || m.time()<me.nextSignal)
                return "Дождитесь следующей передачи.";
            String text=switch(a[1]) {
                case "done" -> {
                    var plan=m.campaign==null || m.campaign.solo()!=null?null:m.campaign.operation(key);
                    if(plan==null || plan.duty()==0 ||
                            !line.equals(Board.done(plan.target().index(),plan.duty(),plan.duties())))yield "";
                    yield "Готово · "+plan.duties().get(plan.duty()-1)+" · "+plan.target().title();
                }
                case "help" -> "Нужна помощь";
                case "go" -> "Иду";
                case "hold" -> "Держу";
                case "back" -> "Отхожу";
                default -> "";
            };
            if(text.isEmpty() || me.down>0 && !a[1].equals("help"))return "Сигнал недоступен.";
            me.signal=text;
            me.signalX=me.down>0?(int)me.injury.x:player.getBlockX();
            me.signalZ=me.down>0?(int)me.injury.z:player.getBlockZ();
            me.nextSignal=m.time()+60;
            me.signalUntil=m.time()+400;
            var call=Component.literal(me.name+" · "+text+" · "+me.signalX+" / "+me.signalZ);
            for(var ally:level.players())if(ally!=player && s.team.containsKey(Match.id(ally)))
                ally.sendSystemMessage(call);
            return "Передано · "+text;
        }
        if (s.transport.aboard(player) && Set.of("inspect","salvage","claim","discard","condemn","documents").contains(action))
            return "Сначала высадитесь у знамени.";
        if (action.equals("giveup")) return Medics.giveUp(level,player,m,me,a);
        if (action.equals("carry")) return Medics.carry(level,player,m,me,a);
        if (action.equals("aid")) return Medics.help(level,player,m,me,a);
        if (action.equals("relief"))return Quartermaster.release(level,player,m,line);
        if ((me.down>0 || me.respawn>0) && !(lastReserve(m,player) &&
                (action.equals("order") || action.equals("disband") || action.equals("work"))))
            return "Вы временно выбыли из боя.";
        if (action.equals("loft") || action.equals("spot") || action.equals("dispatch") || action.equals("publish")
                || action.equals("clerk") || action.equals("support"))
            return Recon.execute(level,player,m,a);
        if (m.mill != null) {
            if (!lead && !key.equals(s.deputy)) return "Приказ доступен командующему и заместителю.";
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
        c.commanders(s.leader,s.deputy);
        if(action.equals("muster") && a.length==2 && (a[1].equals("yes") || a[1].equals("no"))) {
            boolean ready=a[1].equals("yes");
            if(!c.ready(key,ready))return "Сбор недоступен или готовность уже изменена.";
            return ready?"Вы готовы. Дождитесь отряда.":"Готовность снята. Подготовка продолжается.";
        }
        if(action.equals("wingpriority") && a.length==2) {
            if(player.isSpectator() || !player.isAlive())return "Выйдите из режима наблюдения.";
            return c.prioritize(key,number(a,1,1,2))?"Группа снабжается первой при равной срочности.":
                    "Приоритет уже задан или нет полномочий штаба.";
        }
        if((action.equals("wing") || action.equals("duty")) && a.length==2) {
            if(player.isSpectator() || !player.isAlive() || player.isPassenger() || s.transport.aboard(player))
                return "Сначала высадитесь у безопасного поста.";
            if(c.wing(key)!=null && Math.abs(player.getY()-64)>2)return "Спуститесь на землю у своего поста.";
            if(action.equals("wing"))
                return c.wing(key,number(a,1,1,2),player.getX(),player.getZ())?"Группа изменена. Проверьте свою задачу.":
                        "Смена группы недоступна. Подойдите к безопасному посту и оставьте бойца в прежней группе.";
            int task=number(a,1,0,3);
            if(!c.duty(key,task,player.getX(),player.getZ()))return c.wing(key)==null?"Дело уже занято или недоступно.":
                    "Дело занято или для смены нужен безопасный пост.";
            return task==0?"Свободные действия.":"Дело принято.";
        }
        if(action.equals("delegate") || action.equals("revoke")) {
            if(!s.leader.equals(key))return "Передача отрядов доступна командующему";
            long id=number(a,1,1,Integer.MAX_VALUE);
            if(action.equals("revoke"))return c.transfer(key,id,null);
            String name=arg(a,2);
            for(var p:level.players()) {
                var target=s.team.get(Match.id(p));
                if(target!=null && target.name.equalsIgnoreCase(name))return c.transfer(key,id,Match.id(p));
            }
            return "Боец должен находиться в партии";
        }
        if (action.equals("kit")) return Classes.exchange(player,m,me,arg(a,1));
        if(action.equals("advance") && a.length==2)
            return !c.openFront(key,number(a,1,0,2))?"Рубеж недоступен или у вас нет полномочий.":
                    c.solo()==null?"Рубеж предложен. Подтвердите готовность в штабе.":"Подготовка завершена. Цель отмечена на карте.";
        if(action.equals("objective") && a.length==2)
            return c.redirect(key,number(a,1,0,29))?"Цель отмечена на карте.":"Рубеж изменился. Выберите доступное знамя.";
        if(action.equals("ride"))return TransportService.command(level,player,m,a);
        if(action.equals("firstshift") && a.length==2)
            return c.startShift(key,number(a,1,0,2))?"Первая партия заказана в тыл.":"Проверьте доступ, резерв и текущую смену.";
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
            case "command" -> a.length==3 && a[2].equals("follow")
                    ? c.command(key,a[1],a[2],player.getBlockX(),player.getBlockZ())
                    : c.command(key,arg(a,1),arg(a,2),number(a,3,0,m.map.width()-1),number(a,4,0,m.map.length()-1));
            case "telegraph" -> Facilities.telegraph(player,m,arg(a,1));
            case "facility" -> Facilities.execute(level,player,m,a);
            case "interact" -> Facilities.interact(level,player,m,a);
            case "solo" -> SoloFront.command(player,m,a);
            case "priority" -> CommandDesk.priority(level,player,m,a);
            case "station" -> Stations.set(m,player,arg(a,1));
            case "store","route","request","quartermaster","shipment" -> Quartermaster.execute(level,player,m,a);
            case "withdraw" -> !lead && !key.equals(s.deputy) ? "Приказ об отходе доступен ведущему и заместителю"
                    : player.isSpectator() || !player.isAlive()?"Вы временно выбыли из боя.":c.withdraw(key,a,lead);
            case "sawmill" -> a.length==2 && Quartermaster.canManage(m,player)
                    ? c.repairMill(key,Long.parseLong(a[1]),lead) : "Нет полномочий.";
            case "work" -> Quartermaster.canManage(m,player) ? c.workforce(arg(a,1),number(a,2,0,64)) : "Нет полномочий.";
            case "stock" -> c.stock();
            case "rescue" -> c.rescue(a.length==1?0:number(a,1,1,Integer.MAX_VALUE));
            case "hamlet" -> s.hamlet.command(level,player,m,a);
            case "plan","build","fire","repair","works" -> s.works.execute(level,player,m,a);
            case "claim" -> !me.basicKit && me.kit.equals("engineer") ? s.works.claim(level,player,m) : "Нужен инженер";
            case "yard" -> yard(m,player,a);
            case "documents" -> player.isSpectator() || !player.isAlive() || player.isPassenger()
                    || s.transport.aboard(player) || Math.abs(player.getY()-64)>2
                    ? "Осмотрите документы на земле у знамени." : c.documents(key,player.getX(),player.getZ());
            case "condemn","discard" -> !me.basicKit && me.kit.equals(action.equals("discard")?"engineer":"officer")
                    ? c.mark(key,player.getX(),player.getZ(),action.equals("discard")) : "Нужен соответствующий класс";
            case "inspect" -> !me.basicKit && me.kit.equals("engineer") ? c.inspect(key,player.getX(),player.getZ()) : "Для осмотра нужен инженер.";
            case "salvage" -> c.salvage(key,player.getX(),player.getZ());
            default -> "Нет такого приказа. Откройте штаб через /lb.";
        };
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

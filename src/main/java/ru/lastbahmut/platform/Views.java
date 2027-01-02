package ru.lastbahmut.platform;

import ru.lastbahmut.maps.Grid;
import net.minecraft.server.level.ServerPlayer;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.Board.Mark;
import java.util.*;

final class Views {
    static Board forPlayer(ServerPlayer p,Match m) {
        var s = m.s;
        String id = Match.id(p);
        var me = s.team.get(id);
        boolean member = me != null, lead = m.lead(p);
        int ready = (int)s.team.values().stream().filter(v->v.ready).count();
        List<String> rows = new ArrayList<>();
        List<String> ledger = new ArrayList<>();
        List<String> journal = new ArrayList<>();
        List<String> jobs = new ArrayList<>();
        List<Mark> marks = new ArrayList<>();
        List<Long> squads = List.of();
        Map<UUID,Long> visibleSquads=Map.of();
        var wagons=new ArrayList<Board.Load>();
        var cards=new LinkedHashMap<Long,List<String>>();
        var arrows=new ArrayList<Board.Arrow>();
        var post=Board.Post.EMPTY;
        var workshop=member && m.campaign!=null?s.works.workshop(p,m):Board.Workshop.EMPTY;
        var rescue=new ArrayList<String>();
        int limit=20;
        boolean broken=false, closed=false;
        String forecast="",trophy="";
        List<String> council=List.of();
        String headline = Board.title(s.profile);
        String detail = "", advice = "";
        int width = m.map == null ? 0 : m.map.width(), length = m.map == null ? 0 : m.map.length();
        if (s.phase == Match.Phase.EMPTY) {
            detail = lead ? "Выберите карту для этого сохранения" : "Ждём выбора карты ведущим";
            advice = "Полигон и кампании создаются в отдельном измерении.";
            rows.add("Мельница · эвакуация раненых");
            rows.add("Блиц · 3 сектора, 10 мин на сбор");
            rows.add("Обычная · 6 секторов, 15 мин");
            rows.add("Зимний фронт · 10 секторов, 20 мин");
        } else if (m.builder != null) {
            headline = (m.map.sectors()>0?"Готовим крепость · ":"Строим карту · ") + (100L*m.builder.cursor()/Math.max(1,m.builder.total())) + "%";
            detail = Board.title(s.profile) + "  " + width + " × " + length;
            advice = "Можно закрыть штаб и продолжать игру.";
        } else if (s.phase == Match.Phase.LOBBY || !member) {
            detail = "Бойцы  " + s.team.size() + "/12    Готовы  " + ready;
            advice = !member ? "Вступите в отряд, чтобы перейти на карту." :
                    "Выберите класс и подтвердите готовность.";
            if (s.phase == Match.Phase.FINISHED) advice = "Партия завершена.";
            if (s.profile.equals("mill")) rows.add(s.combat ? "Защита обоза" : switch(s.variant) {
                case "close-entry" -> "Въезд перекроют на 40-й секунде";
                case "break-bridge" -> "Мост рухнет на 40-й секунде";
                default -> "Эвакуация по целому мосту";
            });
            else rows.add(Board.DIFFICULTIES.get(s.difficulty)+" · при равенстве побеждают мобы");
            for (var v : s.team.values()) rows.add((v.ready ? "✓ " : "· ")+v.name+"  "+Board.ROLES.get(Board.KITS.indexOf(v.kit)));
        } else if (m.mill != null) {
            var v = m.mill.view();
            limit=v.boxLimit();
            closed=v.entryClosed();
            broken=v.bridgeBroken();
            headline = (v.finished() ? "Итог" : "Эвакуация")+"  "+v.saved()+"/6   Ящики "+v.boxesDelivered()+"/27";
            detail = v.finished() ? "Потери "+v.died()+"   Орудие "+(v.gunDelivered()?"спасено":"оставлено") :
                    (v.bridgeBroken()?"Мост разрушен":v.entryClosed()?"Въезд закрыт":"Проезд открыт")+"   Лимит "+v.boxLimit()+" ящ.";
            advice = v.advice();
            for (var w : v.wagons()) {
                String stage = switch(w.state()) {
                    case "LOADING" -> "погрузка";
                    case "WAITING" -> "ожидание";
                    case "MOVING" -> w.detour() ? "объезд" : "в пути";
                    case "UNLOADING" -> "разгрузка";
                    case "RETURNING" -> "разворот";
                    default -> "на месте";
                };
                rows.add(w.id()+"  "+stage+"   "+w.patients()+" ран.  "+w.boxes()+" ящ."+(w.gun() ? " + орудие" : ""));
                marks.add(new Mark((int)w.x(),(int)w.z(),"Повозка "+w.id()+" · "+stage,0xffffc45d,"wagon"));
                wagons.add(new Board.Load(w.id(),stage,w.patients(),w.boxes(),w.gun(),w.etaTick(),w.detour()));
            }
            rows.add("Прикрытие "+(v.cover()?"на месте":"ушло")+"   Связь "+(v.radio()?"есть":"потеряна"));
            long arrival = v.finished() ? v.lastArrivalTick() : v.estimatedLastTick();
            rows.add("Последний раненый  "+(arrival<0?"—":Board.time(arrival))+" / 3:00");
            if (s.combat && !m.scene.event().isBlank()) rows.add(m.scene.event());
            ledger.addAll(m.scene.report(m.mill));
            if (v.finished()) rows.addAll(ledger);
            var events = m.scene.journal();
            for (int i=events.size()-1;i>=Math.max(0,events.size()-20);i--) journal.add(events.get(i));
        } else if (m.campaign != null) {
            var c = m.campaign;
            squads = c.squads(id);
            broken=!c.bridgeOpen();
            forecast=c.forecast();
            for(long number:squads) cards.put(number,c.squadInfo(id,number));
            for(var a:c.assignments(id)) arrows.add(new Board.Arrow(a.id(),a.x(),a.z(),a.targetX(),a.targetZ(),a.action()));
            for(var a:c.stragglers(id))
                marks.add(new Mark(a.x(),a.z(),a.label(),a.blocked()?0xffee7957:0xffffc45d,"straggler/"+a.squad()));
            for(var report:c.reports().stream().limit(16).toList()) {
                // Player reports are plotted below from Dispatch, with the original author and expiry.
                if(!report.patrol())continue;
                boolean fresh=report.expires()>c.ticks();
                marks.add(new Mark(report.x(),report.z(),report.label()+" · "+Board.time(report.seen()),
                        fresh?0xfff4775d:0xff939e98,fresh?"intel":"stale",true,false));
            }
            if(member && s.profile.equals("long") && Math.abs(p.getZ()-3164)<380) {
                var pad=ru.lastbahmut.maps.CityCourtyard.PAD;
                boolean open=s.transport.cityGateOpen();
                marks.add(new Mark(pad.x(),pad.z(),open?"Проход к госпиталю открыт":
                        "Ворота госпиталя · встаньте на жёлтую плиту со двора",open?0xff65e3cf:0xffffc96b,"courtyard"));
            }
            Quartermaster.marks(m,marks);
            CampaignRescue.marks(c,marks);
            rescue.addAll(CampaignRescue.report(c).stream().limit(16).toList());
            headline = s.stopped ? "Без результата" : s.stalled ? "Тупик" : c.finished() ? c.winner().equals("human") ? "Победа" : "Крепость потеряна" :
                    c.preparationLeft()>0 ? "Подготовка  "+ Board.time(c.preparationLeft()*20L) : "Бой за крепости";
            detail = "Резерв "+c.reserve()+"   Пайки "+c.rations()+"   Строймат. "+c.materials();
            advice = s.stalled ? "Ведущий · /lb recover или /lb close" : c.finished() ? "Потери людей "+c.losses(true)+", противника "+c.losses(false) :
                    "Отметьте цель на карте для приказа.";
            int human = 0, enemy = 0;
            for (var o : c.objectives()) {
                if (o.disabled()) continue;
                if (o.magnet()) { if (o.owner().equals("human")) human++; else enemy++; }
                if (!s.stalled && !s.stopped && !c.finished() && o.progress()>0) advice = "Захват "+o.x()+" "+o.z()+" · "+o.progress()*100/o.required()+"%";
                int color = switch (o.owner()) {case "human" -> Mark.ALLY; case "mob" -> 0xffed7159; default -> 0xffdad4b3;};
                String lane=switch(Grid.lane(o.x(),m.map.width())) { case 0 -> "Запад"; case 1 -> "Центр"; default -> "Восток"; };
                String name=(o.magnet()?"Магнетит "+ru.lastbahmut.maps.MagnetRoom.of(o.id()).title:lane+" "+(Grid.sector(o.z(),m.map.length())+1))+" · "+
                        (o.owner().equals("human")?"наш":o.owner().equals("mob")?"вражеский":"свободен");
                if(o.progress()>0) name+=" · "+o.progress()*100/o.required()+"%";
                if(o.magnet()) name+=" · "+ru.lastbahmut.maps.MagnetRoom.of(o.id()).approach;
                if(!o.magnet() && o.owner().equals("human") && !o.supplied()) name+=" · изолирован";
                marks.add(new Mark(o.x(),o.z(),name,color,o.magnet()?"magnet":"flag"));
            }
            rows.add("Магнетиты   наши "+human+"   враг "+enemy);
            rows.add("Штаб   писем "+Recon.received(p,m)+"    Канал "+me.channel);
            rows.add(s.works.summary());
            rows.add("Заместитель · "+(s.deputy.isEmpty()?"не назначен":name(m,s.deputy)));
            council=c.council();
            rows.addAll(council);
            trophy=c.wreckAt(p.getX(),p.getZ());
            if(trophy.isBlank())trophy=c.trophies(p.getX(),p.getZ());
            for(var wreck:c.wrecks().stream().filter(w->Math.hypot(w.x()-p.getX(),w.z()-p.getZ())<=32
                    && c.visible(p.getX(),p.getZ(),w.x(),w.z())).limit(12).toList())
                marks.add(new Mark((int)wreck.x(),(int)wreck.z(),"Обломки №"+wreck.id()+" · "+wreck.boxes()+" ящ.",0xffffa669,"crate"));
            if (!trophy.isBlank()) rows.add(trophy);
            if(c.spoils().holding(id))jobs.add("Списание · удерживайте топор ПКМ");
            jobs.addAll(s.works.queue(16));
            ledger.addAll(Arrays.asList(c.stock().split(" • ")));
            if (c.finished() || s.stopped) {
                rows.clear();
                var all=new LinkedHashMap<>(s.departed);
                all.putAll(s.team);
                rows.addAll(s.chronicle.summary(key->all.containsKey(key)?all.get(key).name:"Боец"));
                rows.addAll(Arrays.asList(c.status().split(" • ")));
                rows.add("Спасено бойцов "+c.rescue().saved()+" · потеряно раненых "+c.rescue().lost());
                rows.add("Смена флагов · свои "+c.gains(true)+" · противник "+c.gains(false));
                rows.add(c.commandReport());
                rows.add(c.enemyLogistics());
                for(var entry:all.entrySet()) {
                    var v=entry.getValue();
                    rows.add(v.name+(s.team.containsKey(entry.getKey())?"":" · вышел"));
                    rows.addAll(v.service.report());
                    rows.add("Захваты "+c.captures(entry.getKey())+" · приказы "+v.orders
                            +" · устранения "+v.kills+" · выбытия "+v.falls);
                }
            }
            for (int i=s.history.size()-1;i>=0;i--) journal.add(s.history.get(i));
            s.works.marks(marks,p.getBlockX(),p.getBlockZ(),m.campaign,workshop);
            var plotted = new HashSet<Long>();
            var units=c.units();
            visibleSquads=InteractionSquads.visible(p,m,units);
            for (var unit : units) if (unit.human() && plotted.size()<40 && plotted.add(unit.squad()))
                marks.add(new Mark((int)unit.x(),(int)unit.z(),"Отряд "+unit.squad(),0xff68cdec,"squad"));
            for (var cart : c.convoys().stream().filter(t->t.human()).limit(24).toList())
                marks.add(new Mark((int)cart.x(),(int)cart.z(),"Обоз · "+cart.boxes()+" ящ.",0xffffc45d,"wagon"));
            if(!c.finished() && !s.stopped)
                for (int i=s.history.size()-1;i>=Math.max(0,s.history.size()-4);i--) rows.add(s.history.get(i));
        }
        if (member && m.map != null) {
            Recon.marks(p,m,marks);
            post=Recon.mail(p.serverLevel().getServer().getLevel(MatchServer.FRONT),p,m);
            var published=new HashSet<Long>();
            for(var spot:s.intel.published(s.intel.office().address(id),m.time()))
                if(spot.observed())published.add(spot.id());
            var contacts=s.intel.visible(id,m.time());
            for (var contact : contacts.reversed().stream().limit(36).toList()) {
                boolean fresh=m.time()<contact.expires();
                var author=s.team.get(contact.author());
                String label=contact.label()+" · "+(author==null?"Патруль":author.name)+" · "+Board.time(contact.seen());
                if (!fresh && contact.observed()) label+=" · устарело";
                int x=fresh?contact.x():contact.x()/20*20+10, z=fresh?contact.z():contact.z()/20*20+10;
                marks.add(new Mark(Math.clamp(x,0,width-1),Math.clamp(z,0,length-1),label,
                        fresh?0xffed7159:0xff929b96,fresh?"intel":"stale",published.contains(contact.id()),false));
            }
            for (var ally:p.serverLevel().players()) {
                var unit=s.team.get(Match.id(ally));
                if (ally!=p && unit!=null && unit.down==0 && unit.respawn==0)
                    marks.add(new Mark(ally.getBlockX(),ally.getBlockZ(),unit.name,0xff65e3cf,"friend",false,unit.role().equals("medic")));
            }
            for(var who:s.team.values())if(m.campaign==null && who.signalUntil>m.time() && who!=me)
                marks.add(new Mark(who.signalX,who.signalZ,who.name+" · "+who.signal,0xffffc96b,"pin"));
            Medics.marks(m,marks);
            marks.add(new Mark(p.getBlockX(),p.getBlockZ(),"Вы",0xffffffff,"player"));
            if (m.active() && !s.stalled && (me.down>0 || me.respawn>0)) headline = Medics.status(m,me);
        }
        boolean enabled=member && m.active() && m.campaign!=null && me.down==0 && me.respawn==0;
        boolean solo=member && m.active() && s.team.size()==1 && m.campaign!=null && m.campaign.solo()!=null
                && m.campaign.solo().owns(id);
        var firstShift=enabled?m.campaign.firstShift(id):null;
        var plan=member && m.active() && m.campaign!=null?m.campaign.operation(id):null;
        var operation=plan==null?null:new Board.Operation(plan.target(),plan.summary(),plan.duties(),
                plan.owners().stream().map(owner->owner.isEmpty()?"":name(m,owner)).toList(),
                plan.duty(),plan.ready(),plan.readyCount(),plan.total(),plan.countdown(),
                enabled && m.campaign.mayPlan(id),m.campaign.defence(),m.campaign.wing(id),m.campaign.request(id));
        if(enabled && !solo && operation!=null) {
            var target=operation.target();
            String task=plan.duty()==0?"Свободно":plan.duties().get(plan.duty()-1);
            marks.add(new Mark(target.x(),target.z(),target.title()+" · "+target.benefit(),0xffffc96b,"mission"));
            var progress=plan.countdown()>0?"Старт через "+plan.countdown()+" с":
                    m.campaign.preparationLeft()>0?"Готовы "+plan.readyCount()+"/"+plan.total():plan.summary();
            marks.add(new Mark(target.x(),target.z(),task+" · "+progress,0xffdae7c8,"soloStatus"));
        }
        var transport=enabled?TransportService.view(m,p):ru.lastbahmut.api.TransportView.NONE;
        if(transport.available()) {
            for(var ride:transport.options())if(ride.action().startsWith("ride board "))
                marks.add(new Mark(ride.x(),ride.z(),ride.title()+" · "+ride.detail(),0xffffc96b,"wagon"));
            if(transport.aboard())marks.add(new Mark(transport.destinationX(),transport.destinationZ(),
                    "Прибытие · "+transport.title(),0xffffc96b,"wagon"));
        }
        var h=s.hamlet.view(m,p);
        if(h!=null && h.phase()!=ru.lastbahmut.evacuation.Hamlet.Phase.DONE
                && h.phase()!=ru.lastbahmut.evacuation.Hamlet.Phase.LOST)
            marks.add(new Mark(h.x(),h.z(),"Последний обоз · "+h.status(),0xffffc66a,"wagon"));
        SoloFront.marks(p,m,marks,firstShift);
        var care=Medics.prompt(p.serverLevel(),p,m);
        if(member && (me.down>0 || me.respawn>0) && !care.carryCommand().isEmpty() && m.campaign!=null) {
            var point=SoloFront.preview(p.serverLevel(),m,p,me.injury);
            String site=me.injury.returnHome?"Крепость":
                    point.equals(m.campaign.reinforcementPoint())?"Тыл · пост недоступен":"Передовой пост";
            String label=site+" · "+point.x()+" / "+point.z();
            String returnKey=me.injury.returnHome?"fort":point.equals(m.campaign.reinforcementPoint())?"rear":"post";
            marks.add(new Mark(point.x(),point.z(),label,0xff75edcd,"return",false,false,
                    "lastbahmut.06.return."+returnKey,List.of(""+point.x(),""+point.z())));
            detail=(me.down>0?"Если погибнете · ":"Сбор · ")+label;
        }
        var desk=CommandDesk.view(p,m,marks);
        List<ru.lastbahmut.api.FieldExchange.Offer> offers=member ? me.offers().publish(s.campaignId,s.revision,m.time(),
                        enabled && !s.paused && !s.stalled && !p.isUsingItem()?transport.options():List.of(),
                        (x,z)->(int)m.campaign.navigation().floor(x+.5,z+.5)) : List.of();
        var orders=new LinkedHashMap<Long,Board.SquadOrder>();
        if(member && m.active() && m.campaign!=null)for(long squad:squads) {
            var status=m.campaign.commandStatus(squad,id);
            if(status!=null)orders.put(squad,new Board.SquadOrder(
                    m.campaign.squadName(squad),m.campaign.squadEmblem(squad),status));
        }
        var duty=ArmyDuties.forPlayer(p,m);
        if(duty!=null)marks.add(new Mark(duty.x(),duty.z(),"",0xffdae7c8,"duty",false,false,
                duty.key(),List.of()));
        var outcome=member && m.campaign!=null ? m.campaign.outcome() : null;
        if(outcome!=null) {
            var personal=outcome.contributions().get(id);
            outcome=new ru.lastbahmut.campaign.Campaign.Outcome(outcome.tick(),outcome.winner(),
                    outcome.people(),outcome.enemies(),outcome.humanLosses(),outcome.enemyLosses(),
                    outcome.deliveries(),outcome.lostConvoys(),outcome.reserve(),outcome.wounded(),
                    outcome.rescued(),outcome.spentLives(),outcome.stores(),outcome.objectives(),
                    personal==null ? Map.of() : Map.of(id,personal));
        }
        var signals = FieldSignals.visible(m,p);
        for (var signal : signals) {
            if (signal.status()==ru.lastbahmut.campaign.TeamSignals.Status.CANCELLED) continue;
            var point = signal.point();
            marks.add(new Mark(point.x(),point.z(),signal.sender(),0xffffc96b,"pin",false,false,
                    signal.kind().key(),List.of()));
        }
        return new Board(s.phase.name(),s.profile,s.combat?"raid":s.variant,s.difficulty,s.revision,
                lead,member,member&&me.ready,member?me.kit:"",s.team.size(),ready,m.time(),headline,detail,advice,
                rows,width,length,marks,squads,member?me.channel:"",s.paused,ledger,journal,jobs,
                new Board.Briefing(broken,closed,limit,wagons,forecast,post,rescue,cards,arrows,
                        s.team.values().stream().map(t->t.name).toList(),name(m,s.leader),name(m,s.deputy),
                        workshop,
                        member && m.campaign!=null?m.campaign.commands(id,lead,k->name(m,k)):Map.of(),
                        member && m.campaign!=null?m.campaign.recruitment(id):null,
                        enabled && m.campaign.canOpenFront(id),firstShift,
                        member && m.campaign!=null?m.campaign.logistics().firstDeliveries(m.campaign::ready):List.of(),solo,
                        enabled?m.campaign.directions(id):List.of(),
                        enabled?m.campaign.captureNear(id,p.getX(),p.getZ()):null,transport,
                        enabled && s.profile.equals("long")?SoloFront.industry(m.campaign):"",
                        care,operation,h,
                        member && m.campaign!=null && m.campaign.respite(),
                        member && s.paused && !s.stalled && m.campaign!=null?briefing(m,id,post,h):List.of(),
                        member?me.number:0,member && (me.down>0 || me.respawn>0),
                        member && s.phase==Match.Phase.LOBBY?ru.lastbahmut.campaign.KitChoice.suggest(s.team.entrySet()
                                .stream().filter(e->!e.getKey().equals(id)).map(e->e.getValue().kit).toList()):"",
                        s.stalled,member?Quartermaster.relief(m,p):List.of(),
                        enabled?m.campaign.millRepair():null,enabled && Quartermaster.canManage(m,p),council,trophy,
                        enabled?m.campaign.yard(id,p.getX(),p.getZ(),Orders.yardEngineer(m,p)):null),
                member && m.campaign!=null?Quartermaster.view(m,p):"",
                member && m.campaign!=null?m.campaign.withdrawalDisplay(
                        id,enabled && !s.paused && !s.stalled && p.isAlive() && !p.isSpectator()
                                && (lead || id.equals(s.deputy))):"",
                s.campaignId,member ? Stations.status(m,p) : "",
                member && m.campaign!=null ? "Комплекты "+m.campaign.kits()+" · стрелы "+m.campaign.arrows()+
                    (me.basicKit?" · запасной меч":""):"",
                member && m.campaign!=null && Classes.near(p,m),desk,
                member && Stations.broadcasting(m,p),member ? List.copyOf(me.events) : List.of(),visibleSquads,
                offers,boardingOffers(p,offers),Map.copyOf(orders),outcome,
                WorkOffers.current(m,p),WorkOffers.kinds(m,p),rear(m,p,enabled),
                signals,FieldSignals.options(m,p));
    }

    private static Board.Rear rear(Match m,ServerPlayer p,boolean enabled) {
        if(!enabled)return null;
        var planner=m.campaign.logistics().planner();
        boolean canManage=Quartermaster.canManage(m,p) && !m.s.paused && !m.s.stalled
                && p.isAlive() && !p.isSpectator() && !p.isPassenger() && !m.s.transport.aboard(p);
        var archers=m.campaign.units().stream().filter(u->u.human() && u.role().equals("archer"))
                .map(ru.lastbahmut.campaign.Campaign.Unit::squad).distinct().sorted().toList();
        return new Board.Rear(planner.mode(),planner.quotes(m.campaign),canManage,m.s.works.batteries(),archers);
    }
    private static Map<UUID,UUID> boardingOffers(ServerPlayer p,List<ru.lastbahmut.api.FieldExchange.Offer> offers) {
        if(offers.isEmpty())return Map.of();
        var targets=new HashMap<UUID,UUID>();
        for(var e:p.serverLevel().getEntities(p,p.getBoundingBox().inflate(5),entity->
                entity.getTags().contains(Actors.ACTOR) && !entity.getTags().contains(Actors.ENEMY)
                        && entity.isAlive() && !entity.isInvisibleTo(p) && p.hasLineOfSight(entity))) {
            var tag=e.getPersistentData();
            boolean join=tag.contains("lbPassenger");
            long vehicle=join?tag.getLong("lbPassenger"):tag.contains("lbRide")?tag.getLong("lbRide"):tag.getLong("lbConvoy");
            if(vehicle==0)continue;
            for(var offer:offers) if(offer.target()==vehicle && offer.action()==(join?
                    ru.lastbahmut.api.FieldExchange.Action.JOIN:ru.lastbahmut.api.FieldExchange.Action.BOARD)) {
                targets.put(e.getUUID(),offer.id());
                break;
            }
        }
        return Map.copyOf(targets);
    }

    /** Reuse the recipient's board, including its fog-of-war and group assignment. */
    static String arrival(Board board) {
        if(!board.member() || !board.phase().equals("ACTIVE") || board.paused() || board.profile().equals("mill"))return "";
        var field=board.field();
        if(field.casualty())return board.headline()+" · "+board.detail();
        var plan=field.operation();
        String route=plan==null?(field.broken()?"Мост разрушен · путь через брод":"Мост открыт"):
                plan.target().title()+" · "+plan.summary();
        String task="";
        if(plan!=null) {
            var need=plan.request();
            int own=plan.duty()-1;
            int open=plan.owners().indexOf("");
            if(need!=null)task=need.title()+" · "+need.x()+" / "+need.z();
            else if(own>=0)task="Ваше дело · "+plan.duties().get(own);
            else if(open>=0)task="Свободно · "+plan.duties().get(open);
        }
        if(!field.council().isEmpty())route+=". "+field.council().getFirst();
        return task.isEmpty()?route:route+". "+task;
    }

    private static String name(Match m,String id) {
        var member=m.s.team.get(id);
        return member==null?"—":member.name;
    }

    private static List<String> briefing(Match m,String id,Board.Post post,ru.lastbahmut.evacuation.Hamlet.View h) {
        var lines=new ArrayList<String>();
        lines.add("Сборка "+ru.lastbahmut.core.BuildIdentity.SHORT+" · "+Board.time(m.time()));
        var plan=m.campaign.operation(id);
        if(plan!=null)lines.add("Задача · "+plan.summary());
        var line=m.campaign.objectives().stream().filter(o->!o.magnet() && o.supplied() && o.owner().equals("human"))
                .max(java.util.Comparator.comparingInt(o->o.z())).orElse(null);
        if(line!=null)lines.add("Снабжение до сектора "+(Grid.sector(line.z(),m.map.length())+1)+" · "+
                (m.campaign.bridgeOpen()?"мост открыт":"мост закрыт"));
        var orders=m.campaign.assignments(id);
        lines.add("Мои приказы · "+orders.size());
        for(var a:orders) {
            String name=switch(a.action()) {
                case "follow" -> "За мной";
                case "hold" -> "Держать";
                case "assault" -> "Штурм";
                case "retreat" -> "Отойти";
                case "cover" -> "Прикрытие";
                case "patrol" -> "Патруль";
                default -> "Ожидание";
            };
            lines.add("№"+a.id()+" · "+name+" · "+a.targetX()+" / "+a.targetZ());
        }
        int before=lines.size();
        m.s.transport.briefing(m,lines);
        if(h!=null && (h.phase()==ru.lastbahmut.evacuation.Hamlet.Phase.OUT || h.phase()==ru.lastbahmut.evacuation.Hamlet.Phase.BACK))
            lines.add("Хутор · "+h.status());
        lines.add(before,"Рейсы · "+(lines.size()-before));
        var last=post.contacts().stream().max(java.util.Comparator.comparingLong(c->c.seen())).orElse(null);
        lines.add(last==null?"Свежих публикаций нет":"Последнее письмо · "+last.label()+" · "+
                last.x()+" / "+last.z()+" · "+Board.time(last.seen()));
        return lines;
    }
}

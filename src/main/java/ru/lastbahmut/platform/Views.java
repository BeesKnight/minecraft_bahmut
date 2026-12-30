package ru.lastbahmut.platform;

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
        String headline = Board.title(s.profile);
        String detail = "", advice = "";
        int width = m.map == null ? 0 : m.map.width(), length = m.map == null ? 0 : m.map.length();
        if (s.phase == Match.Phase.EMPTY) {
            detail = lead ? "Выберите карту для этого сохранения" : "Ждём выбора карты ведущим";
            advice = "Полигон и кампании создаются в отдельном измерении.";
            rows.add("Мельница · эвакуация раненых");
            rows.add("Блиц · 3 сектора, 10 мин на сбор");
            rows.add("Обычная · 6 секторов, 15 мин");
            rows.add("Долгая · 10 секторов, 20 мин");
        } else if (m.builder != null) {
            headline = "Строим карту · " + (100L*m.builder.cursor()/Math.max(1,m.builder.total())) + "%";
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
                marks.add(new Mark((int)w.x(),(int)w.z(),w.id(),0xffffc45d));
            }
            rows.add("Прикрытие "+(v.cover()?"на месте":"ушло")+"   Связь "+(v.radio()?"есть":"потеряна"));
            long arrival = v.finished() ? v.lastArrivalTick() : v.estimatedLastTick();
            rows.add("Последний раненый  "+(arrival<0?"—":Board.time(arrival))+" / 3:00");
            if (s.combat && !m.scene.event().isBlank()) rows.add(m.scene.event());
            ledger.addAll(m.scene.report(m.mill));
            if (v.finished()) rows.addAll(ledger);
            var events = m.scene.journal();
            for (int i=events.size()-1;i>=Math.max(0,events.size()-20);i--) journal.add(events.get(i));
            for (String key : List.of("yard","bridge","ward","westA","westB","hospital","mill")) {
                var point = m.map.point(key);
                String name = switch(key) {
                    case "yard" -> "Погрузка";
                    case "bridge" -> "Мост";
                    case "ward" -> "Приёмка";
                    case "hospital" -> "Госпиталь";
                    case "mill" -> "Мельница";
                    default -> "Объезд";
                };
                marks.add(new Mark(point.x(),point.z(),name, key.equals("bridge") && v.bridgeBroken()?0xffd25c43:0xff9aa9a5));
            }
        } else if (m.campaign != null) {
            var c = m.campaign;
            squads = c.squads(id);
            headline = c.finished() ? c.winner().equals("human") ? "Победа" : "Крепость потеряна" :
                    c.preparationLeft()>0 ? "Подготовка  "+ Board.time(c.preparationLeft()*20L) : "Бой за крепости";
            detail = "Резерв "+c.reserve()+"   Пайки "+c.rations()+"   Строймат. "+c.materials();
            advice = c.finished() ? "Потери людей "+c.losses(true)+", противника "+c.losses(false) :
                    "Отметьте цель на карте для приказа.";
            int human = 0, enemy = 0;
            for (var o : c.objectives()) {
                if (o.disabled()) continue;
                if (o.magnet()) { if (o.owner().equals("human")) human++; else enemy++; }
                if (o.progress()>0) advice = "Захват "+o.x()+" "+o.z()+" · "+o.progress()*100/o.required()+"%";
                int color = switch (o.owner()) {case "human" -> 0xff63c5ef; case "mob" -> 0xffed7159; default -> 0xffdad4b3;};
                marks.add(new Mark(o.x(),o.z(),o.magnet()?"◆ "+o.id():o.id(),color));
            }
            rows.add("Магнетиты   наши "+human+"   враг "+enemy);
            rows.add("Штаб   писем "+s.intel.received(c.ticks())+"    Канал "+me.channel);
            rows.add(s.works.summary());
            String trophy = c.trophies(p.getX(),p.getZ());
            if (!trophy.isBlank()) rows.add(trophy);
            jobs.addAll(s.works.queue(16));
            ledger.addAll(Arrays.asList(c.stock().split(" • ")));
            if (c.finished()) rows.addAll(Arrays.asList(c.status().split(" • ")));
            for (int i=s.history.size()-1;i>=0;i--) journal.add(s.history.get(i));
            for (String key : List.of("bridge","hospital","store","barracks")) {
                var point = m.map.point(key);
                String name = switch(key) {
                    case "bridge" -> "Мост";
                    case "store" -> "Склад";
                    case "hospital" -> "Госпиталь";
                    default -> "Казарма";
                };
                marks.add(new Mark(point.x(),point.z(),name,0xff98c8ba));
            }
            var plotted = new HashSet<Long>();
            for (var unit : c.units()) if (unit.human() && marks.size()<100 && plotted.add(unit.squad()))
                marks.add(new Mark((int)unit.x(),(int)unit.z(),"Отряд "+unit.squad(),0xff498ac9));
            for (var cart : c.convoys()) if (cart.human() && marks.size()<150)
                marks.add(new Mark((int)cart.x(),(int)cart.z(),"Обоз · "+cart.boxes()+" ящ.",0xffffc45d));
            for (int i=s.history.size()-1;i>=Math.max(0,s.history.size()-4);i--) rows.add(s.history.get(i));
        }
        if (member && m.map != null) {
            for (var contact : s.intel.visible(id,m.time()))
                marks.add(new Mark(contact.x(),contact.z(),contact.label()+" "+Board.time(contact.seen()),
                        m.time()<contact.expires()?0xffed7159:0xff858585));
            Medics.marks(m,marks);
            marks.add(new Mark(p.getBlockX(),p.getBlockZ(),"Вы",0xffffffff));
            if (me.down>0 || me.respawn>0) headline = me.down>0 ? "Ранение · "+Board.time(me.down) : "Пополнение · "+Board.time(me.respawn);
        }
        return new Board(s.phase.name(),s.profile,s.combat?"raid":s.variant,s.difficulty,s.revision,
                lead,member,member&&me.ready,member?me.kit:"",s.team.size(),ready,m.time(),headline,detail,advice,
                rows,width,length,marks,squads,member?me.channel:"",s.paused,ledger,journal,jobs);
    }
}

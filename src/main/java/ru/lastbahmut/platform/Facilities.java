package ru.lastbahmut.platform;

import ru.lastbahmut.maps.Grid;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.Facility;
import ru.lastbahmut.api.FieldActions;
import net.minecraft.world.item.Items;
import ru.lastbahmut.api.Facility.Entry;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.FacilityBook;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.economy.ProductionPlan;
import ru.lastbahmut.maps.Workstations;
import ru.lastbahmut.maps.Workstations.Stop;
import ru.lastbahmut.network.FacilityLink;
import ru.lastbahmut.network.Link;
import ru.lastbahmut.platform.map.MapBuilder;

/** No client-provided command text is forwarded. Build the allowed actions anew on each click. */
final class Facilities {
    private static boolean front(ServerPlayer p) {
        return p.serverLevel().dimension().equals(MatchServer.FRONT)
                || p.isFakePlayer() && p.serverLevel().getServer() instanceof net.minecraft.gametest.framework.GameTestServer;
    }
    private static boolean accessible(ServerPlayer p,Match m,Stop stop) {
        var member=m.s.team.get(Match.id(p));
        if(m.campaign==null || !m.active() || m.campaign.finished() || m.s.paused || m.campaign.paused()
                || member==null || member.down>0 || member.respawn>0 || member.needsRestore
                || !p.isAlive() || p.isSpectator() || !Participants.enrolled(p)
                || !front(p) || p.containerMenu!=p.inventoryMenu)return false;
        var level=p.serverLevel();
        var pos=new BlockPos(stop.x(),stop.y(),stop.z());
        var eye=p.getEyePosition();
        var center=Vec3.atCenterOf(pos);
        if(eye.distanceToSqr(center)>36 || !level.hasChunkAt(pos)
                || !level.getBlockState(pos).is(MapBuilder.state(stop.tile()).getBlock()))return false;
        var hit=level.clip(new ClipContext(eye,center,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        return hit.getType()==HitResult.Type.MISS || hit.getBlockPos().equals(pos);
    }

    private static int[] bay(Match m,String site) {
        var b=m.map.point(site);
        return new int[]{b.x(),b.z()+switch(site) {
            case "fort" -> 0;
            case "cityStore" -> 8;
            default -> -8;
        }};
    }

    /** Nearby stock is a quote for a specified site, not a reservation. */
    static FieldActions.Arrows arrows(Match m,ServerPlayer p) {
        var member=m.s.team.get(Match.id(p));
        if(member==null || !member.role().equals("sniper") && !member.role().equals("archer"))return null;
        int carried=p.getInventory().countItem(Items.ARROW);
        if(carried>=FieldActions.Arrows.CAP)return null;
        for(var site:List.of("fort","store","cityStore","enemyStore")) {
            if(!m.map.points().containsKey(site))continue;
            var at=bay(m,site);
            if(p.distanceToSqr(at[0]+.5,64,at[1]+.5)>64 || !m.campaign.ready(site))continue;
            var l=m.campaign.logistics();
            for(var store:l.stores())if(store.x()==at[0] && store.z()==at[1] && store.open())
                return FieldActions.Arrows.quote(member.role(),site,store.id(),carried,
                        l.available(store.id()).getOrDefault(Item.ARROWS,0));
        }
        return null;
    }

    static String interact(ServerLevel level,ServerPlayer p,Match m,String[] a) {
        if(a.length<5 || p.serverLevel()!=level || !front(p)
                || m.s.transport.aboard(p) || !Participants.enrolled(p))return "Действие недоступно";
        var pos=new BlockPos(Integer.parseInt(a[2]),Integer.parseInt(a[3]),Integer.parseInt(a[4]));
        if(!p.canInteractWithBlock(pos,0) || !level.hasChunkAt(pos))return "Подойдите к объекту";
        if(a[1].equals("work") && a.length==6) {
            if(FieldUse.busy(p) || p.isShiftKeyDown())return "Освободите руки для работы";
            var hit=p.pick(p.blockInteractionRange(),1,false);
            if(!(hit instanceof net.minecraft.world.phys.BlockHitResult b) || hit.getType()!=HitResult.Type.BLOCK
                    || !b.getBlockPos().equals(pos))return "Наведите на секцию";
            var workshop=m.s.works.workshop(p,m);
            var job=workshop.nearby().at(workshop.plots(),pos.getX(),pos.getY(),pos.getZ());
            if(job==null || !job.allowed() || job.id()!=Integer.parseInt(a[5]))
                return "Проверьте выбранную секцию и класс";
            if(!p.getMainHandItem().is(job.shovel()?Items.IRON_SHOVEL:Items.IRON_AXE))
                return job.shovel()?"Возьмите лопату":"Возьмите топор";
            return m.s.works.execute(level,p,m,new String[]{"works","join",a[5]});
        }
        var stop=Workstations.at(m.map,pos.getX(),pos.getY(),pos.getZ());
        if(stop==null || !accessible(p,m,stop))return "Подойдите к отмеченному рабочему месту";
        if(a[1].equals("card") && a.length==5) {
            open(level,p,m,pos);
            return "";
        }
        if(!a[1].equals("arrows") || a.length!=7 || FieldUse.busy(p) || p.isShiftKeyDown())
            return "Для быстрой выдачи освободите руки";
        var quote=arrows(m,p);
        if(quote==null || !quote.site().equals(stop.id()) || quote.depot()!=Integer.parseInt(a[5])
                || quote.count()!=Integer.parseInt(a[6]) || quote.count()==0)
            return "Выдача изменилась · проверьте доступ и запас стрел";
        return Quartermaster.execute(level,p,m,new String[]{"store","issue",a[5],"ARROWS"});
    }

    static boolean open(ServerLevel level,ServerPlayer p,Match m,BlockPos pos) {
        if(level!=p.serverLevel() || m.map==null || m.campaign==null)return false;
        Stop at=Workstations.at(m.map,pos.getX(),pos.getY(),pos.getZ());
        if(at==null)return false;
        if(!accessible(p,m,at))return true;
        var s=FacilityLink.start(p,m.s.campaignId,at);
        Link.send(p,Views.forPlayer(p,m),false);
        FacilityLink.send(p,ledger(m,p,at,s.token()),true);
        return true;
    }

    static String telegraph(ServerPlayer p,Match m,String site) {
        if(!CommandDesk.near(p,m) || !Quartermaster.canManage(m,p))return "Нужны полномочия у штабного стола";
        Stop station=Workstations.all(m.map).stream().filter(a->a.id().equals(site)).findFirst().orElse(null);
        if(station==null || java.util.Arrays.stream(ru.lastbahmut.economy.Depot.Recipe.values())
                .noneMatch(r->Logistics.produces(m.map,site,r)))return "У этого объекта нет производственных смен";
        var desk=new Facilities(m,p,station);
        if(!desk.online)return desk.status;
        var s=FacilityLink.start(p,m.s.campaignId,station,true);
        FacilityLink.send(p,desk.view(s.token()),true);
        return "Штабной телеграф · "+station.label();
    }
    private static boolean connected(ServerPlayer p,Match m,FacilityLink.Session s) {
        if(!s.remote())return accessible(p,m,s.station());
        return CommandDesk.near(p,m) && Quartermaster.canManage(m,p) && !m.s.paused
                && m.campaign.ready(s.station().id()) && Participants.enrolled(p);
    }

    static void refresh(ServerPlayer p,Match m) {
        var s=FacilityLink.session(p);
        if(s==null)return;
        if(!s.campaign().equals(m.s.campaignId) || !connected(p,m,s)) {
            FacilityLink.send(p,null,false);
            return;
        }
        FacilityLink.send(p,ledger(m,p,s.station(),s.token()),false);
    }

    static Facility ledger(Match m,ServerPlayer p,Stop station,String token) {
        return new Facilities(m,p,station).view(token);
    }

    static String execute(ServerLevel level,ServerPlayer p,Match m,String[] a) {
        var session=FacilityLink.session(p);
        if(a.length<3 || session==null || !session.token().equals(a[1]) || !session.campaign().equals(m.s.campaignId)
                || p.serverLevel()!=level || !connected(p,m,session))return "Подойдите к рабочему месту и откройте его заново";
        var desk=new Facilities(m,p,session.station());
        if(!desk.online)return desk.status;
        var choice=desk.rows.stream().filter(r->r.id().equals(a[2])).findFirst().orElse(null);
        if(choice==null || !choice.lock().isEmpty())return "Действие больше недоступно";
        if(choice.batch()!=null && a.length==7) {
            return FacilityBook.order(desk.c,m.map,desk.stop.id(),desk.manager,choice.id(),
                    Integer.parseInt(a[3]),Integer.parseInt(a[4]),Integer.parseInt(a[5]),Integer.parseInt(a[6]));
        }
        if(a.length==3 && choice.id().startsWith("supply_"))
            return ProductionPlan.startSupplier(desk.c,desk.manager,choice.id());
        if(a.length==3 && choice.id().startsWith("millcart_"))
            return FacilityBook.dispatchMill(desk.c,desk.stop.id(),desk.manager,choice.id());
        if(session.remote())return "По телеграфу доступны только производственные смены";
        if(a.length!=3)return "Проверьте параметры";
        if(choice.id().equals("openStore")) {
            int[] bay=desk.bay();
            if(!desk.manager || !desk.c.friendlyAt(bay[0],bay[1]) || !desk.c.spendMaterial(20))return "Нужны контроль и 20 материалов";
            int id=desk.l.create(bay[0],bay[1],30);
            if(id<0) { desk.c.refundWork(20,0); return "У ворот нет места для погрузки"; }
            return "Открыт склад №"+id+" · 30 мест";
        }
        if(choice.id().equals("ward"))return desk.c.rescue().ward(desk.c.rescue().prefersField()?"main":"field",desk.l,m.map);
        String cmd=desk.commands.get(choice.id());
        return cmd==null?"Проверьте параметры":Orders.execute(level,p,m,cmd);
    }

    private final Match m;
    private final ServerPlayer p;
    private final Campaign c;
    private final Stop stop;
    private final Logistics l;
    private final boolean manager,online;
    private final String status,role;
    private final List<Entry> rows=new ArrayList<>();
    private final Map<String,String> commands=new HashMap<>();
    private String icon="flag";
    private Board.Mark objective;

    private Facilities(Match match,ServerPlayer player,Stop stop) {
        m=match;p=player;c=m.campaign;l=c.logistics();this.stop=stop;
        manager=Quartermaster.canManage(m,p);
        role=m.s.team.get(Match.id(p)).role();
        var at=m.map.point(stop.id());
        int index=Grid.slot(at.x(),at.z(),m.map);
        var flag=c.objectives().get(index);
        online=c.ready(stop.id()) && c.friendlyAt(at.x(),at.z()) && !c.withdrawal().closed(at.x(),at.z());
        boolean capture=!flag.owner().equals("human");
        status=online?"Под контролем":c.withdrawal().closed(at.x(),at.z())?"Идёт эвакуация":ProductionPlan.access(c,stop.id());
        if(!online) {
            String title="Сектор "+(index/3+1);
            if(capture) {
                objective=new Board.Mark(flag.x(),flag.z(),title,0xffffc96b,"flag");
                long distance=Math.round(Math.hypot(flag.x()-p.getX(),flag.z()-p.getZ()));
                String benefit="Откроется здание «"+stop.label()+"».";
                if(stop.id().equals("village") && m.s.profile.equals("long")) {
                    var wood=m.map.point("sawmill");
                    benefit="Откроются управа и лесопилка · "+wood.x()+" / "+wood.z()+".";
                }
                add("sector",title,"","Нет доступа",status,null,
                        "Знамя   X "+flag.x()+"   Z "+flag.z()+"   ·   "+distance+" бл.",
                        c.preparationLeft()>0?"Захват откроется через "+Board.time(c.preparationLeft()*20L):
                                "Знамя уже на месте. Захват "+flag.progress()*100/flag.required()+"%",
                        "Стойте у знамени в радиусе 12 блоков.",
                        "5 с на установку и 60 с без врагов в круге.",
                        "После захвата нужен путь к тылу и 30 с.",benefit);
            } else {
                objective=new Board.Mark(flag.x(),flag.z(),title,0xffffc96b,"flag");
                add("sector",title,"","Нет доступа",status,null,
                    "Знамя   "+flag.x()+" / "+flag.z(),status,
                    !flag.supplied()?"Соедините свои сектора с тылом.":c.withdrawal().closed(at.x(),at.z())?
                            "Дождитесь окончания эвакуации.":"Удерживайте круг у знамени.");
            }
            return;
        }
        rows.addAll(FacilityBook.book(c,m.map,stop.id(),manager));
        if(!rows.isEmpty() && !stop.id().equals("camp") && !stop.id().equals("necropolis")) {
            icon=stop.kind().equals("smith")?"work":"mill";return;
        }
        switch(stop.kind()) {
            case "house" -> {
                if(stop.id().equals("barracks"))barracks();
                else if(stop.id().equals("enemyBarracks"))muster();
                else {
                    if(stop.id().equals("village") && m.s.profile.equals("long")) {
                        var wood=m.map.point("sawmill");
                        objective=new Board.Mark(wood.x(),wood.z(),"Лесопилка",0xffffc96b,"point");
                        add("wood","Лесопилка","Древесина","Показать лесопилку","",null,
                            "Управа принимает донесения и вызывает помощь.",
                            "Лесопилка   X "+wood.x()+"   Z "+wood.z(),
                            "Назначьте 4 рабочих на заготовку древесины.",
                            "Обоз сам отвезёт груз в тыл на склад №0.",
                            "40 дерева и 20 камня → 40 стройматериалов.",
                            "Снабжение → Склады и рейсы → Стройматериалы.");
                    }
                    observation();
                }
            }
            case "hospital" -> hospital();
            case "store","fort" -> warehouse();
            case "bunker" -> {
                icon="base";
                add("repair","Ремонт бункера","","Начать ремонт",role.equals("engineer")?"":"Нужен инженер",
                    "fire clear","Материалы в тылу   "+c.materials(),"Останьтесь рядом до окончания работ.");
                defend();
            }
            case "battery" -> {
                icon="magnet";
                for(var report:c.reports()) {
                    int x=report.x(),z=report.z();
                    add("fire"+x+"x"+z,"Огонь по донесению",x+" / "+z,"Осадный выстрел",
                            m.lead(p) || role.equals("officer")?"":"Нужен офицер",
                            "fire "+x+" "+z+" siege 1 0",report.label(),"Цель   "+x+" / "+z,
                            "Нужны исправное полевое орудие,","два бойца и один снаряд.");
                }
                add("guns","Огневые задачи","","Запросить доклад","","fire status",
                    "Узел управления огнём полевых батарей.","Цели поступают от передовых дозоров.",
                    "Снаряды в тылу   "+l.available(0).getOrDefault(Item.SHELLS,0));
                defend();
            }
            case "tent" -> { muster();defend(); }
            default -> { observation();defend(); }
        }
    }

    private void add(String key,String title,String value,String action,String lock,String cmd,String... lines) {
        rows.add(new Entry(key,title,value,action,lock,List.of(lines),null));
        if(cmd!=null)commands.put(key,cmd);
    }

    private void muster() {
        icon="squad";
        var ranks=c.recruitment(Match.id(p));
        for(int size:new int[]{4,8,12,16})add("group"+size,"Набор отряда",size+" чел.","Сформировать",ranks.reason(size),
                "recruit "+size,ranks.summary()+(ranks.escort()>0?"   ·   Охранение №"+ranks.escort():""),
                ranks.limit()==3?"Офицер может вести до 5 отрядов.":"Офицер · до 5 отрядов","Резерв   "+c.reserve()+" / "+size,
                "Комплекты   "+c.kits()+" / "+size,"Стрелы   "+c.arrows()+" / "+(size/4*24));
    }
    private void barracks() {
        muster();
        String player=Match.id(p);
        var escort=c.recruitment(player).escort();
        c.commands(player).forEach((id,order)->{
            if(order.delegated() || order.temporary())return;
            boolean returning=order.demobilizing();
            var info=c.squadInfo(player,id);
            add((returning?"recall":"dismiss")+id,"Отряд №"+id,id==escort?"Охранение":"",
                    returning?"Отменить роспуск · За мной":"Вернуть и распустить №"+id,"",
                    returning?"order "+id+" follow 0 0":"disband "+id,
                    info.getFirst(),info.get(1),info.get(2),
                    "Отряд сам вернётся в казарму.",
                    "По прибытии выжившие пополнят резерв.",
                    "Комплекты и стрелы вернутся на склад.");
        });
        for(int i=0;i<Board.KITS.size();i++) {
            var kit=Board.KITS.get(i);
            boolean equipped=kit.equals(role);
            add("kit"+kit,Board.ROLES.get(i),equipped?"Выдан":"","Получить комплект",
                    equipped?"Уже выдан":"", "kit "+kit,"Оружейная полка","Комплекты в наличии   "+c.kits(),
                    "Стрелы в наличии   "+c.arrows(),"Старое снаряжение сдаётся при обмене.");
        }
    }
    private void hospital() {
        icon="hospital";
        var r=c.rescue();
        add("ambulance","Эвакуация",r.wounded()+" ран.","Выслать повозку","","rescue",
                "Санитарных повозок на линии   "+r.wagons().size(),"Занято санитаров   "+r.staff(),
                "Спасено   "+r.saved()+"    Потеряно   "+r.lost(),"Свободный резерв   "+c.reserve());
        if(r.field()!=null)add("ward","Приём раненых","",r.prefersField()?"Везти в госпиталь":"Везти в лазарет",
                manager || role.equals("medic")?"":"Нужен медик или интендант",null,
                "Приоритет   "+(r.prefersField()?"лазарет":"госпиталь"),
                "Места в лазарете   "+r.freeFieldBeds(m.time())+"/2","Склад лазарета   №"+r.field().store());
        for(var patient:r.patients().stream().filter(v->v.cart()==0 &&
                (v.phase()==ru.lastbahmut.medical.Rescue.Phase.BLEEDING ||
                 v.phase()==ru.lastbahmut.medical.Rescue.Phase.STABLE)).limit(30).toList())
            add("aid"+patient.id(),"Раненый №"+patient.id(),"","Выслать за бойцом","","rescue "+patient.id(),
                    "Отряд №"+patient.squad(),"Последняя точка   "+(int)patient.x()+" / "+(int)patient.z());
        defend();
    }
    private int[] bay() {
        return bay(m,stop.id());
    }
    private void warehouse() {
        icon="crate";
        var shortage=ProductionPlan.shortage(c,Item.MATERIAL);
        if(shortage!=null)rows.add(FacilityBook.shortage(shortage,manager));
        int[] bay=bay();
        var store=l.stores().stream().filter(v->v.x()==bay[0] && v.z()==bay[1]).findFirst().orElse(null);
        if(store==null) {
            add("openStore","Погрузочная площадка","","Открыть склад",manager?"":"Нужен интендант",null,
                    "Оборудовать 30 мест для грузов","Стоимость   20 стройматериалов","Свободно   "+c.materials(),
                    "Погрузка у ворот   "+bay[0]+" / "+bay[1]);
            return;
        }
        int id=store.id();
        var goods=l.available(id);
        String used="Склад №"+id+"    Ящики   "+Logistics.slots(store.goods())+"/"+store.slots();
        var offer=arrows(m,p);
        boolean priced=offer!=null && offer.site().equals(stop.id()) && offer.count()>0;
        if(priced) {
            add("issueARROWS_"+offer.count(),"Пополнить стрелы","× "+offer.count(),offer.description(),"",
                    "store issue "+id+" ARROWS",used,"Личный лимит   "+FieldActions.Arrows.CAP,
                    "Свободно   "+goods.getOrDefault(Item.ARROWS,0));
            rows.addFirst(rows.removeLast());
        }
        for(Item item:Item.values()) {
            int n=goods.getOrDefault(item,0),slot=Logistics.units(item);
            String name=FacilityBook.title(item);
            String stock="Свободно   "+n+"    В пути   "+l.incoming(id,item);
            if(!(priced && item==Item.ARROWS)
                    && switch(item){case FOOD,ARROWS,BANDAGE,ARMOUR,CHARGE,REPAIR -> true;default -> false;})
                add("issue"+item,name,""+n,"Получить со склада",!store.open()?"Склад закрыт":n==0?"Нет запаса":
                    p.distanceToSqr(store.x()+.5,64,store.z()+.5)>64?"Откройте пюпитр у ворот":"",
                    "store issue "+id+" "+item,used,stock,"Выдача у ворот   "+store.x()+" / "+store.z());
            if(id==0)continue;
            add("order"+item,"Подвоз · "+name,""+n,"Заказать пополнение",!manager?"Нужен интендант":
                    store.open()?"":"Склад закрыт","request add 0 "+id+" "+item+" "+slot+" "+slot*2+" 3 auto auto",
                    used,stock,"Пополнять из тыла до "+slot*2,"При остатке меньше "+slot);
        }
    }
    private void observation() {
        icon="intel";
        var b=m.map.point(stop.id());
        add("pin","Личная отметка","","Пометить район","","spot word "+b.x()+" "+b.z(),
                "Квадрат 20 × 20   ·   Срок 1 минута",
                "Актуальных донесений   "+c.reports().size(),c.bridgeOpen()?"Мост открыт":"Мост разрушен",
                "Наблюдение с поста   "+b.x()+" / "+b.z());
        add("relay","Разведка","","Отправить голубя",
                role.equals("sniper") || role.equals("scout")?"":"Нужен разведчик или снайпер","dispatch",
                "Передача личных наблюдений в штаб.","Отправка расходует одного голубя.");
        add("alert","Запрос подкрепления","","Передать по рации","","radio Поддержка у поста "+stop.label()+" "+b.x()+" "+b.z(),
                "Свой канал связи","Передать название и координаты поста.");
    }
    private void defend() {
        var b=m.map.point(stop.id());
        for(long squad:c.squads(Match.id(p)))add("post"+squad,"Гарнизон","№"+squad,"Занять оборону","",
                "order "+squad+" hold "+b.x()+" "+b.z(),"Отряд №"+squad+" займёт позиции","у здания   "+b.x()+" / "+b.z(),
                "Приказ заменит текущий маршрут.");
    }
    private Facility view(String token) {
        return new Facility(m.s.campaignId,m.s.revision,token,stop.label(),icon,stop.x()+" / "+stop.z(),status,
            online,c.reserve(),rows.stream().noneMatch(r->r.batch()!=null)?List.of():l.stores().stream()
                    .filter(Logistics.Store::open).map(Logistics.Store::id).toList(),List.copyOf(rows),objective);
    }
}

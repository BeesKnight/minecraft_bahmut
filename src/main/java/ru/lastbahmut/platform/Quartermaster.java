package ru.lastbahmut.platform;

import ru.lastbahmut.maps.Grid;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.economy.Logistics.Mode;
import ru.lastbahmut.economy.Logistics.Path;
import ru.lastbahmut.economy.SupplyView;
import ru.lastbahmut.economy.ProductionPlan;
import ru.lastbahmut.economy.RearPlanner;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.intelligence.PostOffice;
import ru.lastbahmut.logistics.Transport;

/** Permission checks and physical transfers stay on the server thread. */
final class Quartermaster {
    private Quartermaster() {}

    static boolean canManage(Match m,ServerPlayer p) {
        String id=Match.id(p);
        return m.campaign!=null && m.s.team.containsKey(id)
                && (m.lead(p) || id.equals(m.s.deputy) || id.equals(m.campaign.logistics().officer()));
    }
    /** Offer the exact shift to reduce. A second request after the first slot opens must not release another worker. */
    static List<Board.Relief> relief(Match m,ServerPlayer p) {
        var c=m.campaign;
        if(c==null || !m.active() || m.s.paused || c.reserve()!=0 || !canManage(m,p)
                || m.s.team.values().stream().noneMatch(v->v.respawn>0))return List.of();
        var me=m.s.team.get(Match.id(p));
        if(me.down>0 || me.respawn>0 && !Orders.lastReserve(m,p))return List.of();
        var choices=new java.util.ArrayList<Board.Relief>();
        for(var shift:c.logistics().shifts(c::ready))if(shift.workers()>0)
            choices.add(new Board.Relief(Logistics.name(shift.recipe().product),shift.workers(),
                    "relief "+shift.recipe().name()+" "+shift.workers()));
        int builders=m.s.works.freeableCrew(m,p);
        if(builders>0)choices.add(new Board.Relief("стройка",builders,"relief crew "+builders));
        return List.copyOf(choices);
    }

    static String release(ServerLevel level,ServerPlayer p,Match m,String command) {
        for(var choice:relief(m,p))if(choice.command().equals(command)) {
            String id=command.split(" ")[1];
            int next=choice.workers()-1;
            if(id.equals("crew"))return m.s.works.releaseBuilder(level,p,m,next);
            String reply=m.campaign.workforce(id,next);
            return m.campaign.reserve()==1?"Освобождён один человек · "+choice.source():reply;
        }
        return "Смена недоступна. Проверьте полномочия и резерв.";
    }
    private static String officer(Match m) {
        var member=m.s.team.get(m.campaign.logistics().officer());
        return member==null?"Не назначен":member.name;
    }
    static void marks(Match m,List<Board.Mark> marks) {
        if (m.campaign==null) return;
        for (var s:m.campaign.logistics().stores().stream().limit(40).toList())
            marks.add(new Board.Mark(s.x(),s.z(),"Склад №"+s.id()+(s.open()?" · "+Logistics.slots(s.goods())+"/"+s.slots():" · закрыт"),
                s.open()?0xffe6c576:0xff908b7f,"crate"));
    }
    static String view(Match m,ServerPlayer p) {
        if (m.campaign==null || !m.s.team.containsKey(Match.id(p))) return "";
        var c=m.campaign;
        var l=c.logistics();
        var stores=l.stores().stream().sorted(Comparator.comparingDouble(s->s.id()<3?s.id():
            3+Math.hypot(s.x()-p.getX(),s.z()-p.getZ()))).limit(64).map(s->{
            var held=new EnumMap<Item,Integer>(Item.class);
            var incoming=new EnumMap<Item,Integer>(Item.class);
            var available=l.available(s.id());
            for (var item:Item.values()) {
                int n=s.goods().getOrDefault(item,0)-available.getOrDefault(item,0);
                if (n>0) held.put(item,n);
                int shipped=l.incoming(s.id(),item);
                if (shipped>0) incoming.put(item,shipped);
            }
            return new SupplyView.Balance(s.id(),s.x(),s.z(),s.slots(),Logistics.slots(s.goods()),
                !s.open()?"Закрыт":l.supplied(s.id())?"В сети":"Отрезан",available,incoming,held,l.wagons(s.id()));
        }).toList();
        return Match.JSON.toJson(new SupplyView(canManage(m,p),m.lead(p),officer(m),
            m.s.team.values().stream().map(t->t.name).toList(),stores,l.orders(),l.trips(),l.shifts(c::ready),
            l.players(),l.shipment(),l.nextSupplies(),l.bonus(),c.reserve(),l.vehicleAt(p.getX(),p.getZ()),
            ProductionPlan.CHAIN.stream().map(recipe->ProductionPlan.inspect(c,recipe)).toList(),l.policy(),
            l.planner().mode(),l.planner().quotes(c)));
    }

    static String execute(ServerLevel level,ServerPlayer p,Match m,String[] a) {
        var member=m.s.team.get(Match.id(p));
        if (m.campaign==null || !m.active() || m.s.paused || m.campaign.finished() || m.campaign.paused()
                || p.serverLevel()!=level || !p.isAlive() || p.isSpectator() || member==null || member.down>0 || member.respawn>0)
            return "Снабжение недоступно.";
        var l=m.campaign.logistics();
        try {
            if (a[0].equals("quartermaster")) {
                if (a.length==1) return "Интендант · "+officer(m);
                if (!m.lead(p)) return "Интенданта назначает командующий.";
                if (a.length!=2) return "Укажите имя бойца или off.";
                if (a[1].equals("off")) l.appoint("");
                else {
                    var candidate=m.s.team.entrySet().stream().filter(e->e.getValue().name.equalsIgnoreCase(a[1]))
                            .findFirst().orElse(null);
                    if (candidate==null) return "Такого бойца нет в отряде.";
                    l.appoint(candidate.getKey());
                }
                m.note("Интендант · "+officer(m));
                return "Интендант · "+officer(m);
            }
            if (a[0].equals("store") && a.length>=2) {
                if (a[1].equals("issue") && a.length==4) return issue(p,member,m,num(a[2]),item(a[3]));
                if (a[1].equals("list")) return l.stores().stream().limit(12)
                        .map(s->"№"+s.id()+" · "+s.x()+"/"+s.z()+" · "+Logistics.slots(s.goods())+"/"+s.slots())
                        .collect(java.util.stream.Collectors.joining("\n"));
                if (a[1].equals("create") && a.length==3 && (canManage(m,p) ||
                        !member.basicKit && member.kit.equals("engineer"))) return create(level,p,m,num(a[2]));
            }
            if (!canManage(m,p)) return "Нужны полномочия интенданта, заместителя или командующего.";
            if (a[0].equals("route") && a.length==3 && a[1].equals("refit")) {
                double feet=m.campaign.navigation().floor(p.getX(),p.getZ());
                if (feet<=0 || Math.abs(p.getY()-feet)>3) return "Подойдите к повозке на земле.";
                return l.refit(num(a[2]),p.getX(),p.getZ());
            }
            if(a[0].equals("store") && a.length==4 && a[1].equals("batch"))
                return ProductionPlan.start(m.campaign,canManage(m,p),Recipe.valueOf(upper(a[2])),num(a[3]));
            if (a[0].equals("store") && a.length==7 && a[1].equals("production")) {
                var recipe=Recipe.valueOf(upper(a[2]));
                if(num(a[3])>0) {
                    var lock=ProductionPlan.access(m.campaign,l.location(recipe));
                    if(!lock.isEmpty())return lock;
                    if(!l.open(num(a[4])))return "Этот склад закрыт";
                    if(!l.supplied(num(a[4])))return "Этот склад отрезан";
                }
                boolean ok=l.production(recipe,num(a[3]),num(a[4]),num(a[5]),num(a[6]));
                return ok?"Смена назначена · склад №"+a[4]:"Проверьте штат, лимит, склад и ожидающую партию.";
            }
            if (a[0].equals("shipment") && a.length==2) {
                var here=new PostOffice.Point(p.getX(),p.getY(),p.getZ());
                if (Recon.office(m).lofts().stream().noneMatch(s->s.active() && s.near(here)))
                    return "Для заявки в тыл подойдите к действующему штабу.";
                l.shipment(Logistics.Shipment.valueOf(upper(a[1])));
                long eta=(m.time()/36000+1)*36000;
                String response="Штаб · "+Logistics.title(l.shipment())+" · въезд в "+Board.time(eta);
                m.note(response);
                return response;
            }
            if (a[0].equals("request") && a.length==3 && a[1].equals("policy")) {
                l.policy(ru.lastbahmut.economy.Freight.Policy.valueOf(upper(a[2])));
                String notice="Нормы снабжения · "+l.policy().title;
                m.note(notice);
                return notice;
            }
            if(a[0].equals("request") && a.length>=3) {
                var planner=l.planner();
                if(a[1].equals("mode") && a.length==3) {
                    planner.mode(RearPlanner.Mode.valueOf(upper(a[2])));
                    return "Режим интенданта изменён.";
                }
                if(a[1].equals("drop") && a.length==3)
                    return planner.drop(RearPlanner.Goal.valueOf(upper(a[2])))?"Цель снята.":"Цель уже снята.";
                if(a[1].equals("goal") && (a.length==5 || a.length==6)) {
                    var goal=RearPlanner.Goal.valueOf(upper(a[2]));
                    boolean targeted=goal==RearPlanner.Goal.ARROWS || goal==RearPlanner.Goal.BATTERY;
                    if(targeted!=(a.length==6))return "Укажите номер отряда или батареи.";
                    long squad=goal==RearPlanner.Goal.ARROWS?Long.parseLong(a[3]):0;
                    int battery=goal==RearPlanner.Goal.BATTERY?num(a[3]):0;
                    if(battery>0)planner.batteries(m.s.works.workshop(p,m).guns().stream()
                            .map(g->new RearPlanner.Battery(g.id(),g.plan().x(),g.plan().z(),g.ammo())).toList());
                    var request=new RearPlanner.Request(goal,squad,num(a[a.length-2]),num(a[a.length-1]),battery);
                    return planner.request(m.campaign,request)?"Цель принята.":"Проверьте цель, отряд и ограничения.";
                }
                if(a[1].equals("approve") && a.length==5)
                    return planner.approve(m.campaign,RearPlanner.Goal.valueOf(upper(a[2])),Long.parseLong(a[3]),num(a[4]))
                            ?"Партия оплачена.":"Обновите смету.";
            }
            if (a[0].equals("request") && a.length==3)
                return l.manage(num(a[2]),a[1])?"Заявка обновлена.":"Номер заявки или действие не найдено.";
            if (a[0].equals("route") && (a.length==3 || a.length==4)) {
                if (a[1].equals("redirect")!=(a.length==4)) return "Укажите склад назначения.";
                return l.control(Long.parseLong(a[2]),a[1],a.length==4?num(a[3]):-1)
                    ?"Приказ передан экипажу.":"Нет такого рейса или получателя.";
            }
            if (a[0].equals("request") && a.length==10 || a[0].equals("route") && (a.length==12 || a.length==13)) {
                boolean request=a[0].equals("request");
                boolean lead=!request && a[1].equals("lead");
                Mode mode=request?Mode.REQUEST:lead?Mode.ONCE:Mode.valueOf(upper(a[1]));
                if (request && !a[1].equals("add") || !request && mode==Mode.REQUEST) return "Укажите тип рейса.";
                int source=a[2].equals("auto")?-1:num(a[2]),target=num(a[3]);
                if (lead) {
                    var s=l.store(source);
                    if (!nearStore(p,m,s))
                        return "Для ручного рейса встаньте у склада отправления.";
                }
                var type=a[8].equals("auto")?null:Transport.valueOf(upper(a[8]));
                if (type==Transport.TRAIN) return "На карте нет железнодорожной линии.";
                int id=l.order(mode,source,target,item(a[4]),num(a[5]),num(a[6]),num(a[7]),type,
                        a[9].equals("auto")?-1:num(a[9]),request?Path.AUTO:Path.valueOf(upper(a[10])),
                        request || a[11].equals("none")?null:item(a[11]),request?15:a.length==13?num(a[12]):60,
                        lead?Match.id(p):"");
                return id<0?"Проверьте склады, норму, приоритет и повторные заявки.":"Заявка №"+id+
                        (lead?" · ведите обоз, не отходя дальше 18 блоков.":" принята.");
            }
        } catch (IllegalArgumentException ex) {
            return "Проверьте номера, тип груза и параметры снабжения.";
        }
        return "Откройте в штабе раздел снабжения.";
    }

    private static int num(String text) { return Integer.parseInt(text); }
    private static String upper(String text) { return text.toUpperCase(Locale.ROOT); }
    private static Item item(String text) { return Item.valueOf(upper(text)); }

    private static boolean nearStore(ServerPlayer p,Match m,Logistics.Store store) {
        if(store==null || !store.open())return false;
        double x=store.x()+.5,z=store.z()+.5;
        double feet=m.campaign.navigation().floor(x,z);
        return feet>0 && Math.abs(p.getY()-feet)<=2 && p.distanceToSqr(x,feet,z)<=64;
    }

    private static String issue(ServerPlayer p,Match.Member member,Match m,int id,Item item) {
        var l=m.campaign.logistics();
        var s=l.store(id);
        if (!nearStore(p,m,s)) return "Подойдите к открытому складу.";
        if (p.containerMenu!=p.inventoryMenu || !p.inventoryMenu.getCarried().isEmpty()) return "Закройте инвентарь.";
        var inv=p.getInventory();
        if (item==Item.REPAIR || item==Item.ARMOUR) {
            var kit=item==Item.ARMOUR;
            boolean damaged=kit?inv.armor.stream().anyMatch(ItemStack::isDamaged):p.getMainHandItem().isDamaged();
            if (!damaged) return kit?"Надетая броня цела.":"Возьмите в основную руку повреждённую вещь.";
            if (!l.withdraw(id,Map.of(item,1))) return "Нет свободного комплекта.";
            if (kit) inv.armor.forEach(stack->{ if (stack.isDamaged()) stack.setDamageValue(0); });
            else p.getMainHandItem().setDamageValue(0);
            p.inventoryMenu.broadcastChanges();
            return kit?"Надетая броня восстановлена.":"Снаряжение восстановлено.";
        }
        var kind=switch(item) {
            case FOOD -> Items.BREAD; case ARROWS -> Items.ARROW; case BANDAGE -> Items.PAPER;
            case CHARGE -> Items.FIRE_CHARGE; default -> null;
        };
        int cap=switch(item) {
            case FOOD -> 8;
            case ARROWS -> !member.basicKit && (member.kit.equals("sniper") || member.kit.equals("archer"))?ru.lastbahmut.api.FieldActions.Arrows.CAP:0;
            case BANDAGE -> !member.basicKit && member.kit.equals("medic")?8:2;
            case CHARGE -> !member.basicKit && member.kit.equals("sapper")?1:0;
            default -> 0;
        };
        if (kind==null || cap==0) return "Личный набор не включает этот груз.";
        int n=Math.min(cap-inv.countItem(kind),l.available(id).getOrDefault(item,0));
        if (n<=0) return "Личный лимит исчерпан или на складе нет запаса.";
        if (!l.withdraw(id,Map.of(item,n))) return "Выдача приостановлена.";
        ItemStack stack=new ItemStack(kind,n);
        inv.add(stack);
        int left=stack.getCount();
        if (left>0) l.deposit(id,Map.of(item,left));
        p.inventoryMenu.broadcastChanges();
        return left==n?"Освободите место в инвентаре.":"Выдано · "+Logistics.name(item)+" × "+(n-left);
    }

    private static String create(ServerLevel level,ServerPlayer p,Match m,int capacity) {
        int cost=switch(capacity) { case 2->2; case 8->6; case 30->20; case 100->40; case 300->80; default->-1; };
        if (cost<0) return "Вместимость · 2, 8, 30, 100 или 300 мест.";
        int x=p.getBlockX()+3*p.getDirection().getStepX(),z=p.getBlockZ()+3*p.getDirection().getStepZ();
        var site=new Blueprint(Blueprint.Kind.GUN,x,z,0,1).at(m.map);
        var c=m.campaign;
        int feet=c.navigation().floor(x+.5,p.getY(),z+.5);
        if (!p.onGround() || feet<=0 || Math.abs(p.getBlockY()-feet)>1 || site.protects(m.map) || m.s.works.occupied(site)
                || Recon.intersects(m,site) || c.occupied(site) || !c.friendlyAt(x,z)
                || c.withdrawal().closed(x,z) || c.preparationLeft()>0 && z>=Grid.depth(m.map.length()))
            return "Нужна свободная площадка в снабжаемом тылу, вне дороги и целей.";
        var at=new BlockPos(x,feet,z);
        var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
        if (chunk==null || !chunk.getBlockState(at.below()).isCollisionShapeFullBlock(level,at.below())
                || !chunk.getBlockState(at).isAir() || !chunk.getBlockState(at.above()).isAir()
                || !level.noCollision(new net.minecraft.world.phys.AABB(at).expandTowards(0,1,0)))
            return "Освободите площадку в трёх блоках перед собой.";
        if (!c.spendMaterial(cost)) return "Нужно "+cost+" стройматериалов.";
        int id=c.logistics().create(x,z,capacity);
        if (id<0) {
            c.refundWork(cost,0);
            return "Другой склад слишком близко или достигнут предел.";
        }
        // Solid non-container marker. There is no second vanilla inventory to exploit.
        level.setBlock(at,Blocks.STRIPPED_SPRUCE_WOOD.defaultBlockState(),3);
        level.setBlock(at.above(),Blocks.LANTERN.defaultBlockState(),3);
        m.note("Развёрнут склад №"+id+" · "+x+" / "+z);
        return "Склад №"+id+" готов · "+capacity+" мест.";
    }
}

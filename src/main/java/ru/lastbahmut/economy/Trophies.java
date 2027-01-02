package ru.lastbahmut.economy;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;

/** A cache is created once with the map. A new flag resets access, never the contents. */
public final class Trophies {
    public enum Crate {
        FOOD(Depot.Item.FOOD, 30, "пайки"),
        MATERIAL(Depot.Item.MATERIAL, 50, "стройматериалы"),
        ARROWS(Depot.Item.ARROWS, 128, "стрелы");

        public final Depot.Item item;
        public final int quantity;
        public final String label;

        Crate(Depot.Item item, int quantity, String label) {
            this.item = item;
            this.quantity = quantity;
            this.label = label;
        }
    }

    private static final int DURATION = 300;
    static final int YARD=25;
    private static final int DISABLE=12*20, LOAD_GUN=20*20;
    public enum Gun { READY, RESERVED, DISMANTLING, HAULED, DISABLED }
    private Gun gun=Gun.READY;
    private int gunTicks;
    private String gunEngineer="";
    private transient Predicate<String> engineers;

    public Gun gun() {return gun;}
    public boolean gunRemoved() {return gun==Gun.HAULED || gun==Gun.DISABLED;}
    public int gunSeconds() {
        return gun==Gun.DISMANTLING?Math.ceilDiv(DISABLE-gunTicks,20):
                gun==Gun.RESERVED && gunTicks>0?Math.ceilDiv(LOAD_GUN-gunTicks,20):0;
    }

    /** Renew the engineer check on each server tick. The saved name is not a permission grant. */
    public void gunCrew(Predicate<String> engineer) {engineers=engineer;}

    static BattleMap.Point gunBay(BattleMap map) {return map.point("gunWest").offset(8,0,0);}

    private boolean yardControlled(Front front) {
        var p=front.flag(YARD);
        return p.owner()==Front.HUMAN && !p.disputed() && p.challenger()==Front.NEUTRAL;
    }

    private static boolean byGun(BattleMap map,double x,double z) {
        var at=map.point("gunWest");
        return Math.hypot(x-at.x(),z-at.z())<=8;
    }

    public boolean gunAvailable(Front front,BattleMap map,double x,double z,boolean haul) {
        if(!"long".equals(map.id()) || gun!=Gun.READY || sites.size()<=YARD || !yardControlled(front))return false;
        Cache c=sites.get(YARD);
        return c.claimed && c.owner==Front.HUMAN && c.inspected() && !c.emptied && !c.marked && !c.documentsRead
                && c.booking==0 && (!haul || front.flag(YARD).supplied())
                && (byGun(map,x,z) || haul && nearby(front,x,z)==YARD);
    }

    public String gun(Front front,BattleMap map,Depot depot,Convoys traffic,String player,double x,double z,boolean haul) {
        if(sites.size()>YARD && sites.get(YARD).documentsRead)
            return "Ведомость уже изъята · западное орудие недоступно";
        if(player==null || player.isBlank() || player.length()>128 || player.startsWith("@")
                || !gunAvailable(front,map,x,z,haul))
            return "Проверьте осмотр, контроль двора и свободную площадку";
        if(haul) {
            if(!depot.driver(traffic.nextTrip()))return "Для вывоза орудия нужен свободный возница";
            var c=sites.get(YARD);
            c.booking=traffic.collectGun(map);
            gun=Gun.RESERVED;
            return "Обоз №"+c.booking+" выехал к западной батарее · разборка 20 с";
        }
        gun=Gun.DISMANTLING;
        gunEngineer=player;
        return "Обезвреживание · оставайтесь у орудия 12 с";
    }

    private void resetGun(Gun next) {
        gun=next;
        gunTicks=0;
        gunEngineer="";
    }

    private void disableGun(Front front,BattleMap map,List<Player> players,Consumer<String> message) {
        var crew=engineers;
        engineers=null;
        if(gun!=Gun.DISMANTLING)return;
        if(!yardControlled(front) || crew==null || !crew.test(gunEngineer)
                || players.stream().noneMatch(p->p.active() && gunEngineer.equals(p.id()) && byGun(map,p.x(),p.z()))) {
            resetGun(Gun.READY);
            message.accept("Обезвреживание западного орудия прервано");
        } else if(++gunTicks==DISABLE) {
            sites.get(YARD).emptied=true;
            resetGun(Gun.DISABLED);
            message.accept("Инженер обезвредил западное орудие · площадка пуста");
        }
    }

    boolean gunPickup(Front front,long id) {
        return gun==Gun.RESERVED && sites.get(YARD).booking==id && yardControlled(front)
                && front.flag(YARD).supplied();
    }

    /** Called only once the paid wagon has reached the open side of the battery. */
    boolean dismantle(Front front,long id) {
        return gunPickup(front,id) && ++gunTicks==LOAD_GUN;
    }
    private static final class Cache {
        final Crate crate;
        int owner, progress;
        boolean emptied, claimed;
        String engineer = "";
        long booking;
        boolean marked, documentsRead;
        String scrapper;
        int held;
        transient long heartbeat;
        void stop() { scrapper=null; held=0; heartbeat=0; }

        Cache(Crate crate, int owner) { this.crate = crate; this.owner = owner; }
        boolean inspected() { return progress == DURATION; }
        void cancel() { engineer = ""; progress = 0; }
    }

    private final List<Cache> sites = new ArrayList<>();

    public Trophies(Front front) {
        for (var point : front.flags()) {
            int lane = sites.size()%3;
            sites.add(new Cache(Crate.values()[lane], point.owner()));
        }
    }

    private int nearby(Front front, double x, double z) {
        int i = front.slot((int)x,(int)z);
        if (i < 0 || i >= sites.size()) return -1;
        var point = front.flag(i);
        return point.owner() == Front.HUMAN && !point.contested() && Math.hypot(x-point.x,z-point.z) <= 12 ? i : -1;
    }

    private String describe(int i) {
        Cache c = sites.get(i);
        if (!c.claimed) return "Свой гарнизон";
        if (!c.inspected()) return c.engineer.isEmpty() ? "Инженеру — /lb inspect"
            : "Осмотр · осталось " + Math.ceilDiv(DURATION-c.progress,20) + " с";
        if (c.emptied) return "Площадка пуста";
        if(i==YARD && gun==Gun.DISMANTLING)return "Обезвреживание орудия · "+gunSeconds()+" с";
        if(i==YARD && gun==Gun.RESERVED)return gunTicks>0?"Разборка орудия · "+gunSeconds()+" с":
                "За орудием едет обоз №"+c.booking;
        if (c.scrapper!=null) return "Списание · "+Math.ceilDiv(160-c.held,20)+" с · удерживайте ПКМ с топором";
        if (c.marked) return "Отмечено для списания · инженеру /lb discard";
        if (c.booking != 0) return "За грузом едет обоз №" + c.booking;
        return c.crate.label + " × " + c.crate.quantity + " · /lb salvage";
    }

    public String status(Front front, double x, double z) {
        int i = nearby(front,x,z);
        return i < 0 || !sites.get(i).claimed ? "" : describe(i);
    }

    public String mark(Front front,String player,double x,double z,boolean start) {
        int i=nearby(front,x,z);
        if (i<0) return "Нужно своё неоспариваемое знамя рядом";
        Cache c=sites.get(i);
        if(!c.inspected() || c.booking!=0 || c.emptied || i==YARD && gun==Gun.DISMANTLING)return describe(i);
        if(!start) {
            c.marked=!c.marked;
            c.stop();
            return c.marked?"Ящик отмечен. Инженер может начать списание.":"Списание отменено";
        }
        if(!c.marked)return "Сначала офицер отмечает ящик";
        if(c.scrapper==null) { c.scrapper=player; c.heartbeat=-1; }
        return describe(i);
    }

    public boolean holding(String id) { return sites.stream().anyMatch(c->id.equals(c.scrapper)); }
    public void hold(String id,long time,boolean active) {
        for(Cache c:sites) if(id.equals(c.scrapper)) {
            if(active)c.heartbeat=time+8;
            else c.stop();
        }
    }

    public String inspect(Front front, String player, double x, double z) {
        int i = nearby(front,x,z);
        if (i < 0) return "Подойдите к своему захваченному знамени";
        Cache c = sites.get(i);
        if (!c.claimed || c.inspected() || !c.engineer.isEmpty()) return describe(i);
        c.engineer = player;
        return "Осмотр начат. Оставайтесь у знамени 15 секунд";
    }

    public String salvage(Front front, BattleMap map, Depot depot, Convoys traffic, double x, double z) {
        int i = nearby(front,x,z);
        if (i < 0) return "Подойдите к своему захваченному знамени";
        Cache c = sites.get(i);
        if (!c.inspected() || c.booking != 0 || c.emptied || i==YARD && gun==Gun.DISMANTLING) return describe(i);
        if (c.marked) return "Офицер должен снять отметку списания";
        if (!front.flag(i).supplied()) return "Путь к складу потерян";
        if (!depot.driver(traffic.nextTrip())) return "Для вывоза нужен свободный возница";
        c.booking = traffic.collect(map,i,true);
        return describe(i);
    }

    public void expire(long tick) {
        for(Cache c:sites)if(c.scrapper!=null && c.heartbeat>=0 && c.heartbeat<tick)c.stop();
    }

    public void advance(Front front, BattleMap map, Convoys traffic, Army army, List<Player> players, Consumer<String> message) {
        disableGun(front,map,players,message);
        // Ownership is processed even on the final tick, when no more vehicles will move.
        if(gun==Gun.RESERVED && (!yardControlled(front) || !front.flag(YARD).supplied()))
            traffic.recallGun(map,sites.get(YARD).booking,message);
        for (int i=0; i<sites.size(); i++) {
            var flag = front.flag(i);
            Cache c = sites.get(i);
            if (c.owner != flag.owner()) {
                c.cancel();
                c.booking = 0;
                c.owner = flag.owner();
                c.stop();
                c.marked=false;
                c.claimed = true;
            }
            if (c.booking != 0 && !traffic.hasShipment(c.booking,i)) c.booking = 0;
            if(i==YARD && c.booking==0 && gun==Gun.RESERVED)resetGun(Gun.READY);
            if(c.scrapper!=null) {
                boolean present=false;
                for(Player p:players) if(p.active() && c.scrapper.equals(p.id()) && nearby(front,p.x(),p.z())==i)present=true;
                if(!present || !c.marked || c.booking!=0 || !c.inspected() || c.emptied || flag.contested()) c.stop();
                else if(c.heartbeat>0) {
                    if(++c.held>=160) {
                        c.stop();
                        c.emptied=true;
                        c.marked=false;
                        message.accept("Ящик списан у "+flag.id);
                    }
                }
            }
            if (!c.claimed || c.inspected()) continue;
            if (flag.contested()) {
                c.cancel();
                continue;
            }
            if (c.owner == Front.HUMAN && !c.engineer.isEmpty()) {
                boolean present = false;
                for (Player p : players)
                    if (p.active() && c.engineer.equals(p.id()) && nearby(front,p.x(),p.z()) == i) present = true;
                if (!present) {
                    c.cancel();
                    message.accept("Осмотр " + flag.id + " прерван");
                } else if (++c.progress == DURATION) {
                    c.engineer = "";
                    message.accept("Осмотр " + flag.id + " завершён · " + describe(i));
                }
            } else if (c.owner == Front.MOB) {
                boolean garrison = false;
                for (var f : army.fighters()) if (!f.human && f.distance2(flag.x,flag.z) <= 144) {
                    garrison = true;
                    break;
                }
                if (!garrison) c.cancel();
                else if (++c.progress == DURATION && !c.emptied && flag.supplied()) {
                    c.booking = traffic.collect(map,i,false);
                }
            }
        }
    }

    public int recoverDocuments(Front front,double x,double z) {
        int i=nearby(front,x,z);
        if(i<0)return -1;
        Cache c=sites.get(i);
        if(c.documentsRead || c.emptied || !c.inspected() || i==YARD && gun!=Gun.READY)return -1;
        c.documentsRead=true;
        return i;
    }
    public boolean documentsRead(int i) { return sites.get(i).documentsRead; }
    public boolean checked(int i) { return sites.get(i).inspected(); }
    public boolean hasCargo(int i) { return !sites.get(i).emptied; }
    public Crate load(Front front, int i, long id, boolean human) {
        Cache c = sites.get(i);
        if (id<=0 || c.booking != id || i==YARD && gun==Gun.RESERVED && gunTicks!=LOAD_GUN) return null;
        c.booking = 0;
        var p = front.flag(i);
        if (!c.inspected() || c.emptied || p.contested() || !p.supplied()
            || p.owner() != (human ? Front.HUMAN : Front.MOB)) return null;
        c.emptied = true;
        if(i==YARD && gun==Gun.RESERVED)resetGun(Gun.HAULED);
        return c.crate;
    }

    public void validate(Front front, Convoys traffic) {
        if (sites.size() != front.flags().size()) throw new IllegalArgumentException("Число складов");
        if(gun==null || gunEngineer==null || gunEngineer.length()>128 || gunEngineer.startsWith("@")
                || (gun==Gun.DISMANTLING?gunEngineer.isBlank():!gunEngineer.isEmpty()) || gunTicks<0
                || gunTicks>=(gun==Gun.RESERVED?LOAD_GUN:gun==Gun.DISMANTLING?DISABLE:1)
                || sites.size()<=YARD && gun!=Gun.READY)
            throw new IllegalArgumentException("Повреждено состояние западного орудия");
        for (int i=0; i<sites.size(); i++) {
            var c = sites.get(i);
            if(i==YARD && (gunRemoved() && !c.emptied || gun!=Gun.READY && c.documentsRead
                    || (gun==Gun.RESERVED)!=traffic.gunShipment(c.booking)
                    || (gun==Gun.RESERVED || gun==Gun.DISMANTLING)
                    && (c.owner!=Front.HUMAN || !c.inspected() || c.emptied || c.marked
                    || gun==Gun.DISMANTLING && c.booking!=0)))
                throw new IllegalArgumentException("Повреждена бронь западного орудия");
            if(c.held<0 || c.held>=160 || c.marked && (!c.inspected() || c.emptied || c.booking!=0))
                throw new IllegalArgumentException("Недопустимое списание");
            c.stop();
            if (c.owner != front.flag(i).owner() || c.crate != Crate.values()[i%3]
                || c.progress < 0 || c.progress > DURATION || c.engineer == null
                || c.engineer.length() > 128 || (c.inspected() && !c.engineer.isEmpty())
                || (c.owner == Front.HUMAN && c.progress > 0 && !c.inspected() && c.engineer.isEmpty())
                || (!c.claimed && (c.progress != 0 || c.emptied || !c.engineer.isEmpty()))
                || c.booking < 0 || (c.booking > 0 && (!c.inspected() || c.emptied || !traffic.hasShipment(c.booking,i))))
                throw new IllegalArgumentException("Повреждён склад " + i);
        }
    }

    boolean shipped(int i, Crate crate) {
        return sites.get(i).emptied && sites.get(i).crate == crate && (i!=YARD || gun!=Gun.DISABLED);
    }

    public void release(long booking) {
        if(booking<=0)return;
        if(gun==Gun.RESERVED && sites.get(YARD).booking==booking)resetGun(Gun.READY);
        for (var c : sites) if (c.booking == booking) c.booking = 0;
    }
}

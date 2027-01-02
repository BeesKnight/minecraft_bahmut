package ru.lastbahmut.solo;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Squad;

/** Explicitly enabled at the start of a one-player campaign. The escort is an ordinary paid squad. */
public final class Solo {
    public static final int TREATMENT=120;
    private String owner;
    private long escort;
    private long yardOrderRevision;
    private int size;
    private Objectives objectives=new Objectives();
    private long orderly,treatedAt;
    private int work;
    private transient boolean following;
    private transient double targetX,targetZ;
    private Hint status;
    private Hint update;
    private long until;
    private transient boolean medic;
    private final java.util.Set<Recipe> reported=new java.util.HashSet<>();
    private static final List<Recipe> OPENING=List.of(Recipe.WORKSHOP,Recipe.LUMBER,Recipe.QUARRY,Recipe.FARM);

    private Solo() {}
    public static Solo start(Campaign c,String owner,int sectors) {
        Solo mode = adopt(owner, sectors, 0);
        mode.call(c);
        return mode;
    }

    /** The departure manifest already paid for this squad. Its orders and equipment stay with it. */
    public static Solo adopt(String owner, int sectors, long squad) {
        if (owner == null || owner.isBlank() || owner.length() > 128 || owner.startsWith("@") || squad < 0)
            throw new IllegalArgumentException("Неверное охранение");
        Solo mode = new Solo();
        mode.objectives.winter(sectors == 10);
        mode.owner = owner;
        mode.size = sectors == 3 ? 3 : 6;
        mode.escort = squad;
        return mode;
    }

    /** The default escort covers the yard if its commander leaves before giving an order. */
    public void defendUntilOrdered(long revision) {
        if (escort <= 0 || revision <= 0) throw new IllegalArgumentException("Неверный приказ охранению");
        yardOrderRevision = revision;
    }

    public boolean treating(long id) { return work > 0 && orderly == id; }
    public boolean owns(String id) { return owner.equals(id); }
    public long escort() { return escort; }
    public int work() { return work; }
    public boolean medic() { return medic; }
    public int completed() { return objectives.completed(); }
    public boolean defendingYard() { return objectives.defendingYard(); }
    /** A translated field hint and the original wording used by the campaign log. */
    public record Hint(String text, String key, List<String> args) {
        public Hint { args = List.copyOf(args); }

        static Hint of(String text, String suffix, String... args) {
            return new Hint(text, "lastbahmut.04.solo.status." + suffix, List.of(args));
        }

        boolean valid() {
            return text != null && text.length() <= 256 && key != null && key.startsWith("lastbahmut.04.solo.status.")
                    && args != null && args.size() <= 4 && args.stream().allMatch(s -> s != null && s.length() <= 24);
        }
    }

    public record Order(int x, int z, String caption, String status, String key, List<String> args) {
        public Order { args = List.copyOf(args); }
    }
    public Order order() {
        var target=objectives.current();
        if(target==null)return null;
        return new Order(target.x(), target.z(), objectives.caption(), status == null ? "" : status.text(),
                objectives.key(), objectives.args());
    }
    public String skip(long now) { return objectives.skip(now); }
    public void openFront(int index,Front.Point flag,long tick,Consumer<String> log) {
        objectives.openFront(index,flag,tick,log);
    }
    public Hint waitingHint(long now) {
        if (now < until) return update;
        long seconds = objectives.waitingSeconds(now);
        return seconds == 0 ? null : Hint.of("Задачи отложены · " + seconds + " с", "deferred", Long.toString(seconds));
    }
    public Hint statusHint() { return status; }
    public String waiting(long now) {
        var hint = waitingHint(now);
        return hint == null ? "" : hint.text();
    }
    public String lastMessage() { return status == null ? "" : status.text(); }

    /** Recalling an existing squad is an explicit new order. Never silently replace a user's route. */
    public String call(Campaign c) {
        var before=c.squads(owner);
        if(before.contains(escort))return c.order(owner,escort,"follow",0,0);
        if (escort != 0 && c.units().stream().anyMatch(unit -> unit.squad() == escort))
            return "Охранение под другим командованием";
        String result=c.recruit(owner,size);
        for(long id:c.squads(owner))if(!before.contains(id)) {
            escort=id;
            yardOrderRevision=0;
            return "Охранение №"+id+" · "+size+" бойцов из резерва. Идут от казармы.";
        }
        return result;
    }

    public boolean keepWatch(Squad s,List<Campaign.Player> players) {
        return s.id==escort && owns(s.controller()) && players.size()==1 && owns(players.getFirst().id());
    }
    /** A burst of speed only when lagging behind. Both projections keep their normal pathfinding. */
    public double pace(long squad,double x,double z) {
        if(!following || squad!=escort)return 1;
        double d=(x-targetX)*(x-targetX)+(z-targetZ)*(z-targetZ);
        return d>32*32?2.25:d>12*12?1.65:1;
    }

    public void tick(Campaign c,Army army,BattleMap map,Front front,List<Campaign.Player> online,Consumer<String> log) {
        following=false;
        if (online.size()!=1 || !owns(online.getFirst().id())) {
            interrupt();
            medic = false;
            return;
        }
        var p=online.getFirst();
        if (!(p.x()>0 && p.x()<map.width() && p.z()>0 && p.z()<map.length())) {
            interrupt();
            medic = false;
            return;
        }
        var s=army.squad(escort);
        long now=c.ticks();
        if (s != null && s.members.stream().anyMatch(army::passenger)) {
            interrupt();
            medic = false;
            status = Hint.of("Охранение в повозке", "aboard");
            return;
        }
        if(now-treatedAt>1 || p.active())interrupt();
        if(s!=null && owns(s.controller()) && s.action.equals("follow")) {
            following=true;
            var battle = c.openingBattle();
            if (yardOrderRevision != 0 && (s.orderRevision() != yardOrderRevision || battle == null || !battle.active()))
                yardOrderRevision = 0;
            if (yardOrderRevision != 0 && Math.hypot(p.x()-battle.x(),p.z()-battle.z()) > 64) {
                s.x = battle.x();
                s.z = battle.z();
                following = false;
            } else if(!p.active()) { s.x=p.x();s.z=p.z(); }
            else if(c.preparationLeft()==0) {
                var point=objectives.cover(front,p);
                if(point!=null) {
                    // Occupy a flank of the same capture circle. No new order, no waypoint deletion.
                    s.x=point.x+(p.x()<point.x?3:-3);
                    s.z=point.z-2;
                }
            }
            targetX=s.x;targetZ=s.z;
        }
        if(now%10!=1)return;
        medic=false;
        if(s==null)status=Hint.of("B → Штаб · набрать охранение", "recruit");
        else {
            var lead=army.lead(s);
            int bandages=0;
            for(long id:s.members)bandages+=army.fighter(id).dressings;
            medic=following && s.members.stream().anyMatch(id -> {
                var fighter = army.fighter(id);
                return "medic".equals(fighter.duty) && fighter.dressings > 0
                        && fighter.shelterUntil <= now && c.rescue().medicTarget(id) == null;
            });
            int distance = (int)Math.sqrt(lead.distance2(p.x(),p.z()));
            String text = (following?"Охрана":"Отряд")+" №"+s.id+"   "+s.members.size()+" чел. · "+
                    distance+" м"+(bandages>0?" · бинты "+bandages:"");
            String kind = following ? "escort" : "squad";
            String squad = Long.toString(s.id);
            String size = Integer.toString(s.members.size());
            String range = Integer.toString(distance);
            status = bandages > 0
                    ? Hint.of(text,kind+".medical",squad,size,range,Integer.toString(bandages))
                    : Hint.of(text,kind,squad,size,range);
        }
        if(!p.active())return;
        var completed=objectives.tick(c,army,map,front,p,s,log);
        if(completed!=null) {
            update=completed;
            until=now+120;
        }
        if(now>=until && now%20==1 && map.id().equals("long") && reported.size()<OPENING.size()) {
            for(var type:OPENING) {
                if(reported.contains(type) || c.logistics().progress(type).rear()==0)continue;
                reported.add(type);
                String text="В тылу +"+type.quantity+" · "+Logistics.name(type.product)
                        +(type==Recipe.LUMBER?" · B → Штаб":"");
                update = Hint.of(text, "delivery." + type.name().toLowerCase(java.util.Locale.ROOT),
                        Integer.toString(type.quantity));
                log.accept(text);
                until=now+160;
                break;
            }
        }
        if(now<until)status=update;
    }

    /** One uninterrupted six-second dressing. The platform checks the actual medic's line of sight. */
    public boolean aid(Campaign c,Army army,double x,double z,LongPredicate reachable) {
        long now=c.ticks();
        if (treatedAt == now) return false;
        var s=army.squad(escort);
        if(s==null || !s.action.equals("follow") || !owns(s.controller())
                || s.members.stream().anyMatch(army::passenger)) { interrupt();return false; }
        for(var f:army.fighters()) if(!f.human && f.distance2(x,z)<25 && c.visible(f.x,f.z,x,z)) {
            interrupt();
            return false;
        }
        for(long id:s.members) {
            var f=army.fighter(id);
            if(!"medic".equals(f.duty) || f.dressings==0 || f.distance2(x,z)>16 || f.shelterUntil>now
                    || c.rescue().medicTarget(id)!=null || !c.visible(f.x,f.z,x,z) || !reachable.test(id))continue;
            if(id!=orderly || treatedAt!=now-1)work=0;
            treatedAt=now;orderly=id;
            if(++work<TREATMENT)return false;
            f.dressings--;
            f.service++;
            interrupt();
            return true;
        }
        interrupt();
        return false;
    }
    public void interrupt() { work=0;orderly=0; }
    public void validate(BattleMap map,Army army,long time) {
        var s=army.squad(escort);
        if(owner==null || owner.isBlank() || owner.length()>128 || owner.startsWith("@")
                || escort<0 || escort!=0 && s==null && !army.wasIssued(escort)
                || s!=null && (!s.human || !owner.equals(s.owner) || s.guard()) || size!=(map.sectors()==3?3:6)
                || yardOrderRevision < 0 || yardOrderRevision > 0 && (escort == 0 || s != null && yardOrderRevision > s.orderRevision())
                || work<0 || work>=TREATMENT || orderly<0 || (work==0)!=(orderly==0)
                || status!=null && !status.valid() || update!=null && !update.valid() || time < until && update == null
                || until<0 || until>time+160 || treatedAt<0 || treatedAt>time || objectives==null)
            throw new IllegalArgumentException("Повреждено охранение");
        objectives.validate(map,time);
    }

}

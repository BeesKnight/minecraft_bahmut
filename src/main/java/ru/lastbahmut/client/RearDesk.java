package ru.lastbahmut.client;

import java.util.Locale;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.planning.PlanText;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.RearPlanner.Goal;
import ru.lastbahmut.economy.RearPlanner.Mode;
import ru.lastbahmut.economy.RearPlanner.Quote;
import ru.lastbahmut.economy.RearPlanner.Status;
import ru.lastbahmut.economy.RearPlanner.Request;
import static ru.lastbahmut.client.CommandPanel.*;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.ui.Texts.get;

/** The depot supplies prices, stock and times. The editor only proposes a goal and its limits. */
final class RearDesk {
    private final CommandPanel panel;
    private Goal selected;
    private Request original;
    private boolean editing;
    private long target;
    private int priority,workers;

    RearDesk(CommandPanel panel) {this.panel=panel;}

    void clear() {
        selected=null;
        original=null;
        editing=false;
        target=0;
    }

    private static String key(Enum<?> value) {return value.name().toLowerCase(Locale.ROOT);}
    private static String title(Goal goal) {return get("rear."+key(goal));}

    private static Quote quote(Board.Rear rear,Goal goal) {
        for(var q:rear.quotes())if(q.request().goal()==goal)return q;
        return null;
    }

    private void edit(Goal goal,Quote quote) {
        selected=goal;
        original=quote==null?null:quote.request();
        editing=true;
        priority=quote==null?3:quote.request().priority();
        workers=quote==null?6:quote.request().maxWorkers();
        target=quote==null?0:goal==Goal.BATTERY?quote.request().battery():quote.request().squad();
    }

    void draw(Board.Rear rear) {
        if(rear==null) {
            clear();
            return;
        }
        if(!rear.canManage())editing=false;
        var mode=rear.mode();
        if(!panel.fold(Fold.REAR,get("rear.title")+" · "+get("rear."+key(mode)))) {
            if(mode==Mode.MIXED && !rear.quotes().isEmpty()) {
                var first=rear.quotes().getFirst();
                panel.wrap(get("rear.compact",title(first.request().goal()),first.request().priority(),first.reserved()),PAPER);
                panel.wrap(status(first),first.status()==Status.READY?SEA:GOLD);
            }
            return;
        }
        if(rear.canManage()) {
            for(var option:Mode.values()) {
                String name=get("rear."+key(option));
                panel.tile(option.ordinal(),3,name,mode==option?ACTIVE:DEFAULT,()->{
                    if(board.rear()!=null && board.rear().canManage() && board.rear().mode()==mode && mode!=option)
                        panel.screen.confirm(get("rear.changeMode",name),"request mode "+key(option));
                });
            }
        } else panel.wrap(get("rear.rights"),SOFT);
        panel.wrap(get("rear."+key(mode)+"Hint"),SOFT);
        if(mode!=Mode.MANUAL)panel.wrap(get("rear.reserveRule"),SOFT);
        for(var goal:Goal.values()) {
            var q=quote(rear,goal);
            if(q==null && !rear.canManage())continue;
            String name=title(goal);
            if(q!=null)name+=" · "+get("rear.priority",q.request().priority())+" · "+Component.translatable(q.status().key()).getString();
            panel.tile(0,1,name,selected==goal?ACTIVE:DEFAULT,()->{
                if(selected==goal)clear();
                else if(q==null)edit(goal,null);
                else {selected=goal;editing=false;}
            });
        }
        if(rear.quotes().isEmpty() && !rear.canManage())panel.wrap(get("rear.noGoals"),SOFT);
        if(selected==null)return;
        var q=quote(rear,selected);
        if(editing && !java.util.Objects.equals(original,q==null?null:q.request())) {
            clear();
            panel.screen.feedback(get("rear.stale"));
        } else if(editing)editor(rear,q);
        else if(q!=null)details(rear,q);
        else clear();
    }

    static String status(Quote q) {
        if(q.reasonKey().isBlank())return Component.translatable(q.status().key()).getString();
        return Component.translatable(q.reasonKey(),q.reasonArgs().toArray()).getString();
    }

    private void editor(Board.Rear rear,Quote q) {
        panel.key(title(selected));
        boolean needed=selected==Goal.ARROWS || selected==Goal.BATTERY;
        if(selected==Goal.ARROWS) {
            if(!rear.archers().contains(target))target=0;
            for(var squad:rear.archers())
                panel.tile(0,1,OrderWheel.squadName(squad),target==squad?ACTIVE:DEFAULT,()->target=squad);
        } else if(selected==Goal.BATTERY) {
            if(rear.batteries().stream().noneMatch(b->b.id()==target))target=0;
            for(var gun:rear.batteries())
                panel.tile(0,1,get("rear.gun",gun.id(),gun.x(),gun.z()),target==gun.id()?ACTIVE:DEFAULT,()->target=gun.id());
        }
        if(needed && target==0) {
            boolean empty=selected==Goal.BATTERY?rear.batteries().isEmpty():rear.archers().isEmpty();
            panel.wrap(get(empty?"rear.noTargets":"rear.cannot"),SOFT);
        }
        panel.counter(get("rear.priority",priority),priority,()->priority=Math.max(1,priority-1),
                ()->priority=Math.min(5,priority+1));
        panel.counter(get("rear.workers",workers),workers,()->workers=Math.max(1,workers-1),
                ()->workers=Math.min(8,workers+1));
        var goal=selected;
        long id=target;
        var proposed=new Request(goal,goal==Goal.ARROWS?id:0,priority,workers,goal==Goal.BATTERY?(int)id:0);
        String command="request goal "+key(goal)+(needed?" "+id:"")+" "+priority+" "+workers;
        boolean unchanged=proposed.equals(original);
        if(unchanged)panel.wrap(get("rear.noChanges"),SOFT);
        panel.tile(0,1,get(q==null?"rear.set":"rear.replace"),needed && id<=0 || unchanged?LOCKED:PRIMARY,()->{
            var current=board.rear();
            if(current==null || !current.canManage() || selected!=goal || target!=id || !editing
                    || priority!=proposed.priority() || workers!=proposed.maxWorkers() || unchanged)return;
            var latest=quote(current,goal);
            if(!java.util.Objects.equals(q==null?null:q.request(),latest==null?null:latest.request())) {
                clear();
                panel.screen.feedback(get("rear.stale"));
                return;
            }
            if(goal==Goal.ARROWS && !current.archers().contains(id))return;
            if(goal==Goal.BATTERY && current.batteries().stream().noneMatch(b->b.id()==id))return;
            panel.send(command);
            editing=false;
        });
        panel.tile(0,1,get("rear.cancel"),DEFAULT,()->{if(q==null)clear();else editing=false;});
    }

    private void details(Board.Rear rear,Quote q) {
        panel.key(title(selected));
        panel.line(get("rear.priority",q.request().priority()),get("rear.workers",q.request().maxWorkers()),SOFT);
        if(selected==Goal.ARROWS)panel.label(OrderWheel.squadName(q.request().squad()),SEA);
        if(selected==Goal.BATTERY)panel.label(get("rear.gun",q.request().battery(),q.targetX(),q.targetZ()),SEA);
        if(q.destination()>=0)panel.label(get("rear.receiver",q.destination()),SEA);
        panel.wrap(get("rear.stock",q.available(),q.reserved(),q.incoming()),PAPER);
        panel.line(get("rear.missing",q.need()),status(q),q.status()==Status.READY?SEA:GOLD);
        if(q.expected()>0)panel.wrap(get("rear.incoming",q.expected()),SOFT);
        if(q.batches()>0)panel.wrap(get("rear.batch",q.batches(),q.output(),q.surplus()),PAPER);
        if(q.shipment()>0)panel.wrap(get("rear.delivery",q.shipment()),PAPER);
        else if(q.batches()>0) {
            panel.wrap(get("rear.next",PlanText.name(q.next().product),q.next().quantity),GOLD);
            panel.key(get("rear.cost"));
            for(var item:Item.values())if(q.cost().containsKey(item))
                panel.line(PlanText.name(item),Integer.toString(q.cost().get(item)),PAPER);
            // The first missing input can itself be another recipe. Its batch count is not the final product's.
            if(q.batches()>1 && q.output()==q.batches()*q.next().quantity && !q.cost().isEmpty()
                    && switch(selected) {
                        case ARROWS -> q.next()==ru.lastbahmut.economy.Depot.Recipe.ARROWS;
                        case BATTERY -> q.next()==ru.lastbahmut.economy.Depot.Recipe.SHELLS;
                        case HOSPITAL -> q.next()==ru.lastbahmut.economy.Depot.Recipe.BANDAGE;
                        case MATERIALS -> q.next()==ru.lastbahmut.economy.Depot.Recipe.WORKSHOP;
                    }) {
                String costs=q.cost().entrySet().stream().sorted(java.util.Map.Entry.comparingByKey())
                        .map(e->PlanText.name(e.getKey())+" × "+e.getValue()*q.batches())
                        .collect(java.util.stream.Collectors.joining(", "));
                panel.wrap(get("rear.allCost",costs),SOFT);
            }
            panel.tile(0,1,get("rear.place",PlanText.name(q.next().product)),DEFAULT,()->
                    net.minecraft.client.Minecraft.getInstance().setScreen(new LogisticsScreen(panel.screen,q.next())));
        }
        if(q.need()>0 && q.seconds()>=0)
            panel.wrap(get("rear.crew",q.workers(),Board.time(q.seconds()*20L)),SOFT);
        if(q.eta()>0)panel.wrap(get("rear.eta",Board.time(q.eta()*20L)),SOFT);
        if(q.shipment()==0 && q.batches()>0)
            panel.tile(0,1,get("rear.site",q.x(),q.z()),DEFAULT,()->panel.focus(q.x(),q.z()));
        if(q.status()==Status.SUPPLY)
            panel.tile(0,1,get("rear.flag",q.flagX(),q.flagZ()),DEFAULT,()->panel.focus(q.flagX(),q.flagZ()));
        panel.tile(0,1,get("rear.target",q.targetX(),q.targetZ()),DEFAULT,()->panel.focus(q.targetX(),q.targetZ()));
        if(!rear.canManage())return;
        if(q.status()==Status.READY)panel.wrap(get("rear.sharedCrew",q.workers()),SOFT);
        if(q.status()==Status.READY)panel.tile(0,1,get(q.shipment()>0?"rear.dispatch":"rear.approve"),PRIMARY,()->{
            var current=board.rear();
            var latest=current==null?null:quote(current,q.request().goal());
            if(current==null || !current.canManage() || selected!=q.request().goal() || editing
                    || latest==null || !q.request().equals(latest.request()) || latest.revision()!=q.revision()
                    || latest.made()!=q.made() || latest.status()!=Status.READY) {
                panel.screen.feedback(get("rear.stale"));
                return;
            }
            panel.send("request approve "+key(q.request().goal())+" "+q.revision()+" "+q.made());
        });
        panel.tile(0,2,get("rear.edit"),DEFAULT,()->edit(q.request().goal(),q));
        panel.tile(1,2,get("rear.drop"),DANGER,()->{
            var current=board.rear();
            if(current!=null && current.canManage() && q.equals(quote(current,q.request().goal())))
                panel.screen.confirm(get("rear.dropConfirm",title(q.request().goal())),"request drop "+key(q.request().goal()));
        });
    }
}

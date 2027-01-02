package ru.lastbahmut.client;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import ru.lastbahmut.military.CommandPlan;
import ru.lastbahmut.military.Army;

/** One wheel gesture. Only the remembered single squad outlives this input. */
final class QuickOrders {
    static final int HOLD_MS=180;
    static final long NONE=-1, MOBILE=0;
    static final class Memory {
        private String match="";
        private long chosen=NONE;
        private boolean lost;

        long current(String campaign,List<Long> ids) {
            if(!campaign.equals(match)) {
                match=campaign;
                chosen=NONE;
                lost=false;
            }
            if(chosen>0 && !ids.contains(chosen)) {
                chosen=NONE;
                lost=true;
            }
            if(!lost && chosen==NONE && ids.size()==1)choose(ids.getFirst());
            return chosen;
        }

        void choose(long id) {
            if(id>0) {
                chosen=id;
                lost=false;
            }
        }
    }

    /** Y is the aimed altitude. The server alone resolves a destination in this X/Z column. */
    record Target(int x,int y,int z) {}
    enum Denial { NONE, CHOOSE, NO_MOBILE, GROUND, CHANGED, PREPARATION, LEADER }
    private final Memory memory;
    private final Set<Long> waiting;
    private final int preparationBoundary;
    private final List<Long> ids;
    private final boolean validRoster;
    private final List<Long> mobile;
    private final Map<Long,CommandPlan.View> plans;
    private final String campaign;
    final long revision;
    final Target target;
    final long pressed;
    private long chosen;
    private boolean closed;
    private boolean fixed;
    private String pending="";

    QuickOrders(Memory memory,String campaign,long revision,List<Long> ids,Map<Long,CommandPlan.View> plans,
                Target target,long pressed) {
        this(memory,campaign,revision,ids,plans,target,pressed,Set.of(),-1);
    }

    QuickOrders(Memory memory,String campaign,long revision,List<Long> ids,Map<Long,CommandPlan.View> plans,
                Target target,long pressed,Set<Long> waiting,int preparationBoundary) {
        this.waiting=Set.copyOf(waiting);
        this.preparationBoundary=preparationBoundary;
        this.memory=memory;
        this.campaign=campaign;
        this.revision=revision;
        this.ids=List.copyOf(ids);
        this.validRoster=!ids.isEmpty() && ids.stream().allMatch(id->id>0) && Set.copyOf(ids).size()==ids.size();
        this.plans=Map.copyOf(plans);
        this.mobile=mobile(ids,plans);
        this.target=target;
        this.pressed=pressed;
        chosen=memory.current(campaign,ids);
    }

    private static List<Long> mobile(List<Long> ids,Map<Long,CommandPlan.View> plans) {
        return ids.stream().filter(id->{
            var plan=plans.get(id);
            if(plan==null || !plan.mobile() || plan.demobilizing() || !plan.posts().isEmpty())return false;
            return switch(plan.action()) {
                case "hold","cover","shelter" -> false;
                default -> true;
            };
        }).toList();
    }

    boolean valid(String match,long version,List<Long> roster,Map<Long,CommandPlan.View> views) {
        if(closed || revision!=version || !campaign.equals(match) || !ids.equals(roster))return false;
        // The next input may switch recipients. Every displayed shortcut must still name the same force.
        if(!validRoster)return false;
        for(long id:ids) {
            var before=plans.get(id);
            var after=views.get(id);
            if(before==null || after==null || !before.controller().equals(after.controller())
                    || before.temporary()!=after.temporary() || before.delegated()!=after.delegated()
                    || before.demobilizing()!=after.demobilizing() || before.mobile()!=after.mobile()
                    || before.present()!=after.present() || before.initial()!=after.initial()
                    || before.formation()!=after.formation()
                    || !before.posts().equals(after.posts()) || !before.action().equals(after.action())
                    || !before.owner().equals(after.owner()) || before.released()!=after.released()
                    || !before.queue().equals(after.queue()))return false;
        }
        return true;
    }

    void choose(int index) {
        if(closed)return;
        chosen=index<0 || index>ids.size()?NONE:index==0?MOBILE:ids.get(index-1);
        memory.choose(chosen);
        pending="";
    }

    void cycle(int step) {
        if(step==0 || ids.isEmpty())return;
        int i=ids.indexOf(chosen);
        choose(1+(i<0?(step>0?0:ids.size()-1):Math.floorMod(i+step,ids.size())));
    }

    List<Long> selected() {
        return chosen==NONE?List.of():chosen==MOBILE?mobile:List.of(chosen);
    }

    int count() {return ids.size();}
    int choice() {return chosen==MOBILE?0:chosen==NONE?-1:ids.indexOf(chosen)+1;}
    long idAt(int index) {return ids.get(index-1);}
    boolean waitingForLeader(long id) {return waiting.contains(id);}
    int mobileCount() {return mobile.size();}
    int present() {
        int n=0;
        for(var id:selected())if(plans.containsKey(id))n+=plans.get(id).present();
        return n;
    }
    int initial() {
        int n=0;
        for(var id:selected())if(plans.containsKey(id))n+=plans.get(id).initial();
        return n;
    }
    CommandPlan.View plan() {return chosen>0?plans.get(chosen):null;}
    boolean disbanding() {return plan()!=null && plan().demobilizing();}
    long chosen() { return chosen; }
    int size() { return selected().size(); }
    boolean closed() { return closed; }
    boolean fixed() { return fixed; }
    void lock() {fixed=true;}
    void browse() {fixed=true;pending="";}
    String pending() { return pending; }
    int queued() {
        int n=0;
        for(var id:selected())if(plans.containsKey(id))n+=plans.get(id).queue().size();
        return n;
    }

    Denial blocked(String action) {
        if(closed || !validRoster || action==null || !Army.ORDERS.contains(action))return Denial.CHANGED;
        if(chosen==NONE)return Denial.CHOOSE;
        if(chosen==MOBILE && mobile.isEmpty())return Denial.NO_MOBILE;
        if(selected().size()>5)return Denial.CHANGED;
        for(var id:selected()) {
            var view=plans.get(id);
            if(waiting.contains(id))return Denial.LEADER;
            if(id<=0 || view==null || view.present()<=0 || view.action().isEmpty())return Denial.CHANGED;
        }
        if(!"follow".equals(action) && target==null)return Denial.GROUND;
        if(preparationBoundary>=0 && !"follow".equals(action)
                && ("assault".equals(action) || target.z()>=preparationBoundary))return Denial.PREPARATION;
        return Denial.NONE;
    }

    void cancel() {
        closed=true;
        pending="";
    }

    String release(long now,String action) {
        if(closed || fixed)return "";
        fixed=true;
        return now-pressed<HOLD_MS?"":click(action);
    }

    /** A release can request confirmation. Only the separate confirmation button can deliver it. */
    String click(String action) {
        if(closed)return "";
        if(action.isEmpty()) {
            cancel();
            return "";
        }
        browse();
        if(blocked(action)!=Denial.NONE)return "";
        if(queued()>0 || disbanding()) {
            pending=action;
            return "";
        }
        return send(action);
    }

    String confirm() {
        return closed || pending.isEmpty()?"":send(pending);
    }

    private String send(String action) {
        String selection=chosen==MOBILE?"mobile:"+mobile.stream().map(Object::toString)
                .collect(Collectors.joining(",")):Long.toString(chosen);
        closed=true;
        pending="";
        return "command "+selection+" "+action+(action.equals("follow")?"":" "+target.x+" "+target.z);
    }
}

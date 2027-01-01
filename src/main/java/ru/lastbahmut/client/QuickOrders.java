package ru.lastbahmut.client;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import ru.lastbahmut.military.CommandPlan;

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

    record Target(int x,int z) {}
    private final Memory memory;
    private final List<Long> ids;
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
        this.memory=memory;
        this.campaign=campaign;
        this.revision=revision;
        this.ids=List.copyOf(ids);
        this.plans=Map.copyOf(plans);
        this.mobile=mobile(ids,plans);
        this.target=target;
        this.pressed=pressed;
        chosen=memory.current(campaign,ids);
    }

    private static List<Long> mobile(List<Long> ids,Map<Long,CommandPlan.View> plans) {
        return ids.stream().filter(id->plans.containsKey(id) && plans.get(id).mobile()).toList();
    }

    boolean valid(String match,long version,List<Long> roster,Map<Long,CommandPlan.View> views) {
        if(closed || revision!=version || !campaign.equals(match) || !ids.equals(roster))return false;
        if(chosen==MOBILE && !mobile.equals(mobile(roster,views)))return false;
        for(long id:selected()) {
            var before=plans.get(id);
            var after=views.get(id);
            if(before==null || after==null || !before.controller().equals(after.controller())
                    || before.temporary()!=after.temporary() || before.delegated()!=after.delegated()
                    || before.demobilizing()!=after.demobilizing()
                    || !before.queue().equals(after.queue()))return false;
        }
        return true;
    }

    void choose(int index) {
        if(closed || index<0 || index>ids.size())return;
        chosen=index==0?MOBILE:ids.get(index-1);
        memory.choose(chosen);
        pending="";
    }

    void cycle(int step) {
        if(step==0 || ids.isEmpty())return;
        int i=ids.indexOf(chosen);
        choose(1+(i<0?(step>0?0:ids.size()-1):Math.floorMod(i+step,ids.size())));
    }

    private List<Long> selected() {
        return chosen==NONE?List.of():chosen==MOBILE?mobile:List.of(chosen);
    }

    long chosen() { return chosen; }
    int size() { return selected().size(); }
    boolean closed() { return closed; }
    boolean fixed() { return fixed; }
    void lock() {fixed=true;}
    String pending() { return pending; }
    int queued() {
        int n=0;
        for(var id:selected())if(plans.containsKey(id))n+=plans.get(id).queue().size();
        return n;
    }

    String blocked(String action) {
        if(chosen==NONE)return "Выберите отряд";
        if(chosen==MOBILE && mobile.isEmpty())return "Нет мобильных отрядов";
        if(!"follow".equals(action) && target==null)return "Укажите землю";
        return "";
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
        fixed=true;
        if(!blocked(action).isEmpty())return "";
        if(queued()>0) {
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

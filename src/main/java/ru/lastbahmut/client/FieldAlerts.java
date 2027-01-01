package ru.lastbahmut.client;

import java.util.ArrayDeque;
import java.util.Deque;

/** Brief local receipts. A danger or a nearby casualty always takes the only hint slot. */
final class FieldAlerts {
    enum Priority { ORDER, DELIVERY, NEWS }
    private record Alert(Priority priority,String text,long first,long last,int count) {}
    private final Deque<Alert> recent=new ArrayDeque<>();

    void clear() {recent.clear();}

    void post(Priority priority,String text,long now) {
        if(text==null || text.isBlank())return;
        var old=recent.stream().filter(a->a.priority==priority && a.text.equals(text) && now-a.first<10000)
                .findFirst().orElse(null);
        if(old!=null)recent.remove(old);
        if(recent.size()>=24)recent.removeLast();
        recent.addFirst(new Alert(priority,text,old==null?now:old.first,now,old==null?1:old.count+1));
    }

    String hint(String danger,String care,String obstacle,long now) {
        if(danger!=null)return danger;
        if(care!=null)return care;
        if(obstacle!=null)return obstacle;
        Alert best=null;
        for(var a:recent) {
            if(now-a.last>=2000)break;
            if(best==null || a.priority.compareTo(best.priority)<0)best=a;
        }
        return best==null?null:best.text+(best.count>1?" ×"+best.count:"");
    }
}

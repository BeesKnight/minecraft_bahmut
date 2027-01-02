package ru.lastbahmut.client;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import ru.lastbahmut.economy.FirstDelivery;
import ru.lastbahmut.economy.Logistics;

/** Brief local receipts. A danger or a nearby casualty always takes the only hint slot. */
final class FieldAlerts {
    enum Priority { ORDER, DELIVERY, NEWS }
    private record Alert(Priority priority,String text,long first,long last,int count) {}
    private final Deque<Alert> recent=new ArrayDeque<>();

    void clear() {recent.clear();}

    void deliveries(List<FirstDelivery.View> previous,List<FirstDelivery.View> current,long now) {
        for(var batch:current) {
            boolean lost=batch.phase()==FirstDelivery.Phase.LOST;
            if(!lost && batch.phase()!=FirstDelivery.Phase.RECEIVED)continue;
            if(previous.stream().noneMatch(p->p.type()==batch.type() && p.trip()==batch.trip()
                    && (p.phase()==FirstDelivery.Phase.HAUL || p.phase()==FirstDelivery.Phase.PICKUP)))continue;
            String name=Logistics.name(batch.type().product);
            String result=lost?"потерян · "+name:name+" +"+batch.type().quantity+" → склад №"+batch.destination();
            post(Priority.DELIVERY,"Обоз №"+batch.trip()+" · "+result,now);
        }
    }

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

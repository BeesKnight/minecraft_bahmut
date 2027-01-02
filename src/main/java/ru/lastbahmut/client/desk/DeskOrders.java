package ru.lastbahmut.client.desk;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import ru.lastbahmut.military.CommandPlan;

/** Freeze exactly the visible IDs. A group gesture must never release a garrison. */
public record DeskOrders(List<Long> ids, boolean mobile, int stages) {
    public static DeskOrders group(Collection<Long> chosen, List<Long> owned,
                                   Map<Long,CommandPlan.View> commands) {
        var ids=chosen.stream().distinct().filter(owned::contains)
                .filter(id->commands.containsKey(id) && commands.get(id).mobile()).toList();
        return capture(ids,true,commands);
    }

    public static DeskOrders capture(Collection<Long> chosen,boolean mobile,Map<Long,CommandPlan.View> commands) {
        var ids=List.copyOf(chosen);
        int stages=0;
        for(var id:ids) {
            var view=commands.get(id);
            if(view==null || mobile && !view.mobile())return new DeskOrders(List.of(),mobile,0);
            stages+=view.queue().size();
        }
        return new DeskOrders(ids,mobile,stages);
    }

    public String selection() {
        if(ids.isEmpty())throw new IllegalStateException("empty selection");
        return (mobile?"mobile:":"")+ids.stream().map(Object::toString).collect(Collectors.joining(","));
    }

    public boolean replaces(String op) {
        return stages>0 && switch(op) {
            case "follow","hold","assault","cover","patrol","retreat","clear" -> true;
            default -> false;
        };
    }
}

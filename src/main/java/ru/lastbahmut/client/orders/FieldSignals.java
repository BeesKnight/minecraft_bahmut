package ru.lastbahmut.client.orders;

import java.util.List;
import java.util.Locale;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.FieldRequests;
import ru.lastbahmut.medical.Triage;
import ru.lastbahmut.client.ui.Texts;

/** Context for the four existing position signals. They never assign a task or claim a rescue. */
public final class FieldSignals {
    private FieldSignals() {}

    enum Context { WOUND, CARE, INTEL, REPLY, DAMAGE, STORE, POSITION }

    public static String suggestion(Board board) {
        if(board==null || !board.member() || board.paused() || !board.phase().equals("ACTIVE")
                || board.players()<2)return "";
        var field=board.field();
        var operation=field.operation();
        var context=context(board.marks(),field.workshop(),field.casualty(),field.care(),
                operation==null?null:operation.request());
        String wing=operation==null || operation.wing()==null?"":
                Texts.get("orders.signal.wing",operation.wing().number());
        if(context==null)return wing;
        return Texts.get("orders.signal."+context.name().toLowerCase(Locale.ROOT))+(wing.isEmpty()?"":" "+wing);
    }

    static Context context(List<Board.Mark> marks,Board.Workshop workshop,boolean casualty,
                           Triage.Prompt care,FieldRequests.View need) {
        if(casualty)return Context.WOUND;
        if(!care.aidCommand().isBlank() || !care.carryCommand().isBlank())return Context.CARE;
        var me=marks.stream().filter(m->m.kind().equals("player")).findFirst().orElse(null);
        if(me==null)return null;
        // The wing's current request is already filtered by the server for this recipient.
        if(need!=null && Math.hypot(me.x()-need.x(),me.z()-need.z())<=8) {
            switch(need.kind()) {
                case SERGEANT -> {return Context.CARE;}
                case CART,BREACH,LOFT -> {return Context.DAMAGE;}
                case PATROL,CONVOY -> {return Context.INTEL;}
            }
        }
        boolean reply=false,position=false;
        for(var mark:marks) {
            double distance=Math.hypot(me.x()-mark.x(),me.z()-mark.z());
            switch(mark.kind()) {
                case "intel" -> {if(distance<=16)return Context.INTEL;}
                case "pin" -> {if(distance<=32)reply=true;}
                case "flag", "magnet" -> {if(distance<=6)position=true;}
            }
        }
        if(reply)return Context.REPLY;
        for(var plot:workshop.plots()) {
            var plan=plot.plan();
            if(plot.ready() && plot.health()<plan.kind().maxHealth
                    && Math.hypot(me.x()-plan.x(),me.z()-plan.z())<=plan.kind().radius+4)return Context.DAMAGE;
        }
        for(var store:workshop.stores()) {
            if((store.x()!=0 || store.z()!=0) && Math.hypot(me.x()-store.x(),me.z()-store.z())<=5)
                return Context.STORE;
        }
        return position?Context.POSITION:null;
    }
}

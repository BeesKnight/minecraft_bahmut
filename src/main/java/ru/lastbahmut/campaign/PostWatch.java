package ru.lastbahmut.campaign;

import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;

/** A gate patrol walks to an unclaimed defensive post. It never commands a player's squad. */
final class PostWatch {
    private final long team;
    private int post=-1;

    PostWatch(Army army,BattleMap map) {
        var home=map.spawn(true);
        var patrol=army.form(Army.GUARD,3,home.x(),home.z(),false);
        team=patrol.id;
        patrol.issue("hold",home.x()+8,home.z()+23,army.lead(patrol));
    }

    private boolean homeSecure(Army army,Front front) {
        for(int i=0;i<3;i++) {
            var f=front.flag(i);
            if(f.owner()!=Front.HUMAN || f.challenger()!=Front.NEUTRAL || f.disputed())return false;
            if (army.fighters().stream().anyMatch(unit -> !unit.human && unit.distance2(f.x,f.z) <= 48*48))
                return false;
        }
        for(var f:front.magnets())if(f.owner()==Front.HUMAN &&
                (f.disabled() || f.challenger()!=Front.NEUTRAL || f.disputed()))return false;
        int guarded=0;
        for(var s:army.squads())if(s.id!=team && Army.GUARD.equals(s.owner) && s.pinned() && s.leader!=0
                && s.members.size()>=2 && army.lead(s).distance2(s.x,s.z)<=16*16)guarded++;
        return guarded>=3;
    }

    void recall(Army army,BattleMap map) {
        if(post<0)return;
        post=-1;
        var patrol=army.squad(team);
        var home=map.spawn(true);
        // Even while a replacement sergeant is being elected the next order must be home.
        if(patrol!=null)patrol.issue("hold",home.x()+8,home.z()+23,army.lead(patrol));
    }

    void update(Army army,BattleMap map,Front front,long time,int objective) {
        var patrol=army.squad(team);
        if(patrol==null || patrol.members.size()<2 || objective<3 || objective>=front.flags().size()
                || !homeSecure(army,front)) {
            recall(army,map);
            return;
        }
        var f=front.flag(objective);
        if(post!=objective && post>=0 || f.owner()!=Front.HUMAN || !f.supplied()) {
            recall(army,map);
            return;
        }
        if(post>=0 || patrol.leader==0 || !f.ready(time) || f.disputed() || f.challenger()!=Front.NEUTRAL)return;
        // A stranded patrol cannot take another assignment from the far side of the front.
        for(long id:patrol.members)if(army.fighter(id).distance2(patrol.x,patrol.z)>16*16)return;
        post=objective;
        patrol.issue("cover",f.x,f.z,army.lead(patrol));
    }

    String status(Army army) {
        var patrol=army.squad(team);
        if(patrol==null || patrol.members.size()<2)return "Караул понёс потери · знамя без смены";
        int away=0;
        for(long id:patrol.members)if(army.fighter(id).distance2(patrol.x,patrol.z)>12*12)away++;
        if(post<0)return away>0?"Караул возвращается к воротам":"Караул у ворот";
        if(patrol.leader==0)return "Караул ждёт смену сержанта";
        return "Сержант №"+patrol.leader+(away==0?" держит знамя":" идёт к знамени")
                +" · из крепости "+patrol.members.size()+". «Беру» вернёт караул";
    }

    void validate(Army army,BattleMap map) {
        var patrol=army.squad(team);
        if(team<=0 || patrol==null && !army.wasIssued(team) || post< -1 || post>=0 && (post<3 || post>=map.flags().size()))
            throw new IllegalArgumentException("Неверное назначение караула");
        if(patrol==null)return;
        var goal=post<0?map.spawn(true).offset(8,0,23):map.flags().get(post);
        if(!Army.GUARD.equals(patrol.owner) || patrol.members.size()>3 || patrol.x!=goal.x() || patrol.z!=goal.z()
                || !patrol.action.equals(post<0?"hold":"cover")
                || patrol.members.stream().anyMatch(id->!army.fighter(id).role.equals("infantry")))
            throw new IllegalArgumentException("Повреждён караул у ворот");
    }
}

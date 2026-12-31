package ru.lastbahmut.strategy;

import java.util.*;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;

/** A surviving detachment escorts one wounded guard. The two bearers must actually reach the receiving yard. */
public final class GuardRecovery {
    private static final int WINDOW=8*1200;
    private static final class Detail {
        long patient,squad,deadline;
        double x,z;
        long first,second,admitted;
        String old;
        double oldX,oldZ;
    }
    private final Map<Long,Detail> runs=new LinkedHashMap<>();
    private int saved;

    public void down(Army army,Fighter f,long now) {
        if(f.human || !f.role.equals("heavy") || runs.containsKey(f.squad))return;
        var s=army.squad(f.squad);
        if(s==null || s.guard() || s.members.size()<2 || s.retreating())return;
        var d=new Detail();
        d.patient=f.id;d.squad=s.id;d.x=f.x;d.z=f.z;d.deadline=now+WINDOW;
        d.old=s.action;d.oldX=s.x;d.oldZ=s.z;
        runs.put(s.id,d);
    }
    public int active() { return runs.size(); }
    public int saved() { return saved; }
    public int tick(Army army,BattleMap map,long now,boolean hospital) {
        if(runs.isEmpty())return 0;
        var ward=map.point("necropolis").offset(-6,0,0);
        int healed=0;
        for(var it=runs.values().iterator();it.hasNext();) {
            var d=it.next();
            var squad=army.squad(d.squad);
            boolean end=false;
            if(d.admitted>0) {
                if(now-d.admitted<1200 && hospital)continue;
                if(hospital) {
                    army.recoverEnemy(d.patient);
                    saved++;
                    healed++;
                }
                it.remove();
                continue;
            }
            if(squad==null || squad.members.size()<2 || now>d.deadline || !hospital)end=true;
            else if(squad.leader==0)continue;
            else if(d.first==0) {
                if(!squad.pinned())squad.issue("cover",d.x,d.z,army.lead(squad));
                long first=0;
                for(long id:squad.members) {
                    var bearer=army.fighter(id);
                    if(bearer.distance2(d.x,d.z)>25 || bearer.siege() || bearer.gunner())continue;
                    if(first==0)first=id;
                    else {
                        d.first=first;
                        d.second=id;
                        squad.issue("cover",ward.x(),ward.z(),army.lead(squad));
                        break;
                    }
                }
            } else {
                var a=army.fighter(d.first);
                var b=army.fighter(d.second);
                if(a==null || b==null || a.distance2(b.x,b.z)>144)end=true;
                else if(a.distance2(ward.x(),ward.z())<=64 && b.distance2(ward.x(),ward.z())<=64) {
                    d.admitted=now;
                    end=true;
                }
            }
            if(end) {
                if(squad!=null && squad.pinned())squad.issue(d.old,d.oldX,d.oldZ,army.lead(squad));
                if(d.admitted==0)it.remove();
            }
        }
        return healed;
    }
    public void validate(Army army,long time) {
        Set<Long> patients=new HashSet<>();
        if(saved<0 || runs.size()>army.losses(false))throw new IllegalArgumentException("Число раненых стражей");
        runs.forEach((s,d)->{
            if(d.squad!=s || !army.wasIssued(d.patient) || !patients.add(d.patient)
                    || d.deadline>time+WINDOW || d.admitted<0 || d.admitted>time || !Army.ORDERS.contains(d.old)
                    || !Double.isFinite(d.x+d.z+d.oldX+d.oldZ))throw new IllegalArgumentException("Рейс в некрополь");
        });
    }
}

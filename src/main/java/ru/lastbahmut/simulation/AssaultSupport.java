package ru.lastbahmut.simulation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;
import ru.lastbahmut.military.BreachRequest;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.siege.FireControl;
import ru.lastbahmut.siege.FixedFort;

/** Local obstruction reports. No unit ownership or destination changes during assistance. */
public final class AssaultSupport {
    private final March march;
    private final Navigation nav;
    private final BattleMap map;
    private final Map<Long,Squad> helpers=new HashMap<>();

    AssaultSupport(March march,BattleMap map) {
        this.march=march;
        this.map=map;
        nav=march.navigation();
    }

    private boolean target(boolean human,int x,int z,double y) {
        if(x<1 || z<1 || x>=map.width() || z>=map.length())return false;
        for(var e:nav.terrain().works().entrySet()) {
            var b=e.getKey();
            if(e.getValue()<=0 || !b.covers(x,z) || !nav.complete(b) || b.kind().cut())continue;
            var battery=map.point("enemyBunker");
            boolean hostile=b.kind()==Blueprint.Kind.GUN && b.x()==battery.x()+10 && b.z()==battery.z();
            if(human!=hostile)continue;
            for(var c:b.cells(e.getValue())) if(c.x()==x && c.z()==z && c.y()>=Math.floor(y) && c.y()<=Math.floor(y)+1
                    && !c.tile().passable())return true;
        }
        var gate=BattleDamage.gate(map,x+.5,y+1,z+.5);
        if(gate!=null && Math.abs(z-map.spawn(!human).z())<=38)return true;
        String id=FixedFort.nearest(map,x+.5,z+.5);
        return (human?"enemyBunker":"bunker").equals(id) && nav.terrain().standing(id)
                && Math.abs(y-map.feet(x,z))<=2;
    }

    /** Stop at the first occupied column. Check smoke and sight up to the visible face, never through it. */
    private boolean observe(Fighter f,BreachRequest r) {
        double dx=f.targetX-f.x,dz=f.targetZ-f.z,d=Math.hypot(dx,dz);
        if(d<1)return false;
        double px=f.x,pz=f.z,py=nav.floor(f.x,nav.feet(f),f.z),y=py;
        if(y<=0)return false;
        for(double step=.125;step<=Math.min(d,8);step+=.125) {
            double u=f.x+dx*step/d,v=f.z+dz*step/d;
            int x=(int)u,z=(int)v;
            int floor=nav.floor(u,py,v);
            if(floor==0) {
                if(!march.visible(f.x,y+1.5,f.z,px,py+1.5,pz) || !target(f.human,x,z,py))return false;
                double approach=Math.max(0,step-.85);
                double ax=f.x+dx*approach/d,az=f.z+dz*approach/d;
                if(!nav.clear(f.x,y,f.z,ax,nav.floor(ax,y,az),az,.3,2))return false;
                if(r.x!=x || r.z!=z)r.release();
                r.x=x;r.z=z;r.approachX=ax;r.approachZ=az;
                return true;
            }
            px=u;pz=v;py=floor;
        }
        return false;
    }

    private Fighter choose(Army army,Fighter lead,BreachRequest r,long now) {
        Fighter best=null;
        double score=Double.MAX_VALUE;
        for(var f:army.fighters()) {
            if(f.human || !f.siege() || f.nextStrike>now || helpers.containsKey(f.id) || army.passenger(f.id)
                    || !army.squad(f.squad).assault() || f.distance2(lead.x,lead.z)>32*32
                    || !march.visible(f.x,nav.feet(f)+1.5,f.z,lead.x,nav.feet(lead)+1.5,lead.z))continue;
            double distance=f.distance2(r.approachX,r.approachZ)+(f.sapper()?0:16);
            if(distance<score) { score=distance; best=f; }
        }
        return best;
    }

    /** Rebuild only the movement index, preserving saved deadlines and without dispatching new requests. */
    public void restore(Army army,long now) {
        helpers.clear();
        for(var s:army.squads()) {
            var r=s.obstruction;
            if(r==null || r.helper==0 || r.until<=now || s.leader==0)continue;
            var helper=army.fighter(r.helper);
            if(helper==null || helper.human || !helper.siege() || !army.squad(helper.squad).assault())continue;
            if(helpers.putIfAbsent(helper.id,s)!=null)
                throw new IllegalArgumentException("Помощник назначен двум штурмовым группам");
        }
    }

    /** Sample once per second after movement. Leaving the spot or finding a route cancels the request. */
    public void update(Army army,long now,Consumer<String> message) {
        helpers.clear();
        for(var s:army.squads()) {
            if(!s.assault() || s.leader==0) { s.obstruction=null; continue; }
            var lead=army.lead(s);
            var r=s.obstruction;
            if(r==null || lead.distance2(r.anchorX,r.anchorZ)>1 || lead.shelterUntil>now) {
                if(r==null)s.obstruction=r=new BreachRequest();
                r.release();
                r.still=now;r.anchorX=lead.x;r.anchorZ=lead.z;
                continue;
            }
            if(now-r.still<80 || !observe(lead,r) || nav.bypass(lead)) {
                r.release();
                continue;
            }
            if(s.human) {
                if(r.retry<=now && r.calls<3) {
                    message.accept("Сержант №"+s.id+" просит сапёра или огонь по преграде у "+r.x+" "+r.z);
                    r.retry=now+600;r.calls++;
                }
                continue;
            }
            if(r.helper!=0) {
                var helper=army.fighter(r.helper);
                if(helper!=null && !helper.human && helper.siege() && now<r.until && !army.passenger(helper.id)
                        && army.squad(helper.squad).assault() && helpers.putIfAbsent(helper.id,s)==null)continue;
                r.helper=r.until=0;
                r.retry=now;
                r.callBattery=true;
            }
            if(r.retry>now || r.calls>=3 || r.callBattery)continue;
            var helper=choose(army,lead,r,now);
            if(helper!=null) {
                r.seen=r.due=0;
                r.helper=helper.id;
                r.until=r.retry=now+300;
                r.calls++;
                helpers.put(helper.id,s);
            }
        }
    }

    void direct(Fighter f,Squad s) {
        if(!f.siege() || !s.assault())return;
        var owner=helpers.get(f.id);
        if(owner==null || owner.obstruction==null || owner.obstruction.helper!=f.id
                || owner.leader==0 || owner.leader==f.id)return;
        var r=owner.obstruction;
        f.targetX=r.approachX;f.targetZ=r.approachZ;
    }

    public boolean strike(Army army,Fighter f,BiPredicate<Integer,Integer> action) {
        var owner=helpers.get(f.id);
        if(owner==null) {
            // Keep the existing attack on adjacent fortifications. Field works have a detour check first.
            for(var b:nav.terrain().works().keySet()) {
                int radius=b.kind().radius+4;
                if(f.distance2(b.x()+.5,b.z()+.5)<=radius*radius)return false;
            }
            if(FixedFort.nearest(map,f.x,f.z)!=null || BattleDamage.gate(map,f.x,nav.feet(f)+1,f.z)!=null)return false;
            return action.test((int)f.x,(int)f.z);
        }
        var r=owner.obstruction;
        double y=nav.floor(f.x,nav.feet(f),f.z);
        if(r==null || army.squad(owner.id)!=owner || r.helper!=f.id || owner.leader==0
                || f.distance2(r.x+.5,r.z+.5)>2.5*2.5 || !march.visible(f.x,y+1.5,f.z,r.approachX,y+1.5,r.approachZ)
                || !nav.clear(f.x,y,f.z,r.approachX,nav.floor(r.approachX,y,r.approachZ),r.approachZ,.3,2)
                || !target(false,r.x,r.z,y)
                || !action.test(r.x,r.z))return false;
        helpers.remove(f.id);
        r.release();
        return true;
    }

    public List<FireControl.Contact> targets(Army army,long now) {
        var result=new ArrayList<FireControl.Contact>();
        for(var s:army.squads()) {
            var r=s.obstruction;
            if(s.human || !s.assault() || s.leader==0 || r==null || r.seen==0 || r.due>now
                    || now>=Math.min(r.retry,r.seen+2400))continue;
            result.add(new FireControl.Contact(r.x,r.z,r.seen,r.due,Math.min(r.retry,r.seen+2400),1));
        }
        return result;
    }
}

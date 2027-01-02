package ru.lastbahmut.simulation;

import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;
import ru.lastbahmut.military.CommandPlan;
import ru.lastbahmut.military.CommandPlan.Formation;

/** One reusable movement calculator per battlefield. Positive depth extends back from the sergeant. */
final class Drill {
    private final Navigation navigation;
    private final WalkGrid grid;
    private double dx,dz;
    private int shields,shield,infantry,archer,medical;
    private boolean hasMedic;
    private Army army;
    private Fighter previous,leader;
    private Formation shape;
    double x,z;

    Drill(Navigation nav) {
        navigation=nav;
        grid=nav.terrain();
    }

    void begin(Army army,Squad s,double tx,double tz) {
        this.army=army;
        leader=army.lead(s);
        if(!marching(leader)) {
            leader=null;
            for(long id:s.members) {
                var candidate=army.fighter(id);
                if(marching(candidate)) {
                    leader=candidate;
                    break;
                }
            }
        }
        previous=null;
        var plan=s.plan();
        dx=tx-(s.patrolBack?s.x:s.originX);
        dz=tz-(s.patrolBack?s.z:s.originZ);
        double n=Math.hypot(dx,dz);
        if(n<1) {dx=0;dz=s.human?1:-1;}
        else {dx/=n;dz/=n;}
        int tick=grid.tick();
        if(!plan.assigned || tick%5==1) {
            if(leader!=null && passage(leader,tx,tz)) {
                // Veterans regroup sooner after clearing a choke point. Keep the same pace and spacing.
                plan.columnUntil=tick+24-(int)(leader.cohesion()*6);
            }
            plan.narrow=leader!=null && plan.columnUntil>=tick;
        }
        shape=plan.narrow?Formation.COLUMN:plan.formation;
        shield=infantry=archer=shields=medical=0;
        hasMedic=false;
        if(shape==Formation.SHIELD)for(long id:s.members) {
            var f=army.fighter(id);
            if(!marching(f))continue;
            if(f.heavy())shields++;
            if("medic".equals(f.duty))hasMedic=true;
        }
    }

    private boolean marching(Fighter f) {
        return f.post==null && !army.passenger(f.id) && army.medicTarget(f.id)==null;
    }

    private boolean passage(Fighter leader,double tx,double tz) {
        if(leader.distance2(tx,tz)<4) return false;
        int x=(int)leader.x,z=(int)leader.z;
        double height=navigation.feet(leader);
        int vx=Math.abs(tx-leader.x)>Math.abs(tz-leader.z)?Double.compare(tx,leader.x):0;
        int vz=vx==0?Double.compare(tz,leader.z):0;
        for(int i=0;i<5;i++) {
            int u=x+vx*i,v=z+vz*i;
            int floor=navigation.floor(u,height,v);
            if(floor==0) break;
            height=floor;
            // Width one to three, clear cells on both sides of the threshold along the axis of travel.
            int width=1;
            for(int sign=-1;sign<=1;sign+=2)for(int j=1;j<=3;j++) {
                if(navigation.floor(u+sign*j*vz,height,v-sign*j*vx)==0)break;
                width++;
            }
            if(width<=3 && navigation.floor(u+vx,height,v+vz)>0 && navigation.floor(u-vx,height,v-vz)>0)return true;
        }
        return false;
    }

    private static int alternate(int i) {return (i+1)/2*(i%2==0?1:-1);}

    void offset(Fighter f,int slot) {
        if(!marching(f)) {
            x=z=0;
            return;
        }
        double side=0,depth=0;
        switch(shape) {
            case COLUMN -> depth=slot*1.12;
            case LINE -> side=alternate(slot)*1.24;
            case WEDGE -> {side=alternate(slot)*1.22;depth=Math.abs(side);}
            case SHIELD -> {
                if(f.heavy()) side=(shield++-(shields-1)/2.)*1.16;
                else if("medic".equals(f.duty)) {side=alternate(medical++)*1.6;depth=2.65;}
                else if(f.archer()) {side=alternate(archer++)*1.66;depth=4;}
                else {
                    side=alternate(infantry%5)*1.2;
                    int row=infantry++/5;
                    depth=1.38+1.24*(hasMedic && row>0?row+1:row);
                }
            }
            case LOOSE -> {
                side=alternate(slot%5)*2.9+(slot/5%2)*1.25;
                depth=slot/5*2.9+(slot%2)*.94;
            }
        }
        x=dz*side-dx*depth;
        z=-dx*side-dz*depth;
    }

    void assign(CommandPlan plan,Fighter f,double tx,double tz) {
        if (f.post!=null) {
            f.targetX=f.post.x()+.5;
            f.targetZ=f.post.z()+.5;
            return;
        }
        if (!marching(f))return;
        if (f!=leader && leader.distance2(tx,tz)>16*16 && shape!=Formation.COLUMN) {
            // Keep a moving front instead of converging on distant final slots from the same spawn.
            f.targetX=leader.x+x+dx*2;
            f.targetZ=leader.z+z+dz*2;
        }
        if (previous!=null && (plan.narrow || shape==Formation.COLUMN && leader.distance2(tx,tz)>12*12)) {
            double gap=f.distance2(previous.x,previous.z);
            if(gap>1.3) {
                f.targetX=previous.x;
                f.targetZ=previous.z;
            } else {
                f.targetX=f.x;
                f.targetZ=f.z;
            }
        }
        previous=f;
    }
}

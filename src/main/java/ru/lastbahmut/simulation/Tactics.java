package ru.lastbahmut.simulation;

import ru.lastbahmut.military.Approach;
import ru.lastbahmut.military.Approach.Task;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;

/** Short-lived movement intent. Orders, casualties and the objective still belong to Army and Front. */
public final class Tactics {
    private final BattleMap map;
    private final Navigation nav;
    private long clock;
    RemoteCombat.Index index;

    Tactics(BattleMap map,Navigation nav) { this.map=map; this.nav=nav; }

    public Task task(Squad s) { return s.approach==null?Task.MARCH:s.approach.task; }

    public void validate(Army army,long time) {
        clock=time;
        index=null;
        for(var s:army.squads()) if(s.plan!=null) s.plan.validateTime(time);
        for(var s:army.squads())if(s.approach!=null)s.approach.validate(s,map.width(),map.length(),time);
        for(var s:army.squads())if(s.obstruction!=null) {
            if(!s.assault())throw new IllegalArgumentException("Поддержка без штурма");
            s.obstruction.validate(map.width(),map.length(),time);
        }
        for(var f:army.fighters()) {
            if(f.shelterUntil<0 || f.shelterUntil>time+40
                    || !(f.shelterX>=0 && f.shelterX<map.width() && f.shelterZ>=0 && f.shelterZ<map.length()))
                throw new IllegalArgumentException("Повреждено укрытие бойца");
            f.engagement.validate(time);
            if(f.engagement.standing(time) && !(f.engagement.moveX()>=0 && f.engagement.moveX()<map.width()
                    && f.engagement.moveZ()>=0 && f.engagement.moveZ()<map.length()))
                throw new IllegalArgumentException("Повреждена позиция боя");
        }
    }

    /** Only the soldier's own sight or a local exchange can release a neighbouring reserve. */
    public void contact(Squad squad,long now) {
        if(squad!=null && squad.approach!=null)squad.approach.contact=now;
    }

    private static boolean together(Squad a,Squad b) {
        return a!=b && a.human==b.human && b.assault() && b.leader!=0
                && Math.abs(a.x-b.x)<=12 && Math.abs(a.z-b.z)<=12;
    }

    private Approach prepare(Army army,Squad s,Fighter lead,long now) {
        Approach p=new Approach(s,lead,now);
        int rank=0;
        var allies=new java.util.ArrayList<Fighter>();
        double centerX=lead.x,centerZ=lead.z;
        for(var other:army.squads()) if(together(s,other)) {
            var ally=army.lead(other);
            if(ally.distance2(p.x,p.z)>52*52)continue;
            allies.add(ally);
            if(other.id<s.id)rank++;
            centerX+=ally.x;
            centerZ+=ally.z;
        }
        int nearby=allies.size();
        // Keep separate positions inside a standard's twelve-block circle. Never spread out at a magnet.
        for(var flag:map.flags()) if(Math.hypot(s.x-flag.x(),s.z-flag.z())<=8) {
            double angle=rank*2.39996323;
            double r=rank==0?0:rank%2==0?8:5;
            if(nearby>0) {
                p.postX=flag.x()+Math.cos(angle)*r;
                p.postZ=flag.z()+Math.sin(angle)*r;
            }
            break;
        }
        if(lead.distance2(s.x,s.z)<18*18)return p;
        // A single front vector prevents a wide formation being mistaken for several rear ranks.
        centerX/=nearby+1;
        centerZ/=nearby+1;
        double dx=s.x-centerX,dz=s.z-centerZ;
        double length=Math.max(1,Math.hypot(dx,dz));
        dx/=length;
        dz/=length;
        boolean behind=false;
        for(var ally:allies)if((ally.x-p.x)*dx+(ally.z-p.z)*dz>6)behind=true;
        double side=(p.x-centerX)*dz-(p.z-centerZ)*dx;
        int wing=0;
        if(nearby>0 && Math.abs(side)>7)wing=side<0?-1:1;
        else if(nearby>0 && nearby<3)wing=switch(rank%4) {
            case 1 -> -1;
            case 2 -> 1;
            default -> 0;
        };
        if(nearby>=2 && (behind || rank%4==3 && Math.abs(side)>7)) {
            p.task=Task.RESERVE;
            p.release=now+100+(rank%4)*20;
        } else if(wing!=0 || nearby==0 && !nav.visible(p.x,p.z,s.x,s.z)) {
            if(wing==0)wing=(s.id&1)==0?-1:1;
            double best=Double.NEGATIVE_INFINITY;
            for(int sign:new int[]{wing,-wing}) {
                for(int gap:new int[]{16,10,21}) {
                    double x=s.x-dx*11+dz*sign*gap,z=s.z-dz*11-dx*sign*gap;
                    if(!nav.free(x,z))continue;
                    double score=(sign==wing?10:0)+(nav.visible(p.x,p.z,x,z)?7:0)
                            +(nav.visible(x,z,s.x,s.z)?4:0)-Math.abs(16-gap)*.4;
                    if(score<=best)continue;
                    best=score;p.viaX=x;p.viaZ=z;
                    p.task=sign>0?Task.LEFT:Task.RIGHT;
                }
            }
        }
        return p;
    }

    public void update(Army army,long now) {
        clock=now;
        if(now%10!=1)return;
        for(var s:army.squads()) {
            if(!s.assault() || s.leader==0)continue;
            Fighter f=army.lead(s);
            Approach p=s.approach;
            if(p==null) {
                if(f.distance2(s.x,s.z)>64*64)continue;
                p=prepare(army,s,f,now);
                s.approach=p;
            }
            if(p.task==Task.RESERVE) {
                if(now>=p.release || now-p.contact<=20)p.task=Task.PUSH;
                else if(now-p.start>=40) {
                    for(var other:army.squads()) if(together(s,other)) {
                        Approach q=other.approach;
                        if(q!=null && q.task!=Task.RESERVE && now-q.contact<=40
                                && army.lead(other).distance2(f.x,f.z)<=36*36) {
                            p.task=Task.PUSH;
                            break;
                        }
                    }
                }
            }
            if((p.task==Task.LEFT || p.task==Task.RIGHT) && (now-p.start>=240
                    || f.distance2(p.viaX,p.viaZ)<16 || f.distance2(s.x,s.z)<144))
                p.task=Task.PUSH;
            if(p.task==Task.PUSH && f.distance2(s.x,s.z)<144)p.task=Task.SECURE;
        }
    }

    /** A burst interrupts a push. Prefer nearby cover on the walk grid, never teleport to it. */
    public void burst(Army army,double x,double z,double radius,long now) {
        burst(army,x,map.feet((int)x,(int)z),z,radius,now);
    }

    public void burst(Army army,double x,double y,double z,double radius,long now) {
        for(Fighter f:army.fighters()) {
            if(f.gunner() || f.siege() || army.passenger(f.id) || f.distance2(x,z)>radius*radius)continue;
            double height=nav.feet(f);
            if(f.distance2(x,z)+(height-y)*(height-y)>radius*radius)continue;
            var squad=army.squad(f.squad);
            if(squad.retreating())continue;
            f.engagement.lower();
            f.shelterUntil=now+24+f.id%17;
            f.shelterX=f.x;f.shelterZ=f.z;
            double best=-1;
            for(int k=0;k<8;k++) {
                double angle=(k+f.id%8)*Math.PI/4;
                double r=squad.pinned()?2:4;
                double px=f.x+r*Math.cos(angle),pz=f.z+r*Math.sin(angle);
                int floor=nav.floor(px,height,pz);
                if(floor==0 || !nav.clear(f.x,Math.rint(height),f.z,px,floor,pz,.3,2))continue;
                double score=Math.hypot(px-x,pz-z)+(floor<height?6:0)
                        +(nav.visible(px,floor+1.5,pz,x,y+1,z)?0:8);
                if(score>best) { best=score;f.shelterX=px;f.shelterZ=pz; }
            }
        }
    }

    /** A mobile bowman can open distance while drawing, if the ground behind him is clear. */
    void withdraw(Fighter f,double dx,double dz,long now) {
        double distance=Math.hypot(dx,dz);
        if(distance<=1 || distance>=7)return;
        stepBack(f,dx,dz,4/distance,now,false);
    }

    /** A wound displaces the defender for the following movement pulse, even at a held post. */
    void recoil(Fighter f,double dx,double dz,long now) {
        double distance=Math.hypot(dx,dz);
        if(distance>0)stepBack(f,dx,dz,1.2/distance,now,true);
    }

    private void stepBack(Fighter f,double dx,double dz,double scale,long now,boolean recoil) {
        double x=f.x-dx*scale,z=f.z-dz*scale;
        double y=Math.rint(nav.feet(f));
        if(!nav.clear(f.x,y,f.z,x,nav.floor(x,y,z),z,.3,2))return;
        if(recoil)f.engagement.recoil(now,x,z);
        else f.engagement.stand(now,x,z);
    }

    void position(Squad s,Fighter f,double offsetX,double offsetZ) {
        if(f.post!=null) {
            f.targetX=f.post.x()+.5;
            f.targetZ=f.post.z()+.5;
            return;
        }
        if(s.action.equals("shelter"))return;
        if(f.shelterUntil>clock && !s.retreating()) {
            f.targetX=f.shelterX; f.targetZ=f.shelterZ;
            return;
        }
        if(!f.local && !s.retreating() && f.engagement.standing(clock)) {
            f.targetX=f.engagement.moveX();
            f.targetZ=f.engagement.moveZ();
            return;
        }
        var p=s.approach;
        if(p==null)return;
        if(p.task==Task.RESERVE) {
            f.targetX=p.x+offsetX-2*p.dx;f.targetZ=p.z+offsetZ-2*p.dz;
        } else if(p.task==Task.LEFT || p.task==Task.RIGHT) {
            f.targetX=p.viaX+offsetX;f.targetZ=p.viaZ+offsetZ;
        } else {
            f.targetX=p.postX+offsetX;f.targetZ=p.postZ+offsetZ;
        }
    }
}

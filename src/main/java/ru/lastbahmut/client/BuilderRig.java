package ru.lastbahmut.client;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Feet at the origin, down along +Y and forward along -Z. One unit is one sixteenth of a block. */
final class BuilderRig {
    private static final String PREFIX = "lastbahmut:builder:";
    enum Phase { idle, walk, dig, build, run, fetch, carry, hold, wait, shelter, ride }
    record Assignment(int number,Phase phase,long started) {}
    record Limb(Matrix4f upper,Matrix4f lower,Matrix4f end) {}
    record Frame(Matrix4f belt,Matrix4f jacket,Matrix4f head,Limb rightLeg,Limb leftLeg,
                 Limb rightArm,Limb leftArm,Matrix4f tool) {}

    static Assignment assignment(String value) {
        if (value==null || !value.startsWith(PREFIX) || value.length()>56) return null;
        int i=value.indexOf(':',PREFIX.length());
        int j=value.indexOf(':',i+1);
        if (i<0 || j<0) return null;
        try {
            int number=Integer.parseInt(value,PREFIX.length(),i,10);
            long start=Long.parseLong(value,j+1,value.length(),10);
            if (number<0 || number>5) return null;
            return new Assignment(number,Phase.valueOf(value.substring(i+1,j)),start);
        } catch (IllegalArgumentException ex) { return null; }
    }

    private static float smooth(float t) {
        t=Math.clamp(t,0,1);
        return t*t*(3-2*t);
    }
    private static float sin(double radians) { return (float)Math.sin(radians); }
    private static Vector3f v(float x,float y,float z) { return new Vector3f(x,y,z); }

    /** Align the long axis of a segmented limb. Retain the bend plane as it passes vertical. */
    private static Matrix4f bone(Vector3f a,Vector3f b) {
        Vector3f direction=b.sub(a,new Vector3f()).normalize();
        return new Matrix4f().translation(a).rotate(new Quaternionf().rotationTo(v(0,1,0),direction));
    }

    /** Equal upper/lower lengths. The preferred elbow or knee direction is projected off the bone. */
    private static Limb limb(Vector3f root,Vector3f target,Vector3f pole,float length,Matrix4f end) {
        var axis=target.sub(root,new Vector3f());
        float distance=axis.length();
        axis.div(distance);
        float middle=distance*.5f;
        float bend=(float)Math.sqrt(Math.max(0,length*length-middle*middle));
        pole.fma(-pole.dot(axis),axis);
        if (pole.lengthSquared()<.0001f) pole.set(0,1,0).cross(axis);
        var joint=root.fma(middle,axis,new Vector3f()).add(pole.normalize(bend));
        return new Limb(bone(root,joint),bone(joint,target),end);
    }

    private static Limb leg(int s,Vector3f hip,float turn,float motion,float brace,float speed) {
        float stride=(turn+(s<0?.5f:0))%1;
        float lift=stride>.5f ? motion*sin((stride-.5f)*Math.PI*2) : 0;
        float z=stride<=.5f ? stride*4-1 : 1-2*smooth((stride-.5f)*2);
        z=z*(5.1f+.7f*speed)*motion-s*brace*2.35f;
        float toe=lift*(.35f+.25f*speed);
        var ankle=v(s*(2.08f+.9f*brace),-2.25f-lift*(2.0f+speed),z);
        var boot=new Matrix4f().translation(ankle).rotateY(-s*(.075f+.10f*brace)).rotateX(toe);
        return limb(hip,ankle,v(s*.24f,0,-1),5.08f,boot);
    }

    private static Vector3f reachable(Vector3f shoulder, Vector3f hand) {
        Vector3f delta=hand.sub(shoulder,new Vector3f());
        if (delta.lengthSquared()>10.65f*10.65f) hand.set(shoulder).add(delta.normalize(10.65f));
        return hand;
    }

    // Foot anchor is supplied by ConstructionCrew. A pair of seats is .88 blocks apart,
    // with .82 blocks between rows. Knees turn forward and hands rest on the thighs.
    private static Frame seated(float breath) {
        var belt=new Matrix4f().translation(0,-7.24f,0);
        var coat=new Matrix4f(belt).rotateX(.072f+.011f*breath);
        var head=new Matrix4f(coat).translate(0,-11.52f,0).rotateX(-.06f).rotateY(.12f*breath);
        return new Frame(belt,coat,head,seatedLeg(-1),seatedLeg(1),
                seatedArm(-1,coat),seatedArm(1,coat),new Matrix4f());
    }

    private static Limb seatedLeg(int side) {
        float x=2.06f*side;
        var ankle=v(x,-2.25f,-4.08f);
        return limb(v(x,-7.24f,0),ankle,v(0,0,-1),5.08f,new Matrix4f().translation(ankle));
    }

    private static Limb seatedArm(int side,Matrix4f coat) {
        var shoulder=coat.transformPosition(v(side*4.98f,-9.6f,-1.37f));
        var hand=v(side*2.88f,-10.65f,-5.24f);
        var end=new Matrix4f().translation(hand).rotateX(-1.36f);
        return limb(shoulder,hand,v(0,.8f,.85f),5.38f,end);
    }

    static Frame sample(Assignment a,long clock,float partial,boolean shovel) {
        long ticks=clock-a.started;
        float blend=smooth((ticks+partial)/3f);
        float work=(a.phase==Phase.dig || a.phase==Phase.build) ? blend : 0;
        float run=a.phase==Phase.run ? blend : 0;
        boolean cargo=a.phase==Phase.carry || a.phase==Phase.hold;
        float moving=switch(a.phase) {
            case walk,run,fetch,carry -> blend;
            default -> 0;
        };
        int period=cargo?12:a.phase==Phase.run?9:10;
        float turn=(Math.floorMod(ticks,period)+partial)/period;
        float wave=sin((turn-.25)*Math.PI*2)*moving;
        float bounce=Math.abs(wave);
        float breath=sin((Math.floorMod(clock,90)+partial)*Math.PI/45+a.number*1.72);
        if (a.phase==Phase.ride) return seated(breath);
        float cycle=Math.floorMod(ticks,20)+partial;
        // Slow wind-up, accelerating swing, contact on tick 12, then a short recovery.
        float lift=work*smooth((cycle-1)/6)*(1-smooth((cycle-7)/5));
        float impact=work*smooth((cycle-7)/5)*(1-smooth((cycle-12)/8));
        float scoop=shovel ? work*sin(Math.PI*smooth((cycle-12)/8)) : 0;
        float height=12.18f-moving*(.15f+1.12f*bounce)-run*.48f
                -.64f*work+.36f*lift-(shovel?2.45f:2.08f)*impact;
        float pitch=.025f+.065f*moving+.105f*run+.19f*work-.185f*lift
                +(shovel?.54f:.44f)*impact+.012f*breath;
        float twist=-.16f*wave-.22f*lift+.18f*impact+(shovel?.08f*work:0)-.26f*scoop;
        if(cargo) {
            pitch+=.065f;
            twist*=.35f;
        }
        if (a.phase==Phase.shelter) {
            height-=2.2f*blend;
            pitch+=.29f*blend;
        }
        var center=v(.20f*wave,-height,.60f*impact);
        var belt=new Matrix4f().translation(center).rotateY(twist*.38f);
        var coat=new Matrix4f().translation(center).rotateY(twist).rotateX(pitch);
        float glance=sin((Math.floorMod(clock,160)+partial)*Math.PI/80+a.number*2.2);
        var head=new Matrix4f(coat).translate(0,-11.52f-.06f*breath,0)
                .rotateX(-pitch*.7f+.36f*work+.12f*impact+.024f*breath)
                .rotateY(-twist*.7f+glance*.13f*(1-work)*(1-moving));
        var rightLeg=leg(-1,center.add(-2.01f,0,0,new Vector3f()),turn,moving,work,run);
        var leftLeg=leg(1,center.add(2.01f,0,0,new Vector3f()),turn,moving,work,run);

        var rs=coat.transformPosition(v(-5.96f,-9.6f,0));
        var ls=coat.transformPosition(v(5.96f,-9.6f,0));
        if(cargo) {
            // Both hands follow the same rigid bundle. Keep the arms bent even at full stride.
            var box=new Matrix4f().translation(.22f*wave,-height-4.1f+.10f*breath,-7.95f)
                    .rotateY(twist).rotateX(-.05f+.025f*bounce);
            var right=box.transformPosition(v(-5.76f,1.3f,.62f));
            var left=box.transformPosition(v(5.76f,1.3f,.62f));
            var r=limb(rs,right,v(-1,.9f,.85f),5.38f,new Matrix4f().translation(right).rotateX(-.9f));
            var l=limb(ls,left,v(1,.9f,.85f),5.38f,new Matrix4f().translation(left).rotateX(-.9f));
            return new Frame(belt,coat,head,rightLeg,leftLeg,r,l,box.rotateX((float)Math.PI).scale(10.9f,8,8.5f));
        }
        var right=v(-6.48f,-11.9f-.6f*bounce,-1.85f-3.1f*wave);
        var left=v(6.48f,-11.87f-.8f*bounce,-1.25f+4.85f*wave);
        var shaft=v(-.49f,.52f-.15f*wave,-.70f-.21f*moving);
        float roll=1.04f;
        if (shovel) {
            right.lerp(v(-4.3f,-16.8f,-7.2f),work).add(-.3f*lift+2.55f*impact-1.6f*scoop,
                    -3.4f*lift+3.36f*impact,-.7f*lift-3.8f*impact);
            shaft.lerp(v(.69f,.29f,-.79f),work).add(-.26f*impact-.17f*scoop,
                    -.37f*lift+.50f*impact,.34f*impact);
            roll-=.58f*work;
        } else {
            right.lerp(v(-6.3f,-15.0f,-9.4f),work).add(-1.6f*lift+3.9f*impact,
                    -9.1f*lift+4.5f*impact,3.8f*lift-4.9f*impact);
            shaft.lerp(v(-.05f,-.60f,-.82f),work).add(.2f*impact,-.43f*lift+1.25f*impact,1.15f*lift);
            left.lerp(v(6.2f,-16,-7.6f),work).add(.65f*lift,5.14f*impact,-.9f*impact);
        }
        reachable(rs,right);
        shaft.normalize();
        if (shovel) left.lerp(right.fma(6.2f,shaft,new Vector3f()),work);
        reachable(ls,left);
        var grip=new Quaternionf().rotationTo(v(0,1,0),shaft).rotateY(roll);
        var rightArm=limb(rs,right,v(-1,.74f,1.2f),5.38f,new Matrix4f().translation(right).rotate(grip));
        var leftArm=limb(ls,left,v(1,.70f,1.3f),5.38f,new Matrix4f().translation(left).rotateY(.18f));
        // In the generated item mesh the handle runs diagonally from lower left to upper right.
        float size=shovel ? 16.4f : 15.1f;
        var tool=new Matrix4f(rightArm.end).translate(0,size*.38f,0).rotateZ((float)Math.PI/4).scale(size);
        return new Frame(belt,coat,head,rightLeg,leftLeg,rightArm,leftArm,tool);
    }
}

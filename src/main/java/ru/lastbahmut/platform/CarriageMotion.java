package ru.lastbahmut.platform;

/** A visual sample only. The blast clock belongs to the convoy, the stride to the wheels. */
record CarriageMotion(float stride, float turn, float flinch, float pull) {
    static final CarriageMotion STILL=new CarriageMotion(0,0,0,0);
    static final int SETTLED=36;

    static boolean rearing(int reactionTick) {
        return reactionTick>=0 && reactionTick<=12;
    }

    static CarriageMotion sample(double wheelDegrees, float turn, int reactionTick, boolean moving) {
        boolean reacting=reactionTick>=0 && reactionTick<SETTLED;
        if(!reacting && !moving)return STILL;
        float stride=moving?(float)Math.sin(Math.toRadians(wheelDegrees)):0;
        // The driver draws the reins after the horse shies. He keeps hold while its
        // forefeet come down, then relaxes before the first syllable of the radio cue.
        float flinch=reacting?smooth(reactionTick/4f)*smooth((23-reactionTick)/14f):0;
        float pull=reacting?smooth((reactionTick-2)/6f)*smooth((SETTLED-reactionTick)/20f):0;
        return new CarriageMotion(stride,Math.clamp(turn,-7f,7f),flinch,pull);
    }

    private static float smooth(float u) {
        u=Math.clamp(u,0f,1f);
        return u*u*(3-2*u);
    }

    float horsePitch() { return 2.8f*stride-13*flinch+4*pull; }
    float horseLook() { return turn+12*flinch-4*pull; }
    float driverArm() { return -72-2*stride-22*pull; }

    /** A fixed-length leather strip pivots at the bit. Only its direction changes. */
    record Rein(CarriageFrame.Point bit,float yaw,float pitch) {
        static final double LENGTH=2.02;
    }

    Rein rein(CarriageFrame frame,int side) {
        var horse=frame.horse();
        double yaw=Math.toRadians(frame.yaw());
        double ahead=.66-.26*flinch, lateral=side*.51;
        var bit=new CarriageFrame.Point(horse.x()+lateral*Math.cos(yaw)-ahead*Math.sin(yaw),
                horse.y()+1.47+.48*flinch-.025*stride,
                horse.z()+lateral*Math.sin(yaw)+ahead*Math.cos(yaw));
        double hand=frame.local(0,1.56+.21*pull,2.01).y();
        float pitch=(float)Math.toDegrees(Math.asin(Math.clamp((hand-bit.y())/Rein.LENGTH,-.9,.9)));
        // Both reins converge on the box seat to the right of the front passenger.
        return new Rein(bit,frame.yaw()-(side<0?8:26)+turn*.18f,pitch);
    }
}

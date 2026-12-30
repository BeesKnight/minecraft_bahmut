package ru.lastbahmut.engineering;

/** A fired shell never targets a moving entity. Tick and origin completely determine its path. */
public record Shell(int x, int z, int targetX, int targetZ, long launch, int duration) {
    public record Position(double x,double y,double z) {}

    public static Shell fire(Blueprint gun, int x, int z, long now) {
        double dx=(double)x-gun.x(),dz=(double)z-gun.z(),range=Math.hypot(dx,dz);
        if(gun.kind()!=Blueprint.Kind.GUN || range<40 || range>240)
            throw new IllegalArgumentException("Дальность орудия от 40 до 240 блоков.");
        if(dx*gun.forwardX()+dz*gun.forwardZ()<range*0.5)
            throw new IllegalArgumentException("Цель за пределами сектора ±60°.");
        return new Shell(gun.x(),gun.z(),x,z,now,(int)Math.ceil(range/2));
    }

    public long arrival() { return launch+duration; }
    public Position at(double tick) {
        double t=Math.clamp((tick-launch)/duration,0,1);
        double height=66.5 - 2.5*t + (duration+12)*t*(1-t);
        return new Position(x+0.5+(targetX-x)*t,height,z+0.5+(targetZ-z)*t);
    }
}

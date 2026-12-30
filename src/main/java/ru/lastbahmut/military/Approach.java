package ru.lastbahmut.military;

/** Saved with its order so reloading never releases a reserve or rerolls the route. */
public final class Approach {
    public enum Task {
        MARCH(""), PUSH("Натиск"), LEFT("Обход слева"), RIGHT("Обход справа"),
        RESERVE("Второй эшелон"), SECURE("Закрепление");
        public final String label;
        Task(String label) { this.label=label; }
    }

    public final double x,z,dx,dz;
    public final long start;
    public Task task=Task.PUSH;
    public long release,contact=-1000;
    public double viaX,viaZ,postX,postZ;

    public Approach(Army.Squad s,Army.Fighter lead,long now) {
        start=now;
        x=lead.x; z=lead.z;
        double length=Math.max(1,Math.hypot(s.x-x,s.z-z));
        dx=(s.x-x)/length;
        dz=(s.z-z)/length;
        postX=s.x; postZ=s.z;
    }

    public void validate(Army.Squad squad,int width,int length,long time) {
        if(!squad.assault() || task==null || task==Task.MARCH || start<0 || start>time
                || contact>time || (contact!=-1000 && contact<start)
                || release<0 || release>start+160 || (task==Task.RESERVE && release<start)
                || !(x>=0 && x<width && z>=0 && z<length && Math.abs(dx)<=1 && Math.abs(dz)<=1)
                || !(viaX>=0 && viaX<width && viaZ>=0 && viaZ<length)
                || !(postX>=0 && postX<width && postZ>=0 && postZ<length)
                || Math.hypot(postX-squad.x,postZ-squad.z)>16.01
                || ((task==Task.LEFT || task==Task.RIGHT) && Math.hypot(viaX-squad.x,viaZ-squad.z)>24))
            throw new IllegalArgumentException("Повреждён маршрут отряда");
    }
}

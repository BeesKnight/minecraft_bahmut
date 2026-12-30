package ru.lastbahmut.maps;

/** North is decreasing Z. The viewport has a single scale for both axes at every zoom. */
public final class MapLens {
    private final int width, length;
    private double w, h, x, z, scale;
    public MapLens(int width,int length) {
        if(width<1 || length<1) throw new IllegalArgumentException("Invalid atlas");
        this.width=width;
        this.length=length;
    }
    public void resize(int w,int h) {
        boolean fit=scale==0 || Math.abs(scale-min())<1e-6;
        this.w=Math.max(1,w);
        this.h=Math.max(1,h);
        scale=fit?min():Math.clamp(scale,min(),max());
        center(x,z);
    }
    private double min() { return Math.min(w/width,h/length); }
    private double max() { return Math.max(min(),Math.min(w,h)/32); }
    public double scale() { return scale; }
    public double x() { return x; }
    public double z() { return z; }
    public boolean overview() { return scale<=min()+1e-6; }
    public void all() { scale=min(); center(width/2.,length/2.); }
    public void near(double x,double z,double across) {
        scale=Math.clamp(Math.max(w/across,h/length),min(),max());
        center(x,z);
    }
    private static double bound(double value,double half,int max) {
        return half*2>=max?max/2.:Math.clamp(value,half,max-half);
    }
    public void center(double x,double z) {
        this.x=bound(x,w/(2*scale),width);
        this.z=bound(z,h/(2*scale),length);
    }
    public void pan(double dx,double dy) { center(x-dx/scale,z-dy/scale); }
    public void zoom(double u,double v,double factor) {
        double oldX=worldX(u), oldZ=worldZ(v);
        scale=Math.clamp(scale*factor,min(),max());
        center(oldX-(u-w/2)/scale,oldZ-(v-h/2)/scale);
    }
    public double worldX(double u) { return x+(u-w/2)/scale; }
    public double worldZ(double v) { return z+(v-h/2)/scale; }
    public int u(double wx) { return (int)Math.round(w/2+(wx-x)*scale); }
    public int v(double wz) { return (int)Math.round(h/2+(wz-z)*scale); }
    public boolean contains(double u,double v) {
        return worldX(u)>=0 && worldX(u)<width && worldZ(v)>=0 && worldZ(v)<length;
    }
}

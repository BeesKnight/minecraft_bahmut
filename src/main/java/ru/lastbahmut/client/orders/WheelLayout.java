package ru.lastbahmut.client.orders;

import java.util.ArrayList;
import java.util.List;

/** Shared drawing and picking geometry. Logical coordinates are relative to the ring. */
public record WheelLayout(float x,float y,float scale) {
    public static final int R=108, HUB=44, CENTER=-1, GAP=-2, RIM=-3, OUT=-4;
    public static final int SIDE=116, CARD=144;
    public static final int SQUAD_Y=24, GROUP_Y=49;
    public static final int CONFIRM_Y=4, CANCEL_Y=31, BUTTON=22;

    public static WheelLayout fit(int width,int height,int percent) {
        // Leave the crosshair in the transparent hub, the danger banner above and vanilla vitals below.
        float scale=Math.min(1.2f*percent/100,Math.min(width/(2f*(SIDE+CARD+6)),(height-86)/(2f*(R+1))));
        float center=height*.5f;
        float offset=Math.max(0,scale*(R+1)+62-center);
        return new WheelLayout(width*.5f,center-offset,scale);
    }

    public double localX(double screen){return (screen-x)/scale;}
    public double localY(double screen){return (screen-y)/scale;}
    public static boolean button(double x,double y,int top) {
        return x>=SIDE && x<SIDE+CARD && y>=top && y<top+BUTTON;
    }

    public static int squadWidth(int count) {return CARD/Math.clamp(count,1,5);}
    public static int squadLeft(int index,int count) {
        int width=squadWidth(count);
        return -SIDE-CARD+(CARD-width*Math.min(count,5))/2+width*(index-1);
    }

    /** 0 is the explicit mobile group. No other left-card click may fall through to an order. */
    public static int recipient(double x,double y,int count) {
        if(x< -SIDE-CARD || x>=-SIDE)return -1;
        if(y>=GROUP_Y && y<GROUP_Y+BUTTON)return 0;
        if(y>=SQUAD_Y && y<SQUAD_Y+BUTTON)for(int i=1;i<=Math.min(count,5);i++) {
            int left=squadLeft(i,count);
            if(x>=left && x<left+squadWidth(count)-1)return i;
        }
        return -1;
    }

    public record Run(int x,int y,int width,int part) {}

    /** One immutable geometry serves drawing, hit testing and keyboard traversal. */
    public static final class Ring {
        private final int sectors;
        private final double step;
        private final List<Run> shape;
        private final int[] labelWidths;

        public Ring(int sectors) {
            if(sectors<6 || sectors>8)throw new IllegalArgumentException("sectors");
            this.sectors=sectors;
            step=2*Math.PI/sectors;
            shape=buildShape();
            labelWidths=new int[sectors];
            for(int i=0;i<sectors;i++)labelWidths[i]=measureWidth(i);
        }

        public List<Run> shape() {return shape;}

        public int next(int current,boolean left) {
            return current<0?0:Math.floorMod(current+(left?-1:1),sectors);
        }

        public int labelX(int i) {return (int)Math.round(Math.sin(i*step)*77);}
        public int labelY(int i) {return -(int)Math.round(Math.cos(i*step)*77);}

        /** Keep the rectangle of the label inside the annulus and clear of sector boundaries. */
        public int labelWidth(int i) {return labelWidths[i];}

        private int measureWidth(int i) {
            int x=labelX(i), y=labelY(i);
            for(int half=34;half>=1;half--) {
                if(part(x-half,y+2)==i && part(x+half,y+2)==i
                        && part(x-half,y+12)==i && part(x+half,y+12)==i
                        && Math.hypot(x-half,y+12)<R-2 && Math.hypot(x+half,y+12)<R-2)
                    return half*2;
            }
            return 0;
        }

        /** An overshoot is a miss even for a held gesture. Never project the mouse onto a sector. */
        public int part(double x,double y) {
            double r=Math.hypot(x,y);
            if(!Double.isFinite(r) || r>R)return OUT;
            if(r>R-2 || Math.abs(r-HUB)<1)return RIM;
            if(r<HUB)return CENTER;
            double a=Math.atan2(x,-y)/step;
            int n=(int)Math.round(a);
            if((.5-Math.abs(a-n))*step*r<1.6)return GAP;
            return Math.floorMod(n,sectors);
        }

        private List<Run> buildShape() {
            var runs=new ArrayList<Run>();
            for(int y=-R;y<=R;y++) {
                int from=-R,prev=OUT;
                for(int x=-R;x<=R+1;x++){
                    int next=part(x,y);
                    if(next!=prev) {
                        if(prev!=OUT && prev!=CENTER)runs.add(new Run(from,y,x-from,prev));
                        prev=next;
                        from=x;
                    }
                }
            }
            return List.copyOf(runs);
        }
    }
}

package ru.lastbahmut.maps.relief;

import java.util.BitSet;
import java.util.List;
import java.util.Random;

/** Immutable signed offsets from the original datum. No chunk, decoration or world queries. */
public final class Relief {
    public static final int DATUM=64;
    /** Playable dimension bounds in data/lastbahmut/dimension_type/front.json. */
    public static final int MIN_Y=-64,MAX_Y_EXCLUSIVE=320;
    public record Form(String shape,int x,int z,int rx,int rz,int rise) {}
    public record Pad(int left,int north,int right,int south) {}
    private final int width,length;
    private final byte[] levels;

    public Relief(int width,int length,long seed,boolean winter,List<Form> forms,List<Pad> pads,BitSet paths) {
        this.width=width;
        this.length=length;
        levels=new byte[width*length];
        if(winter) {
            var random=new Random(seed ^ 0x7d13e3a9L);
            // Chains of outcrops along the border, with a folded saddle around the pass.
            for(int sign:new int[]{-1,1}) {
                for(int z=20;z<length;z+=19) {
                    int x=28+random.nextInt(-8,9);
                    dome(sign<0?x:width-1-x,z,random.nextInt(9,18),random.nextInt(16,26),
                            random.nextInt(5,14));
                }
                for(int z=3460;z<3980;z+=31) for(int band=0;band<3;band++) {
                    int distance=52+band*41+random.nextInt(23);
                    dome(width/2+sign*distance,z+band*8,random.nextInt(15,23),23,random.nextInt(9,21));
                }
            }
            for(int i=0;i<670;i++) {
                int x=random.nextInt(56,width-56),z=random.nextInt(22,length-22);
                dome(x,z,random.nextInt(7,18),random.nextInt(9,20),random.nextInt(2,6));
            }
        }
        for(var f:forms) {
            if(f.x<=0 || f.x>=width-1 || f.z<=0 || f.z>=length-1 ||
                    f.rx<=0 || f.rz<=0 || f.rx>width || f.rz>length || f.rise==0 || f.rise>20 || f.rise< -6)
                throw new IllegalArgumentException("Invalid relief in terrain.json: "+f);
            switch(f.shape) {
                case "dome" -> dome(f.x,f.z,f.rx,f.rz,f.rise);
                case "cut" -> cut(f);
                case "bench" -> bench(f);
                default -> throw new IllegalArgumentException("Unknown relief in terrain.json: "+f.shape);
            }
        }
        for(var p:pads) terrace(p);
        grade(paths);
    }

    /** Cut a walkable shelf through steep, seeded peaks. Only the marked tracks
     * lose height. Iteration terminates because each change removes at least one layer. */
    private void grade(BitSet paths) {
        int[] adjacent={-1,1,-width,width,-width-1,-width+1,width-1,width+1};
        boolean changed;
        do {
            changed=false;
            for(int i=paths.nextSetBit(0);i>=0;i=paths.nextSetBit(i+1)) {
                int level=levels[i];
                for(int d:adjacent)if(paths.get(i+d)) {
                    int neighbour=levels[i+d];
                    if(level>0)level=Math.min(level,Math.max(0,neighbour+1));
                    if(level<0)level=Math.max(level,Math.min(0,neighbour-1));
                }
                if(level!=levels[i]) {
                    changed=true;
                    levels[i]=(byte)level;
                }
            }
        }while(changed);
    }

    /** Elliptical sections. Higher masses meet at the saddle instead of adding heights. */
    private void dome(int x,int z,int rx,int rz,int rise) {
        for(int j=Math.max(1,z-rz);j<=Math.min(length-2,z+rz);j++) {
            double v=(j-z)/(double)rz;
            for(int i=Math.max(1,x-rx);i<=Math.min(width-2,x+rx);i++) {
                double u=(i-x)/(double)rx;
                double surface=1-v*v-u*u;
                if(surface<=0)continue;
                int index=j*width+i;
                int step=(int)Math.round(surface*rise);
                levels[index]=(byte)(rise<0?Math.min(step,levels[index]):Math.max(step,levels[index]));
            }
        }
    }

    /** A straight trough with a level bed for wheels and long run-outs at both ends. */
    private void cut(Form f) {
        if(f.rise>=0 || f.rz<4)throw new IllegalArgumentException("Invalid cut: "+f);
        for(int z=Math.max(1,f.z-f.rz);z<=Math.min(length-2,f.z+f.rz);z++) {
            int side=Math.max(0,Math.abs(z-f.z)-3);
            int depth=Math.round(-f.rise*(1-side/(float)(f.rz-3)));
            for(int x=Math.max(1,f.x-f.rx);x<=Math.min(width-2,f.x+f.rx);x++) {
                int ramp=Math.max(0,(f.rx-Math.abs(x-f.x)-8)/5);
                // Steep banks leave two single-file shoulders beside the three-block
                // carriageway. A one-column transverse escape stair remains for infantry.
                int bed=Math.min(depth,ramp);
                if(ramp>=2 && Math.abs(z-f.z)>=3)
                    bed=x==f.x?Math.max(0,Math.min(ramp,-f.rise)-side):0;
                levels[z*width+x]=(byte)-bed;
            }
        }
    }

    /** A terrace cut through the pass with a 1:6 grade on either approach. */
    private void bench(Form f) {
        if(f.rise<1)throw new IllegalArgumentException("Invalid bench: "+f);
        for(int z=Math.max(1,f.z-f.rz);z<=Math.min(length-2,f.z+f.rz);z++) {
            int ramp=Math.min(f.rise,(f.rz-Math.abs(z-f.z))/6);
            for(int x=Math.max(1,f.x-f.rx);x<=Math.min(width-2,f.x+f.rx);x++) {
                int side=f.rx-Math.abs(x-f.x);
                levels[z*width+x]=(byte)Math.min(ramp,side);
            }
        }
    }

    /** Flat foundation and a graded shoulder prevent unsupported exits and buried doors. */
    private void terrace(Pad p) {
        for(int z=Math.max(0,p.north-20);z<=Math.min(length-1,p.south+20);z++) {
            int dz=Math.max(p.north-z,z-p.south);
            for(int x=Math.max(0,p.left-20);x<=Math.min(width-1,p.right+20);x++) {
                int d=Math.max(0,Math.max(dz,Math.max(p.left-x,x-p.right)));
                int index=z*width+x;
                levels[index]=(byte)Math.clamp(levels[index],-d,d);
            }
        }
    }

    public int feet(int x,int z) {
        return DATUM+levels[z*width+x];
    }
}

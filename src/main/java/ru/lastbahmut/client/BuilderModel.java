package ru.lastbahmut.client;

import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4f;
import ru.lastbahmut.client.BuilderRig.Frame;
import ru.lastbahmut.client.BuilderRig.Limb;

/** Original voxel kit. Each material occupies one 16×16 tile in the workwear atlas. */
final class BuilderModel {
    private static final int SOLE=0, BOOT=1, TOE=2, STRAP=3, LEATHER=4, GLOVE=5,
            GRIP=6, BRASS=7, GOLD=8, PEAK=15;
    private static final int[] UNIFORMS={0,1,2,1,2,0};

    interface Draw { void part(Matrix4f transform,List<Box> boxes); }

    record Box(float x0,float y0,float z0,float x1,float y1,float z1,int base,int front,int back) {
        int tile(int face) { return face==0 ? front : face==1 ? back : base; }
    }

    private static class Piece extends ArrayList<Box> {
        void box(float x,float y,float z,float w,float h,float d,int base) {
            box(x,y,z,w,h,d,base,base,base);
        }
        void box(float x,float y,float z,float w,float h,float d,int base,int front,int back) {
            add(new Box(x-w/2,y-h/2,z-d/2,x+w/2,y+h/2,z+d/2,base,front,back));
        }
    }

    private final Piece head=new Piece(), jacket=new Piece(), sling=new Piece(), belt=new Piece();
    private final Piece upperArm=new Piece(), forearm=new Piece(), glove=new Piece();
    private final Piece rightThigh=new Piece(), leftThigh=new Piece(), shin=new Piece(), boot=new Piece();

    BuilderModel(int index) { this(index,false); }

    BuilderModel(int index,boolean distant) {
        int coat=UNIFORMS[index], wool=12+coat, band=22+coat, piping=19+coat;
        int skin=38+index, hair=44+index;
        boolean kepi=index==1 || index==4;
        head.box(0,-3.82f,0,7.36f,7.64f,7.25f,50+index,32+index,80+index);
        if (distant) {
            // One or two broad faces per joint. Keep the same face and coat tiles, hat silhouette,
            // grip and ground contact as the full model; trim, whiskers and straps disappear first.
            head.box(0,-7.58f,kepi?.34f:-.35f,kepi?8.23f:9.33f,3.15f,8.79f,16+coat);
            head.box(0,-6.02f,-4.63f,7.18f,.43f,2.22f,PEAK);
            jacket.box(0,-5.82f,0,8.36f,11.44f,5.08f,wool,56+coat,59+coat);
            belt.box(0,-.17f,0,8.86f,2.1f,5.57f,STRAP);
            upperArm.box(0,1.88f,0,3.52f,6.45f,4.22f,wool,62+coat,wool);
            forearm.box(0,2.02f,0,3.28f,5.2f,3.62f,wool);
            glove.box(0,0,0,3.31f,3.06f,3.47f,GLOVE,76,GLOVE);
            for (var thigh : List.of(leftThigh,rightThigh))
                thigh.box(0,2.34f,0,3.92f,6.20f,4.15f,9+coat,65+coat,9+coat);
            shin.box(0,2.1f,0,3.72f,5.4f,3.98f,BOOT,75,BOOT);
            boot.box(0,.88f,-.60f,4,2.74f,5.72f,BOOT);
            return;
        }
        head.box(0,-2.62f,-3.77f,1.14f,.92f,.61f,skin);
        head.box(0,-5.45f,3.67f,7.5f,3.4f,.42f,hair);
        for (int s : new int[]{-1,1}) {
            head.box(s*3.68f,-3.28f,.08f,.69f,1.68f,1.41f,skin);
            head.box(s*3.65f,-5.29f,-1, .40f,2.38f,3.8f,hair);
            // Curled whiskers and sideburns in the wearer's hair colour.
            head.box(s*1.04f,-1.96f,-3.82f,2.13f,.61f,.65f,hair);
            head.box(s*2.08f,index==2 || index==5?-2.17f:-1.71f,-3.77f,.81f,.74f,.51f,hair);
            if (index==0 || index==3) head.box(s*2.61f,-1.61f,-3.72f,.42f,.53f,.36f,hair);
        }
        // Cloth crown, braided chin cord, leather peak and a raised brass cockade.
        head.box(0,-6.79f,0,8.06f,1.67f,7.99f,band);
        head.box(0,-6.06f,0,8.12f,.17f,8.07f,piping);
        head.box(0,-5.96f,-4.21f,7.18f,.31f,2.22f,PEAK);
        head.box(0,-5.87f,-5.42f,6.14f,.29f,.65f,PEAK);
        head.box(0,-6.50f,-4.04f,7.05f,.24f,.24f,STRAP);
        for (int s : new int[]{-1,1})
            head.box(s*3.47f,-6.54f,-4.10f,.45f,.46f,.23f,BRASS);
        float width=kepi?8.23f:9.33f;
        float offset=kepi?.34f:-.35f;
        head.box(0,-8.04f,offset,width,kepi?1.54f:1.28f,8.79f,16+coat);
        head.box(0,kepi?-8.81f:-8.67f,offset,width+.08f,.18f,8.86f,piping);
        head.box(0,kepi?-9.07f:-8.99f,offset,width-.36f,.42f,8.39f,16+coat);
        head.box(0,-7.10f,-4.17f,1.22f,1.13f,.43f,BRASS);
        head.box(0,-7.56f,-4.66f,.84f,.77f,.89f,GOLD);
        head.box(0,-7.07f,-4.46f,.56f,.58f,.33f,band);

        jacket.box(0,-11.57f,0,3.61f,1.72f,3.5f,skin);
        jacket.box(0,-5.82f,0,8.36f,11.44f,5.08f,wool,56+coat,59+coat);
        jacket.box(0,-11.09f,0,5.06f,1.45f,4.78f,band);
        jacket.box(0,-11.76f,0,5.12f,.19f,4.82f,piping);
        for (int s : new int[]{-1,1}) {
            jacket.box(s*3.41f,-11.47f,0,1.82f,.40f,3.33f,band);
            jacket.box(s*3.35f,-11.71f,-.79f,.50f,.20f,.52f,BRASS);
        }
        for (int i=0;i<5;i++) {
            if (i==2) continue;
            jacket.box(0,-10.07f+i*1.90f,-2.62f,.60f,.62f,.29f,BRASS,8,7);
        }
        // A single cross-belt runs over the shoulder and around to the opposite hip.
        for(int s : new int[]{-1,1})
            sling.box(0,0,s*2.70f,1.03f,12.41f,.25f,LEATHER,74,74);
        sling.box(0,-2.89f,-2.91f,1.37f,1.62f,.31f,BRASS,77,BRASS);
        sling.box(0,-1.39f,-2.87f,1.17f,.52f,.25f,STRAP);
        belt.box(0,.27f,0,8.71f,2.64f,5.09f,wool);
        belt.box(0,-.55f,0,8.86f,1.65f,5.57f,STRAP);
        belt.box(0,-.56f,-2.94f,2.06f,1.31f,.49f,BRASS,78,BRASS);
        for (int s : new int[]{-1,1}) {
            belt.box(s*2.94f,-.04f,-2.87f,2.46f,2.42f,1.23f,LEATHER);
            belt.box(s*2.94f,-.72f,-3.52f,2.62f,1.13f,.38f,STRAP);
            belt.box(s*2.94f,-.04f,-3.63f,.44f,.67f,.18f,BRASS);
        }
        belt.box(2.46f,.24f,2.80f,4.15f,3.73f,1.76f,28);
        belt.box(2.46f,-.62f,3.69f,4.35f,1.80f,.37f,29);
        belt.box(2.46f,.04f,3.99f,.72f,2.14f,.29f,STRAP);

        upperArm.box(0,1.88f,0,3.52f,6.45f,4.22f,wool,62+coat,wool);
        upperArm.box(0,-1.24f,0,2.39f,.50f,3.36f,band);
        upperArm.box(0,5.04f,0,3.6f,1.45f,4.03f,wool);
        forearm.box(0,1.88f,0,3.19f,4.92f,3.62f,wool);
        forearm.box(0,3.71f,0,3.47f,1.61f,3.66f,band);
        forearm.box(0,2.94f,0,3.53f,.22f,3.74f,piping);
        forearm.box(0,3.66f,-1.84f,.51f,.54f,.25f,BRASS);
        glove.box(0,0,0,3.31f,3.06f,3.47f,GLOVE,76,GLOVE);
        glove.box(0,.82f,-.22f,3.39f,1.54f,3.24f,GRIP);
        thigh(leftThigh,1,coat);
        thigh(rightThigh,-1,coat);
        shin.box(0,1.74f,0,3.56f,4.94f,3.78f,BOOT,75,BOOT);
        shin.box(0,.32f,0,3.77f,1.31f,4.07f,TOE);
        shin.box(0,4.07f,0,3.78f,2.33f,4.09f,BOOT);
        boot.box(0,.67f,-.43f,3.91f,2.4f,5.31f,BOOT);
        boot.box(0,1.24f,-2.59f,3.95f,1.35f,1.65f,TOE);
        boot.box(0,1.89f,-.60f,4,.72f,5.72f,SOLE);
    }

    private static void thigh(Piece thigh,int sign,int pant) {
        thigh.box(0,2.34f,0,3.92f,6.20f,4.15f,9+pant,65+pant,9+pant);
        thigh.box(sign*1.59f,2.22f,0,1.31f,3.84f,4.17f,9+pant);
        thigh.box(sign*2.26f,2.22f,0,.12f,3.85f,.29f,22+pant);
    }

    void draw(Frame pose,Draw renderer) {
        renderer.part(pose.belt(),belt);
        renderer.part(pose.jacket(),jacket);
        if (!sling.isEmpty()) renderer.part(new Matrix4f(pose.jacket()).translate(0,-6.32f,0).rotateZ(-.58f),sling);
        renderer.part(pose.head(),head);
        drawArm(pose.leftArm(),renderer);
        drawArm(pose.rightArm(),renderer);
        drawLeg(pose.leftLeg(),renderer,leftThigh);
        drawLeg(pose.rightLeg(),renderer,rightThigh);
    }
    private void drawArm(Limb limb,Draw r) {
        r.part(limb.upper(),upperArm);
        r.part(limb.lower(),forearm);
        r.part(limb.end(),glove);
    }
    private void drawLeg(Limb limb,Draw r,Piece thigh) {
        r.part(limb.upper(),thigh);
        r.part(limb.lower(),shin);
        r.part(limb.end(),boot);
    }
}

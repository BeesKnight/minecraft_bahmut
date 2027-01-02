package ru.lastbahmut.client.uniform;

import java.util.ArrayList;
import java.util.List;

/** Uniform attachments in sixteenths of a block. All hats clear the face and both
 * vanilla arm widths. A pack is a separate mesh so a rider can put it away. */
public enum KitShape {
    VIKING, KNIGHT, SNIPER, ARCHER, ENGINEER, MEDIC, SCOUT, SAPPER, OFFICER;

    public enum Part { HAT, TRIM, CHEST, PACK }
    /** The server offers "carry drop" only to active stretcher bearers. Other carry
     * actions (e.g. joining a pair) must not put away the player's tools. */
    public enum Posture {
        FOOT, SEATED, CLIMB, STRETCHER, PRONE;

        public static Posture of(boolean seated,boolean climbing,boolean prone,String carryAction) {
            if (seated) return SEATED;
            if (prone) return PRONE;
            if (climbing) return CLIMB;
            return carryAction!=null && carryAction.startsWith("carry drop ")?STRETCHER:FOOT;
        }

        public boolean chest() { return this==FOOT || this==SEATED; }
        public boolean pack() { return this==FOOT; }
    }

    public record Box(Part part,int color,float x,float y,float z,float w,float h,float d) {
        /** Rows in CarriageFrame are .93 blocks apart. Round in only the projecting
         * edges so the peak clears an adjacent level head even when both turn. */
        public Box seated() {
            if (part!=Part.HAT && part!=Part.TRIM) return this;
            double radius=Math.hypot(Math.max(-x,x+w),Math.max(-z,z+d));
            if (radius<=7.26) return this;
            // Keep overlapping bands at different depths to prevent z-fighting.
            float k=(float)((7.26+.12*(radius-7.26)/(radius-7.0))/radius);
            return new Box(part,color,x*k,y,z*k,w*k,h,d*k);
        }
    }

    private static final int FELT=0xff284b60, HIDE=0xff74432b, WOOD=0xffae7041, INK=0xff29242a,
            GOLD=0xffe6af51, LINEN=0xffffefc3, IRON=0xff879fa3, MOSS=0xff58603d, FUR=0xff564133;
    private static final KitShape[] STYLES=values();

    /** Use only the kit id in a server snapshot. Inventory, username and skin are not roles. */
    public static KitShape forKit(String id) {
        if (id==null) return null;
        for (KitShape style:STYLES) if (style.name().equalsIgnoreCase(id)) return style;
        return null;
    }

    /** Called at mesh bake time, never in the render loop. The head origin is at the neck. */
    public List<Box> bake() {
        var b=new ArrayList<Box>();
        switch (this) {
            case VIKING -> {
                // Fur cap, enamel badge and axe lashed to one shoulder.
                b.add(new Box(Part.HAT,FUR,-5.43f,-10.65f,-5.38f,10.86f,4.23f,10.76f));
                b.add(new Box(Part.HAT,HIDE,-4.73f,-11.34f,-4.73f,9.46f,.78f,9.46f));
                b.add(new Box(Part.TRIM,GOLD,-1,-9.26f,-5.51f,2,1.53f,.21f));
                b.add(new Box(Part.PACK,WOOD,-2.62f,.34f,3.16f,.92f,10.52f,.97f));
                b.add(new Box(Part.PACK,IRON,-3.41f,.84f,3.05f,4.66f,2.1f,1.2f));
                b.add(new Box(Part.PACK,IRON,.54f,.54f,3.12f,1.47f,3.1f,1.05f));
            }
            case KNIGHT -> {
                // Steel comb and neck guard.
                b.add(new Box(Part.HAT,IRON,-5.23f,-9.56f,-5.26f,10.46f,2.18f,10.52f));
                b.add(new Box(Part.HAT,INK,-.79f,-11.3f,-4.63f,1.58f,1.93f,9.4f));
                b.add(new Box(Part.TRIM,GOLD,-.84f,-11.47f,-4.72f,1.68f,.36f,9.55f));
                b.add(new Box(Part.TRIM,IRON,-5.05f,-7.42f,4.79f,10.1f,4.47f,1.06f));
                b.add(new Box(Part.CHEST,IRON,-4.14f,1.3f,-3.33f,8.28f,2.18f,.39f));
            }
            case SNIPER -> {
                // Long soft visor, range glass, narrow quiver.
                b.add(new Box(Part.HAT,MOSS,-5.15f,-9.46f,-5.15f,10.3f,2.76f,10.3f));
                b.add(new Box(Part.HAT,MOSS,-4.48f,-7.07f,-7.75f,8.96f,.52f,2.87f));
                b.add(new Box(Part.TRIM,HIDE,-5.21f,-8.22f,-5.21f,10.42f,.61f,10.42f));
                b.add(new Box(Part.CHEST,GOLD,-3.58f,2.02f,-4.01f,1.31f,4.8f,1.12f));
                b.add(new Box(Part.CHEST,INK,-3.79f,1.43f,-4.18f,1.73f,1.09f,1.46f));
                b.add(new Box(Part.PACK,HIDE,1.03f,1.9f,3.03f,2.67f,8.31f,2.41f));
                for (int i=0;i<3;i++)
                    b.add(new Box(Part.PACK,LINEN,1.28f+.77f*i,.11f+.41f*i,4.22f,.47f,2.52f,.46f));
            }
            case ARCHER -> {
                b.add(new Box(Part.HAT,FELT,-5.16f,-9.62f,-5.16f,10.32f,2.87f,10.32f));
                b.add(new Box(Part.HAT,LINEN,4.76f,-12.15f,-2.4f,1.27f,4.45f,1.41f));
                b.add(new Box(Part.TRIM,GOLD,4.86f,-8.57f,-2.53f,1.29f,1.12f,1.67f));
                for (float x:new float[]{-3.85f,.42f}) {
                    b.add(new Box(Part.CHEST,HIDE,x,6.21f,-4.05f,3.43f,3.19f,1.15f));
                    b.add(new Box(Part.CHEST,GOLD,x+1.26f,7.39f,-4.16f,.91f,.84f,.22f));
                }
            }
            case ENGINEER -> {
                // Straw-coloured brim, metal head lamp and a hammer in the pack loop.
                b.add(new Box(Part.HAT,WOOD,-5.16f,-10.05f,-5.16f,10.32f,2.57f,10.32f));
                b.add(new Box(Part.HAT,GOLD,-5.73f,-7.6f,-5.94f,11.46f,.71f,11.82f));
                b.add(new Box(Part.HAT,INK,-1.64f,-9.67f,-5.47f,3.28f,2.6f,.68f));
                b.add(new Box(Part.TRIM,LINEN,-1.12f,-9.22f,-5.69f,2.24f,1.68f,.34f));
                b.add(new Box(Part.PACK,HIDE,-3.79f,3.5f,3.01f,7.58f,6.52f,2.48f));
                b.add(new Box(Part.PACK,WOOD,1.12f,1.1f,5.48f,1.06f,8.31f,1.1f));
                b.add(new Box(Part.PACK,IRON,-.73f,.56f,5.35f,4.67f,2.06f,1.62f));
            }
            case MEDIC -> {
                b.add(new Box(Part.HAT,LINEN,-5.13f,-10.18f,-5.13f,10.26f,3.87f,10.26f));
                b.add(new Box(Part.HAT,FELT,-.58f,-9.82f,-5.24f,1.16f,3.09f,.18f));
                b.add(new Box(Part.HAT,FELT,-1.61f,-8.92f,-5.29f,3.22f,1.28f,.22f));
                // Keep the tab visible when the medic puts down the pack to take a seat.
                b.add(new Box(Part.CHEST,LINEN,.61f,1.84f,-3.32f,3.21f,3.36f,.33f));
                b.add(new Box(Part.CHEST,FELT,1.82f,2.22f,-3.4f,.78f,2.6f,.13f));
                b.add(new Box(Part.CHEST,FELT,.94f,3.1f,-3.43f,2.54f,.84f,.13f));
                b.add(new Box(Part.TRIM,FELT,-.58f,-9.82f,5.06f,1.16f,3.09f,.18f));
                b.add(new Box(Part.TRIM,FELT,-1.61f,-8.92f,5.07f,3.22f,1.28f,.22f));
                b.add(new Box(Part.PACK,LINEN,-3.78f,2.62f,3,7.56f,6.72f,2.82f));
                b.add(new Box(Part.PACK,FELT,-.83f,3.19f,5.78f,1.66f,5.63f,.19f));
                b.add(new Box(Part.PACK,FELT,-2.88f,5.19f,5.86f,5.76f,1.62f,.19f));
                b.add(new Box(Part.PACK,HIDE,-2.09f,1.83f,3.88f,4.18f,1.02f,.9f));
            }
            case SCOUT -> {
                b.add(new Box(Part.HAT,MOSS,-5.16f,-9.25f,-5.16f,10.32f,2.53f,10.32f));
                b.add(new Box(Part.HAT,MOSS,-3.73f,-10.14f,-4.76f,9.79f,1.62f,9.52f));
                b.add(new Box(Part.TRIM,GOLD,-3.6f,-8.91f,-5.31f,1.64f,1.31f,.33f));
                for (int side:new int[]{-1,1}) {
                    b.add(new Box(Part.CHEST,INK,side*1.12f-.95f,2.91f,-4.19f,1.9f,3.47f,1.17f));
                    b.add(new Box(Part.CHEST,IRON,side*1.12f-1,5.88f,-4.31f,2,.77f,1.36f));
                }
            }
            case SAPPER -> {
                b.add(new Box(Part.HAT,INK,-5.18f,-9.7f,-5.18f,10.36f,3.03f,10.36f));
                b.add(new Box(Part.HAT,HIDE,-5.25f,-8.91f,-5.25f,10.5f,1.33f,10.5f));
                b.add(new Box(Part.HAT,IRON,-3.39f,-9.04f,-5.64f,6.78f,1.82f,.51f));
                for (int side:new int[]{-1,1}) {
                    b.add(new Box(Part.TRIM,IRON,side*2-1.6f,-9.49f,-5.78f,3.2f,2.72f,.81f));
                    b.add(new Box(Part.TRIM,INK,side*2-1.12f,-9.04f,-5.98f,2.24f,1.82f,.24f));
                }
                b.add(new Box(Part.PACK,MOSS,-3.93f,1.08f,3,7.86f,8.95f,2.16f));
                for (int i=-1;i<=1;i++)
                    b.add(new Box(Part.PACK,HIDE,2.52f*i-1.02f,3,5.09f,2.04f,6.02f,.85f));
            }
            case OFFICER -> {
                b.add(new Box(Part.HAT,FELT,-5.24f,-10.36f,-5.24f,10.48f,3.51f,10.48f));
                b.add(new Box(Part.HAT,GOLD,-5.54f,-10.84f,-5.54f,11.08f,.68f,11.08f));
                b.add(new Box(Part.HAT,INK,-4.87f,-7.26f,-7.1f,9.74f,.62f,2.26f));
                b.add(new Box(Part.TRIM,GOLD,-.91f,-9.64f,-5.43f,1.82f,1.72f,.34f));
                b.add(new Box(Part.CHEST,GOLD,1.3f,1.82f,-3.39f,2.97f,1.36f,.42f));
                b.add(new Box(Part.PACK,HIDE,-3.89f,3.35f,3.02f,7.78f,5.61f,1.87f));
                b.add(new Box(Part.PACK,GOLD,-.66f,5.83f,4.82f,1.32f,.92f,.26f));
            }
        }
        return List.copyOf(b);
    }
}

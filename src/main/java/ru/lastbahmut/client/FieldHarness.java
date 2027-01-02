package ru.lastbahmut.client;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.EnumSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.client.uniform.Insignia;

/** Regiment equipment attached to a single animated vanilla bone. */
@EventBusSubscriber(modid=LastBahmut.ID,value=Dist.CLIENT)
public final class FieldHarness {
    private FieldHarness() {}
    private static final Set<Direction> FACES=EnumSet.allOf(Direction.class);
    private static final int WOOL=0, PIPING=1, LEATHER=0xff432719, BAG=0xff754225, BRASS=0xffffc45a;

    // Keep even the ravager's large panels inside the atlas' plain 64x64 right half.
    // Deformation grows the box without growing the UV footprint of its six faces.
    private record Piece(ModelPart.Cube cube,int color) {}
    private static Piece box(int color,float x,float y,float z,float w,float h,float d) {
        float u=Math.min(w,14), v=Math.min(d,16);
        float dx=(w-u)*.5f, dz=(d-v)*.5f;
        return new Piece(new ModelPart.Cube(65,1,x+dx,y,z+dz,u,h,v,dx,0,dz,false,128,64,FACES),color);
    }

    @SubscribeEvent
    public static void attach(EntityRenderersEvent.AddLayers event) {
        if (event.getRenderer(EntityType.CREEPER) instanceof LivingEntityRenderer<?,?> r)
            equip(r,"body",1.94f,0,coat(false));
        if (event.getRenderer(EntityType.WITCH) instanceof LivingEntityRenderer<?,?> r)
            equip(r,"body",1.94f,0,coat(true));
        if (event.getRenderer(EntityType.SPIDER) instanceof LivingEntityRenderer<?,?> r)
            equip(r,"body1",-1.38f,0,new Piece[]{
                    box(WOOL,-5.24f,-4.24f,-4.8f,10.48f,5.63f,9.6f),
                    box(LEATHER,-5.43f,-4.43f,-1,10.86f,8.7f,2),
                    box(PIPING,-5.32f,.64f,-4.86f,10.64f,.85f,9.72f),
                    box(BAG,-4.35f,-6.52f,.8f,8.7f,2.4f,3.3f),
                    box(BRASS,-1.15f,-4.69f,-.89f,2.3f,.33f,1.78f)
            });
        if (event.getRenderer(EntityType.RAVAGER) instanceof LivingEntityRenderer<?,?> r)
            // The body is pitched by +90 degrees. Local Y runs aft, Z points up.
            equip(r,"body",0,1.81f,new Piece[]{
                    box(WOOL,-7.31f,-6,1.8f,14.62f,20,11.55f),
                    box(LEATHER,-7.64f,1.1f,-7.35f,15.28f,2.9f,21.04f),
                    box(PIPING,-7.48f,-6.1f,1.62f,14.96f,20.2f,1.13f),
                    box(BAG,-9.41f,5,4.76f,2.24f,7.86f,6.6f),
                    box(BAG,7.17f,5,4.76f,2.24f,7.86f,6.6f)
            });
    }

    private static Piece[] coat(boolean witch) {
        // The witch's outer robe has half a pixel of inflation. Keep the arms and potion free.
        float w=witch?4.68f:4.22f, d=witch?3.68f:2.22f, belt=witch?10:8.63f;
        return new Piece[]{
                box(WOOL,-w,-.13f,-d,2*w,witch?20.86f:11.87f,2*d),
                box(LEATHER,-w-.19f,belt,-d-.21f,2*w+.38f,1.86f,2*d+.42f),
                box(PIPING,-w-.09f,-.26f,-d-.12f,2*w+.18f,1.46f,2*d+.24f),
                box(BRASS,-1.16f,belt+.12f,-d-.46f,2.32f,1.62f,.34f),
                box(BAG,w-2.22f,belt+.46f,d+.08f,2.32f,2.55f,1.6f)
        };
    }

    private static <T extends LivingEntity,M extends EntityModel<T>> void equip(
            LivingEntityRenderer<T,M> renderer,String bone,float dy,float dz,Piece[] pieces) {
        if (!(renderer.getModel() instanceof HierarchicalModel<?> model)) return;
        ModelPart root=model.root();
        if (root.hasChild(bone)) renderer.addLayer(new Layer<>(renderer,root,root.getChild(bone),dy,dz,pieces));
    }

    private static final class Layer<T extends LivingEntity,M extends EntityModel<T>> extends RenderLayer<T,M> {
        private final ModelPart root,body;
        private final Piece[] pieces;
        private final float dy,dz;

        Layer(LivingEntityRenderer<T,M> renderer,ModelPart root,ModelPart body,float dy,float dz,Piece[] pieces) {
            super(renderer);
            this.root=root;
            this.body=body;
            this.pieces=pieces;
            this.dy=dy/16;
            this.dz=dz/16;
        }

        @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,T actor,
                                     float swing,float amount,float partial,float age,float yaw,float pitch) {
            var label=actor.getCustomName();
            if (label==null || !root.visible || !body.visible || actor.isInvisible()) return;
            var tag=Insignia.read(label.getStyle().getInsertion());
            if (tag==null) return;
            int wool,trim;
            switch (tag.rank()) {
                case GUARD -> { wool=0xff24456a; trim=0xff38a8dd; }
                case LINE -> { wool=0xff792c32; trim=0xffde4435; }
                case OFFICER -> { wool=0xff522c2b; trim=0xffda3a32; }
                case GENERAL -> { wool=0xff64252d; trim=BRASS; }
                default -> { return; }
            }
            // The same band follows the animated body even at distance. Keep all faces,
            // limbs and the witch's potion hand free of human head or arm attachments.
            if (tag.stripes()) trim=BRASS;
            int count=Minecraft.getInstance().getEntityRenderDispatcher().distanceToSqr(actor)<40*40?pieces.length:3;
            int overlay=LivingEntityRenderer.getOverlayCoords(actor,0);
            var out=buffers.getBuffer(UniformLayers.CLOTH);
            pose.pushPose();
            try {
                root.translateAndRotate(pose);
                body.translateAndRotate(pose);
                for (int i=0;i<count;i++) {
                    Piece piece=pieces[i];
                    int color=piece.color==WOOL?wool:piece.color==PIPING?trim:piece.color;
                    piece.cube.compile(pose.last(),out,light,overlay,color);
                }
                // Copy the same fitted collar once for officers, twice for generals.
                // The spider's band climbs its abdomen, the ravager's runs along local Z.
                for (int i=0;i<tag.commandBands();i++) {
                    pose.translate(0,dy,dz);
                    pieces[2].cube.compile(pose.last(),out,light,overlay,i==0?BRASS:0xffffefbb);
                }
            } finally { pose.popPose(); }
        }
    }
}

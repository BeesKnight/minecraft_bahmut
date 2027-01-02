package ru.lastbahmut.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.client.BuilderModel.Box;

/** Replaces just the Villager mesh. Entity interpolation, shadows and culling stay with the dispatcher. */
@EventBusSubscriber(modid=LastBahmut.ID,value=Dist.CLIENT)
public final class BuilderRenderer {
    static final ResourceLocation ATLAS=ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,
            "textures/entity/builders.png");
    private static final BuilderModel[] NEAR=new BuilderModel[6], FAR=new BuilderModel[6];
    static {
        for (int i=0;i<NEAR.length;i++) {
            NEAR[i]=new BuilderModel(i);
            FAR[i]=new BuilderModel(i,true);
        }
    }
    // This stack is only a client render input. The server never equips, drops or gives a cargo item.
    private static final ItemStack BUNDLE=new ItemStack(Items.BARREL);
    private static final ThreadLocal<Surfaces> SURFACES=ThreadLocal.withInitial(Surfaces::new);
    private BuilderRenderer() {}

    @SubscribeEvent
    public static void render(RenderLivingEvent.Pre<?,?> event) {
        if (!(event.getEntity() instanceof Villager villager) || villager.isInvisible()) return;
        Component label=villager.getCustomName();
        if (label==null) return;
        var assignment=BuilderRig.assignment(label.getStyle().getInsertion());
        if (assignment==null) return;
        event.setCanceled(true);
        int index=assignment.number();
        var client=Minecraft.getInstance();
        boolean near=client.getEntityRenderDispatcher().distanceToSqr(villager)<32*32;
        var tool=switch(assignment.phase()) {
            case carry,hold -> BUNDLE;
            case dig,build -> villager.getMainHandItem();
            default -> ItemStack.EMPTY;
        };
        float partial=event.getPartialTick();
        var rig=BuilderRig.sample(assignment,villager.level().getGameTime(),partial,
                tool.is(Items.IRON_SHOVEL) || assignment.phase()==BuilderRig.Phase.dig);
        var stack=event.getPoseStack();
        var buffers=event.getMultiBufferSource();
        int light=event.getPackedLight();
        stack.pushPose();
        try {
            float yaw=Mth.rotLerp(partial,villager.yRotO,villager.getYRot());
            stack.mulPose(Axis.YP.rotationDegrees(180-yaw));
            stack.scale(-.0625f,-.0625f,.0625f);
            var vertices=buffers.getBuffer(RenderType.entityCutout(ATLAS));
            int overlay=LivingEntityRenderer.getOverlayCoords(villager,0);
            SURFACES.get().draw((near?NEAR:FAR)[index],rig,stack.last(),vertices,light,overlay);
            if (!tool.isEmpty()) {
                stack.mulPose(rig.tool());
                client.getItemRenderer().renderStatic(villager,tool,ItemDisplayContext.NONE,false,
                        stack,buffers,villager.level(),light,OverlayTexture.NO_OVERLAY,villager.getId());
            }
        } finally { stack.popPose(); }
        if (near && villager.isCustomNameVisible() && !client.options.hideGui
                && (client.crosshairPickEntity==villager || FrontClient.detailed()))
            name(client,label,stack,buffers,light);
    }

    private static void name(Minecraft mc,Component text,PoseStack pose,MultiBufferSource buffers,int light) {
        pose.pushPose();
        try {
            pose.translate(0,2.38,0);
            pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
            pose.scale(.022f,-.022f,.022f);
            int background=(int)(mc.options.getBackgroundOpacity(.25f)*255)<<24;
            float half=mc.font.width(text)*.5f;
            Matrix4f m=pose.last().pose();
            // Separate the two depth planes so that the backdrop never clips the first glyphs.
            if (background!=0) {
                var out=buffers.getBuffer(RenderType.textBackground());
                out.addVertex(m,-half-2,10,-.5f).setColor(background).setLight(light);
                out.addVertex(m, half+2,10,-.5f).setColor(background).setLight(light);
                out.addVertex(m, half+2,-2,-.5f).setColor(background).setLight(light);
                out.addVertex(m,-half-2,-2,-.5f).setColor(background).setLight(light);
            }
            mc.font.drawInBatch(text,-half,0,0xfffff1c9,false,m,buffers,Font.DisplayMode.NORMAL,0,light);
        } finally { pose.popPose(); }
    }

    private static final class Surfaces implements BuilderModel.Draw {
        // Binary corner indices. Each quad starts at its upper left, with outward winding.
        private static final int[][] FACES={{0,2,3,1},{5,7,6,4},{4,6,2,0},{1,3,7,5},{4,0,1,5},{2,6,7,3}};
        private static final int[][] NORMALS={{0,0,-1},{0,0,1},{-1,0,0},{1,0,0},{0,-1,0},{0,1,0}};
        private static final int[] TINT={-1,0xffeeeeee,0xffeeeeee,0xffeeeeee,-1,0xffcdcdcd};
        private PoseStack.Pose root;
        private VertexConsumer out;
        private int light,overlay;
        private final Matrix4f frame=new Matrix4f();
        private final Matrix3f normals=new Matrix3f();
        private final Vector3f[] corner=new Vector3f[8];
        private final Vector3f[] facing=new Vector3f[6];

        Surfaces() {
            for (int i=0;i<8;i++) corner[i]=new Vector3f();
            for (int i=0;i<6;i++) facing[i]=new Vector3f();
        }

        // Reuse corner and normal buffers across every worker. Release the current
        // frame before rendering any held item, which can invoke other renderers.
        void draw(BuilderModel model,BuilderRig.Frame rig,PoseStack.Pose root,VertexConsumer out,int light,int overlay) {
            this.root=root;
            this.out=out;
            this.light=light;
            this.overlay=overlay;
            try {
                model.draw(rig,this);
            } finally {
                this.root=null;
                this.out=null;
            }
        }

        @Override public void part(Matrix4f transform,List<Box> boxes) {
            root.pose().mul(transform,frame);
            // Rig transforms are rigid, so only the rotation is needed for normals.
            normals.set(transform);
            root.normal().mul(normals,normals);
            for (int i=0;i<6;i++) {
                int[] n=NORMALS[i];
                normals.transform(n[0],n[1],n[2],facing[i]);
            }
            for (int index=0;index<boxes.size();index++) {
                var b=boxes.get(index);
                for (int i=0;i<8;i++) frame.transformPosition((i&1)==0 ? b.x0() : b.x1(),
                        (i&2)==0 ? b.y0() : b.y1(),(i&4)==0 ? b.z0() : b.z1(),corner[i]);
                for (int face=0;face<6;face++) {
                    int tile=b.tile(face);
                    float u=(tile%16)*16,v=(tile/16)*16;
                    var n=facing[face];
                    for (int j=0;j<4;j++) {
                        var p=corner[FACES[face][j]];
                        out.addVertex(p.x,p.y,p.z,TINT[face],(u+(j>=2?15.96f:.04f))/256,
                                (v+(j==1 || j==2?15.96f:.04f))/128,overlay,light,n.x,n.y,n.z);
                    }
                }
            }
        }
    }
}

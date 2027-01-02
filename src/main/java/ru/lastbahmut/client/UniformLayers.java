package ru.lastbahmut.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.IllagerModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterRenderBuffersEvent;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.client.uniform.Insignia;
import ru.lastbahmut.client.uniform.KitShape;
import ru.lastbahmut.client.uniform.KitShape.Posture;
import ru.lastbahmut.platform.MatchServer;

/** Dress only marked soldiers in the campaign and at the mill. Vanilla owns the pose, held items, armour and hurt animation. */
@EventBusSubscriber(modid=LastBahmut.ID,value=Dist.CLIENT)
public final class UniformLayers {
    private UniformLayers() {}

    @SubscribeEvent
    public static void attach(EntityRenderersEvent.AddLayers event) {
        for (var type : List.of(EntityType.VINDICATOR,EntityType.PILLAGER,EntityType.ZOMBIE,
                EntityType.HUSK,EntityType.SKELETON)) {
            if (event.getRenderer(type) instanceof LivingEntityRenderer<?,?> renderer) dress(renderer);
        }
    }

    /** Called once per AddLayers by the client integrator. Only the local kit is currently in Board. */
    public static void dressPlayers(EntityRenderersEvent.AddLayers event) {
        dressPlayers(event,id->{
            var me=Minecraft.getInstance().player;
            var board=FrontClient.board;
            if (me==null || !me.getUUID().equals(id) || board==null || !board.member()
                    || !"ACTIVE".equals(board.phase()) || !me.level().dimension().equals(MatchServer.FRONT)) return null;
            return board.kit();
        });
    }

    /** The multiplayer resolver returns a server-assigned kit id or null for non-participants. */
    public static void dressPlayers(EntityRenderersEvent.AddLayers event,Function<UUID,String> kits) {
        for (var skin:event.getSkins()) {
            if (event.getSkin(skin) instanceof PlayerRenderer player)
                player.addLayer(new PlayerLayer(player,kits));
        }
    }

    private static final class Equipment {
        final Trim hat=new Trim(),trim=new Trim(),chest=new Trim(),pack=new Trim();
        final Trim ridingHat=new Trim(),ridingTrim=new Trim();

        Equipment(KitShape shape) {
            for (var box:shape.bake()) {
                var part=switch (box.part()) {
                    case HAT -> hat;
                    case TRIM -> trim;
                    case CHEST -> chest;
                    case PACK -> pack;
                };
                part.box(box);
                if (box.part()==KitShape.Part.HAT) ridingHat.box(box.seated());
                if (box.part()==KitShape.Part.TRIM) ridingTrim.box(box.seated());
            }
        }
    }

    private static final class PlayerLayer extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
        private static final Equipment[] KITS=new Equipment[KitShape.values().length];
        static {
            for (var shape:KitShape.values()) KITS[shape.ordinal()]=new Equipment(shape);
        }
        private final Function<UUID,String> kits;

        PlayerLayer(PlayerRenderer renderer,Function<UUID,String> kits) {
            super(renderer);
            this.kits=kits;
        }

        @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer player,
                                     float swing,float amount,float partial,float age,float yaw,float pitch) {
            if (player.isInvisible() || player.isSpectator() || player.isSleeping()) return;
            var shape=KitShape.forKit(kits.apply(player.getUUID()));
            if (shape==null) return;
            var kit=KITS[shape.ordinal()];
            boolean near=Minecraft.getInstance().getEntityRenderDispatcher().distanceToSqr(player)<32*32;
            var model=getParentModel();
            var board=FrontClient.board;
            var field=board!=null && player==Minecraft.getInstance().player?board.field():null;
            var posture=Posture.of(player.isPassenger() || field!=null && field.transport().aboard(),
                    player.onClimbable(),player.isSwimming() || player.isFallFlying() || field!=null && field.casualty(),
                    field==null?null:field.care().carryCommand());
            int overlay=LivingEntityRenderer.getOverlayCoords(player,0);
            var out=buffers.getBuffer(CLOTH);
            if (model.head.visible && !player.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) {
                pose.pushPose();
                model.head.translateAndRotate(pose);
                boolean compact=posture==Posture.SEATED || posture==Posture.CLIMB;
                (compact?kit.ridingHat:kit.hat).draw(pose,out,light,overlay);
                if (near) (compact?kit.ridingTrim:kit.trim).draw(pose,out,light,overlay);
                pose.popPose();
            }
            if (!near || !posture.chest() || !model.body.visible
                    || player.getItemBySlot(EquipmentSlot.CHEST).isEmpty()) return;
            pose.pushPose();
            model.body.translateAndRotate(pose);
            kit.chest.draw(pose,out,light,overlay);
            if (posture.pack()) kit.pack.draw(pose,out,light,overlay);
            pose.popPose();
        }
    }

    private static <T extends LivingEntity,M extends EntityModel<T>> void dress(LivingEntityRenderer<T,M> renderer) {
        M model=renderer.getModel();
        if (model instanceof IllagerModel<?> || model instanceof HumanoidModel<?>)
            renderer.addLayer(new Layer<>(renderer));
    }

    private static final ResourceLocation ATLAS=ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,
            "textures/entity/regiment.png");
    // Otherwise every soldier flushes the shared buffer when the next mob switches textures.
    static final RenderType CLOTH=RenderType.entityCutout(ATLAS);

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void registerBuffers(RegisterRenderBuffersEvent event) {
        event.registerRenderBuffer(CLOTH);
        event.registerRenderBuffer(RenderType.entityCutout(BuilderRenderer.ATLAS));
        // A mixed column otherwise alternates the same opaque skin and helmet passes for each mob.
        // Leave the ordering of translucent passes, glint and held items to Minecraft.
        for (String skin : List.of("illager/vindicator","illager/pillager","zombie/zombie","skeleton/skeleton"))
            batch(event,RenderType.entityCutoutNoCull(ResourceLocation.withDefaultNamespace("textures/entity/"+skin+".png")));
        for (String helmet : List.of("iron","chainmail"))
            batch(event,RenderType.armorCutoutNoCull(ResourceLocation.withDefaultNamespace("textures/models/armor/"+helmet+"_layer_1.png")));
        batch(event,RenderType.entityCutout(ResourceLocation.withDefaultNamespace("textures/entity/projectiles/arrow.png")));
    }

    private static void batch(RegisterRenderBuffersEvent event, RenderType type) {
        var buffer=new ByteBufferBuilder(type.bufferSize());
        try {
            event.registerRenderBuffer(type,buffer);
        } catch (IllegalStateException alreadyRegistered) {
            // Another renderer can already own this vanilla batch. NeoForge rejects duplicate keys.
            buffer.close();
        }
    }

    private static final Set<Direction> FACES=EnumSet.allOf(Direction.class);
    private static final int GOLD=0xffffcc59, BRASS=0xffba7428, IVORY=0xffffefbb,
            LEATHER=0xff432719, BLACK=0xff15151d, EDGE=0xff393841;

    private record Piece(ModelPart.Cube cube,int color) {}

    /** Geometry is baked once in vanilla model pixels. Distant figures retain the large colour fields. */
    private static final class Trim {
        private final List<Piece> pieces=new ArrayList<>();

        void box(KitShape.Box box) {
            box(box.color(),box.x(),box.y(),box.z(),box.w(),box.h(),box.d());
        }

        void box(int color,float x,float y,float z,float w,float h,float d) {
            pieces.add(new Piece(new ModelPart.Cube(64,0,x,y,z,w,h,d,0,0,0,false,128,64,FACES),color));
        }

        void cloth(int u,int v,float x,float y,float z,int w,int h,int d,float dx,float dy,float dz) {
            pieces.add(new Piece(new ModelPart.Cube(u,v,x,y,z,w,h,d,dx,dy,dz,false,128,64,FACES),-1));
        }

        void draw(PoseStack pose,VertexConsumer out,int light,int overlay) {
            for (int i=0;i<pieces.size();i++) {
                var piece=pieces.get(i);
                piece.cube.compile(pose.last(),out,light,overlay,piece.color);
            }
        }
    }

    private static final class Uniform {
        final Trim cap=new Trim(),coat=new Trim(),sash=new Trim(),left=new Trim(),right=new Trim(),folded=new Trim();
        final Trim leg=new Trim();
        final boolean ceremonial;

        /** Two textured cubes and a visor at range. Inflation leaves the UV islands unchanged. */
        Uniform(boolean guard,boolean illager,boolean skeleton,int rank) {
            ceremonial=false;
            int u=guard?32:0;
            // Illagers have a wider outer robe. Undead instead wear an actual 10-pixel armour helmet.
            float crown=illager?-11.12f:-9.46f, margin=illager?.54f:1.13f;
            cap.cloth(u,20,-4,crown,-4,8,3,8,margin,.12f,margin);
            if (rank==2) cap.box(IVORY,-5.24f,crown-3.85f,-3.92f,1.9f,4.27f,1.9f);
            else if (rank==1) cap.box(GOLD,-4.12f-margin,crown+.3f,-4.12f-margin,8.24f+2*margin,.72f,8.24f+2*margin);
            else if (guard) cap.box(BLACK,-4.13f,crown+2.72f,-6.8f,8.26f,.48f,2.38f);
            else {
                // A tall field cap against the guard's broad peaked cap, also readable in fog.
                float half=4+margin;
                cap.box(EDGE,-half+.23f,crown-1.11f,-half+.23f,2*half-.46f,1.08f,2*half-.46f);
            }
            coat.cloth(u,0,-4,0,-2,8,12,4,illager?.68f:.14f,illager?.62f:.14f,illager?1.67f:.16f);
            if (rank>0) return;
            if (!illager && !skeleton) leg.cloth(u,48,-2,0,-2,4,12,4,.09f,.055f,.1f);
            for (int side : new int[]{-1,1}) {
                Trim arm=side<0?right:left;
                float center=skeleton?0:side;
                int width=skeleton?2:4;
                arm.cloth(u+(skeleton?16:0),32,center-width/2f,-2,-width/2f,width,11,width,.14f,.12f,.14f);
                if (illager || skeleton) arm.box(GOLD,center-width/2f-.19f,-2.36f,-width/2f-.19f,width+.38f,.46f,width+.38f);
                if (illager) {
                    // When arms are folded the shared bone carries both shoulders at +/-6.
                    folded.cloth(u,32,side*6-2,-3.5f,-2,4,11,4,.13f,-1.37f,.13f);
                    folded.box(GOLD,side*6-2.19f,-2.36f,-2.19f,4.38f,.46f,4.38f);
                }
            }
        }

        /** Close-range rank insignia. Only the small officer roster uses this mesh. */
        Uniform(int wool,int facing,int stripe,boolean general,boolean illager,boolean skeleton) {
            ceremonial=true;
            // Crown, welt, cockade, leather chin strap and a two-step black peak.
            cap.box(facing,-4.58f,-10.65f,-4.58f,9.16f,2.95f,9.16f);
            cap.box(wool,-5,-12.1f,-5.15f,10,1.9f,10);
            cap.box(general?GOLD:stripe,-5.06f,-12.36f,-5.21f,10.12f,.33f,10.12f);
            cap.box(BLACK,-4.42f,-8.18f,-6.14f,8.84f,.6f,1.7f);
            cap.box(BLACK,-3.62f,-8.12f,-6.94f,7.24f,.55f,.86f);
            cap.box(EDGE,-3.55f,-8.16f,-6.96f,7.1f,.13f,.24f);
            cap.box(GOLD,-4.43f,-8.74f,-4.78f,8.86f,.42f,.23f);
            cap.box(GOLD,-.93f,-10.58f,-5.32f,1.86f,1.72f,.8f);
            cap.box(facing,-.48f,-10.19f,-5.43f,.96f,.95f,.16f);
            cap.box(IVORY,-.2f,-9.96f,-5.55f,.4f,.42f,.14f);
            if (general) {
                cap.box(GOLD,-4.72f,-9.27f,-4.69f,9.44f,.38f,9.38f);
                cap.box(BRASS,-5.3f,-13.1f,-3.6f,1.2f,3,1.2f);
                cap.box(IVORY,-5.6f,-15.4f,-3.9f,1.8f,3,1.8f);
                cap.box(facing,-5.4f,-16.3f,-3.7f,1.4f,1.4f,1.4f);
            }

            // The illager's existing robe is 9 x 21 x 7. A humanoid instead keeps its chest plate visible.
            float front=illager?3.7f:3.08f;
            if (illager) {
                coat.box(wool,-4.62f,-.57f,-front,9.24f,21.2f,2*front);
                coat.box(facing,-4.66f,19.65f,-3.74f,9.32f,.62f,7.48f);
                coat.box(BLACK,-.24f,11.1f,3.7f,.48f,9.5f,.14f);
                coat.box(BLACK,-.18f,11.1f,-3.83f,.36f,9.5f,.14f);
            }
            if (!illager) {
                coat.cloth(0,0,-4,0,-2,8,12,4,.14f,.14f,.16f);
                if (!skeleton) leg.cloth(0,48,-2,0,-2,4,12,4,.09f,.055f,.1f);
            }
            coat.box(facing,-4.71f,-.47f,-front-.11f,9.42f,1.32f,2*front+.22f);
            coat.box(LEATHER,-4.81f,9.36f,-front-.24f,9.62f,1.79f,2*front+.48f);
            coat.box(GOLD,-1.16f,9.49f,-front-.42f,2.32f,1.53f,.3f);
            coat.box(BRASS,-.74f,9.76f,-front-.48f,1.48f,.97f,.1f);
            coat.box(LEATHER,2.57f,9.92f,front-.05f,2.4f,2.79f,1.4f);
            coat.box(BRASS,2.53f,10.8f,front+1.35f,2.48f,.38f,.19f);
            for (int side : new int[]{-1,1}) {
                for (int i=0;i<4;i++) coat.box(GOLD,side*1.72f-.34f,1.62f+i*2.03f,-front-.26f,.68f,.68f,.29f);
                float z=side<0?-front-.56f:front+.24f;
                sash.box(facing,-1,-5.63f,z,2,11.26f,.32f);
                sash.box(stripe,-.94f,-5.61f,z-.035f,.25f,11.22f,.39f);
                sash.box(stripe,.69f,-5.61f,z-.035f,.25f,11.22f,.39f);
            }
            if (general) {
                coat.box(IVORY,2.19f,1.52f,-front-.49f,1.59f,1.12f,.4f);
                coat.box(GOLD,2.41f,2.53f,-front-.59f,1.14f,1.14f,.5f);
            }
            for (int sign : new int[]{-1,1}) {
                Trim arm=sign<0?right:left;
                float center=sign;
                if (illager) {
                    arm.box(wool,center-2.1f,-2.14f,-2.1f,4.2f,9.27f,4.2f);
                    arm.box(facing,center-2.15f,6.35f,-2.15f,4.3f,1.7f,4.3f);
                    arm.box(GOLD,center-2.19f,6.28f,-2.19f,4.38f,.37f,4.38f);
                    folded.box(wool,sign*6-2.12f,-2.12f,-2.12f,4.24f,8.23f,4.24f);
                    folded.box(facing,sign*3.42f-.89f,1.89f,-2.23f,1.78f,4.32f,4.46f);
                    shoulder(folded,sign*6,-2.14f,general,facing);
                }
                if (skeleton) {
                    // A skeleton's arm pivots at its centre and is only two pixels wide.
                    arm.box(GOLD,-1.23f,-2.39f,-1.23f,2.46f,.59f,2.46f);
                    arm.box(facing,-1.18f,-1.87f,-1.18f,2.36f,.91f,2.36f);
                } else shoulder(arm,center,illager?-2.17f:-3.03f,general,facing);
            }
        }

        private static void shoulder(Trim trim,float x,float y,boolean general,int facing) {
            trim.box(GOLD,x-2.31f,y-.73f,-2.33f,4.62f,.9f,4.66f);
            trim.box(facing,x-2.34f,y-.15f,-2.39f,4.68f,.42f,4.78f);
            trim.box(GOLD,x-.44f,y-.99f,-.44f,.88f,.28f,.88f);
            if (general) for (int i=-1;i<=1;i++) trim.box(GOLD,x+i-.25f,y+.2f,-2.41f,.5f,1.12f,.39f);
        }
    }

    /** Extra detail only on a server-identified soldier at close range. The nose, eyes
     * and hands stay vanilla. Skin geometry is never applied to undead or beasts. */
    private static final class Details {
        private static final int[] HAIR={0xff38261d,0xff985137,0xff85766a,0xffbd8a4e,0xff332d2b,0xffcbb598};
        private static final int[] ROLLS={0xff958054,0xff59664d,0xff71756a,0xff805a43,0xff7c857d,0xff665040};
        private static final Details[] STYLES=new Details[Insignia.VARIANTS];
        static {
            for (int i=0;i<STYLES.length;i++) STYLES[i]=new Details(i);
        }
        final Trim face=new Trim(),pack=new Trim();

        Details(int variant) {
            for (int sign:new int[]{-1,1}) {
                float width=1.1f+.34f*(variant%3);
                face.box(HAIR[variant],sign*(1.12f+width*.5f)-width*.5f,-1.62f,-4.33f,width,.69f,.42f);
                if (variant%2==1)
                    face.box(HAIR[variant],sign*3.79f-.43f,-3.14f,-4.12f,.86f,2.63f,1.42f);
            }
            // Rolled blanket on the back of the tunic, well above the waist and saddle.
            pack.box(ROLLS[variant],-3.77f,2,3.54f,7.54f,2.46f,2.05f);
            for (float x:new float[]{-2.66f,1.94f})
                pack.box(LEATHER,x,1.92f,3.59f,.72f,2.62f,2.09f);
        }
    }

    private static Trim stripes(boolean illager) {
        var trim=new Trim();
        float half=illager?4.65f:5.24f, crown=illager?-11.12f:-9.46f;
        trim.box(GOLD,-half,crown+.3f,-half,2*half,.43f,2*half);
        trim.box(IVORY,-half,crown+1.01f,-half,2*half,.43f,2*half);
        trim.box(GOLD,-.63f,crown-1.82f,-half-.15f,1.26f,2.02f,.76f);
        return trim;
    }

    private static final class Layer<T extends LivingEntity,M extends EntityModel<T>> extends RenderLayer<T,M> {
        private static final Trim STRIPES=stripes(true), STRIPES_ARMOUR=stripes(false);
        private static final Uniform GUARD=new Uniform(true,true,false,0);
        private static final Uniform GUARD_HUSK=new Uniform(true,false,false,0);
        private static final Uniform LINE=new Uniform(false,true,false,0);
        private static final Uniform ZOMBIE=new Uniform(false,false,false,0);
        private static final Uniform SKELETON=new Uniform(false,false,true,0);
        private static final Uniform FAR_OFFICER=new Uniform(false,true,false,1);
        private static final Uniform FAR_GENERAL=new Uniform(false,true,false,2);
        private static final Uniform FAR_OFFICER_ARMOUR=new Uniform(false,false,false,1);
        private static final Uniform FAR_GENERAL_ARMOUR=new Uniform(false,false,false,2);
        private static final Uniform OFFICER=new Uniform(0xff4a3435,0xffd93836,IVORY,false,true,false);
        private static final Uniform GENERAL=new Uniform(0xff302a35,0xffd93836,GOLD,true,true,false);
        private static final Uniform OFFICER_ARMOUR=new Uniform(0xff4a3435,0xffd93836,IVORY,false,false,false);
        private static final Uniform GENERAL_ARMOUR=new Uniform(0xff302a35,0xffd93836,GOLD,true,false,false);

        private static final Uniform OFFICER_SKELETON=new Uniform(0xff4a3435,0xffd93836,IVORY,false,false,true);
        private static final Uniform GENERAL_SKELETON=new Uniform(0xff302a35,0xffd93836,GOLD,true,false,true);

        Layer(LivingEntityRenderer<T,M> renderer) { super(renderer); }

        @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,T soldier,
                                     float swing,float amount,float partial,float age,float yaw,float pitch) {
            var label=soldier.getCustomName();
            if (label==null || soldier.isInvisible()) return;
            var badge=Insignia.read(label.getStyle().getInsertion());
            if (badge==null || soldier.isBaby()) return;
            boolean illager=getParentModel() instanceof IllagerModel<?>;
            boolean near=Minecraft.getInstance().getEntityRenderDispatcher().distanceToSqr(soldier)<32*32;
            boolean skeleton=soldier.getType()==EntityType.SKELETON;
            Uniform kit=switch(badge.rank()) {
                case GUARD -> illager?GUARD:GUARD_HUSK;
                case LINE -> illager?LINE:skeleton?SKELETON:ZOMBIE;
                case OFFICER -> near ? (illager?OFFICER:skeleton?OFFICER_SKELETON:OFFICER_ARMOUR)
                        : (illager?FAR_OFFICER:FAR_OFFICER_ARMOUR);
                case GENERAL -> near ? (illager?GENERAL:skeleton?GENERAL_SKELETON:GENERAL_ARMOUR)
                        : (illager?FAR_GENERAL:FAR_GENERAL_ARMOUR);
            };
            var out=buffers.getBuffer(CLOTH);
            int overlay=LivingEntityRenderer.getOverlayCoords(soldier,0);
            pose.pushPose();
            try {
                ModelPart head,body,armL,armR;
                boolean folded=false;
                if (getParentModel() instanceof IllagerModel<?> model) {
                    var root=model.root();
                    if (!root.hasChild("body") || !root.hasChild("arms")
                            || !root.hasChild("left_arm") || !root.hasChild("right_arm")) return;
                    root.translateAndRotate(pose);
                    head=model.getHead();
                    body=root.getChild("body");
                    armL=root.getChild("left_arm");
                    armR=root.getChild("right_arm");
                    if (near) {
                        var crossed=root.getChild("arms");
                        folded=crossed.visible;
                        if (folded) part(crossed,pose,kit.folded,out,light,overlay,0);
                    }
                } else if (getParentModel() instanceof HumanoidModel<?> model) {
                    head=model.head;
                    body=model.body;
                    armL=model.leftArm;
                    armR=model.rightArm;
                    if (near && !kit.leg.pieces.isEmpty() && !skeleton) {
                        part(model.leftLeg,pose,kit.leg,out,light,overlay,0);
                        part(model.rightLeg,pose,kit.leg,out,light,overlay,0);
                    }
                } else return;
                part(head,pose,kit.cap,out,light,overlay,kit.ceremonial && !illager?1.55f:0);
                if (badge.stripes())
                    part(head,pose,illager?STRIPES:STRIPES_ARMOUR,out,light,overlay,0);
                Details detail=near && illager && badge.variant()>=0?Details.STYLES[badge.variant()]:null;
                if (detail!=null) part(head,pose,detail.face,out,light,overlay,0);
                if (near && !folded) {
                    part(armL,pose,kit.left,out,light,overlay,0);
                    part(armR,pose,kit.right,out,light,overlay,0);
                }
                if (body.visible) {
                    body.translateAndRotate(pose);
                    kit.coat.draw(pose,out,light,overlay);
                    if (detail!=null && !kit.ceremonial && !soldier.isPassenger() && !soldier.onClimbable())
                        detail.pack.draw(pose,out,light,overlay);
                    if (!kit.ceremonial) return;
                    pose.translate(0,4.95/16,0);
                    pose.mulPose(Axis.ZP.rotationDegrees(34));
                    kit.sash.draw(pose,out,light,overlay);
                }
            } finally { pose.popPose(); }
        }

        private static void part(ModelPart bone,PoseStack pose,Trim trim,VertexConsumer out,
                                 int light,int overlay,float dy) {
            if (!bone.visible) return;
            pose.pushPose();
            bone.translateAndRotate(pose);
            if (dy!=0) {
                // A humanoid helmet extends one pixel past the skull on each side.
                pose.translate(0,dy/16,0);
                pose.scale(1.12f,1,1.12f);
            }
            trim.draw(pose,out,light,overlay);
            pose.popPose();
        }
    }
}

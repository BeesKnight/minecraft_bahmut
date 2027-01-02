package ru.lastbahmut.platform;

import net.minecraft.core.Rotations;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import ru.lastbahmut.arrival.scene.Convoy;

/** The same colours, implements and posture follow a reserved person from bench to yard. */
final class CarriageCrew {
    private static final Rotations STRAIGHT=new Rotations(0,0,0);

    private CarriageCrew() {}

    static void identify(ArmorStand actor,Convoy.Crew member) {
        var data=actor.getPersistentData();
        if(data.contains("lbArrivalCrew") && data.getLong("lbArrivalCrew")==member.id()
                && member.role().name().equals(data.getString("lbArrivalRole")))return;
        // A prop must not be added to the active army's lbUnit registry.
        data.putLong("lbArrivalCrew",member.id());
        data.putString("lbArrivalRole",member.role().name());
        dress(actor,member.role(),member.id());
    }

    static void dress(ArmorStand actor,Convoy.Role role,long id) {
        actor.setShowArms(true);
        actor.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.PLAYER_HEAD));
        int coat=switch(role) {
            case BUILDER -> 0x846541;
            case SOLDIER -> 0x24456A;
            case MEDIC -> 0xE2DDC9;
            case WOUNDED -> 0x777868;
            case DRIVER -> 0x503B2A;
        };
        // Slight differences in the cloth stay stable when the same person is restored.
        int fade=Math.floorMod(Long.hashCode(id),3)*0x050505;
        actor.setItemSlot(EquipmentSlot.CHEST,dyed(Items.LEATHER_CHESTPLATE,coat+fade));
        actor.setItemSlot(EquipmentSlot.LEGS,dyed(Items.LEATHER_LEGGINGS,switch(role) {
            case BUILDER -> 0x514839;
            case MEDIC -> 0x784038;
            case DRIVER -> 0x392F25;
            default -> 0x29323C;
        }));
        actor.setItemSlot(EquipmentSlot.FEET,dyed(Items.LEATHER_BOOTS,0x2F241D));
        Item prop=switch(role) {
            case BUILDER -> (id&1)==0?Items.IRON_SHOVEL:Items.IRON_AXE;
            case SOLDIER -> Items.CROSSBOW;
            case MEDIC -> Items.HONEY_BOTTLE;
            case DRIVER -> Items.LEAD;
            case WOUNDED -> Items.AIR;
        };
        actor.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(prop));
        actor.setItemSlot(EquipmentSlot.OFFHAND,role==Convoy.Role.MEDIC?new ItemStack(Items.PAPER):ItemStack.EMPTY);
    }

    private static ItemStack dyed(Item item,int colour) {
        var stack=new ItemStack(item);
        stack.set(DataComponents.DYED_COLOR,new DyedItemColor(colour,false));
        return stack;
    }

    static void stand(ArmorStand actor) {
        actor.setHeadPose(STRAIGHT);
        actor.setBodyPose(STRAIGHT);
        actor.setLeftLegPose(STRAIGHT);
        actor.setRightLegPose(STRAIGHT);
        actor.setLeftArmPose(new Rotations(-8,0,-4));
        actor.setRightArmPose(new Rotations(actor.getMainHandItem().is(Items.CROSSBOW)?-44:-18,-8,4));
    }

    static void sit(ArmorStand actor,int slot,long tick,CarriageMotion motion) {
        boolean driver=slot<0;
        float retreat=motion.pull(),duck=motion.flinch();
        long offset=actor.getPersistentData().getLong("lbArrivalCrew")&31;
        double scan=(tick+slot*19+offset*7)*.035;
        float glance=(float)Math.sin(scan);
        if(driver) {
            actor.setHeadPose(new Rotations(2+8*duck,glance*6+motion.turn(),0));
            actor.setBodyPose(new Rotations(6-15*retreat,0,-motion.turn()*.4f));
            actor.setRightArmPose(new Rotations(motion.driverArm(),-16-motion.turn(),0));
            actor.setLeftArmPose(new Rotations(motion.driverArm()-2,16-motion.turn(),0));
        } else {
            // Medics check the dressing, guards keep watch. The hit interrupts both.
            boolean medic=actor.getMainHandItem().is(Items.HONEY_BOTTLE);
            boolean guard=actor.getMainHandItem().is(Items.CROSSBOW);
            int side=slot%2==0?1:-1;
            float look=guard?26:medic?9:17;
            float dip=medic?14+7*glance:guard?2:6;
            actor.setHeadPose(new Rotations(dip+17*duck,glance*look-side*11*retreat,side*4*duck));
            actor.setBodyPose(new Rotations(2+14*duck,0,side*(motion.stride()+duck*3)));
            actor.setRightArmPose(new Rotations((guard?-52:medic?-58:-32)-10*duck,-22,4));
            actor.setLeftArmPose(new Rotations((guard?-48:medic?-55:-31)-15*duck,18,-4));
        }
    }
}

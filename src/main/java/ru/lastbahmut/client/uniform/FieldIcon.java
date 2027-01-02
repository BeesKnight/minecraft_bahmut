package ru.lastbahmut.client.uniform;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.logistics.Transport;

/** Original 12px insignia on the shared field sheet. Indices match Regiment.signs. */
public enum FieldIcon {
    SOLDIER, SQUAD, SERGEANT, WOUNDED, MEDIC, STRETCHER, ENGINEER, COMMANDER,
    WAGON, AMBULANCE, CART, HORSE, CARGO, ROAD, BRIDGE, BLOCKED,
    DANGER, TARGET, FLAG, RADIO, ORDER, UP, DOWN, CLOCK,
    WOOD, STONE, IRON, FOOD, AMMO, BANDAGE, BUILD, CLEAR,
    PORTER, HEAVY_WAGON, SLED, TRAIN, WRECK, GUN, LADDER, GATE;

    public static final int SIZE=12;
    static final int COLUMNS=8, ROWS=5;
    static final String PATH="textures/gui/field/signs.png";
    private static final class Texture {
        static final ResourceLocation SHEET=ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,PATH);
    }

    /** A null choice is automatic dispatch, so show the cargo rather than promising a vehicle. */
    public static FieldIcon transport(Transport type) {
        if (type==null) return CARGO;
        return switch (type) {
            case PORTER -> PORTER;
            case PACK_ANIMAL -> HORSE;
            case HANDCART -> CART;
            case WAGON -> WAGON;
            case HEAVY_WAGON -> HEAVY_WAGON;
            case SLED -> SLED;
            case TRAIN -> TRAIN;
        };
    }

    public void draw(GuiGraphics graphics,int x,int y) {
        // drawManaged batches panel fills, but blit writes immediately. Keep the ink above the panel.
        graphics.flush();
        graphics.blit(Texture.SHEET,x,y,ordinal()%COLUMNS*SIZE,ordinal()/COLUMNS*SIZE,SIZE,SIZE,COLUMNS*SIZE,ROWS*SIZE);
    }
}

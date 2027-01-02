package ru.lastbahmut.client.uniform;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import ru.lastbahmut.LastBahmut;

/** Original 12px insignia on the shared field sheet. Indices match Regiment.signs. */
public enum FieldIcon {
    SOLDIER, SQUAD, SERGEANT, WOUNDED, MEDIC, STRETCHER, ENGINEER, COMMANDER,
    WAGON, AMBULANCE, CART, HORSE, CARGO, ROAD, BRIDGE, BLOCKED,
    DANGER, TARGET, FLAG, RADIO, ORDER, UP, DOWN, CLOCK,
    WOOD, STONE, IRON, FOOD, AMMO, BANDAGE, BUILD, CLEAR;

    public static final int SIZE=12;
    static final int COLUMNS=8, ROWS=4;
    static final String PATH="textures/gui/field/signs.png";
    private static final class Texture {
        static final ResourceLocation SHEET=ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,PATH);
    }

    public void draw(GuiGraphics graphics,int x,int y) {
        // drawManaged batches panel fills, but blit writes immediately. Keep the ink above the panel.
        graphics.flush();
        graphics.blit(Texture.SHEET,x,y,ordinal()%COLUMNS*SIZE,ordinal()/COLUMNS*SIZE,SIZE,SIZE,COLUMNS*SIZE,ROWS*SIZE);
    }
}

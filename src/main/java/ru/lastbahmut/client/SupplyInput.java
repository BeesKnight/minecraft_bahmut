package ru.lastbahmut.client;

import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import org.lwjgl.glfw.GLFW;

/** Screen-local controls take precedence over a user binding to the same physical key. */
final class SupplyInput {
    private SupplyInput() {}

    static boolean active(Screen owner) {
        var mc=Minecraft.getInstance();
        return mc.screen==owner && mc.getOverlay()==null && mc.isWindowActive();
    }

    static DeskFocus.Key local(int code) {
        return switch(code) {
            case GLFW.GLFW_KEY_TAB -> DeskFocus.Key.TAB;
            case GLFW.GLFW_KEY_ENTER -> DeskFocus.Key.ENTER;
            case GLFW.GLFW_KEY_KP_ENTER -> DeskFocus.Key.KP_ENTER;
            case GLFW.GLFW_KEY_SPACE -> DeskFocus.Key.SPACE;
            default -> DeskFocus.Key.OTHER;
        };
    }

    static boolean key(Screen owner,DeskFocus focus,int key,int scan,int mods,IntConsumer scroll) {
        if(focus.key(local(key),(mods&GLFW.GLFW_MOD_SHIFT)!=0,active(owner),scroll))return true;
        if(key==GLFW.GLFW_KEY_ESCAPE)return false;
        if(FrontClient.OPEN.matches(key,scan)) {
            if(!FieldBindings.blocked(FrontClient.OPEN))owner.onClose();
            return true;
        }
        if(FrontClient.MAP.matches(key,scan)) {
            if(!FieldBindings.blocked(FrontClient.MAP))FrontClient.toggle();
            return true;
        }
        return false;
    }

    static void outline(GuiGraphics g,DeskFocus focus) {
        var t=focus.current();
        if(t==null)return;
        Ink.frame(g,t.x()-1,t.y()-1,t.w()+2,t.h()+2,0xff121716);
        Ink.frame(g,t.x(),t.y(),t.w(),t.h(),0xffffe799);
        Ink.frame(g,t.x()+1,t.y()+1,t.w()-2,t.h()-2,0xffb3782e);
    }
}

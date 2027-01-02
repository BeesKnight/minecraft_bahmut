package ru.lastbahmut.client.planning;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Common navigation for the supply, evacuation and workshop ledgers. */
public abstract class LedgerScreen extends Screen {
    protected final PlanInput input=new PlanInput();

    protected LedgerScreen(Component title) { super(title); }
    protected abstract long version();
    protected abstract boolean current();
    protected void page(int direction) {}
    protected void focusRing(GuiGraphics g) { input.outline(g::renderOutline); }

    protected boolean click(double x,double y,int button) {
        return button==0 && current() && input.click(x,y,version());
    }
    private static boolean activate(int key) {
        return key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER || key==GLFW.GLFW_KEY_SPACE;
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(key==GLFW.GLFW_KEY_TAB || key==GLFW.GLFW_KEY_LEFT || key==GLFW.GLFW_KEY_RIGHT
                || key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_DOWN) {
            input.step(key==GLFW.GLFW_KEY_LEFT || key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_TAB && hasShiftDown());
            return true;
        }
        if(key==GLFW.GLFW_KEY_PAGE_UP || key==GLFW.GLFW_KEY_PAGE_DOWN) {
            input.reset();
            page(key==GLFW.GLFW_KEY_PAGE_UP?-1:1);
            return true;
        }
        if(activate(key))return current() && input.enter(version());
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean keyReleased(int key,int scan,int mods) {
        if(activate(key))input.release();
        return super.keyReleased(key,scan,mods);
    }
}

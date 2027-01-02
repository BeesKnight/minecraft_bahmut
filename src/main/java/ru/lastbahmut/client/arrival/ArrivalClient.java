package ru.lastbahmut.client.arrival;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.ViewportEvent;
import ru.lastbahmut.arrival.ArrivalFrame;
import ru.lastbahmut.client.FrontClient;
import ru.lastbahmut.arrival.ArrivalView;
import ru.lastbahmut.arrival.contract.Contract;

import java.util.UUID;
import java.util.function.Consumer;

/** 06 supplies main-thread packet handlers, render/camera events and the existing audio loop. */
public final class ArrivalClient {
    private static final SceneMotion motion = new SceneMotion();
    private static boolean steady;
    private static long promptAfter;

    private ArrivalClient() {}

    static Component tr(String id, Object... args) {
        return Component.translatable("lastbahmut.02." + id, args);
    }

    public static boolean inScene() { return motion.active(); }
    public static boolean aboard() { return motion.moving(); }
    public static boolean reducedMotion() { return steady; }
    public static void reducedMotion(boolean enabled) { steady = enabled; }

    public static void open(ArrivalView view, Consumer<Contract.Request> sender) {
        if (!inScene() && !view.contract().departed() && view.contract().member(view.self()).isPresent())
            Minecraft.getInstance().setScreen(new StationScreen(view, sender));
    }

    /** A periodic push never opens a document that the player closed. */
    public static void update(ArrivalView view) {
        if (Minecraft.getInstance().screen instanceof StationScreen document) document.refresh(view);
    }

    public static void reset() {
        motion.reset();
        promptAfter = 0;
        close();
    }

    public static void close() {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof StationScreen || mc.screen instanceof Recovery) mc.setScreen(null);
    }

    public static void scene(ArrivalFrame frame, Consumer<Contract.Request> sender) {
        var mc = Minecraft.getInstance();
        if (motion.frame() == null || motion.frame().departure() != frame.departure()) promptAfter = 0;
        long now = Util.getMillis();
        if (!motion.accept(frame, now) && !frame.equals(motion.frame())) return;
        if (inScene() && mc.screen instanceof StationScreen) mc.setScreen(null);
        if (!inScene() || !frame.stalled() || !frame.canRecover()) {
            if (mc.screen instanceof Recovery) mc.setScreen(null);
            promptAfter = 0;
        } else if (mc.screen == null && now >= promptAfter) {
            mc.setScreen(new Recovery(sender));
        }
    }

    public static void camera(ViewportEvent.ComputeCameraAngles event) {
        var mc = Minecraft.getInstance();
        if (inScene() && mc.options.getCameraType().isFirstPerson() && mc.options.bobView().get())
            event.setRoll(event.getRoll() + motion.roll(Util.getMillis(), steady) * FrontClient.cameraMotion());
    }

    /** The radio caption occupies its own row in FrontSoundPlayer. Never replay it here. */
    public static void render(GuiGraphics g, float partialTick) {
        var mc = Minecraft.getInstance();
        if (!inScene() || mc.options.hideGui || mc.screen != null) return;
        double tick = motion.tick(Util.getMillis());
        int w = g.guiWidth(), h = g.guiHeight();
        if (motion.frame().stalled()) {
            g.drawCenteredString(mc.font, tr(motion.frame().canRecover() ? "scene.blocked" : "scene.wait"),
                    w / 2, 24, 0xfffee4b2);
            return;
        }
        int fade = (int)(255 * SceneMotion.curtain(tick));
        if (fade > 0) g.fill(0, 0, w, h, (fade << 24) | 0x0b1215);
        if (!motion.frame().winter()) return;

        int alpha = (int)(255 * SceneMotion.title(tick));
        if (alpha < 8) return;
        int x = Math.max(12, w / 15), y = h / 5;
        int gold = (alpha << 24) | 0xeec786;
        g.fill(x, y + 3, x + 23, y + 4, gold);
        g.drawString(mc.font, tr("scene.front"), x + 29, y, gold);
        g.drawString(mc.font, tr("scene.approach"), x, y + 14, (alpha << 24) | 0xfff6df);
    }

    private static final class Recovery extends Screen {
        private final Consumer<Contract.Request> sender;
        private int retry;
        private Button button;
        private Contract.Request pending;

        Recovery(Consumer<Contract.Request> sender) {
            super(tr("scene.blocked"));
            this.sender = sender;
        }

        @Override public boolean isPauseScreen() { return false; }
        @Override public void onClose() {
            // Esc leaves the road in view and keeps chat and the pause screen accessible.
            promptAfter = Util.getMillis() + 15_000;
            super.onClose();
        }

        @Override public void tick() {
            if (retry > 0) retry--;
            button.active = retry == 0;
        }

        @Override protected void init() {
            button = addRenderableWidget(Button.builder(tr("scene.resume"), confirm -> {
                ArrivalFrame frame = motion.frame();
                if (retry > 0 || !inScene() || !frame.canRecover() || !frame.stalled()) return;
                retry = 40;
                confirm.active = false;
                if (pending == null || pending.version() != frame.version() || pending.operation() != frame.departure())
                    pending = new Contract.Request(UUID.randomUUID(), frame.departure(), frame.version(),
                            Contract.Action.RECOVER, "", null);
                sender.accept(pending);
            }).bounds(width / 2 - 90, height / 2 + 8, 180, 20).build());
        }

        @Override public void render(GuiGraphics g, int x, int y, float partial) {
            super.render(g, x, y, partial);
            g.drawCenteredString(font, title, width / 2, height / 2 - 16, 0xfffee4b2);
        }
    }
}

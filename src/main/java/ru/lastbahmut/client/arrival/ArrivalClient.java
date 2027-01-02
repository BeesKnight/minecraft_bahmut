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

    static boolean canSway() {
        return FrontClient.cameraMotion() > 0 && Minecraft.getInstance().options.bobView().get();
    }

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
        var old = motion.frame();
        long now = Util.getMillis();
        if (!motion.accept(frame, now) && !frame.equals(motion.frame())) return;
        if (old == null || old.departure() != frame.departure() || old.version() != frame.version()) {
            promptAfter = 0;
            if (mc.screen instanceof Recovery) mc.setScreen(null);
        }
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
        if (inScene() && mc.options.getCameraType().isFirstPerson() && canSway())
            event.setRoll(event.getRoll() + motion.roll(Util.getMillis(), steady) * FrontClient.cameraMotion());
    }

    private static void caption(GuiGraphics g, Component message, int y) {
        var font = Minecraft.getInstance().font;
        int center = g.guiWidth() / 2;
        for (var line : font.split(message, Math.max(1, g.guiWidth() - 32))) {
            int left = center - font.width(line) / 2;
            g.fill(left-5, y-3, 2*center-left+5, y+font.lineHeight+2, 0xc018211e);
            g.drawString(font, line, left, y, 0xfffee4b2);
            y += font.lineHeight+5;
        }
    }

    /** The radio caption occupies its own row in FrontSoundPlayer. Never replay it here. */
    public static void render(GuiGraphics g, float partialTick) {
        var mc = Minecraft.getInstance();
        if (!inScene() || mc.options.hideGui || mc.screen != null) return;
        double tick = motion.tick(Util.getMillis());
        int w = g.guiWidth(), h = g.guiHeight();
        if (motion.frame().stalled()) {
            caption(g, tr(motion.frame().canRecover() ? "scene.blocked" : "scene.wait"), 24);
            return;
        }
        int fade = (int)(255 * SceneMotion.curtain(tick));
        if (fade > 0) g.fill(0, 0, w, h, (fade << 24) | 0x0b1215);
        if (!motion.frame().winter()) return;

        int alpha = (int)(255 * SceneMotion.title(tick));
        if (alpha < 8) return;
        int x = Math.max(12, w / 15), y = h / 5;
        var header = tr("scene.front");
        var approach = tr("scene.approach");
        int lineWidth = Math.max(29 + mc.font.width(header), mc.font.width(approach));
        float size = Math.min(1.3f, Math.min((w - 2f*x) / lineWidth, h / 260f));
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(size, size, 1);
        // The text remains legible over snow without letterboxing the forest or covering the gates.
        g.fill(-8, -6, lineWidth+8, 29, ((alpha*3/5) << 24) | 0x112023);
        int gold = (alpha << 24) | 0xeec786;
        g.fill(0, 3, 23, 4, gold);
        g.drawString(mc.font, header, 29, 0, gold);
        g.drawString(mc.font, approach, 0, 14, (alpha << 24) | 0xfff6df);
        g.pose().popPose();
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
            button.active = retry == 0;
        }

        @Override public void render(GuiGraphics g, int x, int y, float partial) {
            super.render(g, x, y, partial);
            caption(g, retry > 0 ? tr("scene.wait") : title, height / 2 - 30);
        }
    }
}

package ru.lastbahmut.client.arrival;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.toasts.RecipeToast;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.TutorialToast;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.arrival.ArrivalView;
import ru.lastbahmut.arrival.ArrivalView.Page;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.contract.Contract.*;
import ru.lastbahmut.client.arrival.StationDraft.Field;

import java.util.Locale;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static ru.lastbahmut.client.arrival.ArrivalClient.tr;
import static ru.lastbahmut.client.arrival.StationArt.*;

/** A physical register, orders sheet, enlistment form or kit card opened at the clicked prop. */
final class StationScreen extends Screen {
    private final StationDraft book;
    private final Consumer<Request> sender;
    private final boolean board;
    private ClientLevel station;
    private DocumentLayout layout;
    private int reserved;

    StationScreen(ArrivalView initial, Consumer<Request> sender) {
        super(tr("paper." + initial.page().name().toLowerCase(Locale.ROOT)));
        book = new StationDraft(initial, Util.getMillis());
        this.sender = sender;
        board = initial.page() == Page.BOARD;
    }

    private static Component p(String id, Object... args) { return tr("paper." + id, args); }
    private static Component kit(String id) { return Board.KITS.contains(id) ? tr("kit." + id) : p("unassigned"); }
    private Component name(UUID id) {
        return book.view().member(id).map(m -> (Component)Component.literal(m.name())).orElseGet(() -> p("none"));
    }

    void refresh(ArrivalView sheet) {
        if (!book.refresh(sheet, Util.getMillis())) onClose();
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void renderBackground(GuiGraphics g, int mx, int my, float partial) {}

    private void send(Action action) {
        if (!minecraft.isWindowActive()) return;
        Request request = book.submit(action, Util.getMillis());
        if (request != null) sender.accept(request);
    }

    private Component label(String key) {
        return p(book.retry(Util.getMillis()) ? "retry" : key);
    }

    @Override public void tick() {
        if (minecraft.level != station || minecraft.player == null || !minecraft.player.isAlive()) onClose();
    }

    private int notifications() {
        var toasts = minecraft.getToasts();
        var tutorial = toasts.getToast(TutorialToast.class, Toast.NO_TOKEN);
        var recipe = toasts.getToast(RecipeToast.class, Toast.NO_TOKEN);
        return (tutorial == null ? 0 : tutorial.height()) + (recipe == null ? 0 : recipe.height());
    }

    private void arrange() {
        // A disappearing toast must not shift a signature button under the pointer.
        reserved = Math.max(reserved, notifications());
        layout = DocumentLayout.fit(width, height, reserved);
        for (var child : children()) if (child instanceof Entry entry) entry.place();
    }

    @Override protected void init() {
        station = minecraft.level;
        arrange();
        switch (book.sheet.page()) {
            case CONTRACT -> {
                button(193, 201, 158, 21, () -> label(book.self().signed() ? "revoke" : "sign"),
                        () -> book.pending == null && (book.canSign() || book.self().signed()) || book.retry(Util.getMillis()),
                        () -> send(book.self().signed() ? Action.REVOKE : Action.SIGN));
                if (!book.sheet.late()) {
                    button(21, 201, 158, 21, () -> p(ArrivalClient.reducedMotion() || !ArrivalClient.canSway() ? "steady" : "sway"),
                            ArrivalClient::canSway, () -> ArrivalClient.reducedMotion(!ArrivalClient.reducedMotion()));
                }
                if (book.sheet.late()) {
                    addRenderableWidget(new Entry(21, 117, 330, 21, this::route, () -> book.pending == null &&
                            book.sheet.options().stream().anyMatch(o -> o.available() > 0), book::chooseRoute,
                            null, () -> book.chooseRoute(-1)));
                }
            }
            case BOARD -> button(193, 201, 158, 21, () -> label("cancel"),
                    () -> book.lead() && book.view().remaining() > 0 && book.pending == null || book.retry(Util.getMillis()),
                    () -> send(Action.CANCEL));
            case DESK -> {
                for (var field : Field.values()) {
                    int left = 20 + field.ordinal() % 2 * 170, top = 41 + field.ordinal() / 2 * 27;
                    addRenderableWidget(new Entry(left, top, 162, 25, () -> value(field),
                            () -> book.editable(field), () -> book.cycle(field), field, () -> book.cycle(field, -1)));
                }
                button(193, 201, 158, 21, () -> label("apply"),
                        () -> book.lead() && book.pending == null || book.retry(Util.getMillis()), () -> send(Action.CONFIGURE));
                button(21, 201, 158, 21, () -> p("cancel"),
                        () -> book.lead() && book.view().remaining() > 0 && book.pending == null, () -> send(Action.CANCEL));
            }
            case KIT -> button(193, 201, 158, 21, () -> p("close"), () -> true, this::onClose);
        }
        if (book.sheet.page() != Page.KIT)
            button(282, 12, 72, 17, () -> p("close"), () -> true, this::onClose);
    }

    private void button(int left, int top, int w, int h, Supplier<Component> text, BooleanSupplier enabled, Runnable press) {
        addRenderableWidget(new Entry(left, top, w, h, text, enabled, press, null, null));
    }

    /** Vanilla tab order, narration, keyboard activation and hit tests, even at noninteger GUI scales. */
    private final class Entry extends AbstractButton {
        final Supplier<Component> text;
        final BooleanSupplier enabled;
        final Runnable press, previous;
        final Field field;
        final int left, top, w, h;

        Entry(int left, int top, int w, int h, Supplier<Component> text, BooleanSupplier enabled,
              Runnable press, Field field, Runnable previous) {
            super(0, 0, 0, 0, text.get());
            this.left = left;
            this.top = top;
            this.w = w;
            this.h = h;
            place();
            this.text = text;
            this.enabled = enabled;
            this.press = press;
            this.previous = previous;
            this.field = field;
            active = enabled.getAsBoolean();
        }

        void place() {
            setX(layout.left(left));
            setY(layout.top(top));
            setWidth(layout.left(left + w) - getX());
            setHeight(layout.top(top + h) - getY());
        }

        @Override public void onPress() {
            if (enabled.getAsBoolean()) (previous != null && hasShiftDown() ? previous : press).run();
        }

        @Override public boolean mouseClicked(double mx, double my, int button) {
            boolean back = button == 1 || button == 0 && field == null && mx < getX() + 17 * layout.sx();
            if (back && previous != null && isMouseOver(mx, my) && enabled.getAsBoolean()) {
                previous.run();
                return true;
            }
            return super.mouseClicked(mx, my, button);
        }

        @Override public boolean keyPressed(int key, int scan, int mods) {
            if (previous != null && isFocused() && enabled.getAsBoolean()
                    && (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT)) {
                (key == GLFW.GLFW_KEY_LEFT ? previous : press).run();
                return true;
            }
            return super.keyPressed(key, scan, mods);
        }

        @Override protected void updateWidgetNarration(NarrationElementOutput out) {
            defaultButtonNarrationText(out);
        }

        @Override public void renderWidget(GuiGraphics g, int mx, int my, float partial) {
            active = enabled.getAsBoolean();
            boolean hot = active && isHoveredOrFocused();
            Component message = text.get();
            Component heading = field == null ? Component.empty() : p(field.name().toLowerCase(Locale.ROOT));
            setMessage(field == null ? message : heading.copy().append(" · ").append(message));
            var poses = g.pose();
            poses.pushPose();
            poses.translate(getX(), getY(), 0);
            poses.scale(layout.sx(), layout.sy(), 1);
            if (field == null) {
                int bg = !active ? board ? 0xff374c45 : 0xffd0bd96 : hot ? 0xff996429 : board ? 0xff905335 : SLATE;
                g.fill(0, 0, w, h, bg);
                int color = board || active ? CHALK : FADED;
                boolean cycling = active && previous != null;
                if (cycling) arrows(g, GOLD);
                int inset = cycling ? 15 : 4;
                line(g, message, inset, (h-8)/2, w-2*inset, color, true);
            } else {
                if (hot) g.fill(0, 0, w, h, 0xfffdf1d2);
                line(g, heading, 4, 2, w-15, FADED, false);
                line(g, message, 4, 13, w-20, INK, false);
                if (active) line(g, Component.literal("›"), w-10, 11, 9, WINE, false);
                g.fill(0, h-1, w, h, hot ? WINE : 0x50684b29);
            }
            if (isFocused()) g.renderOutline(0, 0, w, h, field == null ? GOLD : WINE);
            poses.popPose();
        }

        private void arrows(GuiGraphics g, int color) {
            line(g, Component.literal("‹"), 4, (h-8)/2, 9, color, true);
            line(g, Component.literal("›"), w-13, (h-8)/2, 9, color, true);
        }
    }

    private Component route() {
        if (book.sheet.options().isEmpty()) return tr("station.guide.late.wait");
        if (book.sheet.options().stream().noneMatch(o -> o.available() > 0))
            return Component.translatable(book.sheet.options().getFirst().key());
        return book.selected().<Component>map(o -> {
            var text = p("route", Component.translatable(o.key()), o.available(), o.ticks() > 0 ? Board.time(o.ticks() + 19L) : p("instant"));
            return o.danger() ? text.copy().append(" · ").append(p("danger")) : text;
        }).orElseGet(() -> p("late"));
    }

    private Component value(Field field) {
        Rules r = book.draft;
        return switch (field) {
            case PROFILE -> p("value." + r.profile());
            case VARIANT -> p("variant." + r.variant());
            case DIFFICULTY -> p("difficulty." + r.difficulty());
            case PREPARATION -> p("value." + r.preparation());
            case QUARTERMASTER -> p("value." + r.quartermaster());
            case WEATHER -> p("value." + r.weather());
            case FIRE -> p("value." + r.fire());
            case COMMANDER -> name(r.commander() == null ? book.view().leader() : r.commander());
            case DEPUTY -> name(r.deputy());
            case TRAVEL -> book.sheet.late() ? p("reserve") : p("value." + (!r.profile().equals("long") ? "short" : r.fast() ? "fast" : "convoy"));
        };
    }

    private void line(GuiGraphics g, Component message, int left, int top, int w, int color, boolean center) {
        int length = font.width(message);
        float size = Math.min(1, (float)w / Math.max(1, length));
        // Keep the cap height of long labels on small screens, especially the countdown.
        float vertical = Math.max(.94f, size) * Math.min(1.1f, layout.sx() / layout.sy());
        g.pose().pushPose();
        g.pose().translate(left + (center ? (w - size * length) / 2 : 0), top + 4*(1-vertical), 0);
        g.pose().scale(size, vertical, 1);
        g.drawString(font, message, 0, 0, color, false);
        g.pose().popPose();
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        if (book.view().member(book.sheet.self()).isEmpty()) { onClose(); return; }
        // A new toast can arrive while a reader is already at the desk.
        if (notifications() > reserved) arrange();
        g.fill(0, 0, width, height, 0x50090703);
        g.pose().pushPose();
        g.pose().translate(layout.x(), layout.y(), 0);
        g.pose().scale(layout.sx(), layout.sy(), 1);
        g.drawManaged(() -> {
            page(g, board);
            Component heading = book.sheet.page() == Page.CONTRACT && !book.sheet.late()
                    ? title.copy().append("  № " + book.view().plan()) : title;
            line(g, heading, 44, 17, 225, board ? GOLD : WINE, false);
            switch (book.sheet.page()) {
                case CONTRACT -> contract(g);
                case BOARD -> roster(g);
                case KIT -> uniform(g);
                case DESK -> {
                    line(g, p(book.sheet.locked() ? "locked" : "one_map"), 21, 178, 330, FADED, false);
                }
            }
            if (book.view().remaining() > 0) countdown(g, book.view().remaining(), Contract.COUNTDOWN, board);
            Component notice = status(mx, my);
            if (notice != null) line(g, notice, 21, 189, 330, board ? GOLD : WINE, false);
        });
        g.pose().popPose();
        super.render(g, mx, my, partial);
    }

    private Component guide() {
        return tr("station.guide." + book.guide());
    }

    private Component deskHelp(int mx, int my) {
        if (!book.lead()) return p("reader", name(book.view().leader()));
        for (var widget : children()) {
            if (!(widget instanceof Entry e) || e.field == null || book.editable(e.field)
                    || !(e.isFocused() || mx >= e.getX() && mx < e.getX()+e.getWidth()
                    && my >= e.getY() && my < e.getY()+e.getHeight())) continue;
            return switch (e.field) {
                case PROFILE -> p("locked");
                case TRAVEL -> p(book.draft.profile().equals("long") ? "first_trip" : "short_trip");
                case COMMANDER, DEPUTY -> p("solo");
                case VARIANT -> p("mill_only");
                default -> p("controls");
            };
        }
        return p("controls");
    }

    private Component status(int mx, int my) {
        long now = Util.getMillis();
        if (book.pending != null) return p(book.retry(now) ? "no_reply" : "pending");
        if (book.view().remaining() > 0) return p("countdown", (book.view().remaining()+19) / 20);
        if (!book.feedback(now).isEmpty()) return Component.translatable(book.feedback(now));
        return switch (book.sheet.page()) {
            case CONTRACT -> {
                if (book.self().kit().isEmpty()) yield guide();
                if (book.sheet.late()) yield book.canSign() ? p("late_sign") : null;
                if (!book.self().signed()) yield p(book.lead() && !book.sheet.locked() ? "sign_locks" : "auto_depart");
                if (!book.sheet.locked()) yield p("choose");
                yield book.signed() < book.view().members().size() ? p("signed_wait") : p("auto_depart");
            }
            case BOARD -> {
                if (book.sheet.late() || !book.self().signed()) yield guide();
                if (!book.sheet.locked()) yield p("confirm");
                if (book.signed() < book.view().members().size()) yield p("wait");
                yield p("auto_depart");
            }
            case KIT -> guide();
            case DESK -> book.draft.equals(book.view().rules())
                    ? deskHelp(mx, my) : p("warning");
        };
    }

    private void roster(GuiGraphics g) {
        View view = book.view();
        Ready r = view.ready();
        line(g, p(book.readiness()), 21, 43, 160, r.all() ? MINT : GOLD, false);
        line(g, p("count", book.signed(), view.members().size()),
                192, 43, 157, CHALK, false);
        g.fill(20, 54, 350, 55, 0x4abde6bf);
        for (int i = 0; i < view.members().size(); i++) {
            Member m = view.members().get(i);
            int left = 20 + i / 6 * 170, top = 58 + i % 6 * 21;
            if (m.id().equals(book.sheet.self())) g.fill(left-2, top-2, left+162, top+18, 0x2545b2bf);
            line(g, Component.literal(m.signed() ? "✓" : "·"), left, top+4, 10, m.signed() ? MINT : GOLD, false);
            var name = m.id().equals(book.sheet.self()) ? p("you", m.name()) : Component.literal(m.name());
            line(g, name, left+14, top, 146, CHALK, false);
            var role = kit(m.kit());
            line(g, m.signed() ? role : role.copy().append(" · ").append(p("unsigned")),
                    left+14, top+9, 146, m.signed() ? MINT : GOLD, false);
        }
        line(g, p("leader", name(view.leader())), 21, 207, 165, CHALK, false);
    }

    private void contract(GuiGraphics g) {
        Member me = book.self();
        line(g, p("recruit", me.name()), 22, 43, 158, INK, false);
        line(g, p("role", kit(me.kit())), 187, 43, 162, INK, false);
        line(g, book.sheet.late() ? p("reserve") : p("unit", value(Field.COMMANDER)), 22, 58, 158, INK, false);
        line(g, value(Field.PROFILE).copy().append(" · ").append(value(Field.VARIANT)), 187, 58, 162, WINE, false);
        g.fill(22, 71, 350, 72, 0x68886335);
        Field[] fields = {Field.DIFFICULTY, Field.PREPARATION, Field.QUARTERMASTER, Field.WEATHER, Field.FIRE, Field.TRAVEL};
        for (int i = 0; i < fields.length; i++) {
            Field f = fields[i];
            Component term = p(f.name().toLowerCase(Locale.ROOT)).copy().append(" · ").append(value(f));
            line(g, term, 22 + (i % 2)*165, 77 + (i/2)*12, 159, FADED, false);
        }
        if (!book.sheet.late()) {
            g.fill(22, 113, 350, 114, 0x68886335);
            if (me.signed()) {
                line(g, p("count", book.signed(), book.view().members().size()), 22, 121, 160, INK, false);
                line(g, p(book.readiness()), 187, 121, 162, WINE, false);
            } else {
                line(g, p("oath"), 22, 121, 330, INK, false);
                line(g, p("change_kit"), 22, 138, 330, FADED, false);
            }
        } else {
            if (!me.kit().isEmpty()) line(g, tr("kit." + me.kit() + ".job"), 22, 146, 329, INK, false);
            if (book.sheet.options().stream().anyMatch(o -> o.available() > 0))
                line(g, p("route_controls"), 22, 161, 329, FADED, false);
            line(g, p("reserve"), 22, 207, 159, INK, false);
        }
        g.fill(23, 174, 277, 175, 0xff906e46);
        if (me.signed()) {
            long elapsed = book.signedAt < 0 ? 1000 : Util.getMillis()-book.signedAt;
            signature(g, elapsed);
            if (elapsed >= 530) line(g, p("signed"), 123, 162, 146, WINE, false);
        }
    }

    private void uniform(GuiGraphics g) {
        String id = book.sheet.kit();
        if (!Board.KITS.contains(id)) return;
        var item = switch (id) {
            case "viking" -> Items.IRON_AXE;
            case "knight" -> Items.SHIELD;
            case "sniper" -> Items.BOW;
            case "archer" -> Items.CROSSBOW;
            case "engineer" -> Items.IRON_SHOVEL;
            case "medic" -> Items.HONEY_BOTTLE;
            case "scout" -> Items.SPYGLASS;
            case "sapper" -> Items.FIRE_CHARGE;
            default -> Items.COMPASS;
        };
        g.pose().pushPose();
        g.pose().translate(23, 46, 0);
        g.pose().scale(1.9f, 1.9f, 1);
        g.renderItem(item.getDefaultInstance(), 0, 0);
        g.pose().popPose();
        var roster = book.view().members();
        line(g, kit(id), 69, 49, 275, WINE, false);
        line(g, p("occupied", roster.stream().filter(m -> m.kit().equals(id)).count()), 69, 63, 275, FADED, false);
        g.fill(22, 83, 350, 84, 0x68886335);
        line(g, p("duty"), 22, 93, 325, FADED, false);
        line(g, tr("kit." + id + ".job"), 22, 106, 325, INK, false);
        line(g, p("equipment"), 22, 124, 325, FADED, false);
        line(g, tr("kit." + id + ".items"), 22, 137, 325, INK, false);
        Board.KITS.stream().filter(k -> roster.stream().noneMatch(m -> m.kit().equals(k))).findFirst()
                .ifPresent(k -> line(g, p("suggest", kit(k)), 22, 158, 325, WINE, false));
        line(g, p(book.sheet.late() ? "late_next" : "next"), 22, 174, 325, INK, false);
    }
}

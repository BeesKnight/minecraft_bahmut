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
import ru.lastbahmut.api.Board;
import ru.lastbahmut.arrival.ArrivalView;
import ru.lastbahmut.arrival.ArrivalView.Page;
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
    private int x, y, reserved;
    private float scale;

    StationScreen(ArrivalView initial, Consumer<Request> sender) {
        super(tr("paper." + initial.page().name().toLowerCase(Locale.ROOT)));
        book = new StationDraft(initial);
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
        var layout = layout(width, height, reserved);
        scale = layout.scale();
        x = layout.x();
        y = layout.y();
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
                button(21, 201, 158, 21, () -> p(ArrivalClient.reducedMotion() || !minecraft.options.bobView().get() ? "steady" : "sway"),
                        () -> minecraft.options.bobView().get(),
                        () -> ArrivalClient.reducedMotion(!ArrivalClient.reducedMotion()));
                if (book.sheet.late()) {
                    button(21, 117, 330, 21, this::route, () -> book.pending == null &&
                            book.sheet.options().stream().anyMatch(o -> o.available() > 0), book::chooseRoute);
                }
            }
            case BOARD -> button(193, 201, 158, 21, () -> label("cancel"),
                    () -> book.lead() && book.view().remaining() > 0 && book.pending == null || book.retry(Util.getMillis()),
                    () -> send(Action.CANCEL));
            case DESK -> {
                for (var field : Field.values()) {
                    int left = 20 + field.ordinal() % 2 * 170, top = 41 + field.ordinal() / 2 * 27;
                    addRenderableWidget(new Entry(left, top, 162, 25, () -> value(field),
                            () -> book.editable(field), () -> book.cycle(field), field));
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
        addRenderableWidget(new Entry(left, top, w, h, text, enabled, press, null));
    }

    /** Vanilla tab order, narration, keyboard activation and hit tests, even at noninteger GUI scales. */
    private final class Entry extends AbstractButton {
        final Supplier<Component> text;
        final BooleanSupplier enabled;
        final Runnable press;
        final Field field;
        final int left, top, w, h;

        Entry(int left, int top, int w, int h, Supplier<Component> text, BooleanSupplier enabled,
              Runnable press, Field field) {
            super(0, 0, 0, 0, text.get());
            this.left = left;
            this.top = top;
            this.w = w;
            this.h = h;
            place();
            this.text = text;
            this.enabled = enabled;
            this.press = press;
            this.field = field;
            active = enabled.getAsBoolean();
        }

        void place() {
            setX(StationScreen.this.x + Math.round(left * scale));
            setY(StationScreen.this.y + Math.round(top * scale));
            setWidth(Math.round(w * scale));
            setHeight(Math.round(h * scale));
        }

        @Override public void onPress() { if (enabled.getAsBoolean()) press.run(); }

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
            poses.scale(scale, scale, 1);
            if (field == null) {
                int bg = !active ? board ? 0xff374c45 : 0xffd0bd96 : hot ? 0xff996429 : board ? 0xff905335 : SLATE;
                g.fill(0, 0, w, h, bg);
                int color = board || active ? CHALK : FADED;
                line(g, message, 4, (h-8)/2, w-8, color, true);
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
    }

    private Component route() {
        if (book.sheet.options().isEmpty()) return tr("departure.wait");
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
        g.pose().pushPose();
        g.pose().translate(left + (center ? (w - size * length) / 2 : 0), top + 4*(1-size), 0);
        g.pose().scale(size, size, 1);
        g.drawString(font, message, 0, 0, color, false);
        g.pose().popPose();
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        if (book.view().member(book.sheet.self()).isEmpty()) { onClose(); return; }
        // A new toast can arrive while a reader is already at the desk.
        if (notifications() > reserved) arrange();
        g.fill(0, 0, width, height, 0x50090703);
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1);
        g.drawManaged(() -> {
            page(g, board);
            Component heading = book.sheet.page() == Page.CONTRACT && !book.sheet.late()
                    ? title.copy().append("  № " + book.view().operation() + " / " + book.view().plan()) : title;
            line(g, heading, 44, 17, 225, board ? GOLD : WINE, false);
            switch (book.sheet.page()) {
                case CONTRACT -> contract(g);
                case BOARD -> roster(g);
                case KIT -> uniform(g);
                case DESK -> {
                    line(g, p(book.sheet.locked() ? "locked" : "one_map"), 21, 178, 330, FADED, false);
                }
            }
            Component notice = status();
            if (notice != null) line(g, notice, 21, 189, 330, board ? GOLD : WINE, false);
        });
        g.pose().popPose();
        super.render(g, mx, my, partial);
    }

    private Component status() {
        if (book.pending != null) return p("pending");
        if (book.view().remaining() > 0) return p("countdown", (book.view().remaining()+19) / 20);
        if (!book.notice.isEmpty()) return Component.translatable(book.notice);
        return switch (book.sheet.page()) {
            case CONTRACT -> book.self().kit().isEmpty() ? tr("contract.need_kit") : null;
            case BOARD -> book.sheet.late() ? p("reinforcements") : !book.sheet.locked() ? p("confirm")
                    : book.view().members().stream().allMatch(Member::signed) ? null : p("wait");
            case KIT -> null;
            case DESK -> book.draft.equals(book.view().rules())
                    ? p("leader", name(book.view().leader())) : p("warning");
        };
    }

    private void roster(GuiGraphics g) {
        View view = book.view();
        Ready r = view.ready();
        String ready = !book.sheet.locked() ? "choose" : !r.map() ? "map" : !r.yard() ? "yard" : !r.route() ? "road" : !r.seats() ? "seats" : "front";
        line(g, p(ready), 21, 43, 160, r.all() ? MINT : GOLD, false);
        line(g, p("count", view.members().stream().filter(Member::signed).count(), view.members().size()),
                192, 43, 157, CHALK, false);
        for (int i = 0; i < view.members().size(); i++) {
            Member m = view.members().get(i);
            int left = 20 + i / 6 * 170, top = 58 + i % 6 * 21;
            if (m.id().equals(book.sheet.self())) g.fill(left-2, top-2, left+162, top+18, 0x2545b2bf);
            line(g, Component.literal(m.signed() ? "✓" : "·"), left, top+4, 10, m.signed() ? MINT : GOLD, false);
            line(g, Component.literal(m.name()), left+14, top, 146, CHALK, false);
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
        if (!book.sheet.late()) line(g, p("oath"), 22, 126, 330, INK, false);
        else if (!me.kit().isEmpty()) line(g, tr("kit." + me.kit() + ".job"), 22, 141, 277, INK, false);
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
        line(g, p("next"), 22, 174, 325, INK, false);
    }
}

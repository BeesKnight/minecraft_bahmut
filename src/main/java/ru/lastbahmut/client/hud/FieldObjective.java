package ru.lastbahmut.client.hud;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.solo.WinterGoals;
import static ru.lastbahmut.client.ui.Texts.get;

/** Derive labels from published positions and capture states. Server prose is never parsed. */
public final class FieldObjective {
    private FieldObjective() {}

    public static String route(Board board,WinterGoals.Route route) {
        if(route.index()<0)return Component.translatable("lastbahmut.02.session.sergeant").getString();
        if(yard(board) && board.field().operation()!=null && board.field().operation().target().equals(route))
            return get("hud.yard");
        return sector(board,route.index());
    }

    private static boolean yard(Board board) {
        return board.marks().stream().anyMatch(m->m.labelKey().startsWith("lastbahmut.04.duty.opening.")
                || m.labelKey().equals("lastbahmut.04.solo.yard"));
    }

    /** Duties have one-based numbers. Do not use the translated display name for Board.done. */
    public static String duty(Board board,int number) {
        var op=board.field().operation();
        if(op==null || number<1 || number>op.duties().size())return "";
        var target=op.target();
        boolean held=board.marks().stream().anyMatch(m->m.friendlyFlag() && m.x()==target.x() && m.z()==target.z());
        String phase=yard(board)?"yard":board.field().workshop().preparation()?"preparation":held?"defence":"assault";
        String key="lastbahmut.04.duty."+phase+"."+number;
        return Language.getInstance().has(key)?Component.translatable(key).getString():op.duties().get(number-1);
    }

    public static String title(Board board) {
        var capture=board.field().capture();
        if(capture.magnet())return get("hud.capture.stone");
        return sector(board,Grid.slot(capture.x(),capture.z(),board.width(),board.length()));
    }

    private static String sector(Board board,int index) {
        if(board.profile().equals("long")) {
            String key="lastbahmut.02.transport.flag."+index;
            if(Language.getInstance().has(key))return Component.translatable(key).getString();
        }
        return get(switch(index%3) {
            case 0 -> "map.flag.west";
            case 1 -> "map.flag.center";
            default -> "map.flag.east";
        },index/3+1);
    }

    /** No claim of an enemy count, a particular entrance or a safe path. */
    public static String actionKey(Campaign.Capture capture,double distance) {
        if(capture.magnet()) {
            if(capture.blocked())return "hud.capture.clear";
            return distance>6?"hud.capture.enter":"hud.capture.guard";
        }
        if(capture.total()==0)return "hud.capture.prepare";
        // Flag planting, capture and subsequent consolidation have distinct server durations.
        if(capture.total()==600)
            return capture.blocked()?"hud.capture.supply":"hud.capture.secure";
        if(capture.blocked())return "hud.capture.contest";
        if(distance>capture.radius())return "hud.capture.circle";
        return capture.total()==Front.PLANT?"hud.capture.plant":"hud.capture.hold";
    }
}

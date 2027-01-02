package ru.lastbahmut.client.desk;

import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Campaign.Recruitment;
import ru.lastbahmut.campaign.FieldRequests;
import static ru.lastbahmut.client.ui.Texts.get;

/** Translate structured facts when the table is painted. Keep the command arguments intact. */
public final class BriefingText {
    private BriefingText() {}

    public static String benefit(int index) {
        return get(switch(index) {
            case 3,5 -> "plan.item.grain";
            case 4,10 -> "plan.item.timber";
            case 7 -> "plan.item.flour";
            case 8 -> "plan.item.stone";
            case 9 -> "plan.item.coal";
            case 13 -> "map.site.fieldhospital";
            case 14,23 -> "plan.item.ore";
            case 16 -> "map.site.ferry";
            case 19 -> "map.site.hospital";
            case 22 -> "desk.brief.lookout";
            case 25 -> "desk.brief.batteries";
            case 28 -> "map.site.foundry";
            case 29 -> "plan.item.bandage";
            default -> index<3?"desk.brief.rear":"desk.section.supply";
        });
    }

    public static String request(FieldRequests.View request) {
        var text=request.text();
        return text==null?request.title():Component.translatable(text.title(),text.arguments().toArray()).getString();
    }

    public static String instruction(FieldRequests.View request,boolean ignored) {
        var text=request.text();
        if(text==null)return ignored?request.ignored():request.action();
        return Component.translatable(ignored?text.ignored():text.action(),text.arguments().toArray()).getString();
    }

    public static String phase(Board b) {
        if(b.paused())return get("desk.label.paused");
        if(b.field().stalled())return get("desk.label.no_forces_left");
        if(b.profile().equals("mill"))return get("desk.page.evacuation");
        return get(b.field().workshop().preparation()?"desk.label.muster":"desk.label.in_battle");
    }

    /** The server alone decides availability. Quantities explain a refusal without parsing its text. */
    public static String recruitment(Recruitment ranks,int size) {
        if(ranks.reason(size).isEmpty())return "";
        if(Math.max(ranks.controlled(),ranks.owned())>=ranks.limit())return get("desk.brief.limit",ranks.limit());
        if(!ranks.open())return get("desk.brief.siege");
        if(ranks.people()<size)return get("desk.brief.people",size-ranks.people());
        if(ranks.kits()<size)return get("desk.brief.kits",size-ranks.kits());
        if(ranks.arrows()<size/4*24)return get("desk.brief.arrows",size/4*24-ranks.arrows());
        return ranks.reason(size);
    }
}

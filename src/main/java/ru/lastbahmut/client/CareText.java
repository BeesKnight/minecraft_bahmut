package ru.lastbahmut.client;

import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.medical.Triage;
import static ru.lastbahmut.client.ui.Texts.get;

final class CareText {
    private CareText() {}

    static String headline(Board board) {
        var care=board.field().care();
        if(care.headlineKey().isBlank())return board.headline();
        String state=Component.translatable(
                care.headlineKey(),care.headlineArgs().toArray()).getString();
        int remaining=care.downTicks()>0?care.downTicks():care.respawnTicks();
        if(care.reserveEmpty() || remaining<=0)return state;
        return get("care.countdown",state,Board.time(remaining+19L));
    }

    static String support(Board board) {
        // Unkeyed solo status is a second rendering of the medical headline, often with its own timer.
        for(var mark:board.marks())if(mark.kind().equals("soloStatus") && !mark.labelKey().isBlank())
            return SoloHud.markLabel(mark);
        var care=board.field().care();
        if(care.downTicks()>0 && care.aidCommand().isBlank() && !care.aidHint().isBlank())
            return Component.translatable("lastbahmut.04.care.requested").getString();
        return "";
    }

    static String price(Triage.Prompt care) {
        var cost=care.refusal();
        if(cost==null)return care.giveUpCost();
        String text=get("care.loss",cost.seconds());
        if(cost.campaign())text+=" · "+get("care.lossReserve");
        if(cost.empty())text+=" · "+get("care.lossWait");
        return text;
    }
}

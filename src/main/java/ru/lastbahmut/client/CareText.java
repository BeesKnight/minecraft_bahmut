package ru.lastbahmut.client;

import ru.lastbahmut.api.Board;
import ru.lastbahmut.medical.Triage;
import static ru.lastbahmut.client.ui.Texts.get;

final class CareText {
    private CareText() {}

    static String price(Triage.Prompt care) {
        var cost=care.refusal();
        if(cost==null)return care.giveUpCost();
        String text=get("care.loss",cost.seconds());
        if(cost.campaign())text+=" · "+get("care.lossReserve");
        if(cost.empty())text+=" · "+get("care.lossWait");
        return text;
    }
}

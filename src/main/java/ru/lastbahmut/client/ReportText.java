package ru.lastbahmut.client;

import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;

final class ReportText {
    private ReportText() {}

    static String hint(Board.Post post) {
        var report=post.report();
        if(report==null)return "";
        var unit=Component.translatable(report.targetKey());
        if(post.destination()==0)
            return Component.translatable("lastbahmut.06.report.closed",unit,report.x(),report.z(),report.available()).getString();
        return Component.translatable("lastbahmut.06.report.hint",unit,report.x(),report.z(),
                post.destination(),report.available()).getString();
    }
}

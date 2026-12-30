package ru.lastbahmut.platform;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import java.util.Comparator;
import java.util.List;

final class Medics {
    static String help(ServerLevel level, ServerPlayer player, Match m, Match.Member me) {
        var patient = level.players().stream().filter(p -> p != player && player.distanceToSqr(p) <= 16)
                .filter(p -> m.s.team.containsKey(Match.id(p)) && m.s.team.get(Match.id(p)).down > 0)
                .min(Comparator.comparingDouble(p -> player.distanceToSqr(p))).orElse(null);
        if (patient == null) return "Нет раненого в радиусе четырёх блоков.";
        if (bandage(player) < 0) return "Нужен бинт (бумага).";
        me.aiding = Match.id(patient);
        me.aidTicks = me.kit.equals("medic") ? 60 : 100;
        return "Перевязка началась. Оставайтесь рядом.";
    }
    private static int bandage(ServerPlayer player) {
        for (int i=0;i<36;i++) if (player.getInventory().getItem(i).is(Items.PAPER)) return i;
        return -1;
    }
    static void tick(ServerLevel level, Match m, List<ServerPlayer> players) {
        for (var p : players) {
            var medic = m.s.team.get(Match.id(p));
            if (medic.aiding == null) continue;
            var patient = m.s.team.get(medic.aiding);
            ServerPlayer target = level.getServer().getPlayerList().getPlayer(java.util.UUID.fromString(medic.aiding));
            if (medic.down > 0 || medic.respawn > 0 || patient == null || patient.down <= 0 ||
                    target == null || target.level() != level || p.distanceToSqr(target) > 16 || bandage(p) < 0) {
                medic.aiding = null;
            } else if (--medic.aidTicks <= 0) {
                p.getInventory().removeItem(bandage(p),1);
                patient.down = 0;
                patient.fieldRevived = true;
                target.setGameMode(GameType.ADVENTURE);
                target.setHealth(medic.kit.equals("medic") ? 8 : 4);
                target.sendSystemMessage(Component.literal("Вас поднял " + medic.name));
                medic.aiding = null;
            }
        }
        for (var entry : m.s.team.entrySet()) {
            var member = entry.getValue();
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(java.util.UUID.fromString(entry.getKey()));
            if (member.down > 0 && --member.down == 0) {
                member.respawn = 20 * (m.campaign == null ? 15 : m.campaign.respawnSeconds());
                if (player != null) player.getInventory().clearContent();
            }
            if (member.respawn <= 0 || player == null || player.level() != level) continue;
            if (--member.respawn == 0) {
                if (m.campaign == null || m.campaign.respawn()) Participants.spawn(level,player,m.map.spawn(true),member);
                else member.respawn = 20;
            }
        }
    }
}

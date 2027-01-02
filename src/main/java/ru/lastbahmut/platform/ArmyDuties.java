package ru.lastbahmut.platform;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Campaign;

/** Personal field guidance. Voluntary assignments and the player's class stay independent. */
public final class ArmyDuties {
    public record Duty(String key,int x,int y,int z) {}

    private ArmyDuties() {}

    static Duty forPlayer(ServerPlayer player,Match match) {
        var id=Match.id(player);
        var member=match.s.team.get(id);
        if(member==null || !match.active() || match.s.paused || member.down>0 || member.respawn>0
                || member.needsRestore || !player.isAlive() || player.isSpectator() || player.isPassenger()
                || match.s.transport.aboard(player))return null;
        var inventory=player.getInventory();
        boolean equipped=!member.basicKit && switch(member.kit) {
            case "viking" -> inventory.countItem(Items.IRON_AXE)>0;
            case "knight" -> inventory.countItem(Items.SHIELD)>0;
            case "sniper" -> inventory.countItem(Items.BOW)>0 && inventory.countItem(Items.ARROW)>0;
            case "archer" -> inventory.countItem(Items.CROSSBOW)>0 && inventory.countItem(Items.ARROW)>0;
            case "medic" -> inventory.countItem(Items.PAPER)>0;
            case "engineer" -> inventory.countItem(Items.IRON_SHOVEL)>0;
            case "scout" -> inventory.countItem(Items.SPYGLASS)>0;
            case "sapper" -> inventory.countItem(Items.IRON_SWORD)>0;
            case "officer" -> true;
            default -> false;
        };
        return forKit(match.campaign,id,member.kit,equipped);
    }

    static Duty forKit(Campaign campaign,String actor,String kit,boolean equipped) {
        if(campaign==null || actor==null || kit==null || campaign.finished() || campaign.paused()
                || !Board.KITS.contains(kit))return null;
        var operation=campaign.operation(actor);
        if(operation==null || operation.target()==null)return null;
        var map=campaign.navigation().map();
        String prefix="lastbahmut.04.duty.";
        if(!equipped) {
            if(!campaign.armoryOpen())return null;
            var barracks=map.point("barracks");
            return new Duty(prefix+"rearm",barracks.x(),barracks.y(),barracks.z());
        }
        var opening=campaign.openingBattle();
        boolean gate=opening!=null && opening.active();
        int x=gate?opening.x():operation.target().x();
        int z=gate?opening.z():operation.target().z();
        if(gate && kit.equals("engineer")) {
            var start=map.spawn(true);
            x=start.x();
            z=start.z()+34;
        }
        return new Duty(prefix+(gate?"opening.":"march.")+kit,x,map.feet(x,z),z);
    }
}

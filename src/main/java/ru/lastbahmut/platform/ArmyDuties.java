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
        var member=Classes.available(player,match);
        if(member==null)return null;
        var inventory=player.getInventory();
        boolean equipped=!member.basicKit && switch(member.kit) {
            case "viking" -> inventory.countItem(Items.IRON_AXE)>0;
            case "knight" -> inventory.countItem(Items.SHIELD)>0;
            case "sniper" -> inventory.countItem(Items.BOW)>0 && inventory.countItem(Items.ARROW)>0;
            case "archer" -> inventory.countItem(Items.CROSSBOW)>0 && (inventory.countItem(Items.ARROW)>0
                    || inventory.items.stream().anyMatch(stack -> stack.is(Items.CROSSBOW)
                    && net.minecraft.world.item.CrossbowItem.isCharged(stack)));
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
        var map=campaign.navigation().map();
        if(campaign.operationWing(actor)==0 || operation==null && map.id().equals("long"))return null;
        String prefix="lastbahmut.04.duty.";
        if(!equipped) {
            if(!campaign.armoryOpen())return null;
            var barracks=map.point("barracks");
            return new Duty(prefix+"rearm",barracks.x(),barracks.y(),barracks.z());
        }
        var opening=campaign.openingBattle();
        boolean gate=opening!=null && opening.active();
        int x,z;
        if(gate) {
            x=opening.x();
            z=opening.z();
        } else if(operation!=null && operation.target()!=null) {
            x=operation.target().x();
            z=operation.target().z();
        } else {
            // Short campaigns have no operation plan. Use the first contested or unclaimed flag.
            var flag=campaign.objectives().stream().filter(f->!f.magnet() && !f.disabled()
                    && (!f.owner().equals("human") || f.progress()>0)).findFirst().orElse(null);
            if(flag==null)return null;
            x=flag.x();
            z=flag.z();
        }
        if(gate && kit.equals("engineer")) {
            var start=map.spawn(true);
            x=start.x();
            z=start.z()+34;
        }
        return new Duty(prefix+(gate?"opening.":"march.")+kit,x,map.feet(x,z),z);
    }
}

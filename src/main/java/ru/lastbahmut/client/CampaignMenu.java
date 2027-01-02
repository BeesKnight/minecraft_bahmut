package ru.lastbahmut.client;

import static ru.lastbahmut.client.ui.Texts.get;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.client.planning.PlanText;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.api.Board;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;

final class CampaignMenu {
    static String role(String kit) {
        return switch(kit) {
            case "sniper" -> get("desk.label.draw_for_1_75_s_to_deal_35_more_damage_p");
            case "archer" -> get("desk.label.quick_charge_ii_cover_the_convoy_from_an");
            case "knight" -> get("desk.label.shields_last_twice_as_long_shield_the_be");
            case "viking" -> get("desk.label.below_35_health_melee_damage_rises_by_35");
            case "sapper" -> FrontClient.useKey()+get("desk.label.with_a_charge_on_gates_or_bunkers_open_a");
            case "engineer" -> get("desk.label.repair_a_bridge_or_inspect_trophies_at_a");
            case "officer" -> get("desk.label.command_five_squads_hold_a_reserve_until");
            case "medic" -> FieldBindings.keyName(FrontClient.AID)+
                    get("desk.label.bandage_then_revive_for_1_honey_anyone_c");
            case "scout" -> get("desk.label.inspect_the_crossing_with_a_spyglass")+FieldBindings.keyName(FrontClient.SPOT)
                    +get("desk.label.send_a_new_mark_without_a_scout_pass_a_v");
            default -> get("desk.label.choose_a_class_for_the_first_operation");
        };
    }

    static boolean yard(CommandPanel p) {
        var yard=board.field().yard();
        if(yard==null)return false;
        p.key(get("desk.yard.title"));
        p.wrap(yard.detail(),GOLD);
        if(yard.offer()>0) {
            // The server owns the choice and its deadline. Keep Cancel first in the panel's Tab order.
            p.wrap(yard.hauling()?get("desk.yard.haul_cost",1,20,50):get("desk.yard.disable_cost",12,8),SOFT);
            p.wrap(get("desk.yard.exclusive",10),GOLD);
            p.cmd(0,1,get("desk.label.cancel_2"),"yard cancel "+yard.offer());
            var snapshot=board;
            p.tile(0,1,get(yard.hauling()?"desk.yard.confirm_haul":"desk.yard.confirm_disable"),
                    CommandPanel.DANGER,()->{
                        if(board==null || !snapshot.campaignId().equals(board.campaignId())
                                || snapshot.revision()!=board.revision() || !yard.equals(board.field().yard())) {
                            p.screen.feedback(get("desk.label.conditions_changed_select_the_action_aga"));
                            return;
                        }
                        p.send("yard confirm "+yard.offer());
                    });
            return true;
        }
        if(yard.haul())p.cmd(0,1,get("desk.yard.haul",1),"yard haul");
        if(yard.disable())p.cmd(0,1,get("desk.yard.disable",12),"yard disable");
        if(yard.papers())p.cmd(0,1,get("desk.yard.papers"),"documents");
        return false;
    }

    static void supply(CommandPanel p) {
        p.wrap(board.detail(),PAPER);
        p.tile(0,2,get("desk.label.depots_and_trips"),CommandPanel.PRIMARY,
                ()->Minecraft.getInstance().setScreen(new LogisticsScreen(p.screen)));
        p.tile(1,2,get("desk.label.base_withdrawal_2"),CommandPanel.DEFAULT,
                ()->Minecraft.getInstance().setScreen(new WithdrawalScreen(p.screen)));
        if(p.fold(CommandPanel.Fold.GEAR,get("desk.label.armoury")))gear(p);
        if(!board.kit().equals("engineer") && board.profile().equals("long") &&
                p.fold(CommandPanel.Fold.CREW,get("desk.label.duty_crew"))) {
            p.wrap(get("desk.label.1_reservist_stay_nearby_bridge_60_s_and"),SOFT);
            p.cmd(0,2,get("desk.label.bridge"),"repair");
            p.cmd(1,2,get("desk.label.crater"),"fire clear");
        }
        if(p.fold(CommandPanel.Fold.TROPHIES,get("desk.label.trophies_at_flag")))trophies(p);
    }

    private static void gear(CommandPanel p) {
        p.wrap(board.arsenal(),SOFT);
        if(board.canExchange()) {
            for(int i=0;i<Board.KITS.size();i++) {
                String kit=Board.KITS.get(i);
                p.tile(i%3,3,get("desk.role."+kit),board.kit().equals(kit)?CommandPanel.ACTIVE:CommandPanel.DEFAULT,
                        ()->p.send("kit "+kit));
            }
        } else {
            var at=p.screen.map.chart.map.point("barracks");
            p.wrap(get("desk.label.change_class_at_the_barracks")+at.x()+" / "+at.z(),SOFT);
        }
        p.wrap(role(board.kit()),GOLD);
    }

    private static void trophies(CommandPanel p) {
        p.wrap(board.field().trophy(),GOLD);
        p.cmd(0,2,get("desk.label.inspect"),"inspect");
        p.cmd(1,2,get("desk.yard.crate"),"salvage");
        if(board.field().yard()==null)p.cmd(0,1,get("desk.label.hand_in_waybills"),"documents");
        if(board.kit().equals("officer"))p.cmd(0,1,get("desk.label.mark_crate_for_disposal"),"condemn");
        if(board.kit().equals("engineer")) {
            p.cmd(0,1,get("desk.label.discard_hold")+FrontClient.useKey(),"discard");
            p.cmd(0,1,get("desk.label.capture_enemy_battery"),"claim");
        }
    }

    static void radio(CommandPanel p) {
        if(board.profile().equals("mill"))return;
        p.wrap(board.station(),SOFT);
        p.cmd(0,3,get("desk.label.listen"),"station listen");
        p.cmd(1,3,get("desk.label.transmit"),"station talk");
        p.cmd(2,3,get("desk.label.off"),"station off");
    }

    static void outcome(CommandPanel p,Campaign.Outcome result) {
        String title=Component.translatable(result.reasonKey(),result.args().toArray()).getString();
        p.line(title,Board.time(result.tick()),SEA);
        p.line(get("outcome.allies"),get("outcome.forces",result.people(),result.humanLosses()),PAPER);
        p.line(get("outcome.enemies"),get("outcome.forces",result.enemies(),result.enemyLosses()),PAPER);
        p.line(get("outcome.convoys"),result.deliveries()+" / "+result.lostConvoys(),PAPER);
        p.line(get("outcome.medical"),result.wounded()+" / "+result.rescued(),PAPER);
        p.line(get("outcome.reserve"),result.reserve()+" / "+result.spentLives(),PAPER);
        if(result.contributions().size()==1)personal(p,result.contributions().values().iterator().next());
        if(!result.objectives().isEmpty() && p.fold(CommandPanel.Fold.OBJECTIVES,get("outcome.objectives")))
            for(var point:result.objectives())position(p,point);
        if(!result.stores().isEmpty() && p.fold(CommandPanel.Fold.DEPOTS,get("outcome.stores")))
            for(var store:result.stores()) {
                p.key(get("map.depot",store.id())+"  ·  "+store.x()+" / "+store.z());
                if(!store.open())p.label(get("outcome.closed"),SOFT);
                if(store.goods().isEmpty())p.label(get("outcome.empty"),SOFT);
                for(var item:Item.values()) {
                    int count=store.goods().getOrDefault(item,0);
                    if(count>0)p.line(PlanText.name(item),Integer.toString(count),PAPER);
                }
            }
    }

    private static void personal(CommandPanel p,Campaign.Contribution contribution) {
        p.key(get("outcome.personal"));
        p.line(get("outcome.captures"),Integer.toString(contribution.captures()),SEA);
        var service=contribution.service();
        if(service==null)return;
        p.line(get("outcome.aid"),service.bandages()+" / "+service.revivals(),PAPER);
        p.line(get("outcome.hospital"),service.admissions()+" / "+service.discharges(),PAPER);
        p.line(get("outcome.loads"),service.loads()+" / "+service.boxes(),PAPER);
        p.line(get("outcome.reports"),service.returned()+" / "+service.marks(),PAPER);
    }

    private static void position(CommandPanel p,Campaign.Objective point) {
        String name=get(point.magnet()?"outcome.magnet":"outcome.flag",point.x(),point.z());
        String owner=switch(point.owner()) {
            case "human" -> get("outcome.human");
            case "mob" -> get("outcome.mob");
            default -> get("outcome.none");
        };
        String state=point.disabled()?get("outcome.disabled"):owner;
        if(!point.disabled() && point.progress()>0)state+=" · "+point.progress()+"/"+point.required();
        if(!point.magnet() && point.owner().equals("human"))
            state+=" · "+get(point.supplied()?"outcome.supply":"outcome.isolated");
        p.line(name,state,point.owner().equals("human")?SEA:SOFT);
    }

    static void results(CommandPanel p) {
        var replay=ru.lastbahmut.client.replay.ReplayHistory.current(board);
        if(replay!=null) {
            p.tile(0,1,get("replay.open"),CommandPanel.ACTIVE,()->{
                if(ru.lastbahmut.client.replay.ReplayHistory.current(board)==replay)
                    Minecraft.getInstance().setScreen(new ReplayScreen(p.screen,board,replay));
            });
        }
        p.wrap(get("desk.label.return_to_the_lobby_one_minute_after_the"),SOFT);
        if(board.leader())p.primary(get("desk.label.back_to_lobby"),"replay campaign");
    }
}

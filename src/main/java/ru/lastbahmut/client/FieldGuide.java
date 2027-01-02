package ru.lastbahmut.client;

import static ru.lastbahmut.client.ui.Texts.get;

import net.minecraft.client.Minecraft;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.TransportView.Option;
import ru.lastbahmut.client.desk.BriefingText;
import ru.lastbahmut.client.hud.FieldObjective;
import ru.lastbahmut.client.interactions.Boarding;
import ru.lastbahmut.client.planning.PlanText;
import ru.lastbahmut.solo.WinterGoals;
import static ru.lastbahmut.client.CommandPanel.*;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;

/** Personal orders at the field table. Previewing a route never commits the choice. */
final class FieldGuide {
    private final CommandPanel p;
    private int selected=-1;
    private Option trip;
    void clear(){selected=-1;trip=null;}
    FieldGuide(CommandPanel panel){p=panel;}

    private void route(WinterGoals.Route option) {
        var player=Minecraft.getInstance().player;
        long metres=Math.round(Math.hypot(player.getX()-option.x(),player.getZ()-option.z()));
        boolean active=option.index()==selected;
        p.tile(0,1,FieldObjective.route(board,option)+" · "+BriefingText.benefit(option.index())+"   "+metres+get("desk.label.m"),active?ACTIVE:DEFAULT,()->{
            selected=option.index();
            p.focus(option.x(),option.z());
        });
    }

    void previewFront() {
        p.key(get("desk.label.first_line"));
        for(int i=3;i<6;i++) {
            var at=p.screen.map.chart.map.point("flag"+i);
            route(new WinterGoals.Route(i,at.x(),at.z(),WinterGoals.name(i),WinterGoals.benefit(i)));
        }
        p.wrap(get("desk.label.hold_the_flag_circle_for_65_s_once_the_b"),SOFT);
    }

    void firstDelivery(ru.lastbahmut.economy.FirstDelivery.View batch) {
        String name=switch(batch.site()) {
            case "sawmill" -> get("desk.label.sawmill");
            case "farmEast" -> get("desk.label.east_farm");
            default -> get("desk.label.west_farm");
        };
        String cargo=PlanText.name(batch.type().product)+" × "+batch.type().quantity;
        String trip=get("desk.label.convoy")+batch.trip();
        String stock=get("desk.label.depot_3")+batch.destination();
        boolean loss=batch.phase()==ru.lastbahmut.economy.FirstDelivery.Phase.LOST;
        p.key(get("desk.label.first_batch")+name);
        p.tile(0,1,cargo+" · "+batch.x()+" / "+batch.z(),loss?DANGER:ACTIVE,()->p.focus(batch.x(),batch.z()));
        String eta=switch(batch.motion()) {
            case CALCULATING -> get("map.route.calculating");
            case NO_PATH -> get("map.route.no_path");
            case ARRIVED -> get("map.route.arrived");
            case READY, NONE -> batch.seconds()<0?get("map.route.pending"):
                    ru.lastbahmut.economy.ProductionPlan.time(batch.seconds());
        };
        String status=switch(batch.phase()) {
            case PRODUCTION -> batch.status()+(batch.seconds()>0?get("desk.label.production_2")+eta:"");
            case WAITING -> get("desk.label.ready_3")+batch.status();
            case PICKUP -> trip+get("desk.label.collecting")+eta;
            case HAUL -> trip+" → "+stock+" · "+eta;
            case RECEIVED -> trip+" → "+stock+get("desk.label.received")+batch.type().quantity+
                    get("desk.label.free_after_receipt")+batch.freeAfter();
            case LOST -> trip+get("desk.label.lost_with_cargo_inspect_the_ambush_site");
        };
        p.wrap(status,loss?RED:PAPER);
        if(batch.trip()!=0 && !batch.status().isEmpty() && batch.seconds()>0)p.wrap(batch.status(),GOLD);
    }

    private void shared(Board.Operation plan,boolean preparing) {
        var target=plan.target();
        var wing=plan.wing();
        p.key(wing==null?get("desk.label.joint_operation"):get("desk.label.group")+wing.number()+(plan.commander()?get("desk.label.you_lead"):get("desk.label.task")));
        p.tile(0,1,FieldObjective.route(board,target)+" · "+target.x()+" / "+target.z(),ACTIVE,()->p.focus(target.x(),target.z()));
        p.wrap(plan.summary(),PAPER);
        if(preparing) {
            String status=plan.countdown()>0?get("desk.label.depart_in")+plan.countdown()+get("desk.label.s"):get("desk.label.ready_2")+plan.readyCount()+"/"+plan.total();
            p.tile(0,1,status+(plan.ready()?get("desk.label.cancel_3"):get("desk.label.ready_4")),plan.ready()?DANGER:PRIMARY,
                    ()->p.send(plan.ready()?"muster no":"muster yes"));
        }
        for(int i=0;i<plan.duties().size();i++) {
            int task=i+1;
            String owner=plan.owners().get(i);
            boolean mine=plan.duty()==task;
            p.tile(0,1,FieldObjective.duty(board,i+1)+" · "+(mine?get("desk.label.release"):owner.isEmpty()?get("desk.label.claim"):owner),
                    mine?ACTIVE:owner.isEmpty()?DEFAULT:LOCKED,()->p.send("duty "+(mine?0:task)));
            var cart=board.field().hamlet();
            if(i==1 && cart!=null && HamletGuide.standby(false,preparing,plan.total(),plan.owners())) {
                switch(cart.phase()) {
                    case LOADING -> p.wrap(cart.status(),SEA);
                    case FARM -> {
                        if(cart.marked()!=0)p.wrap(get("desk.label.the_sergeant_awaits_confirmation"),GOLD);
                        else if(cart.aboard()==0)p.wrap(get("desk.label.make_your_choice_by_the_wagon"),SOFT);
                    }
                    default -> {}
                }
            }
        }
        if(plan.duty()>0) {
            var options=board.signalOptions();
            boolean help=options!=null && options.kinds().contains(ru.lastbahmut.campaign.TeamSignals.Kind.HELP)
                    && options.nextSignalTick()<=board.ticks();
            p.tile(0,2,get("desk.label.need_help"),help?DEFAULT:LOCKED,()->p.send("signal help"));
            p.cmd(1,2,get("desk.label.done"),Board.done(target.index(),plan.duty(),plan.duties()));
        }
        if(wing==null) {
            p.wrap(plan.duty()==0?get("desk.label.free_to_act"):get("desk.label.choose_a_free_duty_to_switch"),SOFT);
            return;
        }
        int other=3-wing.number();
        p.line(get("desk.label.group_1")+wing.firstCount()+get("desk.label.people_2"),get("desk.label.group_2")+wing.secondCount()+get("desk.label.people_2"),SEA);
        var route=wing.other();
        p.tile(0,1,get("desk.label.group")+other+" · "+FieldObjective.route(board,route)+" · "+route.x()+" / "+route.z(),DEFAULT,()->p.focus(route.x(),route.z()));
        p.wrap(get("desk.label.shared_reserve")+wing.reserve()+get("desk.label.ties_favour_group")+wing.priority()+".",PAPER);
        if(wing.headquarters()) {
            int next=3-wing.priority();
            p.cmd(0,1,get("desk.label.prioritise_group")+next,"wingpriority "+next);
            if(!wing.shortage().isBlank()) {
                p.wrap(wing.shortage(),RED);
                p.tile(0,1,get("desk.label.review_requests"),DEFAULT,()->p.logistics(1));
            }
        }
        p.wrap(get("desk.label.switch_duty_or_group_at_the_barracks_in"),SOFT);
        p.cmd(0,1,get("desk.label.join_group")+other,"wing "+other);
    }

    void headquarters() {
        var field=board.field();
        var shift=field.firstShift();
        var choices=field.directions();
        boolean preparing=field.workshop().preparation();
        var plan=field.operation();
        var wagon=field.hamlet();
        if(wagon!=null && wagon.near())HamletPanel.draw(p,wagon);
        if(!field.solo())shared(plan,preparing);
        var alarm=plan.defence();
        var request=plan.request();
        if(alarm!=null)p.tile(0,1,alarm.benefit()+" · "+alarm.title(),DANGER,()->p.focus(alarm.x(),alarm.z()));
        if(request!=null) {
            p.key(get("desk.label.nearby_request")+request.id());
            p.tile(0,1,BriefingText.request(request),ACTIVE,()->p.focus(request.x(),request.z()));
            p.wrap(BriefingText.instruction(request,false),PAPER);
            p.wrap(BriefingText.instruction(request,true),SOFT);
            switch(request.kind()) {
                case CART -> p.tile(0,1,get("desk.label.help_convoy"),DEFAULT,()->Minecraft.getInstance().setScreen(new WithdrawalScreen(p.screen)));
                case LOFT,CONVOY,PATROL -> p.tile(0,1,get("desk.label.recon"),DEFAULT,()->p.screen.select(3));
                case SERGEANT -> {
                    p.wrap(get("desk.label.ambulance_3_from_reserve"),GOLD);
                    p.primary(get("desk.label.rescue_sergeant")+request.source(),"rescue "+request.source());
                    p.tile(0,1,get("desk.label.medical"),DEFAULT,()->p.screen.select(4));
                }
                case ARROWS,BANDAGES -> p.tile(0,1,get("desk.label.supply"),DEFAULT,()->p.logistics(1));
                case MISSING,ISOLATED -> p.tile(0,1,get("desk.label.orders"),DEFAULT,()->{
                    p.focus(request.x(),request.z());
                    p.screen.select(0);
                });
                case WORKSHOP -> p.tile(0,1,get("desk.label.shifts_and_orders"),DEFAULT,()->p.logistics(3));
                case CARGO -> p.tile(0,1,get("desk.label.convoys"),DEFAULT,()->p.logistics(2));
                default -> {}
            }
        }
        if(wagon!=null && !wagon.near())HamletPanel.draw(p,wagon);
        if(preparing) {
            p.wrap(get("desk.label.only_the_first_sector_is_open_until_the"),SOFT);
            p.key(get("desk.label.first_strike"));
            p.wrap(get("desk.label.west_quiet_flank_village_timber_east_pat"),PAPER);
            for(var r:choices)route(r);
            var choice=choices.stream().filter(r->r.index()==selected).findFirst().orElse(null);
            if(choice!=null && field.canOpenFront())
                p.tile(0,1,(field.solo()?get("desk.label.start_battle"):get("desk.label.propose"))+FieldObjective.route(board,choice),PRIMARY,()->{
                    p.send("advance "+(choice.index()-3));
                    selected=-1;
                });
            else if(plan.commander())p.wrap(field.solo()?get("desk.label.select_a_line_to_start_early"):
                    get("desk.label.changing_the_objective_resets_readiness"),GOLD);
            if(!field.solo())p.wrap(get("desk.label.the_group_leaves_10_s_after_everyone_agr"),SOFT);
        } else {
            if(shift!=null) {
                p.key(shift.name());
                var recipe=shift.recipe();
                p.wrap(PlanText.name(recipe.product)+" × "+recipe.quantity+get("desk.label.to_rear")+Board.time(shift.seconds()*20L)+get("desk.label.delivery"),PAPER);
                if(shift.blocked().isEmpty())
                    p.primary(get("desk.label.order_batch")+recipe.team+get("desk.label.people_2"),"firstshift "+shift.lane());
                else p.tile(0,1,shift.blocked(),LOCKED,null);
            }
            for(var batch:field.deliveries())firstDelivery(batch);
            var ride=field.transport();
            if(ride.available()) {
                if(ride.aboard())p.wrap(ride.title()+" · "+ride.status(),SEA);
                else {
                    var target=board.marks().stream().filter(m->m.kind().equals("mission")).findFirst().orElse(null);
                    if(target!=null)p.tile(0,1,SoloHud.markLabel(target),ACTIVE,()->p.focus(target.x(),target.z()));
                }
                p.tile(0,1,ride.aboard()?get("desk.label.in_transit_controls"):get("desk.label.select_wagon"),PRIMARY,()->p.screen.select(8));
            }
        }
        if(p.fold(Fold.INDUSTRY,get("desk.label.construction_supplies"))) {
            p.wrap(field.industry(),PAPER);
            p.tile(0,1,get("desk.label.produce_building_materials"),DEFAULT,()->p.logistics(LogisticsScreen.MATERIALS));
        }
        if(!preparing && plan.commander() && p.fold(Fold.CHANGE_TARGET,get("desk.label.change_objective"))) {
            for(var r:choices)route(r);
            var choice=choices.stream().filter(r->r.index()==selected).findFirst().orElse(null);
            if(choice!=null)p.tile(0,1,get("desk.label.new_objective")+FieldObjective.route(board,choice),PRIMARY,()->{
                p.send("objective "+choice.index());
                selected=-1;
                p.screen.scroll=0;
            });
            if(field.solo())p.cmd(0,1,get("desk.label.defer_for_2_min"),"solo next");
        }
        if(!field.solo()) {
            if(!p.fold(Fold.ALLIES,get("desk.label.players")))return;
            for(var ally:board.marks())if(ally.kind().equals("friend")) {
                boolean tracking=SoloHud.tracking(ally.label());
                p.tile(0,1,(tracking?get("desk.label.clear_route_2"):get("desk.label.go_to_ally_2"))+ally.label(),tracking?ACTIVE:DEFAULT,()->{
                    SoloHud.track(tracking?"":ally.label());
                    if(!tracking)p.focus(ally.x(),ally.z());
                });
            }
            return;
        }
        p.key(get("desk.label.escort"));
        var ranks=field.recruitment();
        if(ranks.escort()>0) {
            if(board.squads().contains(ranks.escort()))
                p.cmd(0,1,"№"+ranks.escort()+get("desk.label.follow_me"),"solo escort");
            else p.wrap(get("desk.label.another_commander_controls_the_escort"),SOFT);
        } else {
            String reason=BriefingText.recruitment(ranks,6);
            if(reason.isEmpty())p.cmd(0,1,get("desk.label.recruit_escort_6_people"),"solo escort");
            else p.wrap(reason,GOLD);
        }
        p.tile(0,2,get("desk.label.squads"),DEFAULT,()->p.screen.select(0));
        p.tile(1,2,get("desk.label.crew"),DEFAULT,()->{p.page=1;p.screen.select(1);});
    }

    /** Pick only an available offer. A preview never books a vehicle or estimates travel time. */
    void arrival(int x,int z,boolean objective) {
        var view=board.field().transport();
        if(!view.available())return;
        if(view.aboard()) {
            p.wrap(view.title()+" · "+view.status(),SEA);
            p.tile(0,1,get("desk.label.in_transit_controls"),PRIMARY,()->p.screen.select(8));
            return;
        }
        Option best=null;
        double distance=Double.POSITIVE_INFINITY;
        for(var o:view.options()) {
            if(!o.enabled() || !Boarding.planned(o) && Boarding.find(o,board.offers(),
                    board.campaignId(),board.revision(),board.ticks()).isEmpty())continue;
            double d=objective?Math.hypot(o.destinationX()-x,o.destinationZ()-z):
                    Math.hypot(o.x()-view.x(),o.z()-view.z());
            if(d<distance) {best=o;distance=d;}
        }
        double walk=Math.hypot(x-view.x(),z-view.z());
        if(objective && (best==null || distance>=walk)) {
            p.wrap(get("desk.brief.walk",(int)Math.ceil(walk)),SOFT);
            p.tile(0,1,get("desk.brief.guide"),PRIMARY,()->SoloHud.trackPoint(x,z));
            return;
        }
        if(best==null) {
            p.wrap(view.status(),SOFT);
            p.tile(0,1,get("desk.label.wagon_rides"),DEFAULT,()->p.screen.select(8));
            return;
        }
        var option=best;
        p.wrap(get(objective?"desk.brief.plan":"desk.brief.pickup",(int)Math.ceil(distance)),SEA);
        p.tile(0,1,get("desk.brief.ride")+" · "+option.title(),PRIMARY,()->openTrip(option));
    }

    void openTrip(Option option) {
        p.screen.select(8);
        p.screen.scroll=0;
        showRoute(option);
    }

    Option preview() {
        for(var o:board.field().transport().options())if(o.sameTrip(trip))return o;
        return null;
    }

    private void showRoute(Option ride) {
        trip=ride;
        var map=p.screen.map;
        map.surface();
        double width=Math.abs(ride.destinationX()-ride.x())+120;
        double depth=Math.abs(ride.destinationZ()-ride.z())+120;
        map.lens.near((ride.x()+ride.destinationX())*.5,(ride.z()+ride.destinationZ())*.5,
                Math.max(width,depth*map.w/map.h));
    }

    void road() {
        var view=board.field().transport();
        if(!view.available()) {
            p.wrap(get("desk.label.transport_unavailable"),GOLD);
            return;
        }
        p.key(view.aboard()?get("desk.label.in_transit"):get("desk.label.wagon_rides"));
        if(view.aboard())p.wrap(view.title(),GOLD);
        else if(board.field().solo())p.line(get("desk.label.escort_aboard"),Integer.toString(view.guards()),SEA);
        p.wrap(view.status(),PAPER);
        if(view.aboard() && view.seconds()>=0) {
            p.line(get("desk.label.remaining")+view.remaining()+get("desk.label.m"),get("desk.label.guards")+view.guards(),SEA);
            if(view.seconds()>0)p.label(get("desk.label.arrival")+Board.time(view.seconds()*20L),SOFT);
        }
        // The selected route stays above the fold after opening it from the map or briefing.
        var selected=preview();
        var rows=view.options();
        if(!view.aboard() && selected!=null) {
            var ordered=new java.util.ArrayList<>(rows);
            ordered.remove(selected);
            ordered.addFirst(selected);
            rows=ordered;
        }
        for(var option:rows) {
            if(view.aboard()) {
                p.tile(0,1,option.title(),option.enabled()?PRIMARY:LOCKED,()->p.send(option.booking()));
                p.wrap(option.detail(),SOFT);
                continue;
            }
            boolean active=option.sameTrip(trip);
            p.tile(0,1,option.title(),active?ACTIVE:DEFAULT,()->{
                showRoute(option);
                p.screen.scroll=0;
            });
            if(active || !option.enabled())p.wrap(option.detail(),active?PAPER:SOFT);
            if(active) {
                p.line(get("desk.label.from")+option.x()+" / "+option.z(),get("desk.label.to")+option.destinationX()+" / "+option.destinationZ(),GOLD);
                if(!option.enabled())continue;
                var frame=board;
                var offer=Boarding.find(option,frame.offers(),
                        frame.campaignId(),frame.revision(),frame.ticks());
                if(offer.isPresent()) {
                    p.tile(0,1,get("desk.label.board"),PRIMARY,()->{
                        if(board!=frame && (board.revision()!=frame.revision()
                                || !board.campaignId().equals(frame.campaignId())))return;
                        net.minecraft.client.Minecraft.getInstance().setScreen(new RideScreen(option,offer.get()));
                    });
                } else if(Boarding.planned(option))
                    p.primary(get("desk.label.depart"),option.booking());
                else p.wrap(get("map.route.pending"),GOLD);
            }
        }
        if(!view.aboard() && preview()==null) {
            p.wrap(trip==null?get("desk.label.select_a_trip_to_preview_its_route"):get("desk.label.trip_changed_select_again"),GOLD);
            trip=null;
        }
        p.tile(0,1,get("desk.label.back_to_hq"),DEFAULT,()->p.screen.select(7));
    }
}

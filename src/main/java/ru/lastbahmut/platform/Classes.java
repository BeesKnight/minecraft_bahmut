package ru.lastbahmut.platform;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.entity.player.ArrowLooseEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import ru.lastbahmut.api.Board;

/** A class is granted by the match, never inferred from an item picked up on the ground. */
final class Classes {
    private static int ammunition(String kit) {
        return kit.equals("sniper") || kit.equals("archer") ? 64 : 0;
    }
    private static int count(ServerPlayer p,Item item) {
        return p.getInventory().countItem(item);
    }
    private static void cap(ServerPlayer p, Item item, int limit) {
        int remove=count(p,item)-limit;
        for(int i=0;remove>0 && i<p.getInventory().getContainerSize();i++) {
            var stack=p.getInventory().getItem(i);
            if(stack.is(item)) remove-=p.getInventory().removeItem(i,remove).getCount();
        }
    }

    static boolean near(ServerPlayer p,Match m) {
        var at=m.map.point("barracks");
        return m.campaign.armoryOpen() && p.distanceToSqr(at.x(),at.y(),at.z())<=144;
    }
    static String exchange(ServerPlayer p,Match m,Match.Member me,String kit) {
        if(!Board.KITS.contains(kit))return "Неизвестный класс.";
        if(kit.equals(me.kit) && !me.basicKit)return "Этот набор уже выдан.";
        if(me.down>0 || me.respawn>0 || me.needsRestore || p.isSpectator() || !p.isAlive() || p.containerMenu!=p.inventoryMenu
                || !p.inventoryMenu.getCarried().isEmpty())return "Закройте инвентарь.";
        if(Medics.busy(m,Match.id(p)) || p.isPassenger() || m.s.transport.aboard(p))return "Сначала завершите помощь или поездку.";
        var at=m.map.point("barracks");
        var c=m.campaign;
        if(!near(p,m))
            return "Для обмена нужен доступ к казарме · "+at.x()+" / "+at.z();
        if(!kit.equals("officer") && c.squads(Match.id(p)).size()>3)
            return "Передайте или демобилизуйте лишние отряды. Без офицера доступно три.";
        boolean intact=!me.basicKit && !p.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
            && count(p,switch(me.kit) {
                case "sniper" -> Items.BOW;
                case "archer" -> Items.CROSSBOW;
                case "viking" -> Items.IRON_AXE;
                case "scout" -> Items.STONE_SWORD;
                default -> Items.IRON_SWORD;
            })>0;
        int food=count(p,Items.BREAD);
        int arrows=count(p,Items.ARROW);
        for(var item:p.getInventory().items) {
            if(item.is(Items.CROSSBOW) && net.minecraft.world.item.CrossbowItem.isCharged(item))arrows++;
        }
        arrows=Math.min(64,arrows);
        // Keep unused specialist supplies at the barracks for this life only.
        int paper=me.sparePaper+count(p,Items.PAPER);
        int medicine=me.spareMedicine+count(p,Items.HONEY_BOTTLE);
        int charges=me.spareCharges+count(p,Items.FIRE_CHARGE);
        if(kit.equals("medic") && !me.medicIssued) {
            paper=Math.max(paper,8);
            medicine=Math.max(medicine,4);
        }
        if(kit.equals("sapper") && !me.chargeIssued)charges=Math.max(charges,1);
        if(!c.exchangeKit(intact,arrows,ammunition(kit)))
            return "Арсенал · комплектов "+c.kits()+", стрел "+c.arrows()+". Пополните запасы или выберите ближний бой.";
        p.stopUsingItem();
        me.aimedAt=-1;
        me.rageEnd=0;
        me.kit=kit;
        me.basicKit=false;
        Participants.equip(p,kit);
        cap(p,Items.BREAD,food);
        cap(p,Items.PAPER,paper);
        cap(p,Items.HONEY_BOTTLE,medicine);
        cap(p,Items.FIRE_CHARGE,charges);
        me.sparePaper=paper-count(p,Items.PAPER);
        me.spareMedicine=medicine-count(p,Items.HONEY_BOTTLE);
        me.spareCharges=charges-count(p,Items.FIRE_CHARGE);
        recordIssue(me);
        p.inventoryMenu.broadcastChanges();
        c.setOfficer(Match.id(p),kit.equals("officer"));
        return "Арсенал · "+Board.ROLES.get(Board.KITS.indexOf(kit))+" · осталось комплектов "+c.kits();
    }

    static void recordIssue(Match.Member me) {
        me.medicIssued |= me.kit.equals("medic");
        me.chargeIssued |= me.kit.equals("sapper");
    }

    static void reissue(ServerPlayer p,Match m,Match.Member me) {
        me.medicIssued=me.chargeIssued=false;
        me.sparePaper=me.spareMedicine=me.spareCharges=0;
        me.rageEnd=0;
        me.basicKit=!m.campaign.exchangeKit(false,0,ammunition(me.kit));
        if(me.basicKit) {
            p.getInventory().clearContent();
            for(Item item:new Item[]{Items.STONE_SWORD,Items.IRON_SHOVEL,Items.IRON_AXE,Items.PAPER})
                p.getInventory().add(new ItemStack(item));
            p.getInventory().add(new ItemStack(Items.BREAD,2));
            p.inventoryMenu.broadcastChanges();
            p.sendSystemMessage(Component.translatable("lastbahmut.04.kit.reserve"));
        } else recordIssue(me);
        m.campaign.setOfficer(Match.id(p),!me.basicKit && me.kit.equals("officer"));
    }

    static Match.Member available(ServerPlayer p, Match m) {
        Match.Member me=m.s.team.get(Match.id(p));
        return me!=null && !p.isSpectator() && p.isAlive()
            && me.down==0 && me.respawn==0 && !me.needsRestore && !p.isPassenger() && m.campaign!=null
            && m.active() && !m.s.paused && !m.s.stalled && !m.campaign.paused() && !m.campaign.finished()
            && !m.s.transport.aboard(p) && (m.s.arrival==null || !m.s.arrival.protectedPlayer(p)) ? me : null;
    }
    static Match.Member participant(ServerPlayer p, Match m) {
        var me=available(p,m);
        return me!=null && m.campaign.preparationLeft()==0?me:null;
    }
    static Match.Member active(ServerPlayer p, Match m, String kit) {
        var me=participant(p,m);
        return me!=null && me.role().equals(kit)?me:null;
    }
    static void draw(ServerPlayer player,Match match) {
        if(player.isUsingItem() && player.getUseItem().is(Items.BOW) && player.getTicksUsingItem()==35
                && active(player,match,"sniper")!=null) {
            player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP,SoundSource.PLAYERS,.32f,1.8f);
            Skirmish.notice(player,ru.lastbahmut.api.FieldCue.DRAW);
        }
    }

    static void loose(ArrowLooseEvent e) {
        if(!(e.getEntity() instanceof ServerPlayer p) || !p.level().dimension().equals(MatchServer.FRONT)
            || e.isCanceled() || !e.hasAmmo() || !e.getBow().is(Items.BOW) || e.getCharge()<35)return;
        var me=active(p,Match.of(p.serverLevel()),"sniper");
        if(me!=null)me.aimedAt=p.level().getGameTime();
    }
    static void shot(AbstractArrow arrow,Match m) {
        if(!(arrow.getOwner() instanceof ServerPlayer p))return;
        var me=active(p,m,"sniper");
        if(me==null || me.aimedAt!=p.level().getGameTime())return;
        me.aimedAt=-1;
        arrow.setBaseDamage(arrow.getBaseDamage()*1.35);
        p.displayClientMessage(Component.translatable("lastbahmut.04.combat.aimed").withColor(0xFFAA00),true);
    }
    static void charge(PlayerInteractEvent.RightClickBlock e) {
        if(!(e.getEntity() instanceof ServerPlayer p) || !p.level().dimension().equals(MatchServer.FRONT)
                || e.isCanceled() || !e.getItemStack().is(Items.FIRE_CHARGE))return;
        // Never allow the block interaction to fall through to vanilla ignition.
        e.setCancellationResult(InteractionResult.SUCCESS);
        e.setCanceled(true);
        if(e.getHand()!=InteractionHand.MAIN_HAND || FieldUse.busy(p))return;
        var level=p.serverLevel();
        var m=Match.of(level);
        var at=e.getPos();
        if(active(p,m,"sapper")==null || !p.canInteractWithBlock(at,1)
                || at.getX()<0 || at.getX()>=m.map.width() || at.getZ()<0 || at.getZ()>=m.map.length()
                || Math.abs(at.getY()-m.map.feet(at.getX(),at.getZ())-1)>5)return;
        if(ru.lastbahmut.maps.Workstations.at(m.map,at.getX(),at.getY(),at.getZ())!=null)return;
        if(m.s.works.siege.breach(level,m,at.getX(),at.getZ(),true)) {
            e.getItemStack().shrink(1);
            level.playSound(null,at,SoundEvents.GENERIC_EXPLODE.value(),SoundSource.BLOCKS,1,.9f);
            p.displayClientMessage(Component.translatable("lastbahmut.04.combat.charge").withColor(0xFFAA00),true);
        } else p.displayClientMessage(Component.translatable("lastbahmut.04.combat.target"),true);
    }
}

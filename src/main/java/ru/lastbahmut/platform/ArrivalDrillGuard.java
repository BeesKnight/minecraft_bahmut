package ru.lastbahmut.platform;

import java.util.function.Function;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.ArrowLooseEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import ru.lastbahmut.arrival.drill.DrillRound.Lane;

/** Install once after the station's block-use listener. Resolve the current server's live yard lazily. */
public final class ArrivalDrillGuard {
    private ArrivalDrillGuard() {}

    private static boolean station(Entity entity) {
        return !entity.level().isClientSide && entity.level().dimension().equals(ArrivalStation.STATION);
    }

    private static boolean trainee(Entity entity) {
        return entity instanceof ServerPlayer player && station(player) && Participants.enrolled(player);
    }

    public static void register(IEventBus bus, Function<MinecraftServer, ArrivalDrills> yard) {
        bus.addListener((PlayerInteractEvent.RightClickBlock event) -> {
            if (predicting(event)) {
                event.setCancellationResult(InteractionResult.SUCCESS);
                event.setCanceled(true);
                return;
            }
            if (!(event.getEntity() instanceof ServerPlayer player) || !trainee(player)) return;
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
            use(yard, player, event.getHand());
        });
        // Both event types must be blocked. Armor stands can swap equipment in interactAt.
        bus.addListener((PlayerInteractEvent.EntityInteractSpecific event) -> {
            if (predicting(event)) {
                // PASS lets an offhand shield rise instead of predicting an armor exchange.
                event.setCancellationResult(InteractionResult.PASS);
                event.setCanceled(true);
                return;
            }
            if (!(event.getEntity() instanceof ServerPlayer player) || !trainee(player)) return;
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
            use(yard, player, event.getHand());
        });
        bus.addListener((PlayerInteractEvent.EntityInteract event) -> {
            if (predicting(event)) {
                // PASS lets an offhand shield rise instead of predicting an armor exchange.
                event.setCancellationResult(InteractionResult.PASS);
                event.setCanceled(true);
                return;
            }
            if (!(event.getEntity() instanceof ServerPlayer player) || !trainee(player)) return;
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
            use(yard, player, event.getHand());
        });
        bus.addListener((PlayerInteractEvent.RightClickItem event) -> {
            if (predicting(event)) {
                var item = event.getItemStack();
                if (ArrivalKits.training(item) && (item.is(Items.BOW)
                        || item.is(Items.SHIELD) || item.is(Items.IRON_SWORD))) return;
                event.setCancellationResult(InteractionResult.SUCCESS);
                event.setCanceled(true);
                return;
            }
            if (!(event.getEntity() instanceof ServerPlayer player) || !trainee(player)) return;
            var drills = yard.apply(player.serverLevel().getServer());
            var stack = event.getItemStack();
            if (drills != null && drills.issued(player, stack)) {
                if (stack.is(Items.BOW) && drills.practicing(player, Lane.BOW)) return;
                if ((stack.is(Items.SHIELD) || stack.is(Items.IRON_SWORD))
                        && drills.practicing(player, Lane.MELEE)) return;
            }
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
            if (drills != null && event.getHand() == InteractionHand.MAIN_HAND) drills.use(player);
        });
        bus.addListener((ArrowLooseEvent event) -> {
            if (!(event.getEntity() instanceof ServerPlayer player) || !trainee(player)) return;
            event.setCanceled(true);
            var drills = yard.apply(player.serverLevel().getServer());
            if (drills != null && event.hasAmmo() && event.getBow().is(Items.BOW) && drills.issued(player, event.getBow()))
                drills.release(player, event.getCharge());
        });
        bus.addListener((AttackEntityEvent event) -> {
            if (!(event.getEntity() instanceof ServerPlayer player) || !trainee(player)) return;
            event.setCanceled(true);
            var drills = yard.apply(player.serverLevel().getServer());
            if (drills != null) drills.strike(player, event.getTarget());
        });
        bus.addListener((PlayerContainerEvent.Open event) -> {
            if (event.getEntity() instanceof ServerPlayer player && trainee(player)
                    && event.getContainer() != player.inventoryMenu) player.closeContainer();
        });
        bus.addListener((ItemTossEvent event) -> {
            var stack = event.getEntity().getItem();
            if (event.getPlayer() instanceof ServerPlayer player && trainee(player)) {
                event.setCanceled(true);
                // Toss already removed the stack. Return that same stack once, never mint a replacement.
                var drills = yard.apply(player.serverLevel().getServer());
                if (ArrivalKits.owned(player, stack)
                        && (!ArrivalKits.training(stack) || drills != null && drills.issued(player, stack))) {
                    player.getInventory().add(stack);
                    player.inventoryMenu.broadcastFullState();
                }
            } else if (ArrivalKits.temporary(stack)) event.setCanceled(true);
        });
        bus.addListener((ItemEntityPickupEvent.Pre event) -> {
            if (trainee(event.getPlayer()) || ArrivalKits.temporary(event.getItemEntity().getItem()))
                event.setCanPickup(TriState.FALSE);
        });
        bus.addListener((EntityJoinLevelEvent event) -> {
            if (event.getLevel().isClientSide()) return;
            var entity = event.getEntity();
            if (entity instanceof ItemEntity item && ArrivalKits.temporary(item.getItem())) event.setCanceled(true);
            if (!station(entity)) return;
            // Do not reconstitute an interrupted attempt on chunk load. The uniform is fitted on login.
            boolean prop = entity.getTags().contains(ArrivalDrillProps.TAG);
            boolean wild = entity instanceof Mob && !prop && !entity.getTags().contains(ArrivalStation.TAG);
            if ((event.loadedFromDisk() && prop) || entity instanceof Projectile || wild) event.setCanceled(true);
        });
        bus.addListener((LivingIncomingDamageEvent event) -> {
            if (trainee(event.getEntity()) || event.getEntity().getTags().contains(ArrivalDrillProps.TAG))
                event.setCanceled(true);
        });
        bus.addListener((LivingDeathEvent event) -> {
            if (!(event.getEntity() instanceof ServerPlayer player) || !trainee(player)) return;
            event.setCanceled(true);
            player.setHealth(player.getMaxHealth());
            var drills = yard.apply(player.serverLevel().getServer());
            if (drills != null) drills.cancel(player);
        });
        bus.addListener((LivingDropsEvent event) -> {
            if (trainee(event.getEntity()) || event.getEntity().getTags().contains(ArrivalDrillProps.TAG))
                event.setCanceled(true);
        });
        bus.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> {
            if (event.getFrom().equals(ArrivalStation.STATION) && event.getEntity() instanceof ServerPlayer player)
                leave(yard, player);
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player && station(player)) leave(yard, player);
        });
        bus.addListener((PlayerEvent.Clone event) -> {
            if (event.getOriginal() instanceof ServerPlayer previous && station(previous)) {
                leave(yard, previous);
                if (event.getEntity() instanceof ServerPlayer replacement) ArrivalKits.removePractice(replacement);
            }
        });
    }

    private static void leave(Function<MinecraftServer, ArrivalDrills> yard, ServerPlayer player) {
        var drills = yard.apply(player.serverLevel().getServer());
        if (drills != null) drills.leave(player);
        ArrivalKits.removePractice(player);
    }

    /** Suppress vanilla predictions in the dedicated station without referencing physical client classes. */
    private static boolean predicting(PlayerInteractEvent event) {
        return event.getLevel().isClientSide() && event.getLevel().dimension().equals(ArrivalStation.STATION);
    }

    private static void use(Function<MinecraftServer, ArrivalDrills> yard, ServerPlayer player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) return;
        var drills = yard.apply(player.serverLevel().getServer());
        if (drills != null) drills.use(player);
    }
}

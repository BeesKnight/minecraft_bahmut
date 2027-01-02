package ru.lastbahmut.platform;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.util.function.Function;

/** Handlers for 06 to install before the usual field listeners. No static server or player cache. */
final class ArrivalGuard {
    private final Function<MinecraftServer, ArrivalCoordinator> current;

    private ArrivalGuard(Function<MinecraftServer, ArrivalCoordinator> current) {
        this.current = current;
    }

    private ArrivalCoordinator of(ServerPlayer p) { return current.apply(p.serverLevel().getServer()); }

    private boolean protectedActor(Entity actor) {
        if (!(actor instanceof ServerPlayer p)) return false;
        var coordinator = of(p);
        return coordinator != null && coordinator.protectedPlayer(p);
    }

    private <E extends PlayerInteractEvent & ICancellableEvent> void block(E event) {
        if (protectedActor(event.getEntity())) event.setCanceled(true);
    }

    private void use(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var coordinator = of(p);
        if (coordinator == null) return;
        if (coordinator.protectedPlayer(p)) {
            block(event);
            return;
        }
        if (event.getHand() == InteractionHand.MAIN_HAND && coordinator.interact(p, event.getPos())) {
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
    }

    static void register(IEventBus bus, Function<MinecraftServer, ArrivalCoordinator> current) {
        var guard = new ArrivalGuard(current);
        bus.addListener(guard::use);
        bus.addListener((PlayerInteractEvent.RightClickItem e) -> guard.block(e));
        bus.addListener((PlayerInteractEvent.EntityInteractSpecific e) -> guard.block(e));
        bus.addListener((PlayerInteractEvent.EntityInteract e) -> guard.block(e));
        bus.addListener((PlayerInteractEvent.LeftClickBlock e) -> {
            if (guard.protectedActor(e.getEntity())) e.setCanceled(true);
        });
        bus.addListener((BlockEvent.BreakEvent e) -> {
            if (e.getPlayer().level().dimension().equals(ArrivalStation.STATION)
                    || guard.protectedActor(e.getPlayer())) e.setCanceled(true);
        });
        bus.addListener((AttackEntityEvent e) -> {
            if (guard.protectedActor(e.getEntity()) || guard.protectedActor(e.getTarget())) e.setCanceled(true);
        });
        bus.addListener((LivingIncomingDamageEvent e) -> {
            if (guard.protectedActor(e.getEntity()) || guard.protectedActor(e.getSource().getEntity()))
                e.setCanceled(true);
        });
        bus.addListener((LivingEntityUseItemEvent.Start e) -> {
            if (guard.protectedActor(e.getEntity())) e.setCanceled(true);
        });
        bus.addListener((EntityMountEvent e) -> {
            if (e.getEntityMounting() instanceof ServerPlayer p) {
                var coordinator = guard.of(p);
                if (coordinator != null && coordinator.blockSeatChange(p)) e.setCanceled(true);
            }
        });
        bus.addListener((EntityJoinLevelEvent e) -> {
            if (!e.getLevel().isClientSide() && e.getEntity() instanceof Projectile shot
                    && guard.protectedActor(shot.getOwner())) e.setCanceled(true);
        });
        bus.addListener((PlayerEvent.Clone e) -> {
            if (e.getOriginal() instanceof ServerPlayer before && e.getEntity() instanceof ServerPlayer after)
                ArrivalSession.clonePlayer(before, after);
        });
        ArrivalDrillGuard.register(bus, server -> {
            var coordinator = current.apply(server);
            return coordinator == null ? null : coordinator.drills();
        });
    }
}

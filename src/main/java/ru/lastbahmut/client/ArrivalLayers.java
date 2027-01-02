package ru.lastbahmut.client;

import java.util.ArrayDeque;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.TutorialToast;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.ToastAddEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import ru.lastbahmut.client.arrival.ArrivalClient;

/** Keep the journey visible without changing player options or suppressing chat and subtitles. */
final class ArrivalLayers {
    private static final Set<net.minecraft.resources.ResourceLocation> HIDDEN=Set.of(
            VanillaGuiLayers.PLAYER_HEALTH,VanillaGuiLayers.FOOD_LEVEL,VanillaGuiLayers.HOTBAR,
            VanillaGuiLayers.CROSSHAIR,VanillaGuiLayers.ARMOR_LEVEL,VanillaGuiLayers.EXPERIENCE_BAR,
            VanillaGuiLayers.EXPERIENCE_LEVEL,VanillaGuiLayers.SELECTED_ITEM_NAME,
            VanillaGuiLayers.VEHICLE_HEALTH,VanillaGuiLayers.JUMP_METER,VanillaGuiLayers.OVERLAY_MESSAGE);
    private static final ArrayDeque<TutorialToast> deferred=new ArrayDeque<>();

    private ArrivalLayers() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener((RenderGuiLayerEvent.Pre event)->{
            if(ArrivalClient.inScene() && HIDDEN.contains(event.getName()))event.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((RenderHandEvent event)->{
            if(ArrivalClient.inScene())event.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener((ToastAddEvent event)->{
            if(ArrivalClient.inScene() && event.getToast() instanceof TutorialToast tutorial) {
                // Repeated updates of the same lesson must not replay it several times on landing.
                if(!deferred.contains(tutorial))deferred.addLast(tutorial);
                event.setCanceled(true);
            }
        });
    }

    static void restore() {
        if(ArrivalClient.inScene())return;
        while(!deferred.isEmpty())Minecraft.getInstance().getToasts().addToast(deferred.removeFirst());
    }
}

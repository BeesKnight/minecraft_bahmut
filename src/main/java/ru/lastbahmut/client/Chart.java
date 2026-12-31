package ru.lastbahmut.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import ru.lastbahmut.api.Board.Mark;
import ru.lastbahmut.maps.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static ru.lastbahmut.client.Ink.*;

/** Only static cartography is cached. Never cache another player's intelligence or world state here. */
final class Chart {
    private static final Map<String,Chart> CACHE=new HashMap<>();
    static Chart get(String id) { return CACHE.computeIfAbsent(id,Chart::new); }
    static void preload(String profile) {
        if(profile==null || profile.isBlank()) return;
        switch(profile) {
            case "mill","blitz","normal","long" -> get(profile);
        }
    }
    static void release() {
        for(var c:CACHE.values()) {
            c.disposed=true;
            if(c.texture!=null) Minecraft.getInstance().getTextureManager().release(c.texture);
        }
        CACHE.clear();
    }
    final BattleMap map;
    final List<Mark> sites=new ArrayList<>();
    private record Sheet(NativeImage image,Atlas.Ground mask) {}
    private volatile boolean disposed;
    private ResourceLocation texture;
    Atlas.Ground atlas=Atlas.Ground.EMPTY;
    private Chart(String profile) {
        map=BattleMap.load(profile);
        add("bridge","Мост","bridge"); add("hospital","Госпиталь","hospital");
        add("mill","Мельница","mill"); add("fort","Крепость","base"); add("citadel","Цитадель","base");
        if(profile.equals("mill")){
            add("yard","Погрузка","crate");add("ward","Приёмка","crate");
            add("westA","Объезд","point");add("westB","Развилка","point");
            add("waypost","Застава","base");add("outpost","Редут","base");
            add("guard","Дозор","base");add("ferry","Переправа","point");
            add("battery","Батарея","work");
        }
        add("farm","Ферма","point"); add("store","Склад","crate"); add("barracks","Казарма","base");
        add("bunker","Бункер","base"); add("workshop","Полковая кузница","work");
        add("farmEast","Восточная ферма","point"); add("sawmill","Лесопилка","work");
        add("village","Деревня","point"); add("ruin","Развалины","point");
        add("bakery","Пекарня","point"); add("quarry","Карьер","work"); add("coal","Уголь","work");
        add("mine","Рудник","work"); add("arsenal","Арсенал","crate");
        add("ironworks","Железоделательный завод","work"); add("stronghold","Форт","base");
        add("fieldHospital","Лазарет","hospital"); add("cityHospital","Госпиталь","hospital");
        add("cityStore","Городской склад","crate"); add("passMine","Шахта","work");
        if(profile.equals("long")) {
            for(String id:List.of("cityForge","largeSawmill","foundry","lineWest","lineEast","gunWest",
                    "gunEast","outworks","enemyBunker","enemyBarracks","enemyStore","necropolis"))
                add(id,ru.lastbahmut.maps.Workstations.title(id),"work");
        }
        add("passWest","Перевал","point"); add("siege","Осадный цех","work");
        var client=Minecraft.getInstance();
        CompletableFuture.supplyAsync(this::prepare)
                .thenAcceptAsync(this::upload,client)
                .exceptionally(error->{
                    com.mojang.logging.LogUtils.getLogger().error("Atlas preparation failed for {}",profile,error);
                    return null;
                });
    }
    private void add(String key,String label,String kind) {
        var p=map.points().get(key);
        if(p!=null) sites.add(new Mark(p.x(),p.z(),label,kind.equals("hospital")?SEA:PAPER,kind));
    }
    /** The worker owns both buffers until it hands the native pixels to the client thread. */
    private Sheet prepare() {
        if(disposed) return null;
        Atlas data=Atlas.render(map);
        if(disposed) return null;
        NativeImage pixels=new NativeImage(data.width(),data.height(),false);
        try {
            int[] rgb=data.pixels();
            int i=0;
            for(int z=0;z<data.height();z++) for(int x=0;x<data.width();x++) {
                int c=rgb[i++];
                pixels.setPixelRGBA(x,z,(c&0xff00ff00)|((c&255)<<16)|((c>>>16)&255));
            }
            return new Sheet(pixels,data.ground());
        } catch(Throwable error) {
            pixels.close();
            throw error;
        }
    }

    private void upload(Sheet sheet) {
        if(sheet==null) return;
        if(disposed) {
            sheet.image.close();
            return;
        }
        DynamicTexture surface=null;
        try {
            var location=ResourceLocation.fromNamespaceAndPath("lastbahmut","atlas/"+map.id());
            surface=new DynamicTexture(sheet.image);
            Minecraft.getInstance().getTextureManager().register(location,surface);
            atlas=sheet.mask;
            texture=location;
        } catch(Throwable error) {
            if(surface==null) sheet.image.close();
            else surface.close();
            throw error;
        }
    }

    boolean ready() { return texture!=null && !disposed; }
    void draw(GuiGraphics g,int x,int y,int w,int h) {
        if(!ready()) return;
        g.flush();
        g.blit(texture,x,y,w,h,0f,0f,map.width(),map.length(),map.width(),map.length());
    }
}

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
import ru.lastbahmut.client.ui.Texts;
import ru.lastbahmut.client.cartography.PrintedLevel;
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
    private final List<Mark> sites=new ArrayList<>();
    private net.minecraft.locale.Language language;
    List<Mark> sites() {
        var current=net.minecraft.locale.Language.getInstance();
        if(current!=language) {
            sites.clear();
            loadSites(map.id());
            language=current;
        }
        return sites;
    }
    private void loadSites(String profile) {
        add("bridge","bridge"); add("hospital","hospital");
        add("mill","mill"); add("fort","base"); add("citadel","base");
        if(profile.equals("mill")){
            add("yard","crate");add("ward","crate");
            add("westA","point");add("westB","point");
            add("waypost","base");add("outpost","base");
            add("guard","base");add("ferry","point");
            add("battery","work");
        }
        add("farm","point"); add("store","crate"); add("barracks","base");
        add("bunker","base"); add("workshop","work");
        add("farmEast","point"); add("sawmill","work");
        add("village","point"); add("ruin","point");
        add("bakery","point"); add("quarry","work"); add("coal","work");
        add("mine","work"); add("arsenal","crate");
        add("ironworks","work"); add("stronghold","base");
        add("fieldHospital","hospital"); add("cityHospital","hospital");
        add("cityStore","crate"); add("passMine","work");
        if(profile.equals("long")) {
            for(String id:List.of("cityForge","largeSawmill","foundry","lineWest","lineEast","gunWest",
                    "gunEast","outworks","enemyBunker","enemyBarracks","enemyStore","necropolis"))
                add(id,"work");
        }
        add("passWest","point"); add("siege","work");
    }
    record Ladder(int x,int z,int low,int high) {}
    List<Ladder> ladders=List.of();
    private record Sheet(NativeImage image,Atlas.Ground mask,List<Ladder> ladders,MapPlan plan) {}
    private MapPlan plan;
    private PrintedLevel section;
    private int sectionY;
    PrintedLevel section(int y) {
        if(section==null || sectionY!=y) {
            section=new PrintedLevel(plan,y);
            sectionY=y;
        }
        return section;
    }

    /** Printed access symbols, never a promise that an entrance is still passable. */
    private static List<Ladder> access(MapPlan plan) {
        var result=new LinkedHashMap<Long,Ladder>();
        for(var f:plan.fills())switch(f.tile()) {
            case LADDER_NORTH,LADDER_EAST,LADDER_SOUTH,LADDER_WEST -> {
                for(int x=f.x();x<f.x()+f.dx();x++)for(int z=f.z();z<f.z()+f.dz();z++) {
                    var ladder=new Ladder(x,z,f.y(),f.y()+f.dy()-1);
                    result.merge(((long)x<<32)|(z&0xffffffffL),ladder,
                            (a,b)->new Ladder(a.x,a.z,Math.min(a.low,b.low),Math.max(a.high,b.high)));
                }
            }
            default -> {}
        }
        return List.copyOf(result.values());
    }
    private volatile boolean disposed;
    private ResourceLocation texture;
    Atlas.Ground atlas=Atlas.Ground.EMPTY;
    private Chart(String profile) {
        map=BattleMap.load(profile);
        var client=Minecraft.getInstance();
        CompletableFuture.supplyAsync(this::prepare)
                .thenAcceptAsync(this::upload,client)
                .exceptionally(error->{
                    com.mojang.logging.LogUtils.getLogger().error("Atlas preparation failed for {}",profile,error);
                    return null;
                });
    }
    private void add(String key,String kind) {
        var p=map.points().get(key);
        if(p!=null) sites.add(new Mark(p.x(),p.z(),Texts.get("map.site."+key.toLowerCase(Locale.ROOT)),kind.equals("hospital")?SEA:PAPER,kind));
    }
    /** The worker owns both buffers until it hands the native pixels to the client thread. */
    private Sheet prepare() {
        if(disposed) return null;
        var plan=MapPlan.forMap(map);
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
            return new Sheet(pixels,data.ground(),access(plan),plan);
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
            ladders=sheet.ladders;
            plan=sheet.plan;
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

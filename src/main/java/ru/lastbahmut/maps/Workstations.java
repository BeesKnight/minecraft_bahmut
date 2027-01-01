package ru.lastbahmut.maps;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** Furniture is addressed in local building coordinates, just like Structures. */
public final class Workstations {
    public record Stop(String id,String kind,String label,int x,int y,int z,MapPlan.Tile tile) {}
    private record Pos(int x,int y,int z) {}
    private static final Map<String,Map<Pos,Stop>> CACHE=new ConcurrentHashMap<>();
    private Workstations() {}

    public static Stop at(BattleMap map,int x,int y,int z) {
        return CACHE.computeIfAbsent(map.id(),key->index(map)).get(new Pos(x,y,z));
    }
    private static Map<Pos,Stop> index(BattleMap map) {
        var result=new java.util.HashMap<Pos,Stop>();
        for(var s:all(map))result.put(new Pos(s.x,s.y,s.z),s);
        return Map.copyOf(result);
    }
    public static String hint(String profile,int x,int y,int z) {
        var station=at(profile,x,y,z);
        return station==null?"":"ПКМ · "+station.label();
    }
    public static Stop at(String profile,int x,int y,int z) {
        if(!"long".equals(profile) && !"blitz".equals(profile) && !"normal".equals(profile))return null;
        return CACHE.computeIfAbsent(profile,key->index(BattleMap.load(key))).get(new Pos(x,y,z));
    }
    public static String title(String id) {
        return switch(id) {
            case "workshop" -> "Полковая кузница";
            case "ironworks" -> "Железоделательный завод";
            case "cityForge" -> "Городская кузница";
            case "foundry" -> "Литейный двор";
            case "siege" -> "Осадная мастерская";
            case "farm" -> "Зерновая ферма";
            case "farmEast" -> "Восточная ферма";
            case "mill" -> "Мельница";
            case "bakery" -> "Пекарня";
            case "sawmill" -> "Лесопилка";
            case "largeSawmill" -> "Большая лесопилка";
            case "quarry" -> "Каменоломня";
            case "mine" -> "Рудник";
            case "passMine" -> "Рудник перевала";
            case "coal" -> "Угольная шахта";
            case "barracks" -> "Казарма";
            case "enemyBarracks" -> "Казарма цитадели";
            case "village" -> "Сельская управа";
            case "bunker" -> "Бункер гарнизона";
            case "enemyBunker" -> "Бункер цитадели";
            case "stronghold" -> "Опорный пункт";
            case "outworks" -> "Передовое укрепление";
            case "lineWest" -> "Западный редут";
            case "lineEast" -> "Восточный редут";
            case "gunWest" -> "Западная батарея";
            case "gunEast" -> "Восточная батарея";
            case "hospital" -> "Полковой госпиталь";
            case "fieldHospital" -> "Полевой госпиталь";
            case "cityHospital" -> "Городской госпиталь";
            case "fort" -> "Выдача в крепости";
            case "store" -> "Районный склад";
            case "cityStore" -> "Городской склад";
            case "enemyStore" -> "Склад цитадели";
            case "crossingTower" -> "Южный пост моста";
            case "crossingTower2" -> "Северный пост моста";
            case "passWest" -> "Западная дозорная";
            case "passEast" -> "Восточная дозорная";
            case "necropolis" -> "Некрополь";
            case "citadel" -> "Цитадель";
            case "arsenal" -> "Арсенал";
            case "camp" -> "Походный лагерь";
            case "city" -> "Городские руины";
            case "ruin" -> "Развалины";
            default -> "Полевой пост";
        };
    }

    private static void place(List<Stop> out,BattleMap.Site site,MapPlan.Tile tile,int dx,int dy,int dz) {
        for(int i=0;i<site.rotation();i++) { int t=dx;dx=-dz;dz=t; }
        var p=site.at().offset(dx,dy,dz);
        out.add(new Stop(site.id(),site.kind(),title(site.id()),p.x(),p.y(),p.z(),tile.rotated(site.rotation())));
    }

    public static List<Stop> all(BattleMap map) {
        var out=new ArrayList<Stop>();
        if(map.sectors()==0)return List.of();
        for(var s:map.sites())switch(s.kind()) {
            case "smith" -> {
                place(out,s,BLAST_FURNACE,3,0,-2);
                place(out,s,FURNACE,4,0,-2);
                place(out,s,FURNACE,3,1,-2);
                place(out,s,COPPER_GRATE,4,1,-2);
                place(out,s,ANVIL,1,0,-2);
                place(out,s,SMITHING_TABLE,-4,0,-2);
            }
            case "store" -> {
                place(out,s,LECTERN,2,0,4);
                place(out,s,CRAFTING_TABLE,-5,0,4);
                for(int z=-4;z<=4;z+=3)place(out,s,BARREL,3,2,z);
            }
            case "hospital" -> {
                place(out,s,CRAFTING_TABLE,7,0,-6);
                place(out,s,COLD_CAULDRON,-7,0,-6);
            }
            case "house" -> {
                place(out,s,CARTOGRAPHY_TABLE,-3,0,0);
                if(s.id().equals("bakery")) {
                    place(out,s,SMOKER,3,0,-2);place(out,s,SMOKER,4,0,-2);
                } else place(out,s,CRAFTING_TABLE,3,0,-4);
            }
            case "mill" -> {
                place(out,s,CRAFTING_TABLE,-4,0,1);
                place(out,s,BARREL,-4,0,2);
            }
            case "bunker" -> {
                place(out,s,CARTOGRAPHY_TABLE,5,0,-4);
                place(out,s,LECTERN,3,0,-4);
            }
            case "farm" -> place(out,s,BARREL,9,0,5);
            case "tower" -> place(out,s,CARTOGRAPHY_TABLE,2,0,1);
            case "tent" -> place(out,s,CARTOGRAPHY_TABLE,-1,0,-3);
            case "battery" -> {
                place(out,s,CARTOGRAPHY_TABLE,-4,0,-5);
                place(out,s,BARREL_X,4,0,-3);
            }
            case "quarry" -> {
                place(out,s,BARREL,-2,0,3);
                place(out,s,CRAFTING_TABLE,-6,-1,4);
            }
            case "ruin" -> place(out,s,BARREL_X,5,0,-3);
            case "fort" -> {
                if(s.id().equals("fort")) {
                    place(out,s,BARREL,6,0,-3);
                    break;
                }
                if(map.id().equals("long"))place(out,s,CARTOGRAPHY_TABLE,8,0,0);
                for(int x:new int[]{-9,9})for(int z:new int[]{-34,34})place(out,s,CARTOGRAPHY_TABLE,x+2,0,z+1);
            }
        }
        return List.copyOf(out);
    }
}

package ru.lastbahmut.maps;

import java.util.ArrayList;
import java.util.List;

import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.BattleMap.Site;

/** Coordinates of functional spaces use the same local axes as their templates. */
public final class SiteAccess {
    private SiteAccess() {}

    static Point world(Site site,int x,int y,int z) {
        return switch(site.rotation()) {
            case 0 -> site.at().offset(x,y,z);
            case 1 -> site.at().offset(-z,y,x);
            case 2 -> site.at().offset(-x,y,-z);
            case 3 -> site.at().offset(z,y,-x);
            default -> throw BattleMap.error(site.id(),site.at(),"invalid rotation");
        };
    }

    /** Static exclusions for engineering. Keep the centre of forts available for construction.
     * Live occupancy and damage belong to the server's separate, mutable layer. */
    public static boolean protectedCell(BattleMap map,int x,int z) {
        if(x<1 || x>=map.width()-1 || z<1 || z>=map.length()-1)return true;
        if(map.id().equals("long") && CityCourtyard.protectedCell(x,z))return true;
        for(var site:map.sites()) {
            int dx=x-site.at().x(),dz=z-site.at().z();
            if(Math.abs(dx)>44 || Math.abs(dz)>44)continue;
            for(int i=0;i<site.rotation();i++) { int t=dx; dx=dz; dz=-t; }
            int a=Math.abs(dx),b=Math.abs(dz);
            boolean inside=switch(site.kind()) {
                case "fort" -> a<=44 && b<=38 && (b>=30 || a>=37 || (a>=33 && b>=18))
                        || a<=5 && b<=43 || dx>=5 && dx<=12 && b<=5;
                case "hospital" -> a<=9 && b<=8 || a<=3 && dz>=9 && dz<=12;
                case "mill" -> a<=8 && b<=8 || a<=11 && dz==8 || a<=3 && dz>=9 && dz<=11;
                case "farm" -> a<=11 && b<=10;
                case "quarry" -> a<=10 && b<=8;
                case "store","house","smith" -> a<=7 && b<=6 || a<=3 && dz>=7 && dz<=9
                        || sawmill(site) && dx>=8 && dx<=12 && dz>=-5 && dz<=8;
                case "ruin","bunker" -> a<=7 && b<=6 || a<=2 && b<=9
                        || site.id().equals("hamlet") && (a<=5 && dz>=7 && dz<=11 || dx==8 && b<=1);
                case "tent","tower","battery" -> a<=5 && b<=6;
                case "bridge" -> a<=map.bridgeRadius()+1 && b<=map.riverRadius()+3;
                case "human","mob","flag" -> a<=5 && b<=5;
                case "spawn","loading","unloading","pad" -> a<=3 && b<=3;
                default -> false;
            };
            if(inside)return true;
        }
        return false;
    }

    static boolean sawmill(Site site) {
        return site.id().equals("sawmill") || site.id().equals("largeSawmill");
    }

    /** Exact feet at public doors and landings. An entrance never designates the occupied
     * workstation or lodestone. Call navigation to check access after a siege. */
    public static List<Point> entrances(BattleMap map,String id) {
        if(map.landmark(id))return List.of();
        var site=map.sites().stream().filter(s->s.id().equals(id)).findFirst()
                .orElseThrow(()->new IllegalArgumentException("Unknown site "+id));
        var out=new ArrayList<Point>();
        switch(site.kind()) {
            case "fort","tower","bunker" -> {
                int d=site.kind().equals("fort")?34:site.kind().equals("tower")?3:5;
                for(int sign:new int[]{1,-1})out.add(world(site,0,0,d*sign));
            }
            case "human","mob" -> {
                int front=site.kind().equals("human")?1:-1;
                switch(MagnetRoom.of(id)) {
                    case ARSENAL -> out.add(world(site,4,0,0));
                    case COURT -> {
                        out.add(world(site,0,0,4));
                        out.add(world(site,0,0,-4));
                    }
                    case TOWER -> {
                        out.add(world(site,0,0,4*front));
                        out.add(world(site,0,6,-4*front));
                    }
                }
            }
            case "hospital" -> out.add(world(site,0,0,7));
            case "mill","house","store","smith" -> {
                out.add(world(site,0,0,5));
                if(sawmill(site)) out.add(world(site,9,1,6));
            }
            case "tent" -> out.add(world(site,0,0,4));
            case "quarry" -> {
                out.add(world(site,0,0,6));
                out.add(world(site,0,0,-7));
            }
            case "farm" -> {
                out.add(world(site,-10,0,0));
                out.add(world(site,10,0,0));
            }
            case "ruin" -> {
                out.add(world(site,0,0,5));
                if(id.equals("hamlet"))out.add(world(site,7,0,0));
            }
            case "battery" -> out.add(world(site,0,0,-4));
            default -> { }
        }
        return List.copyOf(out);
    }
}

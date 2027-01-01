package ru.lastbahmut.client;

import ru.lastbahmut.maps.MapLens;

/** Match-local viewport, independent of pixel dimensions and live player position. */
record MapPosition(String match,String profile,double x,double z,double scale,boolean overview,int tx,int tz) {
    static MapPosition capture(String match,String profile,MapLens lens,int tx,int tz) {
        return new MapPosition(match,profile,lens.x(),lens.z(),lens.scale(),lens.overview(),tx,tz);
    }

    boolean restore(String current,String map,MapLens lens,int width,int height) {
        if(!match.equals(current) || !profile.equals(map))return false;
        if(overview)lens.all();
        else {
            lens.zoom(width/2.,height/2.,scale/lens.scale());
            lens.center(x,z);
        }
        return true;
    }
}

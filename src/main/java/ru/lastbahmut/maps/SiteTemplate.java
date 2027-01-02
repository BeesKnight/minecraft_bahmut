package ru.lastbahmut.maps;

import ru.lastbahmut.maps.BattleMap.Site;
import ru.lastbahmut.maps.MapPlan.Tile;

/** Templates are rigid even when the approach crosses a contour. */
abstract class SiteTemplate {
    final MapPlan plan;
    final Site site;

    SiteTemplate(MapPlan plan,Site site) {
        this.plan=plan;
        this.site=site;
        var centre=site.at();
        if(plan.feet(centre.x(),centre.z())!=centre.y())
            throw BattleMap.error(site.id(),centre,"site height differs from its terrace");
    }

    final void box(Tile tile,int x,int y,int z,int u,int v,int w) {
        var a=SiteAccess.world(site,x,y,z);
        var b=SiteAccess.world(site,u,v,w);
        plan.box(tile.rotated(site.rotation()),Math.min(a.x(),b.x()),Math.min(a.y(),b.y()),Math.min(a.z(),b.z()),
                Math.max(a.x(),b.x()),Math.max(a.y(),b.y()),Math.max(a.z(),b.z()));
    }

    final void p(Tile tile,int x,int y,int z) { box(tile,x,y,z,x,y,z); }

}

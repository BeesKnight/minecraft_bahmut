package ru.lastbahmut.strategy;

import java.util.List;
import java.util.function.BooleanSupplier;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Squad;
import ru.lastbahmut.simulation.March;

/** One existing assault group goes to the near bank. A human work order owns the span exclusively. */
public final class Crossing {
    static final int DURATION = 600;
    private long squad;
    private int worked;
    private transient BooleanSupplier restore;

    public void connect(BooleanSupplier restore) {
        this.restore = restore;
        if (restore == null) reset();
    }

    private void reset() { squad = worked = 0; }

    private static boolean supplied(Front front, BattleMap map, long time) {
        int river = map.point("bridge").z();
        for (int i=1;i<map.sectors()*3;i+=3) {
            var flag = front.flag(i);
            if (flag.z >= river) return flag.owner()==Front.MOB && flag.ready(time);
        }
        return false;
    }

    long dispatch(List<Squad> groups, Army army, Front front, BattleMap map, Convoys stores, long time) {
        if (restore==null || front.bridgeOpen() || stores==null || !stores.bridgeKitsReady()
                || !supplied(front,map,time)) return 0;
        var bridge=map.point("bridge");
        int x=bridge.x(), z=bridge.z()+map.riverRadius()+2;
        Squad choice=null;
        double best=Double.POSITIVE_INFINITY;
        for(var s:groups) {
            if(s.human || s.retreating() || s.members.size()<3 || s.leader==0)continue;
            var lead=army.lead(s);
            if(lead.z<bridge.z() || lead.gunner())continue;
            if(s.id==squad) return squad;
            double distance=lead.distance2(x,z);
            if(distance<best) { best=distance; choice=s; }
        }
        if(choice==null)return 0;
        choice.issue("assault",x,z,army.lead(choice));
        squad=choice.id;
        worked=0;
        return squad;
    }

    public boolean advance(Army army, List<Player> players, Front front, BattleMap map, Convoys stores, long time) {
        return advance(army,players,front,map,stores,time,Winter.at(time));
    }

    public boolean advance(Army army, List<Player> players, Front front, BattleMap map, Convoys stores, long time,
                           Winter.Forecast weather) {
        return advance(army,players,front,map,stores,time,weather,null);
    }

    public boolean advance(Army army, List<Player> players, Front front, BattleMap map, Convoys stores, long time,
                           Winter.Forecast weather, March terrain) {
        if(squad==0 || restore==null)return false;
        var s=army.squad(squad);
        var bridge=map.point("bridge");
        int x=bridge.x(), z=bridge.z()+map.riverRadius()+2;
        if(front.bridgeOpen() || s==null || s.human || !s.assault() || s.x!=x || s.z!=z
                || s.members.size()<3 || !supplied(front,map,time) || !stores.bridgeKitsReady()) {
            reset();
            return false;
        }
        int crew=0;
        for(long id:s.members) {
            var f=army.fighter(id);
            if(f.z>bridge.z()+map.bridgeRadius() && f.distance2(x,z)<=64
                    && (f.y==0 || Math.abs(f.y-map.feet((int)f.x,(int)f.z))<=2))crew++;
        }
        if(crew<3)return false;
        int alarm=map.riverRadius()+16;
        if(map.id().equals("long"))alarm=weather.sight(alarm);
        for(var p:players) if(p.active() && threatens(terrain,bridge,p.x(),p.y(),p.z(),alarm))return false;
        for(var f:army.fighters()) if(f.human && threatens(terrain,bridge,f.x,f.y,f.z,alarm))return false;
        if(worked<DURATION)worked++;
        if(worked<DURATION || !restore.getAsBoolean())return false;
        stores.spendBridgeKits();
        connect(null);
        return true;
    }

    private static boolean threatens(March terrain, BattleMap.Point bridge, double x, double y, double z, int alarm) {
        double dx=x-bridge.x(), dz=z-bridge.z();
        if (dx*dx+dz*dz>alarm*alarm) return false;
        double feet = y;
        if (Double.isNaN(y) || y==0) feet = terrain == null ? bridge.y() : terrain.navigation().floor(x,z);
        double dy=feet-bridge.y();
        if (dx*dx+dy*dy+dz*dz>alarm*alarm) return false;
        return terrain == null || terrain.visible(bridge.x()+.5,bridge.y()+1.5,bridge.z()+.5,x,feet+1.5,z);
    }

    void validate(long time) {
        if(squad<0 || worked<0 || worked>DURATION || worked>time || squad==0 && worked!=0)
            throw new IllegalArgumentException("Повреждён наряд на ремонт моста");
    }
}

package ru.lastbahmut.transport;

import java.util.List;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.transport.PassengerTrip.Stop;

/** Slow the passenger column only while it is actually on the pass in a blizzard.
 * Freight has its own driver and timetable, also when a player uses the spare seat. */
final class PassWeather {
    private static final int NORTH=7*Grid.depth(Grid.LONG_LENGTH), SOUTH=8*Grid.depth(Grid.LONG_LENGTH);
    private PassWeather() {}

    static boolean slow(double z,long tick) {
        return slow(z,tick,Winter.Mode.DYNAMIC);
    }
    static boolean slow(double z,long tick,Winter.Mode mode) {
        return z>=NORTH && z<SOUTH && Winter.at(tick,mode).now()==Winter.Weather.BLIZZARD;
    }

    /** Intersect each leg with the pass, then advance by weather stages, never by individual ticks. */
    static int delay(long departure,double x,double z,List<Stop> path,int leg) {
        double base=0,extra=0;
        for(int i=leg;i<path.size();i++) {
            var end=path.get(i);
            double dz=end.z()-z;
            double ticks=Math.hypot(end.x()-x,dz)/PassengerTrip.SPEED;
            if(Math.min(z,end.z())<SOUTH && Math.max(z,end.z())>=NORTH) {
                double begin=dz==0?0:Math.max(0,((dz>0?NORTH:SOUTH)-z)/dz);
                double finish=dz==0?1:Math.min(1,((dz>0?SOUTH:NORTH)-z)/dz);
                double remaining=(finish-begin)*ticks;
                long arrival=departure+Math.round(base+extra+begin*ticks);
                while(remaining>0) {
                    var weather=Winter.at(arrival);
                    boolean storm=weather.now()==Winter.Weather.BLIZZARD;
                    double progress=Math.min(remaining,storm?weather.remaining()*.5:weather.remaining());
                    if(storm)extra+=progress;
                    remaining-=progress;
                    arrival+=weather.remaining();
                }
            }
            base+=ticks;
            x=end.x();
            z=end.z();
        }
        return (int)Math.round(extra);
    }
}

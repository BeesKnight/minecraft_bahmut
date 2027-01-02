package ru.lastbahmut.transport;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import ru.lastbahmut.transport.PassengerTrip.Stop;

/**
 * Surface provider for 01, evaluated on the match thread. The provider owns topology, weather,
 * road/snow coefficients and minimum-time search. A segment ends on the same level it was
 * planned on, including at a bridge. Distances are blocks and durations are game ticks.
 */
public interface WagonRoute {
    record Profile(double width,double front,double rear,double height,double maxGrade,double speed) {}
    Profile COACH=new Profile(2.4,4.30,1.90,3.4,.50,PassengerTrip.SPEED);

    record Point(double x,double y,double z) {
        public Point {
            if(!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
                throw new IllegalArgumentException("Invalid road point");
        }
        public Stop stop() { return new Stop(x,z); }
    }
    record Segment(Point end,int ticks) {
        public Segment {
            if(end==null || ticks<1)throw new IllegalArgumentException("Invalid road segment");
        }
    }

    /** Changes on obstruction, repair, road completion or a change to the forecast. */
    long revision();
    /** Status of the immediately preceding fastest call. Read before polling another leg. */
    default boolean calculating() { return false; }

    /** Must end at to. An empty section can be pending or inaccessible, never arrival. */
    List<Segment> fastest(Stop from,Stop to,long departure,Profile profile);
    /** Traversable blocks per tick under manual control, zero if blocked. */
    double speed(Stop from,float heading,long tick,Profile profile);

    record Plan(long revision,List<Segment> legs,int ticks,double metres) {
        public Plan {
            legs=List.copyOf(legs);
            if(legs.isEmpty() || legs.size()>16384 || ticks<=0 || !Double.isFinite(metres) || metres<0
                    || legs.stream().mapToLong(Segment::ticks).sum()!=ticks)
                throw new IllegalArgumentException("Invalid road plan");
        }
        public List<Stop> path() {return legs.stream().map(s->s.end.stop()).toList();}
    }

    /** Keep mandatory gate, ford and medical stops. Validate even the detour between two friendly posts. */
    default Plan plan(Stop from,List<Stop> via,long departure,BiPredicate<Stop,Stop> clear) {
        long version=revision(),ticks=0;
        double distance=0;
        List<Segment> legs=new ArrayList<>();
        for(var goal:via) {
            if(from.equals(goal))continue;
            var section=fastest(from,goal,departure+ticks,COACH);
            if(section.isEmpty() || legs.size()+section.size()>16384)return null;
            for(var segment:section) {
                var end=segment.end.stop();
                double length=Math.hypot(end.x()-from.x(),end.z()-from.z());
                if(length>COACH.speed*segment.ticks+1e-6 || !clear.test(from,end))return null;
                distance+=length;
                ticks+=segment.ticks;
                if(ticks>Integer.MAX_VALUE)return null;
                legs.add(segment);
                from=end;
            }
            if(!goal.equals(from))return null;
        }
        return legs.isEmpty() || revision()!=version?null:new Plan(version,legs,(int)ticks,distance);
    }
}

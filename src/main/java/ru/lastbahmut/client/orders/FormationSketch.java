package ru.lastbahmut.client.orders;

import ru.lastbahmut.military.CommandPlan.Formation;

/** A symbolic head count, not a path or a prediction of which exact block a fighter can reach. */
public final class FormationSketch {
    public record Dot(int x,int y) {}
    private FormationSketch() {}

    public static Dot dot(Formation formation,int index,int size) {
        int wing=(index+1)/2*(index%2==0?1:-1);
        return switch(formation) {
            case LINE -> new Dot(wing*6,0);
            case COLUMN -> new Dot(0,index*2-size+1);
            case WEDGE -> new Dot(wing*6,Math.abs(wing)*3-size*3/4);
            case SHIELD -> new Dot((index%8)*7-(Math.min(8,size)-1)*7/2,index/8*7-(size>8?4:0));
            case LOOSE -> new Dot((index%5)*14-28+(index/5%2)*5,(index/5)*7-10+index%2*3);
        };
    }
}

package ru.lastbahmut.client.cartography;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.api.Board.Mark;

/** Keyboard and mouse share the exact same visible rows and the same target. */
public record MapMenu(int x,int z,int left,int top,Mark mark,int floor,int nextFloor,int nextY,List<Action> actions) {
    public static final int WIDTH=126,ROW=17;
    public enum Action { SHOW, GUIDE, PIN, ZOOM, SURFACE, FLOOR, PLAN }

    public static MapMenu open(int x,int z,int mouseX,int mouseY,int mapX,int mapY,int width,int height,
                               Mark mark,int floor,MapSurvey survey) {
        return open(x,z,mouseX,mouseY,mapX,mapY,width,height,mark,floor,survey,0);
    }

    public static MapMenu open(int x,int z,int mouseX,int mouseY,int mapX,int mapY,int width,int height,
                               Mark mark,int floor,MapSurvey survey,int planY) {
        List<Action> actions=new ArrayList<>(floor==0?List.of(Action.SHOW,Action.GUIDE,Action.PIN):List.of(Action.SURFACE));
        actions.add(Action.ZOOM);
        int next=-1,nextY=0;
        if(survey!=null) {
            var floors=survey.floors(x,z);
            for(int i:floors)if(i>0 && i>floor){next=i;break;}
            if(next<0)for(int i:floors)if(i>0 && i!=floor){next=i;break;}
            if(next>0) {
                nextY=survey.at(x,z,next).y();
                actions.add(Action.FLOOR);
            }
        }
        // If the server has a matching live section it takes precedence over the printed sheet.
        if(next<0 && planY>0) {
            nextY=planY;
            actions.add(Action.PLAN);
        }
        int left=Math.clamp(mouseX,mapX+3,Math.max(mapX+3,mapX+width-WIDTH-3));
        int top=Math.clamp(mouseY,mapY+3,Math.max(mapY+3,mapY+height-ROW*(1+actions.size())-4));
        return new MapMenu(x,z,left,top,mark,floor,next,nextY,List.copyOf(actions));
    }

    public int row(double mouseX,double mouseY) {
        if(mouseX<left || mouseX>=left+WIDTH || mouseY<top+ROW)return -1;
        int i=(int)((mouseY-top)/ROW)-1;
        return i<actions.size()?i:-1;
    }

    public int cycle(int index,int step) {
        return index<0 && step<0?actions.size()-1:Math.floorMod(index+step,actions.size());
    }
}

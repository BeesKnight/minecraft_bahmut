package ru.lastbahmut.engineering;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import static ru.lastbahmut.engineering.Blueprint.Material.EMPTY;
import ru.lastbahmut.engineering.Blueprint.Cell;

/** A deterministic cursor survives checkpoints; first open the cut, then install its lining. */
public record BuildSequence(List<Cell> steps,int earth) {
    public static BuildSequence forPlan(Blueprint b) {
        List<Cell> ground=new ArrayList<>(), placement=new ArrayList<>();
        for(Cell cell:b.cells(b.kind().maxHealth)) {
            int depth=b.feet(cell.x(),cell.z())-cell.y();
            if(b.kind().cut() && (depth==1 || depth==2))ground.add(cell.with(EMPTY));
            if(cell.tile()!=EMPTY)placement.add(cell);
        }
        // Alternate travel on successive layers rather than jumping between opposite corners.
        Comparator<Cell> row=Comparator.comparingInt(c->(c.y()%2==0?1:-1)*c.z());
        row=row.thenComparingInt(c->((c.z()+c.y())%2==0?1:-1)*c.x());
        ground.sort(Comparator.comparingInt(Cell::y).reversed().thenComparing(row));
        placement.sort(Comparator.comparingInt(Cell::y).thenComparing(row));
        int count=ground.size();
        ground.addAll(placement);
        return new BuildSequence(List.copyOf(ground),count);
    }

    public int target(int total,int remaining) {
        if(remaining<=0)return steps.size();
        if(total<=0 || remaining>=total)return 0;
        int progress=total-remaining;
        if(earth==0)return progress*steps.size()/total;
        int dig=Math.max(1,total*2/5);
        if(progress<=dig)return progress*earth/dig;
        return earth+(progress-dig)*(steps.size()-earth)/(total-dig);
    }
}

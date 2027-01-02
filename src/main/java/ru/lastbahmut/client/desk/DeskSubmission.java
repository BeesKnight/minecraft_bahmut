package ru.lastbahmut.client.desk;

import java.util.List;
import java.util.Set;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Planner;

/** Screen cleanup follows visible server facts, never the translated notice or an optimistic click. */
public final class DeskSubmission {
    private DeskSubmission() {}

    public record Works(String command,List<Blueprint> plans) {
        public static Works of(String command,Planner.Quote quote) {
            return new Works(command,quote.parts().stream().filter(Planner.Part::allowed).map(Planner.Part::plan).toList());
        }
        public boolean appeared(String current,List<Planner.Plot> before,List<Planner.Plot> now) {
            return command.equals(current) && !plans.isEmpty()
                    && plans.stream().allMatch(p->before.stream().noneMatch(plot->plot.plan().equals(p))
                    && now.stream().anyMatch(plot->plot.plan().equals(p) && plot.id()>0));
        }
    }

    public record Report(Set<Long> ids,String comment) {
        public Report {ids=Set.copyOf(ids);}
        public boolean sent(String current,List<Board.Letter> entries) {
            // Expired or missing IDs do not prove that the report reached the dispatch queue.
            return comment.equals(current) && !ids.isEmpty() && ids.stream().allMatch(id->
                    entries.stream().anyMatch(e->e.id()==id && e.action()==0 && e.comment().equals(comment.trim()))
                    && entries.stream().noneMatch(e->e.id()==id && e.action()==1));
        }
    }
}

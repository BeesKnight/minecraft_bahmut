package ru.lastbahmut.api;

import java.util.List;
import ru.lastbahmut.engineering.Planner;
import ru.lastbahmut.maps.Workstations.Stop;

/** Only the local, server-priced actions. A job id refers to the same snapshot's plot. */
public record FieldActions(Arrows arrows,List<Job> jobs) {
    public static final FieldActions NONE=new FieldActions(null,List.of());
    public record Arrows(String site,int depot,int count,int missing) {
        public static final int CAP=64;
        public static Arrows quote(String role,String site,int depot,int carried,int free) {
            if(!role.equals("sniper") && !role.equals("archer"))return null;
            int need=Math.max(0,CAP-carried);
            if(need==0)return null;
            int amount=Math.min(need,Math.max(0,free));
            return new Arrows(site,depot,amount,need-amount);
        }
        public String description() {
            if(count==0)return "На складе №"+depot+" нет стрел";
            return "Пополнить стрелы × "+count+(missing>0?" · не хватает "+missing:"");
        }
        public String command(Stop at) {
            if(count==0 || !site.equals(at.id()))return "";
            return "interact arrows "+at.x()+" "+at.y()+" "+at.z()+" "+depot+" "+count;
        }
    }

    public record Job(int id,String status,boolean shovel,boolean joined,boolean allowed) {
        public String hint(String use,boolean suitable) {
            if(!allowed)return status+" · нужен инженер";
            if(!suitable)return status+(shovel?" · возьмите лопату":" · возьмите топор");
            return status+" · "+use+(joined?" держать":" вступить");
        }
    }

    public Job at(List<Planner.Plot> plots,int x,int y,int z) {
        if(jobs.isEmpty() || y<60 || y>72)return null;
        for(var plot:plots)if(plot.id()>0 && plot.plan().covers(x,z))
            for(var job:jobs)if(job.id()==plot.id())return job;
        return null;
    }
}

package ru.lastbahmut.medical;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import ru.lastbahmut.military.Army;

/**
 * Identities eligible for a matching billet, not a second manpower or equipment balance.
 * Recruitment still pays for the seat, weapon kit and ammunition through the depot.
 */
public final class VeteranReserve {
    private static final Set<String> ROLES=Set.of("infantry","archer","heavy");
    public record Record(long id,String role,String duty,long service,int dressings) {
        public static Record of(Army.Fighter f) {
            if(!f.human)throw new IllegalArgumentException("Чужой боец");
            return new Record(f.id,f.role,f.duty,f.service,f.dressings);
        }
        void validate(){
            if(id<1 || service<0 || role==null || !ROLES.contains(role)
                    || duty!=null && (!role.equals("infantry") || !Set.of("medic","engineer").contains(duty))
                    || dressings<0 || dressings>("medic".equals(duty)?3:0))
                throw new IllegalArgumentException("Неверная карточка ветерана");
        }
        public void apply(Army.Fighter f){
            if(!f.human || f.id!=id || !role.equals(f.role) || !Objects.equals(duty,f.duty))
                throw new IllegalStateException("Должность ветерана изменилась");
            f.service=service;
            f.dressings=dressings;
        }
    }

    private final Map<Long,Record> available=new LinkedHashMap<>();
    public List<Record> roster(){return List.copyOf(available.values());}
    public boolean contains(long id){return available.containsKey(id);}
    public void add(Record person){
        person.validate();
        if(available.putIfAbsent(person.id(),person)!=null)
            throw new IllegalStateException("Повторное зачисление №"+person.id());
    }

    /** Experienced soldiers have priority. Break ties by ID for deterministic reloads. */
    public Record take(String role,String duty){
        Record chosen=null;
        for(var person:available.values()){
            if(!person.role.equals(role) || !Objects.equals(person.duty,duty))continue;
            if(chosen==null || person.service>chosen.service || person.service==chosen.service && person.id<chosen.id)
                chosen=person;
        }
        return chosen==null ? null : available.remove(chosen.id);
    }

    public void validate(Army army){
        for(var entry:available.entrySet()){
            var person=entry.getValue();
            if(person==null || entry.getKey()!=person.id || !army.wasIssued(person.id))
                throw new IllegalArgumentException("Повреждён реестр ветеранов");
            person.validate();
        }
    }
}

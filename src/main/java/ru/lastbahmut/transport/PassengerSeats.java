package ru.lastbahmut.transport;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntPredicate;

/** Seats remain fixed on a reconnect. Removing one rider never slides a neighbour into the gap. */
public final class PassengerSeats {
    public enum Owner { PASSENGER, MEDICAL, FREIGHT, CONSTRUCTION }
    public enum Control { TAKE, STOP, WALK, TROT, LEFT, RIGHT, RELEASE, AUTO }
    private final Map<UUID,Integer> seats=new LinkedHashMap<>();
    private final Set<UUID> leaving=new HashSet<>();
    private Owner owner;
    private UUID patient,driver;
    private int escort;
    private long revision;
    private boolean manual;
    private int throttle,steer;
    private static final int BEARER_TIMEOUT = 1200;
    private int absentTicks;
    private long lastInput;

    PassengerSeats(long vehicle) {
        owner=vehicle==0?Owner.PASSENGER:vehicle<0?Owner.CONSTRUCTION:Owner.FREIGHT;
    }
    /** Guards fill the benches from the back. A vacant position never moves an existing rider. */
    void escort(int count) {
        if (owner != Owner.PASSENGER || count < 0 || count > 6) throw new IllegalArgumentException("Invalid escort");
        if (seats.keySet().stream().anyMatch(id -> slot(id) >= 7 - count))
            throw new IllegalStateException("Occupied escort seat");
        if (count != escort && !seats.isEmpty()) revision++;
        escort = count;
    }
    public Owner owner() {return owner;}
    public UUID patient() {return patient;}
    public long revision() {return revision;}
    public int slot(UUID id) {return seats.getOrDefault(id,-1);}
    public boolean occupied(int index) {return seats.containsValue(index);}
    public boolean contains(UUID id) {return seats.containsKey(id) || id.equals(patient);}
    public List<UUID> riders() {return List.copyOf(seats.keySet());}
    public int size() {return seats.size();}
    public int free() {return capacity()-size();}
    private int capacity() {return owner==Owner.PASSENGER?Math.min(4,7-escort):1;}
    public boolean leaving(UUID id) {return leaving.contains(id);}
    public boolean exitPending() {return !leaving.isEmpty();}
    public boolean waitingForBearer() {return absentTicks>0;}
    public boolean pair(UUID bearer,UUID casualty) {
        return owner==Owner.MEDICAL && patient!=null && patient.equals(casualty) && seats.containsKey(bearer);
    }

    public boolean reserve(UUID rider,UUID casualty,long expected) {
        return reserve(rider,casualty,expected,slot->true);
    }

    /** A failed physical mount cannot consume the seat revision or invalidate a neighbour's offer. */
    public boolean reserve(UUID rider,UUID casualty,long expected,IntPredicate mount) {
        if(rider==null || expected!=revision || seats.containsKey(rider) || free()<=0 || exitPending())return false;
        if(casualty!=null) {
            if(owner!=Owner.PASSENGER || escort!=0 || !seats.isEmpty() || rider.equals(casualty))return false;
        } else if(owner==Owner.MEDICAL)return false;
        int index=0;
        while(occupied(index))index++;
        if(!mount.test(index))return false;
        if(casualty!=null) {
            patient=casualty;
            owner=Owner.MEDICAL;
        }
        seats.put(rider,index);
        revision++;
        return true;
    }

    public void requestExit(UUID id) {
        if(seats.containsKey(id) && leaving.add(id))revision++;
    }
    public boolean remove(UUID id) {
        if(seats.remove(id)==null)return false;
        leaving.remove(id);
        if(id.equals(driver))automatic();
        if(owner==Owner.MEDICAL) {
            absentTicks=0;
            patient=null;
            owner=Owner.PASSENGER;
        }
        revision++;
        return true;
    }

    /** The paid coachman takes over when the driver loses the connection. Keep their seat. */
    public void absent(UUID rider) {
        if(rider.equals(driver)) {
            automatic();
            revision++;
        }
    }

    /** Advance only during an active match. The medical deadline has already been
     * processed by the server before this tick of the transport. */
    public boolean bearerExpired(boolean present, int remaining) {
        if (owner != Owner.MEDICAL) return false;
        if (present) absentTicks = 0;
        else if(absentTicks<BEARER_TIMEOUT) absentTicks++;
        return remaining <= 0 || absentTicks >= BEARER_TIMEOUT;
    }

    public boolean manual() {return manual;}
    public UUID driver() {return driver;}
    public double throttle(long tick) {return tick-lastInput>12?0:throttle*.5;}
    public int turn(long tick) {return tick-lastInput>4?0:steer;}
    private void automatic() {manual=false;driver=null;steer=throttle=0;}

    /** Common permission check for a server offer and its subsequent execution. */
    public boolean allows(UUID rider,Control action,long tick,boolean stopped,boolean safe) {
        if(owner!=Owner.PASSENGER || !seats.containsKey(rider) || leaving(rider)
                || exitPending() && !rider.equals(driver)
                || action==null || tick<lastInput)return false;
        if(action==Control.TAKE)
            return driver==null && safe && stopped && (manual || rider.equals(seats.keySet().iterator().next()));
        if(action==Control.STOP && driver==null)
            return !manual && safe && rider.equals(seats.keySet().iterator().next());
        if(!rider.equals(driver))return false;
        return switch(action) {
            case RELEASE,AUTO -> stopped && safe && throttle(tick)==0 && turn(tick)==0;
            default -> true;
        };
    }

    /** Match Requests handles duplicate action IDs. The seat revision also rejects delayed steering. */
    public boolean control(UUID rider,long expected,Control action,long tick,boolean stopped,boolean safe) {
        if(expected!=revision || !allows(rider,action,tick,stopped,safe))return false;
        // A direction packet after the dead-man timeout cannot restart the previous gait.
        if(throttle(tick)==0)throttle=0;
        if(action==Control.STOP && driver==null && !manual) {
            manual=true;
        } else if(action==Control.TAKE) {
            manual=true;
            driver=rider;
        } else {
            switch(action) {
                case STOP -> throttle=steer=0;
                case WALK -> { throttle=1;steer=0; }
                case TROT -> { throttle=2;steer=0; }
                case LEFT -> steer=-1;
                case RIGHT -> steer=1;
                case RELEASE,AUTO -> {
                    automatic();
                    manual=action==Control.RELEASE;
                }
                default -> {return false;}
            }
        }
        lastInput=tick;
        revision++;
        return true;
    }

    void validate(long vehicle) {
        var expected=vehicle==0?(patient==null?Owner.PASSENGER:Owner.MEDICAL)
                :vehicle<0?Owner.CONSTRUCTION:Owner.FREIGHT;
        if(owner!=expected || revision<0 || seats.containsKey(null) || seats.size()>capacity()
                || escort<0 || escort>6 || escort!=0 && owner!=Owner.PASSENGER
                || absentTicks<0 || absentTicks>=BEARER_TIMEOUT || absentTicks>0 && owner!=Owner.MEDICAL
                || patient!=null && (seats.containsKey(patient) || seats.size()!=1)
                || seats.values().stream().anyMatch(i->i==null || i<0 || i>=capacity())
                || new HashSet<>(seats.values()).size()!=size() || !seats.keySet().containsAll(leaving)
                || manual && owner!=Owner.PASSENGER || driver!=null && (!manual || !seats.containsKey(driver))
                || driver==null && (throttle!=0 || steer!=0) || lastInput<0
                || throttle<0 || throttle>2 || steer< -1 || steer>1)
            throw new IllegalStateException("Повреждён список пассажиров");
    }
    void validate(long vehicle,int guards) {
        validate(vehicle);
        if(escort!=guards)throw new IllegalStateException("Неверное число мест охранения");
    }
}

package ru.lastbahmut.medical;

import java.util.Comparator;
import java.util.List;

/** The server builds one list of reachable people, including both players and soldiers. */
public final class Triage {
    private Triage() {}
    public record Prompt(String aidCommand, String aidHint, String carryCommand, String carryHint,
                         String giveUpCommand,String giveUpCost,Refusal refusal,int downTicks,int respawnTicks,
                         String headlineKey,List<String> headlineArgs,boolean reserveEmpty) {
        public static final Prompt NONE = new Prompt("", "", "", "", "", "");

        public Prompt {
            headlineArgs=List.copyOf(headlineArgs);
        }

        public Prompt(String aidCommand,String aidHint,String carryCommand,String carryHint,
                      String giveUpCommand,String giveUpCost,Refusal refusal,int downTicks,int respawnTicks) {
            this(aidCommand,aidHint,carryCommand,carryHint,giveUpCommand,giveUpCost,refusal,downTicks,respawnTicks,
                    "",List.of(),false);
        }

        public Prompt(String aidCommand,String aidHint,String carryCommand,String carryHint,
                      String giveUpCommand,String giveUpCost) {
            this(aidCommand,aidHint,carryCommand,carryHint,giveUpCommand,giveUpCost,null,0,0);
        }
    }

    /** A confirmation never covers a change in the casualty's condition or the price of a return. */
    public record Refusal(int seconds,boolean campaign,boolean empty,FieldCare.Phase phase) {
        public String price() {
            return "Потеря жизни · "+seconds+" с"+(campaign?" · 1 из резерва":"")
                    +(empty?" · резерв пуст, придётся ждать":"");
        }
    }

    public record Target(String id, String name, int remaining, double distance2, boolean aimed,
                         boolean bleeding, boolean occupied, boolean canRevive, boolean carrying) {
        public String aid() { return "aid " + (bleeding ? "bandage " : "revive ") + id; }
        public String carry() { return "carry " + (carrying ? "join " : "lift ") + id; }
        String title() { return name + " · осталось " + Math.ceilDiv(remaining, 20) + " с"; }
    }

    public static boolean aimed(double x,double y,double z,double dx,double dy,double dz) {
        // Relative vector to the centre of the casualty and the unit look vector.
        double along=x*dx+y*dy+z*dz;
        return along>0 && x*x+y*y+z*z-along*along<=.48*.48;
    }

    private static int priority(Target t,boolean carry,boolean medic,boolean bandage,boolean honey) {
        // Keep an explicitly occupied patient visible. A stale key must not move to someone else.
        if(t.occupied || !carry && t.carrying)return t.aimed?0:4;
        boolean ready=carry || (t.bleeding?bandage:medic && t.canRevive && honey);
        return ready?(t.aimed?0:1):(t.aimed?2:3);
    }

    private static Target choose(List<Target> patients,boolean carry,boolean medic,boolean bandage,boolean honey) {
        return patients.stream().filter(t -> carry ? !t.bleeding :
                        t.bleeding || t.aimed || medic && t.canRevive && !t.carrying)
                .min(Comparator.comparingInt((Target t)->priority(t,carry,medic,bandage,honey))
                        // The look ray can intersect more than one casualty. The front one wins,
                        // even when a less visible patient beyond it has a shorter deadline.
                        .thenComparingDouble(t->t.aimed?t.distance2:0)
                        .thenComparing(t->t.aimed && !t.occupied && (carry || !t.carrying))
                        .thenComparing(t->!t.bleeding)
                        .thenComparingInt(Target::remaining)
                        .thenComparingDouble(Target::distance2)
                        .thenComparing(Target::id)).orElse(null);
    }

    public static Prompt suggest(List<Target> patients,boolean medic,boolean bandage,boolean honey) {
        Target aid=choose(patients,false,medic,bandage,honey);
        Target carry=choose(patients,true,medic,bandage,honey);
        String action="", hint="", lift="", transport="";
        if(aid!=null) {
            if(aid.occupied || aid.carrying)hint=aid.title()+" · уже помогают";
            else if(!aid.bleeding && (!medic || !aid.canRevive))hint=aid.title()+" · нужны носилки";
            else {
                boolean ready=aid.bleeding?bandage:honey;
                if(ready)action=aid.aid();
                hint=(aid.bleeding?"Перевязать ":"Поднять ")+aid.title()+" · "+
                        (ready?(aid.bleeding?medic?3:5:8)+" с · ":"нужно ")+(aid.bleeding?"1 бинт":"1 мёд");
            }
        }
        if(carry!=null) {
            if(carry.occupied)transport=carry.title()+" · носилки заняты";
            else {
                lift=carry.carry();
                transport=(carry.carrying?"Помочь нести ":"Взять на носилки ")+carry.title();
            }
        }
        return new Prompt(action,hint,lift,transport,"","");
    }

    /** A targeted action can only apply to the advertised identity and phase. */
    public static boolean matches(String[] args,String expected) {
        return !expected.isEmpty() && (args.length==1 && (args[0].equals("aid") || args[0].equals("carry"))
                && expected.startsWith(args[0]+" ")
                || String.join(" ",args).equals(expected));
    }
}

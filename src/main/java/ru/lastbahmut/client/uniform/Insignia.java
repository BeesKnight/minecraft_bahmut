package ru.lastbahmut.client.uniform;

/** Server-issued appearance metadata. No label parsing, position matching or client entity ids. */
public record Insignia(Rank rank,int variant,boolean sergeant) {
    public enum Rank {
        GUARD("lb.uniform.guard"), LINE("lb.uniform.line"),
        OFFICER("lb.uniform.officer"), GENERAL("lb.uniform.general");

        final String key;
        Rank(String key) { this.key=key; }
    }

    public static final int VARIANTS=6;
    private static final Rank[] RANKS=Rank.values();
    // Row zero is a plain uniform without projected identity, as in the mill.
    private static final Insignia[][] STYLES=new Insignia[RANKS.length][1+2*VARIANTS];
    static {
        for (Rank rank:RANKS) {
            var styles=STYLES[rank.ordinal()];
            styles[0]=new Insignia(rank,-1,false);
            for (int i=0;i<VARIANTS;i++) {
                styles[i+1]=new Insignia(rank,i,false);
                styles[i+1+VARIANTS]=new Insignia(rank,i,true);
            }
        }
    }

    /** Actors marks commanders as promoted too. Their rank supersedes both
     * sergeant stripes, including on the low-detail model. */
    public boolean stripes() { return sergeant && (rank==Rank.GUARD || rank==Rank.LINE); }

    public int commandBands() {
        return switch (rank) {
            case GUARD, LINE -> 0;
            case OFFICER -> 1;
            case GENERAL -> 2;
        };
    }

    /** lb.uniform.guard or lb.uniform.guard:123:sergeant, with a positive stable fighter number. */
    public static Insignia read(String marker) {
        if (marker==null || marker.length()>48) return null;
        for (Rank rank:RANKS) {
            if (!marker.startsWith(rank.key)) continue;
            var styles=STYLES[rank.ordinal()];
            int from=rank.key.length();
            if (from==marker.length()) return styles[0];
            if (marker.charAt(from)!=':') return null;
            boolean sergeant=marker.endsWith(":sergeant");
            String suffix=sergeant?":sergeant":":regular";
            int to=marker.length()-suffix.length();
            if (!marker.endsWith(suffix) || to<=from+1 || marker.charAt(from+1)=='0') return null;
            long id=0;
            for (int i=from+1;i<to;i++) {
                int digit=marker.charAt(i)-'0';
                if (digit<0 || digit>9 || id>(Long.MAX_VALUE-digit)/10) return null;
                id=id*10+digit;
            }
            int variant=Math.floorMod(Long.hashCode(id),VARIANTS);
            return styles[1+variant+(sergeant?VARIANTS:0)];
        }
        return null;
    }
}

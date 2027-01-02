package ru.lastbahmut.campaign;

/** Stateless weather clock, shared by every participant and frozen with the match. */
public final class Winter {
    public enum Mode {
        DYNAMIC, CLEAR, SNOW, BLIZZARD;

        public static Mode parse(String value) {
            return switch (value) {
                case "dynamic" -> DYNAMIC;
                case "clear" -> CLEAR;
                case "snow" -> SNOW;
                case "blizzard" -> BLIZZARD;
                default -> null;
            };
        }
    }

    public enum Weather {
        SNOW("Снег",.50f), CLEAR("Ясно",0), WIND("Позёмка",.28f), BLIZZARD("Метель",1);
        public final String title;
        public final float snow;
        Weather(String title,float snow){this.title=title;this.snow=snow;}
    }
    public record Forecast(Weather now, Weather next, int remaining, float snowfall,float gust) {
        /** Shared visual range in blocks. Close combat remains possible even in a whiteout. */
        public int sight(int clearRange) {
            if(clearRange<=12)return clearRange;
            float loss=Math.clamp(.50f*snowfall+.60f*gust,0f,1f);
            return 12+Math.round((clearRange-12)*(1-loss));
        }
    }
    private static final Weather[] STAGES={Weather.SNOW,Weather.CLEAR,Weather.WIND,Weather.BLIZZARD,
            Weather.SNOW,Weather.WIND,Weather.CLEAR};
    private static final int[] SECONDS={100,145,80,65,135,90,105};
    private static final int PERIOD=java.util.Arrays.stream(SECONDS).sum()*20;
    private static float blend(float a,float b,float t) { return a+(b-a)*t*t*(3-2*t); }
    private static float wind(Weather w) {return w==Weather.BLIZZARD?1:w==Weather.WIND?.42f:0;}
    public static Forecast at(long ticks, Mode mode) {
        if (mode == Mode.DYNAMIC) return at(ticks);
        var weather = switch (mode) {
            case CLEAR -> Weather.CLEAR;
            case SNOW -> Weather.SNOW;
            case BLIZZARD -> Weather.BLIZZARD;
            case DYNAMIC -> throw new IllegalStateException();
        };
        return new Forecast(weather,weather,Integer.MAX_VALUE,weather.snow,wind(weather));
    }

    static long phase(long ticks, Mode mode) {
        return switch (mode) {
            case DYNAMIC -> ticks;
            case SNOW -> 0;
            case CLEAR -> 20L * SECONDS[0];
            case BLIZZARD -> 20L * (SECONDS[0] + SECONDS[1] + SECONDS[2]);
        };
    }

    public static Forecast at(long ticks) {
        int phase=Math.floorMod(ticks,PERIOD),i=0;
        while(phase>=20*SECONDS[i])phase-=20*SECONDS[i++];
        int left=20*SECONDS[i]-phase;
        Weather now=STAGES[i],next=STAGES[(i+1)%STAGES.length];
        float t=Math.max(0,1-left/200f);
        return new Forecast(now,next,left,blend(now.snow,next.snow,t),blend(wind(now),wind(next),t));
    }
}

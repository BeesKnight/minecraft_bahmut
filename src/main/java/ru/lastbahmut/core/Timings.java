package ru.lastbahmut.core;

import java.util.Arrays;
import java.util.Locale;

/** Server-thread samples. Includes processing and persistence, excludes network transit and tick sleep. */
public final class Timings {
    static final class Window {
        private final long[] nanos;
        private int size, cursor;
        Window(int count) { nanos = new long[count]; }
        void add(long duration) {
            nanos[cursor] = Math.max(0, duration);
            cursor = (cursor+1)%nanos.length;
            size = Math.min(size+1,nanos.length);
        }
        long p95() {
            if (size==0) return 0;
            long[] sorted = Arrays.copyOf(nanos,size);
            Arrays.sort(sorted);
            return sorted[(size*95+99)/100-1];
        }
        String display() {
            return size==0 ? "—" : String.format(Locale.ROOT,"%.2f мс (%d)", p95()/1_000_000.0,size);
        }
    }

    private final Window ticks = new Window(1200);
    private final Window orders = new Window(200);
    private final Window saves = new Window(100);
    private long start;
    public void begin() { start = System.nanoTime(); }
    public void end() { if (start!=0) ticks.add(System.nanoTime()-start); start=0; }
    public void order(long elapsed) { orders.add(elapsed); }
    public void save(long elapsed) { saves.add(elapsed); }
    public String report() {
        return "p95 · Такт "+ticks.display()+" · Приказ "+orders.display()+" · Запись "+saves.display();
    }
}

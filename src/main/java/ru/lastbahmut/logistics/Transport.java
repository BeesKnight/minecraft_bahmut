package ru.lastbahmut.logistics;

/** Capacity is measured in crate slots. Speed is in blocks per second. */
public enum Transport {
    PORTER(2, 3, 0), PACK_ANIMAL(6, 4, 0), HANDCART(8, 3, 0),
    WAGON(20, 6, 3), HEAVY_WAGON(40, 4, 6), SLED(24, 7, 3), TRAIN(200, 10, 30);

    public enum Surface {
        DEEP_SNOW(4), OFF_ROAD(6), DIRT(10), STONE(15);

        final int tenths;
        Surface(int tenths) { this.tenths = tenths; }
    }

    private final int slots;
    private final int speed;
    private final int stretchers;

    Transport(int slots, int speed, int stretchers) {
        this.slots = slots;
        this.speed = speed;
        this.stretchers = stretchers;
    }

    public int slots() { return slots; }

    public boolean fits(int cargoSlots, int patients) {
        return cargoSlots >= 0 && patients >= 0 && patients <= stretchers
                && cargoSlots <= slots - patients * 2;
    }

    public int ticksFor(int blocks, Surface surface, int usedSlots) {
        if (blocks < 0 || !fits(usedSlots, 0)) throw new IllegalArgumentException("Invalid route or load");
        int rate = speed * surface.tenths;
        long cost = blocks * 200L * (this == PORTER && usedSlots == 2 ? 2 : 1);
        return Math.toIntExact(Math.ceilDiv(cost, rate));
    }
}

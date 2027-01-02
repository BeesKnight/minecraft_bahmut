package ru.lastbahmut.arrival;

/** The clock belongs to the convoy. No camera angles or client progress are accepted as input. */
public record ArrivalFrame(long departure, int tick, boolean winter, boolean stalled,
                           boolean aboard, boolean active, long version, boolean canRecover) {}

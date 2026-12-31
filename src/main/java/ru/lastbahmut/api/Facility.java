package ru.lastbahmut.api;

import java.util.List;

/** A read-only view of the clicked furniture. Commands are looked up again on the server. */
public record Facility(String campaign,long revision,String station,String title,String icon,String location,
                       String status,boolean online,int reserve,List<Integer> stores,List<Entry> entries,Board.Mark objective) {
    public record Batch(int workers,int max,int destination,int orders,int priority,int progress,int seconds) {}
    public record Entry(String id,String title,String value,String action,String lock,List<String> lines,Batch batch) {}
}

package ru.lastbahmut.api;

import java.util.List;

/** Personal read-only snapshot. Options contain opaque commands, not user-defined destinations. */
public record TransportView(boolean available,boolean aboard,String title,String status,
                            int x,int z,int destinationX,int destinationZ,int remaining,int seconds,
                            int guards,List<Option> options) {
    public static final TransportView NONE=new TransportView(false,false,"","",0,0,0,0,0,0,0,List.of());
    public record Option(String action,String title,String detail,boolean enabled,
                         int x,int z,int destinationX,int destinationZ) {}
    public TransportView { options=List.copyOf(options); }
}

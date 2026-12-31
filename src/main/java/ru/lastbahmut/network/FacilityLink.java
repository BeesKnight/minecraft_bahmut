package ru.lastbahmut.network;

import com.google.gson.Gson;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.api.Facility;
import ru.lastbahmut.maps.Workstations.Stop;

public final class FacilityLink {
    private static final Gson JSON=new Gson();
    public static BiConsumer<Facility,Boolean> receive=(v,b)->{};
    public record Session(String campaign,Stop station,String token,boolean remote) {}
    private static final WeakHashMap<ServerPlayer,Session> WATCH=new WeakHashMap<>();
    public static Session session(ServerPlayer p) { return WATCH.get(p); }
    public static Session start(ServerPlayer p,String campaign,Stop at) {
        return start(p,campaign,at,false);
    }
    public static Session start(ServerPlayer p,String campaign,Stop at,boolean remote) {
        var next=new Session(campaign,at,java.util.UUID.randomUUID().toString(),remote);
        WATCH.put(p,next);
        return next;
    }
    private record Panel(String json,boolean open) implements CustomPacketPayload {
        static final Type<Panel> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"facility"));
        @Override public Type<Panel> type(){return TYPE;}
    }
    private record Close(String token) implements CustomPacketPayload {
        static final Type<Close> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"facility_close"));
        @Override public Type<Close> type(){return TYPE;}
    }
    public static void register(PayloadRegistrar channel) {
        channel.playToClient(Panel.TYPE,StreamCodec.composite(ByteBufCodecs.stringUtf8(32000),Panel::json,
                ByteBufCodecs.BOOL,Panel::open,Panel::new),(msg,ctx)->
                receive.accept(msg.json.isEmpty()?null:JSON.fromJson(msg.json,Facility.class),msg.open));
        channel.playToServer(Close.TYPE,StreamCodec.composite(ByteBufCodecs.stringUtf8(36),Close::token,Close::new),
                (msg,ctx)->{
                    if(ctx.player() instanceof ServerPlayer p && WATCH.get(p)!=null
                            && WATCH.get(p).token.equals(msg.token))WATCH.remove(p);
                });
    }
    public static void close(String token){PacketDistributor.sendToServer(new Close(token));}
    public static void send(ServerPlayer p,Facility view,boolean open) {
        if(view==null)WATCH.remove(p);
        PacketDistributor.sendToPlayer(p,new Panel(view==null?"":JSON.toJson(view),open));
    }
}

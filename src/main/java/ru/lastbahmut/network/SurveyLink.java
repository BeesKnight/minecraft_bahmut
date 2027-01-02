package ru.lastbahmut.network;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.api.TerrainWindow;
import ru.lastbahmut.api.TerrainWindow.*;

public final class SurveyLink {
    private SurveyLink() {}
    public static Consumer<TerrainWindow> receive=window->{};
    private record Packet(TerrainWindow window) implements CustomPacketPayload {
        static final Type<Packet> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"survey"));
        @Override public Type<Packet> type(){return TYPE;}
    }
    static void register(PayloadRegistrar channel) {
        channel.playToClient(Packet.TYPE,StreamCodec.of((buf,packet)->write(buf,packet.window()),
                buf->new Packet(read(buf))),(packet,ctx)->receive.accept(packet.window()));
    }
    public static void send(ServerPlayer p,TerrainWindow window) {
        PacketDistributor.sendToPlayer(p,new Packet(window));
    }
    static void write(FriendlyByteBuf buf,TerrainWindow w) {
        buf.writeUtf(w.campaignId(),36).writeVarLong(w.serial()).writeVarInt(w.x()).writeVarInt(w.z());
        buf.writeByte(w.width()); buf.writeByte(w.length());
        var v=w.versions();
        buf.writeInt(v.revision()).writeLong(v.roadRevision()).writeLong(v.clearanceRevision());
        var ids=new LinkedHashMap<String,Integer>();
        byte[] mask=new byte[(w.width()*w.length()+7)/8];
        for(var c:w.columns()) {
            int i=(c.z()-w.z())*w.width()+c.x()-w.x();
            mask[i>>3]|=(byte)(1<<(i&7));
            if(!c.debrisId().isEmpty())ids.computeIfAbsent(c.debrisId(),ignored->ids.size()+1);
        }
        buf.writeBytes(mask);
        buf.writeVarInt(ids.size());
        for(var id:ids.keySet())buf.writeUtf(id,128);
        for(var c:w.columns()) {
            buf.writeShort(c.ground()).writeShort(c.feet()).writeByte(c.surface().ordinal()*8+c.road().ordinal());
            buf.writeVarInt(ids.getOrDefault(c.debrisId(),0));
        }
    }
    static TerrainWindow read(FriendlyByteBuf buf) {
        String campaign=buf.readUtf(36);
        long serial=buf.readVarLong();
        int x=buf.readVarInt(),z=buf.readVarInt(),width=buf.readUnsignedByte(),length=buf.readUnsignedByte();
        if(width<1 || width>32 || length<1 || length>32)throw new IllegalArgumentException("Window bounds");
        var versions=new Versions(buf.readInt(),buf.readLong(),buf.readLong());
        byte[] mask=new byte[(width*length+7)/8];
        buf.readBytes(mask);
        int count=buf.readVarInt();
        if(count<0 || count>width*length)throw new IllegalArgumentException("Debris dictionary");
        var ids=new ArrayList<String>();
        ids.add("");
        for(int i=0;i<count;i++)ids.add(buf.readUtf(128));
        var columns=new ArrayList<Column>();
        var features=Feature.values();
        var roads=Road.values();
        for(int i=0;i<width*length;i++)if((mask[i>>3]&(1<<(i&7)))!=0) {
            int ground=buf.readShort(),feet=buf.readShort(),b=buf.readUnsignedByte(),id=buf.readVarInt();
            if(b/8>=features.length || b%8>=roads.length || id<0 || id>=ids.size())
                throw new IllegalArgumentException("Invalid terrain payload");
            columns.add(new Column(x+i%width,z+i/width,ground,feet,features[b/8],roads[b%8],ids.get(id)));
        }
        return new TerrainWindow(campaign,serial,x,z,width,length,versions,columns);
    }
}

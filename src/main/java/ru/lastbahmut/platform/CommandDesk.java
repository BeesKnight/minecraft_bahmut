package ru.lastbahmut.platform;

import ru.lastbahmut.maps.Grid;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.network.Link;
import java.util.List;

final class CommandDesk {
    private static final ru.lastbahmut.maps.BattleMap.Point DESK=Grid.desk(ru.lastbahmut.maps.BattleMap.load("long"));
    static final BlockPos TABLE=new BlockPos(DESK.x(),DESK.y(),DESK.z());
    static boolean near(ServerPlayer p,Match m) {
        if(!m.active() || m.campaign==null || !m.s.profile.equals("long") || !m.s.team.containsKey(Match.id(p))
                || !p.isAlive() || p.isSpectator() || !p.level().dimension().equals(MatchServer.FRONT)
                || p.distanceToSqr(TABLE.getCenter())>25 || !m.campaign.friendlyAt(DESK.x(),DESK.z())
                || !p.level().getBlockState(TABLE).is(Blocks.CARTOGRAPHY_TABLE))return false;
        return p.level().clip(new net.minecraft.world.level.ClipContext(p.getEyePosition(),TABLE.getCenter(),
                net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,p))
                .getBlockPos().equals(TABLE);
    }
    static boolean open(ServerLevel level,ServerPlayer p,Match m,BlockPos pos) {
        if(!pos.equals(TABLE) || !near(p,m) || !p.canInteractWithBlock(pos,0))return false;
        Link.send(p,Views.forPlayer(p,m),true);
        return true;
    }
    static boolean authorized(ServerPlayer p,Match m) {
        return m.lead(p) || Match.id(p).equals(m.s.deputy);
    }
    static String priority(ServerLevel level, ServerPlayer p,Match m,String[] a) {
        if(!near(p,m) || !authorized(p,m))return "Цель назначает командующий или заместитель у штабной карты";
        String message;
        if(a.length==2 && a[1].equals("clear")) {
            m.s.priorityUntil=0;
            message="Штаб снял общую цель";
        } else {
            if(a.length!=3)return "Укажите точку на карте";
            int x=Integer.parseInt(a[1]),z=Integer.parseInt(a[2]);
            if(x<0 || z<0 || x>=m.map.width() || z>=m.map.length())return "Вне карты";
            m.s.priorityX=x;m.s.priorityZ=z;m.s.priorityUntil=m.time()+6000;
            message="Новая цель штаба · сектор "+(Grid.sector(z,m.map.length())+1)+" · "+x+" / "+z;
        }
        m.note(message);
        for(var player:level.players())if(m.s.team.containsKey(Match.id(player)))
            player.displayClientMessage(Component.literal("§6"+message),true);
        return message;
    }
    static Board.Desk view(ServerPlayer p,Match m,List<Board.Mark> marks) {
        var c=m.campaign;
        if(c==null || !m.active() || !m.s.profile.equals("long") || !m.s.team.containsKey(Match.id(p)))return Board.Desk.NONE;
        boolean here=near(p,m);
        int x=m.s.priorityX,z=m.s.priorityZ;
        long until=m.s.priorityUntil;
        if(until>m.time())marks.add(new Board.Mark(x,z,"Цель штаба",0xffffc556,"priority"));
        marks.add(new Board.Mark(DESK.x(),DESK.z(),"Штаб · карта",0xffffd477,"desk"));
        if(!here)return new Board.Desk(false,false,false,x,z,until,0,0,0,0,0,0,0,0,0);
        var l=c.logistics();
        int shells=l.stores().stream().filter(s->s.open()).mapToInt(s->l.available(s.id()).getOrDefault(Item.SHELLS,0)).sum();
        return new Board.Desk(true,authorized(p,m),Quartermaster.canManage(m,p),x,z,until,(int)c.units().stream().filter(u->u.human()).count(),
                c.rescue().wounded()+(int)m.s.team.values().stream().filter(t->t.down>0).count(),
                (int)c.convoys().stream().filter(t->t.human()).count(),c.reserve(),c.rations(),c.materials(),shells,
                Recon.received(p,m),l.orders().size());
    }
}

package ru.lastbahmut.network;

import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.api.TerrainWindow;
import ru.lastbahmut.api.TerrainWindow.*;


@GameTestHolder(LastBahmut.ID)
@PrefixGameTestTemplate(false)
public final class SurveyGame {
    private static TerrainWindow window(List<Column> columns) {
        return new TerrainWindow("campaign",42,500,450,32,32,new Versions(2,7,9),columns);
    }
    private static void roundTrip(GameTestHelper test,TerrainWindow window,int maxBytes) {
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        try {
            SurveyLink.write(buf,window);
            test.assertTrue(buf.readableBytes()<=maxBytes,"Survey exceeds wire budget");
            test.assertTrue(window.equals(SurveyLink.read(buf)),"Terrain data changed in transit");
            test.assertTrue(buf.readableBytes()==0,"Trailing data");
        } finally {buf.release();}
    }
    @GameTest(template="stand")
    public static void survey(GameTestHelper test) {
        roundTrip(test,window(List.of()),180);
        roundTrip(test,window(List.of(new Column(500,450,65,64,Feature.ROAD,Road.PAVED,""),
                new Column(507,450,64,0,Feature.BLOCKED,Road.NONE,"trunk"),
                new Column(531,481,61,0,Feature.BLOCKED,Road.DAMAGED,"trunk"))),210);
        test.succeed();
    }
}

package ru.lastbahmut.audio;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BattleSoundTest {
    @Test void shockUsesActualHeightAndOnlyNonSmokeImpacts() {
        assertEquals(100,BattleSound.at(0,0,0,6).shock());
        assertEquals(0,BattleSound.at(0,0,0,0).shock());
        assertEquals(0,BattleSound.at(0,15,0,6).shock());
        assertEquals(BattleSound.at(3,-4,0,6).shock(),BattleSound.at(0,0,5,6).shock());
        assertTrue(BattleSound.at(5,0,0,4).shock()<BattleSound.at(5,0,0,6).shock());
        assertFalse(BattleSound.at(5,0,0,0).impact());
    }

    @Test void echoLosesDetailAndArrivesLaterWithDistance() {
        assertEquals(BattleSound.at(200,0,0,0), BattleSound.at(205,0,-1,0));
        assertEquals(1,BattleSound.at(45,0,0,6).x(),1e-6);
        assertEquals(-1,BattleSound.at(0,0,-45,6).z(),1e-6);
        assertTrue(BattleSound.at(47,0,0,6).nearby());
        assertFalse(BattleSound.at(48,0,0,6).nearby());
        assertEquals(10,BattleSound.at(176,0,0,0).delayTicks());
        for (int d=1;d<BattleSound.RANGE;d++) {
            var a=BattleSound.at(d-1,0,0,0);
            var b=BattleSound.at(d,0,0,0);
            assertTrue(b.delayTicks()>=a.delayTicks() && b.gain()<=a.gain() && b.gain()>0);
        }
        assertNull(BattleSound.at(0,0,BattleSound.RANGE,6));
        assertNull(BattleSound.at(Double.NaN,0,0,6));
    }

    private static byte[] resource(String path) throws IOException {
        try(var in=BattleSoundTest.class.getResourceAsStream("/assets/lastbahmut/"+path)) {
            assertNotNull(in,path);
            return in.readAllBytes();
        }
    }

    @Test void bothVoiceTakesAndBattleEventsShipWithTranslatedCaptions() throws IOException {
        var events=JsonParser.parseString(new String(resource("sounds.json"),StandardCharsets.UTF_8)).getAsJsonObject();
        for(String locale: Set.of("ru_ru","en_us")) {
            var text=JsonParser.parseString(new String(resource("lang/"+locale+".json"),StandardCharsets.UTF_8)).getAsJsonObject();
            for(int i=1;i<=4;i++)assertTrue(text.has("lastbahmut.06.intro.order."+i));
            for(String key: Set.of("battle.impact","battle.distant","intro.carriage","intro.order_"+locale.substring(0,2))) {
                var definition=events.getAsJsonObject(key);
                assertTrue(text.has(definition.get("subtitle").getAsString()));
                var sample=definition.getAsJsonArray("sounds").get(0);
                String name=sample.isJsonObject()?sample.getAsJsonObject().get("name").getAsString():sample.getAsString();
                assertEquals("lastbahmut:"+key.replace('.','/'),name);
                byte[] ogg=resource("sounds/"+key.replace('.','/')+".ogg");
                assertEquals("OggS",new String(ogg,0,4,StandardCharsets.US_ASCII));
                assertEquals("vorbis",new String(ogg,29,6,StandardCharsets.US_ASCII));
                assertEquals(1,ogg[39],"spatial audio needs mono");
            }
        }
    }
}

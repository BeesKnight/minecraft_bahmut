package ru.lastbahmut.engineering;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import ru.lastbahmut.engineering.Blueprint.Kind;
import ru.lastbahmut.engineering.Blueprint.Material;
import static org.junit.jupiter.api.Assertions.*;

final class FieldModelsTest {
    private static JsonObject json(String path) throws Exception {
        try(var stream=FieldModelsTest.class.getResourceAsStream("/assets/lastbahmut/"+path+".json")) {
            assertNotNull(stream,path);
            return JsonParser.parseReader(new InputStreamReader(stream,StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void allFieldBlocksHaveModelsAndResolvableTextureSlots() throws Exception {
        for(var tile:Material.values())if(tile.custom()) {
            String id=tile.name().toLowerCase(Locale.ROOT);
            var variants=json("blockstates/"+id).getAsJsonObject("variants");
            var model=json("models/block/"+id);
            int i=0;
            for(var side:new String[]{"south","west","north","east"}) {
                var state=variants.getAsJsonObject("facing="+side);
                assertEquals("lastbahmut:block/"+id,state.get("model").getAsString());
                assertEquals(90*i++,state.get("y").getAsInt());
            }
            var slots=model.getAsJsonObject("textures");
            assertTrue(slots.has("particle"));
            for(var element:model.getAsJsonArray("elements")) {
                var faces=element.getAsJsonObject().getAsJsonObject("faces");
                assertEquals(6,faces.size());
                for(var face:faces.entrySet()){
                    var texture=face.getValue().getAsJsonObject().get("texture").getAsString();
                    assertTrue(texture.startsWith("#") && slots.has(texture.substring(1)),id+" / "+texture);
                }
            }
        }
    }

    @ParameterizedTest @EnumSource(Kind.class)
    void partialConstructionIsMonotonicAndEndsAtTheCompletePlan(Kind kind) {
        for(int turn=0;turn<4;turn++) {
            var plan=new Planner.Stroke(kind,120,150,turn,kind.line()?4:1,0).plans().getFirst();
            var seq=BuildSequence.forPlan(plan);
            int total=kind.duration*10;
            assertEquals(0,seq.target(total,total));
            int last=0;
            for(int i=total;i>=0;i-=10) {
                int next=seq.target(total,i);
                assertTrue(next>=last && next<=last+1);
                last=next;
            }
            assertEquals(seq.steps().size(),last);
            var programmed=new HashMap<String,Blueprint.Cell>();
            for(var cell:seq.steps())programmed.put(cell.x()+"/"+cell.y()+"/"+cell.z(),cell);
            for(var cell:plan.cells(kind.maxHealth)) {
                var key=cell.x()+"/"+cell.y()+"/"+cell.z();
                if(cell.tile()==Material.EMPTY && cell.y()>=64)assertFalse(programmed.containsKey(key));
                else assertEquals(cell,programmed.get(key));
            }
            if(kind.cut()) {
                assertEquals(seq.earth(),seq.target(total,3*total/5));
                assertTrue(seq.steps().subList(0,seq.earth()).stream().allMatch(c->c.tile()==Material.EMPTY));
            }
        }
    }

    @Test void evenShortCutsHaveAnExposedFiringPositionInEveryDirection() {
        for(int size=1;size<=4;size++)for(int turn=0;turn<4;turn++)for(Kind kind:new Kind[]{Kind.TRENCH,Kind.DITCH}){
            var b=new Planner.Stroke(kind,125,155,turn,size,0).plans().getFirst();
            var cells=b.cells(kind.maxHealth);
            var step=cells.stream().filter(c->c.tile()==Material.FIRE_STEP).findFirst().orElseThrow();
            assertEquals(62,step.y());
            assertEquals(step.x(),b.x()+b.forwardZ()*b.firingSide());
            assertEquals(step.z(),b.z()-b.forwardX()*b.firingSide());
            assertTrue(cells.stream().filter(c->c.y()>62 && c.x()==step.x() && c.z()==step.z())
                    .allMatch(c->c.tile().passable()));
        }
    }
}

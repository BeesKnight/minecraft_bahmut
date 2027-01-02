package ru.lastbahmut.network;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.TerrainWindow;
import ru.lastbahmut.api.TerrainWindow.*;
import static org.junit.jupiter.api.Assertions.*;

final class SurveyLinkTest {
    private TerrainWindow window(List<Column> columns) {
        return new TerrainWindow("campaign",42,500,450,32,32,new Versions(2,7,9),columns);
    }
    @Test void repeatedOrHiddenCoordinatesAreRejected() {
        var a=new Column(501,450,64,64,Feature.ROAD,Road.ORIGINAL,"");
        assertThrows(IllegalArgumentException.class,()->window(List.of(a,a)));
        assertThrows(IllegalArgumentException.class,()->window(List.of(new Column(532,450,64,63,Feature.ROAD,Road.NONE,""))));
    }
}

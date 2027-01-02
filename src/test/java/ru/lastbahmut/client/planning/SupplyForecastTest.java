package ru.lastbahmut.client.planning;

import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.economy.Logistics;
import static org.junit.jupiter.api.Assertions.*;

class SupplyForecastTest {
    @Test void hundredSuppliesRequireThreeBatchesAndOneSharedReserve() {
        var recipe=Recipe.WORKSHOP;
        var plan=SupplyForecast.batch(recipe,Math.ceilDiv(100,recipe.quantity),0,5,4,120,0,false);
        assertEquals(3,plan.batches());
        assertEquals(120,plan.output());
        assertEquals(Map.of(Item.TIMBER,120,Item.STONE,60),plan.inputs());
        assertEquals(1,plan.staffLeft());
        assertEquals(120,plan.firstSeconds());
    }

    @Test void reassignmentDoesNotDoubleChargeInputsOrWorkers() {
        var plan=SupplyForecast.batch(Recipe.WORKSHOP,3,2,1,2,600,27,true);
        assertEquals(Map.of(Item.TIMBER,80,Item.STONE,40),plan.inputs());
        assertEquals(1,plan.staffLeft());
        assertEquals(27,plan.firstSeconds());
        var continuous=SupplyForecast.batch(Recipe.MILL,0,1,0,2,600,240,false);
        assertEquals(80,continuous.output());
        assertEquals(-1,continuous.staffLeft());
        assertEquals(900,continuous.firstSeconds());
    }

    @Test void forecastBoundsCargoWithoutInventingEligibleCasualties() {
        var stock=Map.of(Item.FOOD,Logistics.units(Item.FOOD)*20+1,Item.BANDAGE,1);
        var wagon=SupplyForecast.load(stock,1,false,20);
        assertEquals(22,wagon.boxes());
        assertEquals(2,wagon.minimumLeft());
        assertEquals(3,wagon.stretchers());
        assertEquals(3,wagon.crewLimit());
        var limited=SupplyForecast.load(stock,2,true,5);
        assertEquals(4,limited.stretchers());
        assertEquals(12,limited.minimumLeft());
        var walk=SupplyForecast.load(stock,0,false,20);
        assertEquals(22,walk.minimumLeft());
        assertEquals(0,walk.crewLimit());
        assertEquals(0,walk.stretchers());
    }
}

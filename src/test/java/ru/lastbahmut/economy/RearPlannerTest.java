package ru.lastbahmut.economy;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.economy.Depot.Item.MATERIAL;
import static ru.lastbahmut.economy.Depot.Item.TIMBER;
import static ru.lastbahmut.economy.RearPlanner.Goal.ARROWS;
import static ru.lastbahmut.economy.RearPlanner.Goal.MATERIALS;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;

class RearPlannerTest {
    @Test void mixedQuoteExcludesHeldMaterialsAndBooksOneBatchOnly() {
        var c=Campaign.start("long",1,3,4110);
        var l=c.logistics();
        var p=l.planner();
        assertTrue(l.reserve(0,Map.of(MATERIAL,c.materials()-20)));
        assertTrue(p.request(c,new RearPlanner.Request(MATERIALS,0,1,4)));
        var quote=p.quotes(c).getFirst();
        assertEquals(80,quote.need());
        assertEquals(2,quote.batches());
        assertEquals(80,quote.output());
        assertEquals(0,quote.surplus());
        assertEquals(RearPlanner.Status.READY,quote.status());
        p.tick(c);
        assertEquals(0,l.depot().workers());
        int timber=l.depot().get(TIMBER);
        assertTrue(p.approve(c,MATERIALS,quote.revision(),quote.made()));
        assertFalse(p.approve(c,MATERIALS,quote.revision(),quote.made()));
        assertEquals(timber-40,l.depot().get(TIMBER));
        p.mode(RearPlanner.Mode.MANUAL);
        assertEquals(40,p.quotes(c).getFirst().incoming());
        assertEquals(4,l.depot().workers());
    }

    @Test void missingTimberPointsAtTheActualFlagAndCannotBeOrderedBlindly() {
        var c=Campaign.start("long",1,1,4110);
        var l=c.logistics();
        var p=l.planner();
        assertTrue(c.spendMaterial(c.materials()));
        assertTrue(p.request(c,new RearPlanner.Request(MATERIALS,0,1,4)));
        var quote=p.quotes(c).getFirst();
        assertEquals(RearPlanner.Status.SUPPLY,quote.status());
        assertEquals(Depot.Recipe.LUMBER,quote.next());
        assertEquals(l.sector("sawmill").x,quote.flagX());
        assertFalse(p.approve(c,MATERIALS,quote.revision(),quote.made()));
        assertFalse(p.request(c,new RearPlanner.Request(ARROWS,9876,1,4)));
    }

    @Test void approvalIsInvalidatedByAChangedBillAndModeSwitchPreservesPaidBatch() {
        var c=Campaign.start("long",1,3,4110);
        var l=c.logistics();
        var p=l.planner();
        assertTrue(c.spendMaterial(c.materials()-10));
        assertTrue(p.request(c,new RearPlanner.Request(MATERIALS,0,1,4)));
        var quote=p.quotes(c).getFirst();
        assertEquals(3,quote.batches());
        assertEquals(30,quote.surplus());
        assertTrue(c.spendMaterial(5));
        assertFalse(p.approve(c,MATERIALS,quote.revision(),quote.made()));
        p.mode(RearPlanner.Mode.AUTO);
        p.tick(c);
        int timber=l.depot().get(TIMBER);
        p.tick(c);
        assertEquals(timber,l.depot().get(TIMBER));
        assertEquals(40,p.quotes(c).getFirst().incoming());
        p.mode(RearPlanner.Mode.MANUAL);
        var saved=Campaign.load(c.save()).logistics();
        assertEquals(RearPlanner.Mode.MANUAL,saved.planner().mode());
        assertEquals(timber,saved.depot().get(TIMBER));
        assertTrue(saved.progress(Depot.Recipe.WORKSHOP).reserved());
    }
}

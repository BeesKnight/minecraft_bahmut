package ru.lastbahmut.acceptance.campaign;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.economy.FirstDelivery;
import ru.lastbahmut.economy.ProductionPlan;
import ru.lastbahmut.maps.BattleMap;

import static org.junit.jupiter.api.Assertions.*;

/** Model checks for the starting budget and the first winter supply chain. */
class CampaignBalanceTest {
    private static final String LEADER = "leader";
    private static final long SEED = 7;
    private static final int OBSERVATION_TICK = 13_000;
    private static final int DELIVERY_LIMIT = 15_000;

    @ParameterizedTest
    @EnumSource(Profile.class)
    void startAccountsForBothArmiesAcrossPartySizes(Profile profile) {
        for (int difficulty = 0; difficulty <= 3; difficulty++) {
            for (int players = 1; players <= 12; players++) {
                String scenario = profile.key + " difficulty=" + difficulty + " players=" + players;
                var campaign = Campaign.start(profile.key, difficulty, players, SEED);
                if (players == 1) {
                    campaign.solo(LEADER);
                    assertTrue(campaign.solo().escort() > 0, scenario);
                    assertEquals(1, campaign.squads(LEADER).size(), scenario);
                }
                var units = campaign.units();
                long friendly = units.stream().filter(Campaign.Unit::human).count();
                long enemy = units.size() - friendly;
                assertEquals(units.size(), units.stream().map(Campaign.Unit::id).distinct().count(), scenario);
                assertEquals(profile.men(players), friendly + campaign.reserve(), scenario);
                assertEquals(profile.potential(players, difficulty), enemy + campaign.enemyReserve(), scenario);
                assertEquals(profile.material(profile.men, players, difficulty), friendly + campaign.kits(), scenario);
                long archers = units.stream().filter(u -> u.human() && u.role().equals("archer")).count();
                assertEquals(profile.material(profile.men * 8, players, difficulty),
                        campaign.arrows() + 24 * archers, scenario);
                var restored = Campaign.load(campaign.save());
                assertEquals(units, restored.units(), scenario);
                assertEquals(campaign.reserve(), restored.reserve(), scenario);
                assertEquals(campaign.enemyReserve(), restored.enemyReserve(), scenario);
                assertEquals(campaign.logistics().available(0), restored.logistics().available(0), scenario);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void firstWinterLoadIsCreditedOnceOrLostAfterReload(int difficulty) {
        var map = BattleMap.load("long");
        var campaign = Campaign.start("long", difficulty, 1, SEED);
        campaign.solo(LEADER);
        assertTrue(campaign.openFront(LEADER, 1));
        var base = map.spawn(true);
        var village = map.flags().get(4);
        // Move at 4 m/s in the model. Leave all patrols and enemy operations active.
        int travel = (village.z() - base.z()) * 5;
        for (int tick = 1; tick <= travel; tick++) {
            campaign.tick(List.of(new Campaign.Player(LEADER, base.x(), base.z() + tick / 5.0, true)), List.of());
        }
        var holding = List.of(new Campaign.Player(LEADER, village.x(), village.z(), true));
        while (campaign.ticks() < travel + 3600 && !campaign.ready("sawmill")) {
            campaign.tick(holding, List.of());
        }
        assertTrue(campaign.startShift(LEADER, 1));
        assertFalse(campaign.startShift(LEADER, 1));
        int timber = stock(campaign, Item.TIMBER);
        while (campaign.ticks() < DELIVERY_LIMIT && !campaign.logistics().progress(Recipe.LUMBER).loaded()) {
            campaign.tick(holding, List.of());
        }
        var load = campaign.logistics().progress(Recipe.LUMBER);
        assertTrue(load.loaded());
        assertEquals(0, load.rear());
        assertEquals(timber, stock(campaign, Item.TIMBER));

        String checkpoint = campaign.save();
        var delivered = Campaign.load(checkpoint);
        var intercepted = Campaign.load(checkpoint);
        intercepted.destroyConvoy(load.trip());
        intercepted.destroyConvoy(load.trip());
        intercepted = Campaign.load(intercepted.save());
        long received = -1;
        long estimateAt = -1;
        int estimateSeconds = -1;
        int calculating = 0;
        while (delivered.ticks() < DELIVERY_LIMIT) {
            var view = receipt(delivered, load.trip());
            if (delivered.ticks() == OBSERVATION_TICK) {
                System.out.printf("QA tick=%d difficulty=%d phase=%s x=%d z=%d etaSeconds=%d timber=%d%n",
                        delivered.ticks(), difficulty, view.phase(), view.x(), view.z(), view.seconds(),
                        stock(delivered, Item.TIMBER));
            }
            if (view.phase() == FirstDelivery.Phase.RECEIVED) {
                if (received < 0) received = delivered.ticks();
                if (delivered.ticks() >= OBSERVATION_TICK) break;
            } else {
                assertEquals(FirstDelivery.Phase.HAUL, view.phase(), "Unexpected first shipment outcome");
                assertEquals(timber, stock(delivered, Item.TIMBER), "Timber before unloading");
                if (view.seconds() < 0) {
                    calculating++;
                    estimateAt = -1;
                } else if (estimateAt < 0) {
                    estimateAt = delivered.ticks();
                    estimateSeconds = view.seconds();
                }
            }
            delivered.tick(holding, List.of());
            intercepted.tick(holding, List.of());
        }
        assertTrue(received >= 0, "First shipment did not reach the store before the limit");
        assertTrue(estimateAt >= 0, "No travel estimate for the delivered shipment");
        long travelTicks = received - estimateAt;
        System.out.printf("QA difficulty=%d loaded=%d received=%d predictedSeconds=%d travelTicks=%d calculating=%d%n",
                difficulty, campaign.ticks(), received, estimateSeconds, travelTicks, calculating);
        // The dashboard rounds up to whole seconds. A new search invalidates the previous estimate.
        assertEquals(estimateSeconds, Math.ceilDiv(travelTicks, 20L), "Arrival estimate after the last search");
        assertEquals(1, delivered.logistics().progress(Recipe.LUMBER).rear());
        assertEquals(0, intercepted.logistics().progress(Recipe.LUMBER).rear());
        assertEquals(1, intercepted.logistics().progress(Recipe.LUMBER).lost());
        assertEquals(timber + 80, stock(delivered, Item.TIMBER));
        assertEquals(timber, stock(intercepted, Item.TIMBER));
        assertEquals(0, intercepted.logistics().incoming(0, Item.TIMBER));
        assertEquals(delivered.reserve() - 1, intercepted.reserve());
        checkReceipt(delivered, load.trip(), FirstDelivery.Phase.RECEIVED);
        checkReceipt(intercepted, load.trip(), FirstDelivery.Phase.LOST);

        int materials = delivered.materials();
        int stone = stock(delivered, Item.STONE);
        ProductionPlan.start(delivered, true, Recipe.WORKSHOP, 0);
        assertEquals(4, delivered.logistics().progress(Recipe.WORKSHOP).workers());
        for (int tick = 0; tick < 2400; tick++) {
            delivered.tick(holding, List.of());
        }
        var restored = Campaign.load(delivered.save());
        assertEquals(timber + 40, stock(restored, Item.TIMBER));
        assertEquals(stone - 20, stock(restored, Item.STONE));
        assertEquals(1, restored.logistics().progress(Recipe.WORKSHOP).rear());
        assertEquals(materials + 40, restored.materials());
        assertTrue(restored.fundWork(40, 0));
        assertEquals(materials, restored.materials());
    }

    private static int stock(Campaign campaign, Item item) {
        return campaign.logistics().available(0).getOrDefault(item, 0);
    }

    private static FirstDelivery.View receipt(Campaign campaign, long trip) {
        var rows = campaign.logistics().firstDeliveries(campaign::ready);
        assertEquals(1, rows.size());
        assertEquals(trip, rows.getFirst().trip());
        return rows.getFirst();
    }

    private static void checkReceipt(Campaign campaign, long trip, FirstDelivery.Phase phase) {
        assertEquals(phase, receipt(campaign, trip).phase());
    }
}

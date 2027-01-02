package ru.lastbahmut.platform;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.FieldCare;
import ru.lastbahmut.medical.Triage;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.transport.PassengerTrip;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MedicsTest {
    @Test void exhaustionCountsDisconnectedAndDepartedPlayersUntilTheyNeedAReplacement() {
        var roster=new Match.Roster(new java.util.HashMap<>(),new java.util.HashMap<>());
        var member=new Match.Member("Waiting");
        member.respawn=1;
        roster.team().put("online",member);
        assertFalse(roster.hasFighter());
        assertFalse(roster.hasPatient());
        var absent=new Match.Member("Away");
        roster.team().put("offline",absent);
        assertTrue(roster.hasFighter());
        roster.departed().put("offline",roster.team().remove("offline"));
        assertTrue(roster.hasFighter());
        absent.down=60;
        assertFalse(roster.hasFighter());
        assertTrue(roster.hasPatient());
        absent.down=0;
        absent.respawn=1;
        assertFalse(roster.hasFighter());
        assertFalse(roster.hasPatient());
    }

    @Test void onlyAPresentBearerWithALiveStretcherCanDelayAnAssault() {
        var patient=new Match.Member("Patient");
        var bearer=new Match.Member("Bearer");
        var team=java.util.Map.of("lead",bearer);
        var care=patient.injury.care=new FieldCare();
        patient.down=100;
        assertTrue(care.begin("medic",true,false));
        for(int i=0;i<60;i++)patient.down=care.tick(patient.down,true).remaining();
        assertFalse(Medics.Injury.carrying(patient,team));
        assertTrue(care.carry("lead"));
        assertTrue(Medics.Injury.carrying(patient,team));
        bearer.down=5;
        assertFalse(Medics.Injury.carrying(patient,team));
        bearer.down=0;
        var gson=new Gson();
        patient.injury=gson.fromJson(gson.toJson(patient.injury),Medics.Injury.class);
        patient.injury.y=65.4;
        assertTrue(Medics.Injury.carrying(patient,team));
        patient.injury.release("lead",null,null);
        assertFalse(Medics.Injury.carrying(patient,team));
        assertTrue(patient.injury.care.carry("lead"));
        patient.down=1;
        assertTrue(Medics.Injury.carrying(patient,team));
        var last=patient.injury.care.tick(patient.down,false);
        patient.down=last.remaining();
        assertEquals(FieldCare.Event.DIED,last.event());
        assertFalse(Medics.Injury.carrying(patient,team));
    }

    @Test void payingForABedEndsTheStretcherHoldDuringTreatment() {
        var patient=new Match.Member("Patient");
        var team=java.util.Map.of("lead",new Match.Member("Bearer"));
        var care=patient.injury.care=new FieldCare();
        patient.down=100;
        assertTrue(care.begin("medic",true,false));
        for(int i=0;i<60;i++)patient.down=care.tick(patient.down,true).remaining();
        assertTrue(care.carry("lead"));
        assertTrue(Medics.Injury.carrying(patient,team));
        var paid=ru.lastbahmut.medical.Rescue.Supply.MATERIAL;
        assertEquals(paid,care.admit("hospital/1",new java.util.HashSet<>(),()->paid));
        assertFalse(Medics.Injury.carrying(patient,team));
    }

    @Test void disconnectedHelperAndLateRejoinCannotFinishAReplacementMedicsDressing() {
        var patient=new Match.Member("Wounded");
        patient.down=100;
        var care=patient.injury.care=new FieldCare();
        assertTrue(care.begin("missing",true,false));
        for(int i=0;i<59;i++)patient.down=care.tick(patient.down,true).remaining();
        patient.injury.release("missing",null,null);
        assertNull(care.helper());
        assertEquals(0,care.work());
        assertEquals(41,patient.down);
        assertTrue(care.begin("other",true,false));
        patient.injury.release("missing",null,null);
        assertEquals("other",care.helper());
        assertEquals(60,care.work());
    }

    @Test void reconnectingDuringAPausePreservesDressingAndTheSameStretcher() {
        var patient=new Medics.Injury();
        patient.care=new FieldCare();
        assertTrue(patient.care.begin("medic",true,false));
        for(int i=0;i<59;i++)patient.care.tick(60-i,true);
        var gson=new Gson();
        patient=gson.fromJson(gson.toJson(patient),Medics.Injury.class);
        assertEquals(1,patient.care.work());
        assertEquals("medic",patient.care.helper());
        assertFalse(patient.care.begin("other",true,false));
        assertEquals(FieldCare.Event.BANDAGED,patient.care.tick(1,true).event());
        patient.x=503;
        patient.y=65.4;
        patient.z=2400;
        assertTrue(patient.care.carry("bearer"));
        patient=gson.fromJson(gson.toJson(patient),Medics.Injury.class);
        assertEquals("bearer",patient.care.lead());
        assertFalse(patient.care.carry("bearer"));
        assertEquals(65.4,patient.y);
        assertEquals(2400,patient.z);
        assertEquals(99,patient.care.tick(100,false).remaining());
    }

    @Test void departingPatientKeepsMovingButMissingBearerAtResumeDropsAtTheLastSafeBank() {
        var patient=new Medics.Injury();
        patient.care=new FieldCare();
        assertTrue(patient.care.begin("medic",true,false));
        for(int i=0;i<60;i++)patient.care.tick(60-i,true);
        assertTrue(patient.care.carry("bearer"));
        var map=BattleMap.load("long");
        var nav=new Navigation(map);
        var trip=PassengerTrip.express(map,nav,500.5,2700.5,
                new PassengerTrip.Stop(500.5,2500.5),"Санитарная",List.of(),-1);
        assertNotNull(trip);
        for(int i=0;i<200 && !PassengerTrip.crossing(map,trip.x(),trip.z());i++) {
            nav.advance();
            assertEquals(PassengerTrip.Result.MOVING,trip.advance(map,nav,true,null));
        }
        assertTrue(PassengerTrip.crossing(map,trip.x(),trip.z()));
        patient.x=trip.bench().x();
        patient.y=65.4;
        patient.z=trip.bench().z();
        patient.release("patient",null,null);
        assertEquals("bearer",patient.care.lead());
        var gson=new Gson();
        String saved=gson.toJson(patient);
        trip=gson.fromJson(gson.toJson(trip),PassengerTrip.class);
        trip.validate(map);
        patient=gson.fromJson(saved,Medics.Injury.class);
        assertEquals("bearer",patient.care.lead());
        patient.release("bearer",trip,nav);
        assertNull(patient.care.lead());
        assertFalse(PassengerTrip.crossing(map,patient.x,patient.z));
        assertEquals(trip.safeX(),patient.x);
        assertEquals(trip.safeZ(),patient.z);
        assertEquals(nav.floor(trip.safeX(),trip.safeZ()),patient.y);
        assertEquals(99,patient.care.tick(100,false).remaining());
        assertTrue(patient.care.carry("next"));
        patient.release("bearer",null,null);
        assertEquals("next",patient.care.lead());

        var present=gson.fromJson(saved,Medics.Injury.class);
        nav.advance();
        assertEquals(PassengerTrip.Result.MOVING,trip.advance(map,nav,true,null));
        assertEquals("bearer",present.care.lead());
        assertNotEquals(present.z,trip.bench().z());
    }

    @Test void leavingAPairAndLosingTheLeaderKeepTheLastOnFootAnchor() {
        var patient=new Medics.Injury();
        patient.care=new FieldCare();
        assertTrue(patient.care.begin("medic",true,false));
        for(int i=0;i<60;i++)patient.care.tick(60-i,true);
        assertTrue(patient.care.carry("one"));
        assertTrue(patient.care.carry("two"));
        patient.x=78;
        patient.z=90;
        patient.release("two",null,null);
        assertEquals("one",patient.care.lead());
        assertNull(patient.care.partner());
        assertTrue(patient.care.carry("three"));
        patient.release("one",null,null);
        assertNull(patient.care.lead());
        assertNull(patient.care.partner());
        assertEquals(78,patient.x);
        assertEquals(90,patient.z);
    }

    @Test void aRefusalIsBoundToOnePriceOnePhaseAndTenSecondsOfMatchTime() {
        var injury=new Medics.Injury();
        var quote=new Triage.Refusal(15,true,false,FieldCare.Phase.BLEEDING);
        var empty=new Triage.Refusal(15,true,true,FieldCare.Phase.BLEEDING);
        assertTrue(empty.price().contains("резерв пуст"));
        assertTrue(quote.price().contains("15 с · 1 из резерва"));
        assertFalse(new Triage.Refusal(15,false,false,FieldCare.Phase.BLEEDING).price().contains("резерв"));
        assertFalse(injury.prompted(quote,13));
        injury.request(quote,13);
        assertTrue(injury.prompted(quote,212));
        assertFalse(injury.prompted(quote,213));
        assertFalse(injury.prompted(empty,14));
        assertFalse(injury.prompted(new Triage.Refusal(25,true,false,FieldCare.Phase.BLEEDING),14));
        assertFalse(injury.prompted(new Triage.Refusal(15,true,false,FieldCare.Phase.STABLE),14));
        var gson=new Gson();
        injury=gson.fromJson(gson.toJson(injury),Medics.Injury.class);
        assertFalse(injury.prompted(quote,14));
    }
}

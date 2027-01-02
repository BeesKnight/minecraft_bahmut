package ru.lastbahmut.platform;

import com.google.gson.Gson;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.medical.FieldCare;
import ru.lastbahmut.transport.PassengerTrip;

@GameTestHolder(LastBahmut.ID)
@PrefixGameTestTemplate(false)
public final class ArmyMedicalTest {
    @GameTest(template="stand", batch="medical")
    public static void bearerDeadline(GameTestHelper test) {
        var match=new Match();
        var id=UUID.randomUUID();
        var casualty=UUID.randomUUID();
        var patient=new Match.Member("Patient");
        match.s.team.put(id.toString(),new Match.Member("Bearer"));
        match.s.team.put(casualty.toString(),patient);
        patient.injury.care=new FieldCare();
        patient.injury.care.stabilizeByMedic();
        test.assertTrue(patient.injury.care.carry(id.toString()),"Expected active reservation");
        patient.down=17;
        var trip=PassengerTrip.board(new PassengerTrip.Vehicle(0,"Ambulance","",500.5,64,170.5,
                462.5,182.5,0,0,PassengerTrip.SPEED),List.of(),-8_000_000L);
        test.assertTrue(trip.seats().reserve(id,casualty,0),"Expected active reservation");
        var gson=new Gson();
        var transport=gson.toJsonTree(match.s.transport).getAsJsonObject();
        var ride=gson.toJsonTree(trip).getAsJsonObject();
        ride.addProperty("calculating",true);
        transport.getAsJsonObject("rides").add(Long.toString(trip.id()),ride);
        transport.addProperty("serial",1);
        match.s.transport=gson.fromJson(transport,TransportService.class);
        test.assertTrue(match.s.transport.rideSeconds(id.toString(),0) == -1,"Unexpected countdown or ETA");
        test.assertTrue(Medics.awaitingBearer(match,id.toString()),"Expected active reservation");
        test.assertTrue(Medics.bearerDeadline(match,id.toString()) == 17,"Unexpected countdown or ETA");
        test.assertTrue(!(Medics.awaitingBearer(match,casualty.toString())),"Unexpected active reservation");
        match.s.departed.put(casualty.toString(),match.s.team.remove(casualty.toString()));
        test.assertTrue(Medics.awaitingBearer(match,id.toString()),"Expected active reservation");
        patient.down=1;
        test.assertTrue(Medics.bearerDeadline(match,id.toString()) == 1,"Unexpected countdown or ETA");
        patient.down=0;
        test.assertTrue(!(Medics.awaitingBearer(match,id.toString())),"Unexpected active reservation");
        test.assertTrue(Medics.bearerDeadline(match,id.toString()) == 0,"Unexpected countdown or ETA");
        test.succeed();
    }
}

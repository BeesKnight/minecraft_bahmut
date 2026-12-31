package ru.lastbahmut.persistence;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.evacuation.MillSession;
import static org.junit.jupiter.api.Assertions.*;

/** The only process stopped here is a short-lived, pure-Java writer in an isolated JUnit directory. */
class CrashTest {
    @TempDir Path temp;

    public static final class Writer {
        public static void main(String[] args) throws Exception {
            Path room=Path.of(args[0]);
            if(!room.equals(Path.of("").toAbsolutePath()) || !Files.exists(room.resolve("test-only")))throw new IllegalArgumentException();
            var log=new CommandLog(room);
            var base=log.replay(new Checkpoint(room).read());
            if(base==null || base.sequence()!=1)throw new IllegalStateException();
            if(args[1].equals("before"))Runtime.getRuntime().halt(40);
            log.append(UUID.fromString(args[2]),2,Files.readAllBytes(room.resolve("image")));
            Runtime.getRuntime().halt(41);
        }
    }

    private String interrupt(String when,String initial,String latest) throws Exception {
        Path room=Files.createTempDirectory(temp,"case-").toAbsolutePath();
        Files.createFile(room.resolve("test-only"));
        var snapshots=new Checkpoint(room);
        snapshots.write(1,initial.getBytes(StandardCharsets.UTF_8));
        Files.writeString(room.resolve("image"),latest);
        String cp=Stream.of(Writer.class,CommandLog.class).map(c->{
            try { return Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toString(); }
            catch(Exception e) { throw new IllegalStateException(e); }
        }).distinct().collect(Collectors.joining(File.pathSeparator));
        var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-cp",cp,Writer.class.getName(),room.toString(),when,UUID.randomUUID().toString())
                .directory(room.toFile()).redirectErrorStream(true).start();
        try {
            assertTrue(process.waitFor(20,TimeUnit.SECONDS));
            assertEquals(when.equals("before")?40:41,process.exitValue(),new String(process.getInputStream().readAllBytes()));
        } finally { if(process.isAlive())process.destroyForcibly(); }
        var result=new CommandLog(room).replay(snapshots.read());
        return new String(result.payload(),StandardCharsets.UTF_8);
    }

    @Test void exitBeforeWriteOrBetweenWriteAndReplyDuringLoadingAndDriving() throws Exception {
        var run=MillSession.create("close-entry",false);
        String start=run.save();
        run.advance(517);
        assertEquals(start,interrupt("before",start,run.save()));
        for(int tick:new int[]{517,1340}) {
            if(tick>517)run.advance(tick-517);
            var next=MillSession.load(interrupt("after",start,run.save()));
            assertEquals(run.view(),next.view());
            next.advance(5000);
            assertEquals(17,next.view().boxesDelivered());
            assertEquals(6,next.view().saved());
            assertTrue(next.view().gunDelivered());
            assertEquals(3560,next.view().lastArrivalTick());
        }
    }

    @Test void interruptionAtSecond29KeepsOneWinner() throws Exception {
        var c=Campaign.start("blitz",1,6,17);
        c.skipPreparation();
        String start=c.save();
        for(int x:List.of(228,250,272)) {
            var people=List.of(new Campaign.Player("a",x,570,true));
            for(int i=0;i<580;i++)c.tick(people,List.of());
            assertTrue(c.decisiveTick());
            c=Campaign.load(interrupt("after",start,c.save()));
            assertTrue(c.decisiveTick());
            for(int i=0;i<20;i++)c.tick(people,List.of());
        }
        assertEquals("human",c.winner());
        assertEquals(1,c.drainEvents().stream().filter(e->e.startsWith("Победа")).count());
    }
}

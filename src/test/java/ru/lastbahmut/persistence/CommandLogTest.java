package ru.lastbahmut.persistence;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CommandLogTest {
    @TempDir Path temp;
    private static final UUID ID=UUID.randomUUID();
    @Test void ignoreEveryTornTailAndContinueWriting() throws Exception {
        var log=new CommandLog(temp);
        assertNull(log.replay(null));
        log.append(ID,1,new byte[]{1,4,8});
        var file=temp.resolve("commands.bin");
        int first=(int)Files.size(file);
        log.append(ID,2,new byte[]{6,7});
        byte[] all=Files.readAllBytes(file);
        for(int i=first;i<all.length;i++) {
            Files.write(file,java.util.Arrays.copyOf(all,i));
            var reopened=new CommandLog(temp);
            assertArrayEquals(new byte[]{1,4,8},reopened.replay(null).payload());
            reopened.append(ID,3,new byte[]{2,3});
            assertArrayEquals(new byte[]{2,3},new CommandLog(temp).replay(null).payload());
        }
    }
    @Test void snapshotBeforeJournalRotationCannotRepeatACommand() throws Exception {
        var log=new CommandLog(temp);
        log.replay(null);
        log.append(ID,1,new byte[]{2});
        var newer=new Checkpoint.Snapshot(3,new byte[]{5});
        assertSame(newer,log.replay(newer));
        assertThrows(java.io.IOException.class,()->log.compact(2));
        log.compact(3);
        assertSame(newer,log.replay(newer));
        log.append(ID,4,new byte[]{6});
        assertEquals(4,new CommandLog(temp).replay(newer).sequence());
    }
    @Test void unknownFormatIsPreserved() throws Exception {
        var file=temp.resolve("commands.bin");
        Files.write(file,new byte[100]);
        assertThrows(java.io.IOException.class,()->new CommandLog(temp).replay(null));
        assertEquals(100,Files.size(file));
    }
}

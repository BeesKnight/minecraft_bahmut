package ru.lastbahmut.core;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.lastbahmut.intelligence.Dispatch;
import ru.lastbahmut.persistence.Checkpoint;
import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ContractsTest {
    @Test void aMapRefreshCanShareATickWithAnOrderAndOnlyOneRejection() {
        var window=new Requests.Window();
        assertEquals(Requests.Window.Result.ACCEPT,window.check(20,"a","view"));
        assertEquals(Requests.Window.Result.ACCEPT,window.check(20,"b","command 25 follow"));
        assertEquals(Requests.Window.Result.DUPLICATE,window.check(20,"b","command 25 follow"));
        assertEquals(Requests.Window.Result.BUSY,window.check(20,"c","command 27 attack"));
        assertEquals(Requests.Window.Result.DUPLICATE,window.check(20,"d","command 27 attack"));
        assertEquals(Requests.Window.Result.ACCEPT,window.check(21,"c","command 27 attack"));
        assertEquals(Requests.Window.Result.ACCEPT,window.check(21,"e","menu"));
        assertEquals(Requests.Window.Result.DUPLICATE,window.check(21,"f","view"));
    }
    @Test void retryAndConflictingVersion() {
        var requests = new Requests();
        var user = UUID.randomUUID();
        var request = UUID.randomUUID();
        var count = new AtomicInteger();
        assertEquals("1", requests.execute(user,request,7,7,"send",()->""+count.incrementAndGet()));
        Gson gson = new Gson();
        var restored = gson.fromJson(gson.toJson(requests),Requests.class);
        assertEquals("1",restored.execute(user,request,7,9,"send",()->fail("duplicate")));
        assertNotEquals("1",restored.execute(user,request,7,9,"different",()->fail("changed request")));
        assertNotEquals("1",restored.execute(user,UUID.randomUUID(),7,9,"send",()->fail("stale")));
        assertEquals("2",restored.execute(UUID.randomUUID(),request,9,9,"send",()->""+count.incrementAndGet()));
    }
    @Test void replayRetainsTheRefusalTypeIndependentlyOfPresentation() {
        var requests=new Requests();
        var actor=UUID.randomUUID();
        var id=UUID.randomUUID();
        var stale=requests.receipt(actor,id,1,2,"send",()->fail("outdated request executed"));
        assertEquals(Requests.Status.STALE,stale.status());
        var json=new Gson();
        var restored=json.fromJson(json.toJson(requests),Requests.class);
        assertEquals(stale,restored.receipt(actor,id,2,2,"send",()->fail("replayed request executed")));
        assertEquals(Requests.Status.CHANGED,restored.receipt(actor,id,2,2,"cancel",()->fail("reused ID")).status());
        assertEquals(stale,restored.receipt(actor,id,2,2,"send",()->fail("original receipt overwritten")));
        var literal="План уже изменён. Проверьте обновление и повторите.";
        var actual=restored.receipt(actor,UUID.randomUUID(),2,2,"send",()->literal);
        assertEquals(new Requests.Receipt(Requests.Status.REPLY,literal),actual);
    }
    @Test void aRestoredOrderRetainsBothTranslationKeysAndNeverReissuesTheKit() {
        var requests=new Requests();
        var actor=UUID.randomUUID();
        var id=UUID.randomUUID();
        var first=requests.issue(actor,id,3,3,"kit medic",
                ()->new Requests.Receipt(Requests.Status.REPLY,"Выбран класс «Медик».","lobby.kit","kit.medic"));
        var gson=new Gson();
        var restored=gson.fromJson(gson.toJson(requests),Requests.class);
        assertEquals(first,restored.issue(actor,id,3,8,"kit medic",()->fail("kit issued twice")));
        assertEquals(Requests.Status.CHANGED,restored.issue(actor,id,8,8,"kit scout",()->fail()).status());
    }
    @Test void pigeonPermissionAndArrival() {
        var intel = new Dispatch();
        assertTrue(intel.send("a","Пехота",9,15,0,120,false));
        assertEquals(1,intel.visible("a",0).size());
        assertTrue(intel.visible("b",199).isEmpty());
        assertEquals(0,intel.publish(199));
        assertEquals(1,intel.received(200));
        assertTrue(intel.visible("b",200).isEmpty());
        assertEquals(1,intel.publish(200));
        assertEquals(1,intel.visible("b",200).size());
        intel.prune(3601);
        assertTrue(intel.visible("b",3601).isEmpty());
    }
    @Test void delayedMailAndBirdLimit() {
        var intel = new Dispatch();
        assertTrue(intel.send("r","Пехота",30,90,0,240,true));
        assertTrue(intel.send("r","Пехота",30,90,100,12,false));
        assertTrue(intel.send("r","Пехота",30,90,100,12,false));
        assertTrue(intel.send("r","Пехота",30,90,100,12,false));
        assertFalse(intel.send("r","Пехота",30,90,100,12,false));
        assertEquals(1,intel.publish(120));
        assertEquals(0,intel.publish(600));
        assertEquals(100,intel.visible("b",600).getFirst().seen());
    }
    @Test void incompleteCheckpointCannotMaskGoodCopy(@TempDir Path temp) throws Exception {
        var store = new Checkpoint(temp);
        assertNull(store.read());
        store.write(1,new byte[]{2,3});
        store.write(2,new byte[]{5,6});
        assertEquals(2,store.read().sequence());
        Files.write(temp.resolve("pending.tmp"),new byte[]{9});
        Files.write(temp.resolve("match-0.bin"),new byte[]{0});
        assertArrayEquals(new byte[]{2,3},store.read().payload());
        var previous = temp.resolve("match-1.bin");
        byte[] damaged = Files.readAllBytes(previous);
        damaged[17] ^= 1;
        Files.write(previous,damaged);
        assertThrows(IOException.class,store::read);
    }
    @Test void rulesStayIndependentOfTheGame() throws IOException {
        var root = Path.of("src/main/java/ru/lastbahmut");
        try (var files=Files.walk(root)) {
            for (Path source : files.filter(p->p.toString().endsWith(".java")).toList()) {
                var group = root.relativize(source).getName(0).toString();
                String code = Files.readString(source);
                if (!group.equals("client"))
                    assertFalse(code.contains("net.minecraft.client.") || code.contains("net.neoforged.neoforge.client."),source.toString());
                if (group.equals("voice") && java.util.Set.of("RadioPlugin.java","RadioSwitch.java")
                        .contains(source.getFileName().toString())) continue;
                if (java.util.Set.of("platform","client","network","LastBahmut.java").contains(group)) continue;
                assertFalse(code.contains("net.minecraft.") || code.contains("net.neoforged.")
                        || code.contains("ru.lastbahmut.client.") || code.contains("ru.lastbahmut.platform."),source.toString());
            }
        }
    }
}

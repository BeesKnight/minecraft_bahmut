package ru.lastbahmut.persistence;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.zip.CRC32;
import static java.nio.file.StandardOpenOption.*;

/** One writer, two complete generations. The temporary file is never considered a commit. */
public final class Checkpoint {
    private static final int MAGIC = 0x4c423031;
    public record Snapshot(long sequence, byte[] payload) {}
    private final Path directory;

    public Checkpoint(Path directory) { this.directory = directory; }

    public void write(long sequence, byte[] bytes) throws IOException {
        Files.createDirectories(directory);
        var buffer = ByteBuffer.allocate(20 + bytes.length);
        buffer.putInt(MAGIC).putLong(sequence).putInt(bytes.length).put(bytes);
        var crc = new CRC32();
        crc.update(buffer.array(), 0, buffer.position());
        buffer.putInt((int)crc.getValue()).flip();
        Path tmp = directory.resolve("pending.tmp");
        try (FileChannel out = FileChannel.open(tmp, WRITE, CREATE, TRUNCATE_EXISTING)) {
            while (buffer.hasRemaining()) out.write(buffer);
            out.force(true);
        }
        Files.move(tmp, directory.resolve("match-" + (sequence & 1) + ".bin"),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    public Snapshot read() throws IOException {
        Snapshot newest = null;
        boolean present = false;
        for (int i = 0; i < 2; i++) {
            Path file = directory.resolve("match-" + i + ".bin");
            if (!Files.exists(file)) continue;
            present = true;
            if (Files.size(file) < 20 || Files.size(file) > 32L * 1024 * 1024) continue;
            byte[] data = Files.readAllBytes(file);
            ByteBuffer in = ByteBuffer.wrap(data);
            CRC32 crc = new CRC32();
            crc.update(data, 0, data.length - 4);
            if ((int)crc.getValue() != in.getInt(data.length - 4)) continue;
            if (in.getInt() != MAGIC) throw new IOException("Unknown Last Bahmut checkpoint format");
            long sequence = in.getLong();
            int len = in.getInt();
            if (len != data.length - 20 || sequence < 0) continue;
            if (newest == null || newest.sequence < sequence) {
                byte[] payload = new byte[len];
                in.get(payload);
                newest = new Snapshot(sequence, payload);
            }
        }
        if (newest == null && present) throw new IOException("No complete Last Bahmut checkpoint");
        return newest;
    }
}

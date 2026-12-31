package ru.lastbahmut.persistence;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import static java.nio.file.StandardOpenOption.*;

/** Redo by replacement. Each acknowledged command contains the complete post-state including its cached reply.
 * A partial final frame is ignored. Older complete frames are never applied on top of a newer snapshot. */
public final class CommandLog {
    private static final int MAGIC=0x4c424a31, LIMIT=32*1024*1024, HEADER=36;
    private final Path file;
    private long position=-1, last;
    public CommandLog(Path folder) { file=folder.resolve("commands.bin"); }

    public Checkpoint.Snapshot replay(Checkpoint.Snapshot base) throws IOException {
        position=0;
        last=base==null?0:base.sequence();
        if(!Files.exists(file))return base;
        var newest=base;
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            long length=Files.size(file);
            while(length-position>=HEADER+4) {
                byte[] header=in.readNBytes(HEADER);
                ByteBuffer b=ByteBuffer.wrap(header);
                if(b.getInt()!=MAGIC)throw new IOException("Unknown command log format");
                long seq=b.getLong();
                b.getLong(); b.getLong(); // UUID
                int raw=b.getInt(), n=b.getInt();
                if(seq<=0 || raw<1 || raw>LIMIT || n<1 || n>LIMIT+65536 || n>length-position-HEADER-4)break;
                byte[] compressed=in.readNBytes(n);
                var crc=new CRC32();
                crc.update(header);crc.update(compressed);
                if((int)crc.getValue()!=in.readInt()) {
                    if(length-position!=HEADER+n+4L)throw new IOException("Damaged interior command record");
                    break;
                }
                if(seq>last) {
                    try(var zip=new InflaterInputStream(new ByteArrayInputStream(compressed))) {
                        byte[] bytes=zip.readNBytes(raw+1);
                        if(bytes.length!=raw)throw new IOException("Wrong command record size");
                        newest=new Checkpoint.Snapshot(seq,bytes);
                        last=seq;
                    }
                }
                position+=HEADER+n+4L;
            }
        }
        return newest;
    }
    public boolean append(UUID request,long sequence,byte[] image) throws IOException {
        if(position<0 || sequence<=last || image.length==0 || image.length>LIMIT)
            throw new IOException("Invalid command sequence or size");
        Files.createDirectories(file.getParent());
        var stream=new ByteArrayOutputStream();
        var encoder=new Deflater(Deflater.BEST_SPEED);
        try(var out=new DeflaterOutputStream(stream,encoder)) { out.write(image); }
        finally { encoder.end(); }
        var record=ByteBuffer.allocate(HEADER+stream.size()+4);
        record.putInt(MAGIC).putLong(sequence).putLong(request.getMostSignificantBits())
                .putLong(request.getLeastSignificantBits()).putInt(image.length).putInt(stream.size()).put(stream.toByteArray());
        var crc=new CRC32();
        crc.update(record.array(),0,record.position());
        record.putInt((int)crc.getValue()).flip();
        try(FileChannel out=FileChannel.open(file,CREATE,WRITE)) {
            if(out.size()<position)throw new IOException("Command log was shortened");
            out.truncate(position);
            out.position(position);
            while(record.hasRemaining())out.write(record);
            out.force(true);
            position=out.position();
        }
        last=sequence;
        return position>=8L*1024*1024;
    }
    /** Only after the corresponding snapshot has been forced to disk. */
    public void compact(long sequence) throws IOException {
        if(sequence<last)throw new IOException("Refusing to discard newer commands");
        Files.deleteIfExists(file);
        last=sequence;
        position=0;
    }
}

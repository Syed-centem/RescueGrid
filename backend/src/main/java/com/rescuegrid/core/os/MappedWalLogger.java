package com.rescuegrid.core.os;

import java.io.IOException;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.zip.CRC32;

/**
 * Memory-mapped Write-Ahead Log (MappedByteBuffer) writing length-prefixed, CRC32-verified
 * dispatch records and replaying uncommitted records on server restart.
 *
 * Record format:
 * [4B MAGIC=0x5257414C ('RWAL')][8B LSN][1B KIND (1=BEGIN, 2=COMMIT)][4B PAYLOAD_LEN][PAYLOAD_BYTES][4B CRC32]
 */
public class MappedWalLogger implements AutoCloseable {

    private static final int MAGIC = 0x5257414C;
    private static final byte KIND_BEGIN = 1;
    private static final byte KIND_COMMIT = 2;
    private static final int HEADER_SIZE = 4 + 8 + 1 + 4;
    private static final int FOOTER_SIZE = 4;

    public record WalRecord(long lsn, byte kind, String payload) {
    }

    private final Path walPath;
    private final int maxBytes;
    private final FileChannel channel;
    private MappedByteBuffer buffer;
    private int writePosition = 0;

    private final AtomicLong nextLsn = new AtomicLong(1);
    private final LongAdder recordsWritten = new LongAdder();
    private final LongAdder crcVerifiedReplays = new LongAdder();
    private final LongAdder uncommittedReplayed = new LongAdder();

    public MappedWalLogger(Path walPath, int sizeBytes) throws IOException {
        this.walPath = walPath;
        this.maxBytes = Math.max(65536, sizeBytes);
        if (walPath.getParent() != null) {
            Files.createDirectories(walPath.getParent());
        }
        this.channel = FileChannel.open(
                walPath,
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE
        );
        if (channel.size() < this.maxBytes) {
            channel.truncate(this.maxBytes);
        }
        this.buffer = channel.map(FileChannel.MapMode.READ_WRITE, 0, this.maxBytes);
        scanExistingEnd();
    }

    private void scanExistingEnd() {
        buffer.position(0);
        int pos = 0;
        long maxLsnSeen = 0;
        while (pos + HEADER_SIZE + FOOTER_SIZE <= maxBytes) {
            int magic = buffer.getInt(pos);
            if (magic != MAGIC) {
                break;
            }
            long lsn = buffer.getLong(pos + 4);
            int len = buffer.getInt(pos + 13);
            if (len < 0 || pos + HEADER_SIZE + len + FOOTER_SIZE > maxBytes) {
                break;
            }
            byte[] payload = new byte[len];
            buffer.position(pos + HEADER_SIZE);
            buffer.get(payload);
            int storedCrc = buffer.getInt(pos + HEADER_SIZE + len);
            if (computeCrc(lsn, buffer.get(pos + 12), payload) != storedCrc) {
                break;
            }
            maxLsnSeen = Math.max(maxLsnSeen, lsn);
            pos += HEADER_SIZE + len + FOOTER_SIZE;
        }
        this.writePosition = pos;
        this.nextLsn.set(maxLsnSeen + 1);
    }

    public synchronized long appendBegin(String payload) {
        return appendRecord(nextLsn.getAndIncrement(), KIND_BEGIN, payload);
    }

    public synchronized void appendCommit(long lsn, String payload) {
        appendRecord(lsn, KIND_COMMIT, payload);
    }

    private long appendRecord(long lsn, byte kind, String payload) {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        int recordLen = HEADER_SIZE + bytes.length + FOOTER_SIZE;
        if (writePosition + recordLen > maxBytes) {
            // Wrap cleanly after flushing if the circular mapped segment fills
            buffer.force();
            writePosition = 0;
        }

        int pos = writePosition;
        buffer.putInt(pos, MAGIC);
        buffer.putLong(pos + 4, lsn);
        buffer.put(pos + 12, kind);
        buffer.putInt(pos + 13, bytes.length);
        buffer.position(pos + HEADER_SIZE);
        buffer.put(bytes);
        int crc = computeCrc(lsn, kind, bytes);
        buffer.putInt(pos + HEADER_SIZE + bytes.length, crc);
        buffer.force();

        writePosition = pos + recordLen;
        recordsWritten.increment();
        return lsn;
    }

    public synchronized List<WalRecord> replayUncommitted() {
        List<WalRecord> begins = new ArrayList<>();
        Set<Long> committed = new HashSet<>();
        int pos = 0;
        while (pos + HEADER_SIZE + FOOTER_SIZE <= writePosition) {
            int magic = buffer.getInt(pos);
            if (magic != MAGIC) {
                break;
            }
            long lsn = buffer.getLong(pos + 4);
            byte kind = buffer.get(pos + 12);
            int len = buffer.getInt(pos + 13);
            if (len < 0 || pos + HEADER_SIZE + len + FOOTER_SIZE > maxBytes) {
                break;
            }
            byte[] payload = new byte[len];
            buffer.position(pos + HEADER_SIZE);
            buffer.get(payload);
            int storedCrc = buffer.getInt(pos + HEADER_SIZE + len);
            if (computeCrc(lsn, kind, payload) != storedCrc) {
                break;
            }
            crcVerifiedReplays.increment();
            String text = new String(payload, StandardCharsets.UTF_8);
            if (kind == KIND_BEGIN) {
                begins.add(new WalRecord(lsn, kind, text));
            } else if (kind == KIND_COMMIT) {
                committed.add(lsn);
            }
            pos += HEADER_SIZE + len + FOOTER_SIZE;
        }

        List<WalRecord> uncommitted = new ArrayList<>();
        for (WalRecord r : begins) {
            if (!committed.contains(r.lsn())) {
                uncommitted.add(r);
                uncommittedReplayed.increment();
            }
        }
        return uncommitted;
    }

    private static int computeCrc(long lsn, byte kind, byte[] payload) {
        CRC32 crc = new CRC32();
        for (int i = 7; i >= 0; i--) {
            crc.update((int) ((lsn >>> (i * 8)) & 0xFF));
        }
        crc.update(kind);
        crc.update(payload);
        return (int) crc.getValue();
    }

    public Path getWalPath() {
        return walPath;
    }

    public long getNextLsn() {
        return nextLsn.get();
    }

    public long getRecordsWritten() {
        return recordsWritten.sum();
    }

    public long getCrcVerifiedReplays() {
        return crcVerifiedReplays.sum();
    }

    public long getUncommittedReplayed() {
        return uncommittedReplayed.sum();
    }

    public int getWritePositionBytes() {
        return writePosition;
    }

    @Override
    public void close() throws IOException {
        if (buffer != null) {
            buffer.force();
        }
        channel.close();
    }
}

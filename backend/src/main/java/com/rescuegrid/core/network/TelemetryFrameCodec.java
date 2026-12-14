package com.rescuegrid.core.network;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Binary codec and HMAC-SHA256 authenticator for RescueGrid TCP port 9090 telemetry frames.
 *
 * Wire layout (78 bytes, Big-Endian):
 *   [2B FRAME_LEN = 76]
 *   [2B MAGIC = 0x5247 ('RG')]
 *   [1B VERSION = 0x01]
 *   [8B SEQ_NO]
 *   [4B EPOCH]
 *   [8B AMBULANCE_ID]
 *   [8B LAT (double)]
 *   [8B LNG (double)]
 *   [4B SPEED (float)]
 *   [1B FLAGS]
 *   [32B HMAC_TAG (HMAC-SHA256 over 44-byte body bytes 2..45)]
 */
public class TelemetryFrameCodec {

    public static final short MAGIC = 0x5247;
    public static final byte VERSION = 0x01;
    public static final int BODY_BYTES = 44; // MAGIC(2)+VER(1)+SEQ(8)+EPOCH(4)+AMB(8)+LAT(8)+LNG(8)+SPEED(4)+FLAGS(1)
    public static final int HMAC_BYTES = 32;
    public static final int PAYLOAD_LENGTH = BODY_BYTES + HMAC_BYTES; // 76
    public static final int WIRE_LENGTH = 2 + PAYLOAD_LENGTH; // 78

    public static final byte FLAG_HEARTBEAT = 0x01;
    public static final byte FLAG_EMERGENCY = 0x02;
    public static final byte FLAG_ROUTE_SIM = 0x04;
    public static final byte FLAG_ARRIVED = 0x08;

    public record TelemetryFrame(
            long seqNo,
            int epoch,
            long ambulanceId,
            double lat,
            double lng,
            float speedKmh,
            byte flags
    ) {
    }

    public enum ValidationStatus {
        VALID,
        INVALID_MAGIC_OR_VERSION,
        INVALID_HMAC,
        REPLAY_SEQ_REJECTED,
        STALE_EPOCH_REJECTED
    }

    public record DecodeResult(ValidationStatus status, TelemetryFrame frame) {
    }

    private final byte[] hmacKeyBytes;
    private final ConcurrentHashMap<Long, Long> lastSeqByAmbulance = new ConcurrentHashMap<>();
    private final LongAdder validFrames = new LongAdder();
    private final LongAdder hmacRejections = new LongAdder();
    private final LongAdder replayRejections = new LongAdder();

    public TelemetryFrameCodec(String hmacSecret) {
        this.hmacKeyBytes = hmacSecret.getBytes(StandardCharsets.UTF_8);
    }

    public byte[] encode(TelemetryFrame frame) {
        ByteBuffer buf = ByteBuffer.allocate(WIRE_LENGTH).order(ByteOrder.BIG_ENDIAN);
        buf.putShort((short) PAYLOAD_LENGTH);

        byte[] body = encodeBody(frame);
        buf.put(body);
        buf.put(computeHmac(body));
        return buf.array();
    }

    public DecodeResult decodeAndVerify(byte[] payload) {
        if (payload == null || payload.length != PAYLOAD_LENGTH) {
            return new DecodeResult(ValidationStatus.INVALID_MAGIC_OR_VERSION, null);
        }
        ByteBuffer buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN);
        short magic = buf.getShort();
        byte version = buf.get();
        if (magic != MAGIC || version != VERSION) {
            return new DecodeResult(ValidationStatus.INVALID_MAGIC_OR_VERSION, null);
        }
        long seqNo = buf.getLong();
        int epoch = buf.getInt();
        long ambulanceId = buf.getLong();
        double lat = buf.getDouble();
        double lng = buf.getDouble();
        float speedKmh = buf.getFloat();
        byte flags = buf.get();

        byte[] receivedHmac = new byte[HMAC_BYTES];
        buf.get(receivedHmac);

        byte[] body = new byte[BODY_BYTES];
        System.arraycopy(payload, 0, body, 0, BODY_BYTES);
        byte[] expectedHmac = computeHmac(body);

        if (!MessageDigest.isEqual(expectedHmac, receivedHmac)) {
            hmacRejections.increment();
            return new DecodeResult(ValidationStatus.INVALID_HMAC, null);
        }

        // Monotonic SEQ_NO replay guard per ambulance
        boolean[] accepted = {false};
        lastSeqByAmbulance.compute(ambulanceId, (id, prevSeq) -> {
            if (prevSeq == null || seqNo > prevSeq) {
                accepted[0] = true;
                return seqNo;
            }
            return prevSeq;
        });
        if (!accepted[0]) {
            replayRejections.increment();
            return new DecodeResult(ValidationStatus.REPLAY_SEQ_REJECTED, null);
        }

        validFrames.increment();
        return new DecodeResult(
                ValidationStatus.VALID,
                new TelemetryFrame(seqNo, epoch, ambulanceId, lat, lng, speedKmh, flags)
        );
    }

    public void seedLastSeq(long ambulanceId, long seqNo) {
        lastSeqByAmbulance.merge(ambulanceId, seqNo, Math::max);
    }

    public long nextSeqFor(long ambulanceId) {
        return lastSeqByAmbulance.getOrDefault(ambulanceId, 0L) + 1L;
    }

    private static byte[] encodeBody(TelemetryFrame frame) {
        ByteBuffer body = ByteBuffer.allocate(BODY_BYTES).order(ByteOrder.BIG_ENDIAN);
        body.putShort(MAGIC);
        body.put(VERSION);
        body.putLong(frame.seqNo());
        body.putInt(frame.epoch());
        body.putLong(frame.ambulanceId());
        body.putDouble(frame.lat());
        body.putDouble(frame.lng());
        body.putFloat(frame.speedKmh());
        body.put(frame.flags());
        return body.array();
    }

    private byte[] computeHmac(byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacKeyBytes, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 failure", e);
        }
    }

    public long getValidFrames() {
        return validFrames.sum();
    }

    public long getHmacRejections() {
        return hmacRejections.sum();
    }

    public long getReplayRejections() {
        return replayRejections.sum();
    }
}

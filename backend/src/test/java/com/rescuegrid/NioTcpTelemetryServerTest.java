package com.rescuegrid;

import com.rescuegrid.core.network.AmbulanceHeartbeatMonitor;
import com.rescuegrid.core.network.NioGpsTelemetryServer;
import com.rescuegrid.core.network.TelemetryFrameCodec;
import com.rescuegrid.core.network.TelemetryFrameCodec.TelemetryFrame;
import com.rescuegrid.core.os.TelemetryRingBuffer;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

import static org.junit.jupiter.api.Assertions.*;

class NioTcpTelemetryServerTest {

    private static final String SECRET = "Test-HMAC-Secret-RescueGrid-2026";

    @Test
    void verifiesBinaryFrameParsingFragmentationAndHmacOverPort9090() throws Exception {
        TelemetryFrameCodec codec = new TelemetryFrameCodec(SECRET);
        AmbulanceHeartbeatMonitor monitor = new AmbulanceHeartbeatMonitor(15_000L, 3);
        TelemetryRingBuffer ring = new TelemetryRingBuffer(64);

        try (NioGpsTelemetryServer server = new NioGpsTelemetryServer(9090, codec, monitor, ring)) {
            server.start();
            assertTrue(server.isRunning());
            assertEquals(9090, server.getBoundPort());

            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress("127.0.0.1", 9090), 3000);
                socket.setSoTimeout(3000);
                OutputStream out = socket.getOutputStream();
                InputStream in = socket.getInputStream();

                // 1. Send valid frame fragmented into two TCP writes
                byte[] validWire = codec.encode(new TelemetryFrame(10L, 1, 1L, 37.7749, -122.4194, 52.0f, TelemetryFrameCodec.FLAG_HEARTBEAT));
                out.write(validWire, 0, 23);
                out.flush();
                Thread.sleep(25);
                out.write(validWire, 23, validWire.length - 23);
                out.flush();
                assertEquals(NioGpsTelemetryServer.ACK_BYTE, in.read());

                // 2. Replay same seqNo -> rejected with NACK
                out.write(validWire);
                out.flush();
                assertEquals(NioGpsTelemetryServer.NACK_BYTE, in.read());

                // 3. Tampered HMAC -> rejected with NACK
                byte[] tampered = codec.encode(new TelemetryFrame(11L, 1, 1L, 37.7755, -122.4199, 60.0f, TelemetryFrameCodec.FLAG_EMERGENCY));
                tampered[tampered.length - 1] ^= 0x5A;
                out.write(tampered);
                out.flush();
                assertEquals(NioGpsTelemetryServer.NACK_BYTE, in.read());

                // 4. Coalesced burst of 2 valid frames in single write
                byte[] frame2 = codec.encode(new TelemetryFrame(12L, 1, 1L, 37.7760, -122.4200, 61.0f, TelemetryFrameCodec.FLAG_EMERGENCY));
                byte[] frame3 = codec.encode(new TelemetryFrame(13L, 1, 2L, 37.7648, -122.4217, 40.0f, TelemetryFrameCodec.FLAG_HEARTBEAT));
                byte[] combined = new byte[frame2.length + frame3.length];
                System.arraycopy(frame2, 0, combined, 0, frame2.length);
                System.arraycopy(frame3, 0, combined, frame2.length, frame3.length);
                out.write(combined);
                out.flush();
                assertEquals(NioGpsTelemetryServer.ACK_BYTE, in.read());
                assertEquals(NioGpsTelemetryServer.ACK_BYTE, in.read());
            }

            assertEquals(3L, server.getPacketsAccepted());
            assertEquals(2L, server.getPacketsRejected());
            var drained = ring.drainBatch(16);
            assertEquals(3, drained.size());
        }
    }
}

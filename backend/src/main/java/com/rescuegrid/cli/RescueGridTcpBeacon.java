package com.rescuegrid.cli;

import com.rescuegrid.core.network.NioGpsTelemetryServer;
import com.rescuegrid.core.network.TelemetryFrameCodec;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Standalone CLI TCP client sending genuine HMAC-SHA256-authenticated binary GPS frames
 * over raw TCP port 9090 into NioGpsTelemetryServer's Selector loop.
 *
 * Usage:
 *   java -cp target/rescuegrid-backend-1.0.0.jar com.rescuegrid.cli.RescueGridTcpBeacon \
 *        [host] [port] [ambulanceId] [startLat] [startLng] [frames]
 */
public class RescueGridTcpBeacon {

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 9090;
        long ambulanceId = args.length > 2 ? Long.parseLong(args[2]) : 1L;
        double lat = args.length > 3 ? Double.parseDouble(args[3]) : 37.7749;
        double lng = args.length > 4 ? Double.parseDouble(args[4]) : -122.4194;
        int frames = args.length > 5 ? Integer.parseInt(args[5]) : 10;
        String secret = System.getenv().getOrDefault(
                "RESCUEGRID_TCP_HMAC_SECRET",
                "RescueGrid-Telemetry-HMAC-2026-Key-32B!"
        );

        TelemetryFrameCodec codec = new TelemetryFrameCodec(secret);
        long baseSeq = System.currentTimeMillis();

        System.out.printf("Connecting RescueGridTcpBeacon -> %s:%d (ambulanceId=%d, frames=%d)%n",
                host, port, ambulanceId, frames);

        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setTcpNoDelay(true);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            for (int i = 0; i < frames; i++) {
                double curLat = lat + (i * 0.00045);
                double curLng = lng + (i * 0.00035);
                long seqNo = baseSeq + i;
                byte[] wire = codec.encode(new TelemetryFrameCodec.TelemetryFrame(
                        seqNo,
                        1,
                        ambulanceId,
                        curLat,
                        curLng,
                        54.5f,
                        (byte) (TelemetryFrameCodec.FLAG_HEARTBEAT | TelemetryFrameCodec.FLAG_EMERGENCY)
                ));
                out.write(wire);
                out.flush();

                int ack = in.read();
                String status = (ack == NioGpsTelemetryServer.ACK_BYTE) ? "ACK" : "NACK(" + ack + ")";
                System.out.printf("Frame #%d seq=%d (%.5f, %.5f) -> %s%n", i + 1, seqNo, curLat, curLng, status);
                if (i + 1 < frames) {
                    Thread.sleep(500);
                }
            }
        }
    }
}

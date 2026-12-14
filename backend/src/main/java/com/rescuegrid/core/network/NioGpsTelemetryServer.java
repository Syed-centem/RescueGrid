package com.rescuegrid.core.network;

import com.rescuegrid.core.os.TelemetryRingBuffer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.Iterator;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * Non-blocking Java NIO TCP Telemetry Server (default port 9090).
 * Uses a single event-loop Selector, ServerSocketChannel, and per-connection ByteBuffer
 * state machines to handle fragmented and coalesced length-prefixed binary GPS frames.
 */
public class NioGpsTelemetryServer implements AutoCloseable {

    public static final byte ACK_BYTE = 0x06;
    public static final byte NACK_BYTE = 0x15;

    private static final class ConnectionState {
        final ByteBuffer readBuf = ByteBuffer.allocate(4096).order(ByteOrder.BIG_ENDIAN);
        int expectedPayloadLen = -1;
    }

    private final int requestedPort;
    private final TelemetryFrameCodec codec;
    private final AmbulanceHeartbeatMonitor heartbeatMonitor;
    private final TelemetryRingBuffer ringBuffer;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private Selector selector;
    private ServerSocketChannel serverChannel;
    private Thread eventLoopThread;
    private volatile int boundPort;

    private final LongAdder activeConnections = new LongAdder();
    private final LongAdder packetsAccepted = new LongAdder();
    private final LongAdder packetsRejected = new LongAdder();
    private final LongAdder bytesReceived = new LongAdder();

    public NioGpsTelemetryServer(
            int port,
            TelemetryFrameCodec codec,
            AmbulanceHeartbeatMonitor heartbeatMonitor,
            TelemetryRingBuffer ringBuffer
    ) {
        this.requestedPort = port;
        this.codec = codec;
        this.heartbeatMonitor = heartbeatMonitor;
        this.ringBuffer = ringBuffer;
    }

    public synchronized void start() throws IOException {
        if (running.get()) {
            return;
        }
        this.selector = Selector.open();
        this.serverChannel = ServerSocketChannel.open();
        this.serverChannel.configureBlocking(false);
        this.serverChannel.bind(new InetSocketAddress("0.0.0.0", requestedPort));
        this.boundPort = ((InetSocketAddress) serverChannel.getLocalAddress()).getPort();
        this.serverChannel.register(selector, SelectionKey.OP_ACCEPT);

        running.set(true);
        this.eventLoopThread = new Thread(this::runSelectorLoop, "rescuegrid-nio-tcp-" + boundPort);
        this.eventLoopThread.setDaemon(true);
        this.eventLoopThread.start();
    }

    private void runSelectorLoop() {
        while (running.get()) {
            try {
                selector.select(250);
                Iterator<SelectionKey> keys = selector.selectedKeys().iterator();
                while (keys.hasNext()) {
                    SelectionKey key = keys.next();
                    keys.remove();
                    if (!key.isValid()) {
                        continue;
                    }
                    if (key.isAcceptable()) {
                        handleAccept(key);
                    } else if (key.isReadable()) {
                        handleRead(key);
                    }
                }
            } catch (IOException e) {
                if (running.get()) {
                    // Continue selector loop cleanly unless closed
                }
            }
        }
    }

    private void handleAccept(SelectionKey key) throws IOException {
        ServerSocketChannel ssc = (ServerSocketChannel) key.channel();
        SocketChannel client = ssc.accept();
        if (client == null) {
            return;
        }
        client.configureBlocking(false);
        client.setOption(java.net.StandardSocketOptions.TCP_NODELAY, true);
        client.register(selector, SelectionKey.OP_READ, new ConnectionState());
        activeConnections.increment();
    }

    private void handleRead(SelectionKey key) {
        SocketChannel channel = (SocketChannel) key.channel();
        ConnectionState state = (ConnectionState) key.attachment();
        try {
            int read = channel.read(state.readBuf);
            if (read == -1) {
                closeClient(key, channel);
                return;
            }
            if (read == 0) {
                return;
            }
            bytesReceived.add(read);
            state.readBuf.flip();

            // State machine supporting both fragmented and coalesced frames
            while (true) {
                if (state.expectedPayloadLen < 0) {
                    if (state.readBuf.remaining() < 2) {
                        break;
                    }
                    int len = Short.toUnsignedInt(state.readBuf.getShort());
                    if (len != TelemetryFrameCodec.PAYLOAD_LENGTH) {
                        packetsRejected.increment();
                        sendAck(channel, NACK_BYTE);
                        closeClient(key, channel);
                        return;
                    }
                    state.expectedPayloadLen = len;
                }

                if (state.readBuf.remaining() < state.expectedPayloadLen) {
                    break;
                }

                byte[] payload = new byte[state.expectedPayloadLen];
                state.readBuf.get(payload);
                state.expectedPayloadLen = -1;

                processPayload(channel, payload);
            }

            state.readBuf.compact();
        } catch (IOException e) {
            closeClient(key, channel);
        }
    }

    private void processPayload(SocketChannel channel, byte[] payload) throws IOException {
        TelemetryFrameCodec.DecodeResult decoded = codec.decodeAndVerify(payload);
        if (decoded.status() != TelemetryFrameCodec.ValidationStatus.VALID) {
            packetsRejected.increment();
            sendAck(channel, NACK_BYTE);
            return;
        }

        TelemetryFrameCodec.TelemetryFrame frame = decoded.frame();
        if (!heartbeatMonitor.acceptFrameEpoch(frame.ambulanceId(), frame.epoch())) {
            packetsRejected.increment();
            sendAck(channel, NACK_BYTE);
            return;
        }

        ringBuffer.offer(new TelemetryRingBuffer.TelemetryItem(
                TelemetryRingBuffer.EventKind.GPS_FRAME,
                frame.ambulanceId(),
                frame.seqNo(),
                frame.epoch(),
                frame.lat(),
                frame.lng(),
                frame.speedKmh(),
                frame.flags(),
                System.nanoTime(),
                "TCP_9090"
        ));
        packetsAccepted.increment();
        sendAck(channel, ACK_BYTE);
    }

    private static void sendAck(SocketChannel channel, byte code) throws IOException {
        ByteBuffer ack = ByteBuffer.wrap(new byte[]{code});
        while (ack.hasRemaining()) {
            channel.write(ack);
        }
    }

    private void closeClient(SelectionKey key, SocketChannel channel) {
        key.cancel();
        try {
            channel.close();
        } catch (IOException ignored) {
        }
        activeConnections.decrement();
    }

    public int getBoundPort() {
        return boundPort;
    }

    public boolean isRunning() {
        return running.get();
    }

    public long getActiveConnections() {
        return Math.max(0, activeConnections.sum());
    }

    public long getPacketsAccepted() {
        return packetsAccepted.sum();
    }

    public long getPacketsRejected() {
        return packetsRejected.sum();
    }

    public long getBytesReceived() {
        return bytesReceived.sum();
    }

    @Override
    public void close() throws IOException {
        running.set(false);
        if (selector != null) {
            selector.wakeup();
            selector.close();
        }
        if (serverChannel != null) {
            serverChannel.close();
        }
        if (eventLoopThread != null) {
            eventLoopThread.interrupt();
        }
    }
}

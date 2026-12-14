package com.rescuegrid.core.network;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Publishes sequenced STOMP/WebSocket delta frames across /topic/* channels and retains
 * a bounded replay ring so reconnecting clients can catch up via GET /api/events/since/{seqNo}.
 */
@Component
public class WebSocketDeltaBroadcaster {

    public record DeltaEvent(
            long seqNo,
            String topic,
            String eventType,
            Object payload,
            Instant timestamp
    ) {
    }

    private static final int MAX_HISTORY = 2000;

    private final SimpMessagingTemplate messagingTemplate;
    private final AtomicLong seqGenerator = new AtomicLong(1);
    private final Deque<DeltaEvent> history = new ArrayDeque<>(MAX_HISTORY);

    public WebSocketDeltaBroadcaster(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    public long nextSeqNo() {
        return seqGenerator.getAndIncrement();
    }

    public void seedMaxSeqNo(long maxExistingSeqNo) {
        seqGenerator.updateAndGet(cur -> Math.max(cur, maxExistingSeqNo + 1));
    }

    public DeltaEvent publish(String topic, String eventType, Object payload) {
        return publishWithSeq(nextSeqNo(), topic, eventType, payload);
    }

    public DeltaEvent publishWithSeq(long seqNo, String topic, String eventType, Object payload) {
        DeltaEvent event = new DeltaEvent(seqNo, topic, eventType, payload, Instant.now());
        synchronized (history) {
            history.addLast(event);
            while (history.size() > MAX_HISTORY) {
                history.pollFirst();
            }
        }
        messagingTemplate.convertAndSend(topic, event);
        return event;
    }

    public List<DeltaEvent> getEventsSince(long sinceSeqNo) {
        synchronized (history) {
            List<DeltaEvent> out = new ArrayList<>();
            for (DeltaEvent e : history) {
                if (e.seqNo() > sinceSeqNo) {
                    out.add(e);
                }
            }
            return out;
        }
    }

    public long getCurrentSeqNo() {
        return seqGenerator.get() - 1;
    }
}

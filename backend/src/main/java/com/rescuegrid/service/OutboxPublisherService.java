package com.rescuegrid.service;

import com.rescuegrid.core.network.WebSocketDeltaBroadcaster;
import com.rescuegrid.domain.OutboxEvent;
import com.rescuegrid.repository.OutboxEventRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

@Service
public class OutboxPublisherService {

    private final OutboxEventRepository outboxRepo;
    private final WebSocketDeltaBroadcaster broadcaster;
    private final JsonMapper jsonMapper;

    public OutboxPublisherService(
            OutboxEventRepository outboxRepo,
            WebSocketDeltaBroadcaster broadcaster,
            JsonMapper jsonMapper
    ) {
        this.outboxRepo = outboxRepo;
        this.broadcaster = broadcaster;
        this.jsonMapper = jsonMapper;
    }

    @Scheduled(fixedDelay = 120)
    @Transactional
    public void flushOutbox() {
        List<OutboxEvent> pending = outboxRepo.findTop100ByPublishedFalseOrderBySeqNoAsc();
        if (pending.isEmpty()) {
            return;
        }
        for (OutboxEvent event : pending) {
            Object payload = parsePayload(event.getPayloadJson());
            broadcaster.publishWithSeq(event.getSeqNo(), event.getTopic(), event.getEventType(), payload);
            event.setPublished(true);
        }
        outboxRepo.saveAll(pending);
    }

    private Object parsePayload(String json) {
        try {
            return jsonMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            return Map.of("raw", json);
        }
    }
}

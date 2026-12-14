package com.rescuegrid.service;

import com.rescuegrid.core.network.WebSocketDeltaBroadcaster;
import com.rescuegrid.core.os.MappedWalLogger;
import com.rescuegrid.domain.AuditWalEvent;
import com.rescuegrid.domain.OutboxEvent;
import com.rescuegrid.repository.AuditWalEventRepository;
import com.rescuegrid.repository.OutboxEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class AuditWalService {

    private static final String GENESIS_HASH = "0000000000000000000000000000000000000000000000000000000000000000";

    private final AuditWalEventRepository auditRepo;
    private final OutboxEventRepository outboxRepo;
    private final MappedWalLogger walLogger;
    private final WebSocketDeltaBroadcaster broadcaster;
    private final JsonMapper jsonMapper;

    private final AtomicReference<String> chainHeadHash = new AtomicReference<>(GENESIS_HASH);

    public AuditWalService(
            AuditWalEventRepository auditRepo,
            OutboxEventRepository outboxRepo,
            MappedWalLogger walLogger,
            WebSocketDeltaBroadcaster broadcaster,
            JsonMapper jsonMapper
    ) {
        this.auditRepo = auditRepo;
        this.outboxRepo = outboxRepo;
        this.walLogger = walLogger;
        this.broadcaster = broadcaster;
        this.jsonMapper = jsonMapper;
    }

    public void initChainHead() {
        auditRepo.findTopByOrderByIdDesc().ifPresent(last -> chainHeadHash.set(last.getEventHash()));
        broadcaster.seedMaxSeqNo(outboxRepo.findMaxSeqNo());
    }

    @Transactional
    public synchronized AuditWalEvent recordAuditAndOutbox(
            String eventType,
            String actor,
            String entityRef,
            String topic,
            Object payloadObj
    ) {
        String payloadJson = toJson(payloadObj);
        long lsn = walLogger.appendBegin(eventType + "|" + entityRef + "|" + payloadJson);

        String prev = chainHeadHash.get();
        String eventHash = sha256Hex(prev + "|" + lsn + "|" + eventType + "|" + actor + "|" + entityRef + "|" + payloadJson);

        AuditWalEvent audit = new AuditWalEvent();
        audit.setWalLsn(lsn);
        audit.setEventType(eventType);
        audit.setActor(actor);
        audit.setEntityRef(entityRef);
        audit.setPayloadJson(payloadJson);
        audit.setPrevHash(prev);
        audit.setEventHash(eventHash);
        auditRepo.save(audit);
        chainHeadHash.set(eventHash);

        OutboxEvent outbox = new OutboxEvent();
        outbox.setSeqNo(broadcaster.nextSeqNo());
        outbox.setTopic(topic);
        outbox.setEventType(eventType);
        outbox.setPayloadJson(payloadJson);
        outbox.setPublished(false);
        outboxRepo.save(outbox);

        walLogger.appendCommit(lsn, entityRef);
        return audit;
    }

    public String getChainHeadHash() {
        return chainHeadHash.get();
    }

    public long getAuditCount() {
        return auditRepo.count();
    }

    private String toJson(Object obj) {
        if (obj instanceof String s) {
            return s;
        }
        return jsonMapper.writeValueAsString(obj);
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}

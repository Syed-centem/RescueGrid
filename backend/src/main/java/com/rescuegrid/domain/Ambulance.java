package com.rescuegrid.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "ambulances")
public class Ambulance {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "call_sign", nullable = false, unique = true, length = 32)
    private String callSign;

    @Column(nullable = false, length = 32)
    private String capability;

    @Column(nullable = false, length = 24)
    private String status;

    @Column(nullable = false)
    private double lat;

    @Column(nullable = false)
    private double lng;

    @Column(name = "speed_kmh", nullable = false)
    private double speedKmh;

    @Column(name = "heading_deg", nullable = false)
    private double headingDeg;

    @Column(name = "fencing_epoch", nullable = false)
    private int fencingEpoch = 1;

    @Column(name = "last_seq_no", nullable = false)
    private long lastSeqNo = 0L;

    @Column(name = "last_heartbeat_at", nullable = false)
    private Instant lastHeartbeatAt = Instant.now();

    @Column(name = "assigned_incident_id")
    private Long assignedIncidentId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public String getCallSign() { return callSign; }
    public void setCallSign(String callSign) { this.callSign = callSign; }
    public String getCapability() { return capability; }
    public void setCapability(String capability) { this.capability = capability; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public double getLat() { return lat; }
    public void setLat(double lat) { this.lat = lat; }
    public double getLng() { return lng; }
    public void setLng(double lng) { this.lng = lng; }
    public double getSpeedKmh() { return speedKmh; }
    public void setSpeedKmh(double speedKmh) { this.speedKmh = speedKmh; }
    public double getHeadingDeg() { return headingDeg; }
    public void setHeadingDeg(double headingDeg) { this.headingDeg = headingDeg; }
    public int getFencingEpoch() { return fencingEpoch; }
    public void setFencingEpoch(int fencingEpoch) { this.fencingEpoch = fencingEpoch; }
    public long getLastSeqNo() { return lastSeqNo; }
    public void setLastSeqNo(long lastSeqNo) { this.lastSeqNo = lastSeqNo; }
    public Instant getLastHeartbeatAt() { return lastHeartbeatAt; }
    public void setLastHeartbeatAt(Instant lastHeartbeatAt) { this.lastHeartbeatAt = lastHeartbeatAt; }
    public Long getAssignedIncidentId() { return assignedIncidentId; }
    public void setAssignedIncidentId(Long assignedIncidentId) { this.assignedIncidentId = assignedIncidentId; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}

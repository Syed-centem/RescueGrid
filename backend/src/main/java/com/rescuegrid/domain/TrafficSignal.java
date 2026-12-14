package com.rescuegrid.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "traffic_signals")
public class TrafficSignal {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "node_id", nullable = false)
    private Long nodeId;

    @Column(name = "intersection_name", nullable = false, length = 180)
    private String intersectionName;

    @Column(nullable = false)
    private double lat;

    @Column(nullable = false)
    private double lng;

    @Column(nullable = false, length = 32)
    private String state = "NORMAL";

    @Column(name = "preempted_incident_id")
    private Long preemptedIncidentId;

    @Column(name = "preempted_until")
    private Instant preemptedUntil;

    public Long getId() { return id; }
    public Long getNodeId() { return nodeId; }
    public void setNodeId(Long nodeId) { this.nodeId = nodeId; }
    public String getIntersectionName() { return intersectionName; }
    public void setIntersectionName(String intersectionName) { this.intersectionName = intersectionName; }
    public double getLat() { return lat; }
    public void setLat(double lat) { this.lat = lat; }
    public double getLng() { return lng; }
    public void setLng(double lng) { this.lng = lng; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public Long getPreemptedIncidentId() { return preemptedIncidentId; }
    public void setPreemptedIncidentId(Long preemptedIncidentId) { this.preemptedIncidentId = preemptedIncidentId; }
    public Instant getPreemptedUntil() { return preemptedUntil; }
    public void setPreemptedUntil(Instant preemptedUntil) { this.preemptedUntil = preemptedUntil; }
}

package com.rescuegrid.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "dispatch_assignments")
public class DispatchAssignment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "incident_id", nullable = false)
    private Long incidentId;

    @Column(name = "ambulance_id", nullable = false)
    private Long ambulanceId;

    @Column(name = "hospital_id")
    private Long hospitalId;

    @Column(name = "bed_id")
    private Long bedId;

    @Column(name = "fencing_epoch", nullable = false)
    private int fencingEpoch;

    @Column(name = "astar_distance_m", nullable = false)
    private double astarDistanceM;

    @Column(name = "astar_explored_nodes", nullable = false)
    private int astarExploredNodes;

    @Column(name = "astar_duration_us", nullable = false)
    private long astarDurationUs;

    @Column(name = "dijkstra_explored_nodes", nullable = false)
    private int dijkstraExploredNodes;

    @Column(name = "dijkstra_duration_us", nullable = false)
    private long dijkstraDurationUs;

    @Column(nullable = false, length = 32)
    private String status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public Long getIncidentId() { return incidentId; }
    public void setIncidentId(Long incidentId) { this.incidentId = incidentId; }
    public Long getAmbulanceId() { return ambulanceId; }
    public void setAmbulanceId(Long ambulanceId) { this.ambulanceId = ambulanceId; }
    public Long getHospitalId() { return hospitalId; }
    public void setHospitalId(Long hospitalId) { this.hospitalId = hospitalId; }
    public Long getBedId() { return bedId; }
    public void setBedId(Long bedId) { this.bedId = bedId; }
    public int getFencingEpoch() { return fencingEpoch; }
    public void setFencingEpoch(int fencingEpoch) { this.fencingEpoch = fencingEpoch; }
    public double getAstarDistanceM() { return astarDistanceM; }
    public void setAstarDistanceM(double astarDistanceM) { this.astarDistanceM = astarDistanceM; }
    public int getAstarExploredNodes() { return astarExploredNodes; }
    public void setAstarExploredNodes(int astarExploredNodes) { this.astarExploredNodes = astarExploredNodes; }
    public long getAstarDurationUs() { return astarDurationUs; }
    public void setAstarDurationUs(long astarDurationUs) { this.astarDurationUs = astarDurationUs; }
    public int getDijkstraExploredNodes() { return dijkstraExploredNodes; }
    public void setDijkstraExploredNodes(int dijkstraExploredNodes) { this.dijkstraExploredNodes = dijkstraExploredNodes; }
    public long getDijkstraDurationUs() { return dijkstraDurationUs; }
    public void setDijkstraDurationUs(long dijkstraDurationUs) { this.dijkstraDurationUs = dijkstraDurationUs; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
}

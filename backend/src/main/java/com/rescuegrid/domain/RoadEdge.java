package com.rescuegrid.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "road_edges")
public class RoadEdge {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "from_node_id", nullable = false)
    private Long fromNodeId;

    @Column(name = "to_node_id", nullable = false)
    private Long toNodeId;

    @Column(name = "street_name", nullable = false, length = 180)
    private String streetName;

    @Column(name = "highway_type", nullable = false, length = 48)
    private String highwayType = "residential";

    @Column(name = "distance_meters", nullable = false)
    private double distanceMeters;

    @Column(name = "speed_limit_kmh", nullable = false)
    private double speedLimitKmh = 45.0;

    @Column(name = "travel_time_sec", nullable = false)
    private double travelTimeSec;

    @Column(nullable = false)
    private boolean blocked = false;

    @Column(name = "one_way", nullable = false)
    private boolean oneWay = false;

    @Column(nullable = false, length = 32)
    private String source = "SEEDED_REAL_OSM";

    public Long getId() { return id; }
    public Long getFromNodeId() { return fromNodeId; }
    public void setFromNodeId(Long fromNodeId) { this.fromNodeId = fromNodeId; }
    public Long getToNodeId() { return toNodeId; }
    public void setToNodeId(Long toNodeId) { this.toNodeId = toNodeId; }
    public String getStreetName() { return streetName; }
    public void setStreetName(String streetName) { this.streetName = streetName; }
    public String getHighwayType() { return highwayType; }
    public void setHighwayType(String highwayType) { this.highwayType = highwayType; }
    public double getDistanceMeters() { return distanceMeters; }
    public void setDistanceMeters(double distanceMeters) { this.distanceMeters = distanceMeters; }
    public double getSpeedLimitKmh() { return speedLimitKmh; }
    public void setSpeedLimitKmh(double speedLimitKmh) { this.speedLimitKmh = speedLimitKmh; }
    public double getTravelTimeSec() { return travelTimeSec; }
    public void setTravelTimeSec(double travelTimeSec) { this.travelTimeSec = travelTimeSec; }
    public boolean isBlocked() { return blocked; }
    public void setBlocked(boolean blocked) { this.blocked = blocked; }
    public boolean isOneWay() { return oneWay; }
    public void setOneWay(boolean oneWay) { this.oneWay = oneWay; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
}

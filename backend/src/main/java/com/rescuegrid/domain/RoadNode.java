package com.rescuegrid.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "road_nodes")
public class RoadNode {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "osm_node_id", nullable = false, unique = true)
    private Long osmNodeId;

    @Column(length = 180)
    private String name;

    @Column(nullable = false)
    private double lat;

    @Column(nullable = false)
    private double lng;

    @Column(name = "node_type", nullable = false, length = 32)
    private String nodeType = "INTERSECTION";

    @Column(nullable = false, length = 32)
    private String source = "SEEDED_REAL_OSM";

    public Long getId() { return id; }
    public Long getOsmNodeId() { return osmNodeId; }
    public void setOsmNodeId(Long osmNodeId) { this.osmNodeId = osmNodeId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public double getLat() { return lat; }
    public void setLat(double lat) { this.lat = lat; }
    public double getLng() { return lng; }
    public void setLng(double lng) { this.lng = lng; }
    public String getNodeType() { return nodeType; }
    public void setNodeType(String nodeType) { this.nodeType = nodeType; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
}

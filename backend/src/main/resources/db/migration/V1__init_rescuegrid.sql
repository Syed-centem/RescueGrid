-- RescueGrid Normalized 3NF Schema (MySQL 8.x)

CREATE TABLE users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(120) NOT NULL,
    role VARCHAR(32) NOT NULL,
    full_name VARCHAR(120) NOT NULL,
    hospital_id BIGINT NULL,
    ambulance_id BIGINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE hospitals (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(32) NOT NULL UNIQUE,
    name VARCHAR(160) NOT NULL,
    address VARCHAR(255) NOT NULL,
    lat DOUBLE NOT NULL,
    lng DOUBLE NOT NULL,
    source VARCHAR(32) NOT NULL DEFAULT 'SEEDED_REAL_OSM',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE hospital_capabilities (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    hospital_id BIGINT NOT NULL,
    capability VARCHAR(32) NOT NULL,
    CONSTRAINT fk_hosp_cap_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id) ON DELETE CASCADE,
    CONSTRAINT uq_hosp_cap UNIQUE (hospital_id, capability)
);

CREATE TABLE hospital_beds (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    hospital_id BIGINT NOT NULL,
    bed_code VARCHAR(32) NOT NULL,
    bed_type VARCHAR(32) NOT NULL,
    status VARCHAR(24) NOT NULL,
    reserved_incident_id BIGINT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bed_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id) ON DELETE CASCADE,
    CONSTRAINT uq_bed_code UNIQUE (hospital_id, bed_code)
);

CREATE INDEX idx_beds_hosp_type_status ON hospital_beds (hospital_id, bed_type, status);

CREATE TABLE ambulances (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    call_sign VARCHAR(32) NOT NULL UNIQUE,
    capability VARCHAR(32) NOT NULL,
    status VARCHAR(24) NOT NULL,
    lat DOUBLE NOT NULL,
    lng DOUBLE NOT NULL,
    speed_kmh DOUBLE NOT NULL DEFAULT 0.0,
    heading_deg DOUBLE NOT NULL DEFAULT 0.0,
    fencing_epoch INT NOT NULL DEFAULT 1,
    last_seq_no BIGINT NOT NULL DEFAULT 0,
    last_heartbeat_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    assigned_incident_id BIGINT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_ambulances_status_cap ON ambulances (status, capability);

CREATE TABLE road_nodes (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    osm_node_id BIGINT NOT NULL UNIQUE,
    name VARCHAR(180) NULL,
    lat DOUBLE NOT NULL,
    lng DOUBLE NOT NULL,
    node_type VARCHAR(32) NOT NULL DEFAULT 'INTERSECTION',
    source VARCHAR(32) NOT NULL DEFAULT 'SEEDED_REAL_OSM'
);

CREATE INDEX idx_road_nodes_lat_lng ON road_nodes (lat, lng);

CREATE TABLE road_edges (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    from_node_id BIGINT NOT NULL,
    to_node_id BIGINT NOT NULL,
    street_name VARCHAR(180) NOT NULL,
    highway_type VARCHAR(48) NOT NULL DEFAULT 'residential',
    distance_meters DOUBLE NOT NULL,
    speed_limit_kmh DOUBLE NOT NULL DEFAULT 45.0,
    travel_time_sec DOUBLE NOT NULL,
    blocked BOOLEAN NOT NULL DEFAULT FALSE,
    one_way BOOLEAN NOT NULL DEFAULT FALSE,
    source VARCHAR(32) NOT NULL DEFAULT 'SEEDED_REAL_OSM',
    CONSTRAINT fk_edge_from FOREIGN KEY (from_node_id) REFERENCES road_nodes(id) ON DELETE CASCADE,
    CONSTRAINT fk_edge_to FOREIGN KEY (to_node_id) REFERENCES road_nodes(id) ON DELETE CASCADE
);

CREATE INDEX idx_road_edges_from ON road_edges (from_node_id);
CREATE INDEX idx_road_edges_to ON road_edges (to_node_id);

CREATE TABLE traffic_signals (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    node_id BIGINT NOT NULL,
    intersection_name VARCHAR(180) NOT NULL,
    lat DOUBLE NOT NULL,
    lng DOUBLE NOT NULL,
    state VARCHAR(32) NOT NULL DEFAULT 'NORMAL',
    preempted_incident_id BIGINT NULL,
    preempted_until TIMESTAMP NULL,
    CONSTRAINT fk_signal_node FOREIGN KEY (node_id) REFERENCES road_nodes(id) ON DELETE CASCADE
);

CREATE TABLE sos_incidents (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tracking_code VARCHAR(24) NOT NULL UNIQUE,
    idempotency_key VARCHAR(128) NULL UNIQUE,
    caller_name VARCHAR(120) NOT NULL,
    caller_phone VARCHAR(32) NOT NULL,
    masked_phone VARCHAR(32) NOT NULL,
    lat DOUBLE NOT NULL,
    lng DOUBLE NOT NULL,
    location_label VARCHAR(200) NULL,
    severity VARCHAR(32) NOT NULL,
    required_capability VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    probable_duplicate BOOLEAN NOT NULL DEFAULT FALSE,
    assigned_ambulance_id BIGINT NULL,
    assigned_hospital_id BIGINT NULL,
    reserved_bed_id BIGINT NULL,
    route_json TEXT NULL,
    eta_seconds INT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_incidents_status_sev_created ON sos_incidents (status, severity, created_at);

CREATE TABLE dispatch_assignments (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    incident_id BIGINT NOT NULL,
    ambulance_id BIGINT NOT NULL,
    hospital_id BIGINT NULL,
    bed_id BIGINT NULL,
    fencing_epoch INT NOT NULL,
    astar_distance_m DOUBLE NOT NULL,
    astar_explored_nodes INT NOT NULL,
    astar_duration_us BIGINT NOT NULL,
    dijkstra_explored_nodes INT NOT NULL,
    dijkstra_duration_us BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_assign_incident FOREIGN KEY (incident_id) REFERENCES sos_incidents(id) ON DELETE CASCADE,
    CONSTRAINT fk_assign_ambulance FOREIGN KEY (ambulance_id) REFERENCES ambulances(id)
);

CREATE INDEX idx_assign_incident ON dispatch_assignments (incident_id);

CREATE TABLE patient_handoff_packets (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    incident_id BIGINT NOT NULL UNIQUE,
    ambulance_id BIGINT NOT NULL,
    hospital_id BIGINT NOT NULL,
    spo2 INT NOT NULL,
    blood_pressure VARCHAR(24) NOT NULL,
    heart_rate INT NOT NULL,
    gcs_score INT NOT NULL,
    allergies VARCHAR(255) NULL,
    interventions VARCHAR(500) NULL,
    notes VARCHAR(500) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_handoff_incident FOREIGN KEY (incident_id) REFERENCES sos_incidents(id) ON DELETE CASCADE
);

CREATE TABLE offline_sync_mutations (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL UNIQUE,
    ambulance_id BIGINT NOT NULL,
    client_seq BIGINT NOT NULL,
    mutation_type VARCHAR(48) NOT NULL,
    payload_json TEXT NOT NULL,
    reconciled_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE outbox_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    seq_no BIGINT NOT NULL UNIQUE,
    topic VARCHAR(64) NOT NULL,
    event_type VARCHAR(48) NOT NULL,
    payload_json TEXT NOT NULL,
    published BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_outbox_published ON outbox_events (published, seq_no);

CREATE TABLE audit_wal_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    wal_lsn BIGINT NOT NULL,
    event_type VARCHAR(48) NOT NULL,
    actor VARCHAR(64) NOT NULL,
    entity_ref VARCHAR(64) NOT NULL,
    payload_json TEXT NOT NULL,
    prev_hash VARCHAR(64) NOT NULL,
    event_hash VARCHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_audit_wal_lsn ON audit_wal_events (wal_lsn);

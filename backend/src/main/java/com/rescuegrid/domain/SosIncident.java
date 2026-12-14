package com.rescuegrid.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "sos_incidents")
public class SosIncident {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tracking_code", nullable = false, unique = true, length = 24)
    private String trackingCode;

    @Column(name = "idempotency_key", unique = true, length = 128)
    private String idempotencyKey;

    @Column(name = "caller_name", nullable = false, length = 120)
    private String callerName;

    @Column(name = "caller_phone", nullable = false, length = 32)
    private String callerPhone;

    @Column(name = "masked_phone", nullable = false, length = 32)
    private String maskedPhone;

    @Column(nullable = false)
    private double lat;

    @Column(nullable = false)
    private double lng;

    @Column(name = "location_label", length = 200)
    private String locationLabel;

    @Column(nullable = false, length = 32)
    private String severity;

    @Column(name = "required_capability", nullable = false, length = 32)
    private String requiredCapability;

    @Column(nullable = false, length = 32)
    private String status;

    @Column(name = "probable_duplicate", nullable = false)
    private boolean probableDuplicate = false;

    @Column(name = "assigned_ambulance_id")
    private Long assignedAmbulanceId;

    @Column(name = "assigned_hospital_id")
    private Long assignedHospitalId;

    @Column(name = "reserved_bed_id")
    private Long reservedBedId;

    @Column(name = "route_json", columnDefinition = "TEXT")
    private String routeJson;

    @Column(name = "eta_seconds")
    private Integer etaSeconds;

    @Version
    @Column(nullable = false)
    private Long version = 0L;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public String getTrackingCode() { return trackingCode; }
    public void setTrackingCode(String trackingCode) { this.trackingCode = trackingCode; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getCallerName() { return callerName; }
    public void setCallerName(String callerName) { this.callerName = callerName; }
    public String getCallerPhone() { return callerPhone; }
    public void setCallerPhone(String callerPhone) { this.callerPhone = callerPhone; }
    public String getMaskedPhone() { return maskedPhone; }
    public void setMaskedPhone(String maskedPhone) { this.maskedPhone = maskedPhone; }
    public double getLat() { return lat; }
    public void setLat(double lat) { this.lat = lat; }
    public double getLng() { return lng; }
    public void setLng(double lng) { this.lng = lng; }
    public String getLocationLabel() { return locationLabel; }
    public void setLocationLabel(String locationLabel) { this.locationLabel = locationLabel; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public String getRequiredCapability() { return requiredCapability; }
    public void setRequiredCapability(String requiredCapability) { this.requiredCapability = requiredCapability; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public boolean isProbableDuplicate() { return probableDuplicate; }
    public void setProbableDuplicate(boolean probableDuplicate) { this.probableDuplicate = probableDuplicate; }
    public Long getAssignedAmbulanceId() { return assignedAmbulanceId; }
    public void setAssignedAmbulanceId(Long assignedAmbulanceId) { this.assignedAmbulanceId = assignedAmbulanceId; }
    public Long getAssignedHospitalId() { return assignedHospitalId; }
    public void setAssignedHospitalId(Long assignedHospitalId) { this.assignedHospitalId = assignedHospitalId; }
    public Long getReservedBedId() { return reservedBedId; }
    public void setReservedBedId(Long reservedBedId) { this.reservedBedId = reservedBedId; }
    public String getRouteJson() { return routeJson; }
    public void setRouteJson(String routeJson) { this.routeJson = routeJson; }
    public Integer getEtaSeconds() { return etaSeconds; }
    public void setEtaSeconds(Integer etaSeconds) { this.etaSeconds = etaSeconds; }
    public Long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}

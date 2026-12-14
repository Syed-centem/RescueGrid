package com.rescuegrid.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "hospital_capabilities")
public class HospitalCapability {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "hospital_id", nullable = false)
    private Hospital hospital;

    @Column(nullable = false, length = 32)
    private String capability;

    public Long getId() { return id; }
    public Hospital getHospital() { return hospital; }
    public void setHospital(Hospital hospital) { this.hospital = hospital; }
    public String getCapability() { return capability; }
    public void setCapability(String capability) { this.capability = capability; }
}

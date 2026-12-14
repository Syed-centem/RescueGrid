package com.rescuegrid.domain;

public final class RescueEnums {
    private RescueEnums() {}

    public enum Role {
        DISPATCHER,
        HOSPITAL_ADMIN,
        PARAMEDIC,
        SYSTEM_ADMIN
    }

    public enum CapabilityType {
        BLS,
        ALS,
        CARDIAC,
        NEONATAL,
        TRAUMA
    }

    public enum BedType {
        ICU,
        TRAUMA,
        CARDIAC,
        NEONATAL,
        GENERAL
    }

    public enum BedStatus {
        AVAILABLE,
        RESERVED,
        OCCUPIED
    }

    public enum AmbulanceStatus {
        AVAILABLE,
        DISPATCHED,
        ON_SCENE,
        TRANSPORTING,
        OFFLINE
    }

    public enum IncidentSeverity {
        CRITICAL_CARDIAC,
        STROKE,
        TRAUMA,
        OBSTETRIC,
        MODERATE
    }

    public enum IncidentStatus {
        PENDING,
        DISPATCHED,
        ON_SCENE,
        TRANSPORTING,
        ARRIVED,
        COMPLETED
    }

    public enum SignalState {
        NORMAL,
        GREEN_PREEMPTED
    }
}

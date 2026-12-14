package com.masrufi.framework.domain.murabaha.journey;

public enum MurabahaCaseStatus {
    REQUESTED,
    SHARIA_APPROVED,
    SHARIA_REJECTED,
    PENDING_HUMAN_SIGNATURE,
    CONTRACT_SIGNED,
    HITL_REJECTED,
    CANCELLED,
    SCHEDULE_ACTIVE,
    SETTLED
}

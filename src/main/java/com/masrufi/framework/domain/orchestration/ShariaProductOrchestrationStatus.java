package com.masrufi.framework.domain.orchestration;

/**
 * Explicit BIAN Control Record lifecycle states for Sharia-compliant financial product orchestration.
 */
public enum ShariaProductOrchestrationStatus {
    INITIATED,
    SCREENED_COMPLIANT,
    BOOKED,
    SETTLED,
    REJECTED,
    REVERSED
}

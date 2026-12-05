package com.masrufi.framework.application.waterfall;

import java.util.List;

/**
 * Regulatory compliance evaluation across TILA, RESPA, and FDCPA controls.
 */
public record RegulatoryComplianceReport(
    boolean tilaCompliant,
    boolean respaCompliant,
    boolean fdcpaCompliant,
    List<String> complianceNotes
) {
}

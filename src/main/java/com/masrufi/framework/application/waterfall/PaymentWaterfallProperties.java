package com.masrufi.framework.application.waterfall;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Twelve-Factor externalized configuration for payment allocation waterfall, late fee caps,
 * and RESPA/TILA/FDCPA regulatory parameters.
 */
@ConfigurationProperties(prefix = "masrufi.banking.waterfall")
public class PaymentWaterfallProperties {

    private int gracePeriodDays = 15;
    private BigDecimal lateFeeRate = new BigDecimal("0.05");
    private BigDecimal maxLateFee = new BigDecimal("50.00");
    private BigDecimal maxPenaltyApr = new BigDecimal("0.24");
    private int respaTransferProtectionDays = 60;

    public int getGracePeriodDays() {
        return gracePeriodDays;
    }

    public void setGracePeriodDays(int gracePeriodDays) {
        this.gracePeriodDays = gracePeriodDays;
    }

    public BigDecimal getLateFeeRate() {
        return lateFeeRate;
    }

    public void setLateFeeRate(BigDecimal lateFeeRate) {
        this.lateFeeRate = lateFeeRate;
    }

    public BigDecimal getMaxLateFee() {
        return maxLateFee;
    }

    public void setMaxLateFee(BigDecimal maxLateFee) {
        this.maxLateFee = maxLateFee;
    }

    public BigDecimal getMaxPenaltyApr() {
        return maxPenaltyApr;
    }

    public void setMaxPenaltyApr(BigDecimal maxPenaltyApr) {
        this.maxPenaltyApr = maxPenaltyApr;
    }

    public int getRespaTransferProtectionDays() {
        return respaTransferProtectionDays;
    }

    public void setRespaTransferProtectionDays(int respaTransferProtectionDays) {
        this.respaTransferProtectionDays = respaTransferProtectionDays;
    }
}

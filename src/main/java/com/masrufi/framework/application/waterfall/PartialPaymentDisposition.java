package com.masrufi.framework.application.waterfall;

/**
 * Disposition describing whether a payment settled the account, applied partially, or left excess.
 */
public enum PartialPaymentDisposition {
    FULL_PAYMENT,
    PARTIAL_APPLIED_WATERFALL,
    OVERPAYMENT_WITH_EXCESS
}

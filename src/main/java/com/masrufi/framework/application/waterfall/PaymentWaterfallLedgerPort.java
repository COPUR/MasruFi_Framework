package com.masrufi.framework.application.waterfall;

import java.util.List;

/**
 * Outbound persistence port for durable payment allocation waterfall ledger records.
 */
public interface PaymentWaterfallLedgerPort {

    WaterfallAllocationResult save(WaterfallAllocationResult result, WaterfallAccountMode accountMode);

    List<WaterfallAllocationResult> findByLoanId(String loanId);
}

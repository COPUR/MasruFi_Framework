package com.masrufi.framework.domain.murabaha.journey;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.time.LocalDate;

@JsonIgnoreProperties(ignoreUnknown = true)
public record MurabahaInstallment(
    int installmentNumber,
    LocalDate dueDate,
    long amountMinor,
    String currency,
    String status,
    long charityDonationMinor,
    Instant paidAt
) {
    public MurabahaInstallment {
        status = (status == null || status.isBlank()) ? "DUE" : status;
    }

    public MurabahaInstallment(int installmentNumber, LocalDate dueDate, long amountMinor, String currency) {
        this(installmentNumber, dueDate, amountMinor, currency, "DUE", 0L, null);
    }
}

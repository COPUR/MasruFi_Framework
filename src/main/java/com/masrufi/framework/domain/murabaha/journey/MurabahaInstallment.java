package com.masrufi.framework.domain.murabaha.journey;

import java.time.LocalDate;

public record MurabahaInstallment(
    int installmentNumber,
    LocalDate dueDate,
    long amountMinor,
    String currency
) {}

package com.masrufi.framework.domain.murabaha.journey;

import java.time.Instant;
import java.util.List;

public record ShariaScreeningResult(
    String ruleVersion,
    boolean approved,
    List<String> reasons,
    Instant evaluatedAt
) {}

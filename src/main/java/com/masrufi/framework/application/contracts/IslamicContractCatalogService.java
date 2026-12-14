package com.masrufi.framework.application.contracts;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Application-layer catalog exposing the six MasruFi Islamic financing contract models,
 * their live service/API exposure, and their target-service migration sequence.
 */
@Service
public class IslamicContractCatalogService {

    private static final List<IslamicContractSummary> CATALOG = List.of(
        new IslamicContractSummary(
            IslamicContractType.MURABAHA,
            "Murabaha Cost-Plus Sale",
            "Murabaha (Cost-Plus-Markup)",
            "AAOIFI FAS-2 / FAS-28",
            "com.masrufi.framework.domain.murabaha.MurabahaContract",
            "com.masrufi.framework.infrastructure.persistence.MurabahaContractRepository",
            "com.masrufi.framework.application.murabaha.MurabahaJourneyService",
            "/api/v1/msf/murabaha/requests",
            "PRODUCTION_E2E",
            1,
            List.of("CREATE", "SHARIA_SCREEN", "HITL_SIGN", "SCHEDULE", "REPAY", "EARLY_SETTLE_CLOSE")
        ),
        new IslamicContractSummary(
            IslamicContractType.QARD_HASSAN,
            "Qard Hassan Benevolent Loan",
            "Qard al-Hasan (Interest-Free Loan)",
            "AAOIFI SS-19",
            "com.masrufi.framework.domain.qardhassan.QardHassanLoan",
            "com.masrufi.framework.infrastructure.persistence.QardHassanLoanRepository",
            "com.masrufi.framework.application.service.LoanService",
            "/api/v1/loans",
            "SERVICE_API_LIVE",
            2,
            List.of("CREATE", "REPAY", "WATERFALL_ALLOCATE", "CLOSE")
        ),
        new IslamicContractSummary(
            IslamicContractType.IJARAH,
            "Ijarah Lease-to-Own",
            "Ijarah Muntahia Bittamleek",
            "AAOIFI FAS-8 / FAS-32",
            "com.masrufi.framework.domain.ijarah.IjarahLease",
            "com.masrufi.framework.infrastructure.persistence.IjarahLeaseRepository",
            "planned:IjarahLeaseService",
            "planned:/api/v1/msf/ijarah/leases",
            "DOMAIN_PORT_READY",
            3,
            List.of("CREATE", "ASSET_OWNERSHIP", "RENTAL_SCHEDULE", "OWNERSHIP_TRANSFER")
        ),
        new IslamicContractSummary(
            IslamicContractType.MUSHARAKAH,
            "Musharakah Profit-and-Loss Sharing",
            "Musharakah Mutanaqisah / Partnership",
            "AAOIFI FAS-4 / SS-12",
            "com.masrufi.framework.domain.musharakah.MusharakahPartnership",
            "com.masrufi.framework.infrastructure.persistence.MusharakahPartnershipRepository",
            "planned:MusharakahPartnershipService",
            "planned:/api/v1/msf/musharakah/partnerships",
            "DOMAIN_PORT_READY",
            4,
            List.of("CREATE", "EQUITY_CONTRIBUTION", "PROFIT_LOSS_ALLOCATION", "EXIT_SETTLEMENT")
        ),
        new IslamicContractSummary(
            IslamicContractType.ISTISNA,
            "Istisna Manufacturing Finance",
            "Al-Istisna' (Progressive Construction)",
            "AAOIFI FAS-10 / SS-11",
            "com.masrufi.framework.domain.istisna.IstisnaContract",
            "com.masrufi.framework.infrastructure.persistence.IstisnaContractRepository",
            "planned:IstisnaContractService",
            "planned:/api/v1/msf/istisna/contracts",
            "DOMAIN_PORT_READY",
            5,
            List.of("CREATE", "MILESTONE_CERTIFY", "DISBURSE", "HANDOVER_CLOSE")
        ),
        new IslamicContractSummary(
            IslamicContractType.SALAM,
            "Salam Deferred Commodity Delivery",
            "Bay' al-Salam (Advance Payment)",
            "AAOIFI FAS-7 / SS-10",
            "com.masrufi.framework.domain.salam.SalamContract",
            "com.masrufi.framework.infrastructure.persistence.SalamContractRepository",
            "planned:SalamContractService",
            "planned:/api/v1/msf/salam/contracts",
            "DOMAIN_PORT_READY",
            6,
            List.of("CREATE", "ADVANCE_SETTLE", "DELIVERY_VERIFY", "CLOSE")
        )
    );

    private static final Map<IslamicContractType, IslamicContractSummary> BY_TYPE = CATALOG.stream()
        .collect(Collectors.toUnmodifiableMap(IslamicContractSummary::contractType, Function.identity()));

    /**
     * Returns all six Islamic contract models ordered by target migration sequence.
     */
    public List<IslamicContractSummary> listContracts() {
        return CATALOG;
    }

    /**
     * Resolves a contract summary case-insensitively by contract type name.
     */
    public IslamicContractSummary getContract(String rawContractType) {
        if (rawContractType == null || rawContractType.isBlank()) {
            throw new IslamicContractNotFoundException("<blank>");
        }
        String normalized = rawContractType.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        IslamicContractType parsed;
        try {
            parsed = IslamicContractType.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new IslamicContractNotFoundException(rawContractType.trim());
        }
        IslamicContractSummary summary = BY_TYPE.get(parsed);
        if (summary == null) {
            throw new IslamicContractNotFoundException(rawContractType.trim());
        }
        return summary;
    }
}

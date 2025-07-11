
package com.masrufi.framework.domain.musharakah;

import com.masrufi.framework.domain.common.Money;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "musharakah_partnerships")
public class MusharakahPartnership {

    @Id
    private String id;

    public MusharakahPartnership() {
        this.id = UUID.randomUUID().toString();
    }

    @ElementCollection
    @CollectionTable(name = "musharakah_partners", joinColumns = @JoinColumn(name = "partnership_id"))
    @MapKeyColumn(name = "partner_id")
    @AttributeOverrides({
        @AttributeOverride(name = "amount", column = @Column(name = "contribution_amount")),
        @AttributeOverride(name = "currency", column = @Column(name = "contribution_currency"))
    })
    private Map<String, Money> partners;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "amount", column = @Column(name = "total_capital_amount")),
        @AttributeOverride(name = "currency", column = @Column(name = "total_capital_currency"))
    })
    private Money totalCapital;

    @ElementCollection
    @CollectionTable(name = "musharakah_profit_sharing", joinColumns = @JoinColumn(name = "partnership_id"))
    @MapKeyColumn(name = "partner_id")
    @Column(name = "profit_ratio")
    private Map<String, BigDecimal> profitSharingRatio;

    @ElementCollection
    @CollectionTable(name = "musharakah_loss_sharing", joinColumns = @JoinColumn(name = "partnership_id"))
    @MapKeyColumn(name = "partner_id")
    @Column(name = "loss_ratio")
    private Map<String, BigDecimal> lossSharingRatio;

    public MusharakahPartnership(Map<String, Money> partners, Map<String, BigDecimal> profitSharingRatio) {
        if (partners == null || partners.isEmpty()) {
            throw new IllegalArgumentException("Partners map cannot be empty.");
        }
        String currency = partners.values().iterator().next().getCurrency();
        this.partners = partners;
        this.profitSharingRatio = profitSharingRatio;
        this.totalCapital = partners.values().stream().reduce(Money.ofZero(currency), Money::add);
        this.lossSharingRatio = calculateLossSharingRatio();

        if (profitSharingRatio.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(BigDecimal.ONE) != 0) {
            throw new IllegalArgumentException("Profit sharing ratios must sum to 1.");
        }
    }

    private Map<String, BigDecimal> calculateLossSharingRatio() {
        return partners.entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, e -> e.getValue().getAmount().divide(totalCapital.getAmount(), MathContext.DECIMAL64)));
    }

    public Map<String, Money> distributeProfits(Money profit) {
        return profitSharingRatio.entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, e -> profit.multiply(e.getValue())));
    }

    public Map<String, Money> distributeLosses(Money loss) {
        return lossSharingRatio.entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, e -> loss.multiply(e.getValue())));
    }

    // Getters

    public String getId() {
        return id;
    }

    public Map<String, Money> getPartners() {
        return partners;
    }

    public Money getTotalCapital() {
        return totalCapital;
    }

    public Map<String, BigDecimal> getProfitSharingRatio() {
        return profitSharingRatio;
    }

    public Map<String, BigDecimal> getLossSharingRatio() {
        return lossSharingRatio;
    }
}

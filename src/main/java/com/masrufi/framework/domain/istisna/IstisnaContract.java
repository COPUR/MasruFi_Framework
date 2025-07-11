
package com.masrufi.framework.domain.istisna;

import com.masrufi.framework.domain.common.Money;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "istisna_contracts")
public class IstisnaContract {

    @Id
    private String id;

    public IstisnaContract() {
        this.id = UUID.randomUUID().toString();
    }


    @Column(name = "purchaser_id")
    private String purchaserId;

    @Column(name = "manufacturer_id")
    private String manufacturerId;

    @Embedded
    private Asset assetToManufacture;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "amount", column = @Column(name = "total_price_amount")),
        @AttributeOverride(name = "currency", column = @Column(name = "total_price_currency"))
    })
    private Money totalPrice;

    @ElementCollection
    @CollectionTable(name = "istisna_payment_schedule", joinColumns = @JoinColumn(name = "contract_id"))
    private List<PaymentMilestone> paymentSchedule;

    @Embedded
    private Compensation compensation;

    public IstisnaContract(String purchaserId, String manufacturerId, Asset assetToManufacture, Money totalPrice, List<PaymentMilestone> paymentSchedule, Compensation compensation) {
        if (totalPrice == null || totalPrice.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Total price must be positive.");
        }
        if (assetToManufacture == null || assetToManufacture.getSpecifications() == null || assetToManufacture.getSpecifications().isEmpty()) {
            throw new IllegalArgumentException("Asset specifications must be detailed.");
        }
        if (paymentSchedule == null || paymentSchedule.isEmpty()) {
            throw new IllegalArgumentException("Payment schedule cannot be empty.");
        }
        Money scheduledTotal = paymentSchedule.stream().map(PaymentMilestone::getAmount).reduce(Money.ofZero(totalPrice.getCurrency()), Money::add);
        if (!scheduledTotal.equals(totalPrice)) {
            throw new IllegalArgumentException("Sum of payment milestones must equal total price.");
        }

        this.purchaserId = purchaserId;
        this.manufacturerId = manufacturerId;
        this.assetToManufacture = assetToManufacture;
        this.totalPrice = totalPrice;
        this.paymentSchedule = paymentSchedule;
        this.compensation = compensation;
    }

    // Getters

    public String getId() {
        return id;
    }

    public String getPurchaserId() {
        return purchaserId;
    }

    public String getManufacturerId() {
        return manufacturerId;
    }

    public Asset getAssetToManufacture() {
        return assetToManufacture;
    }

    public Money getTotalPrice() {
        return totalPrice;
    }

    public List<PaymentMilestone> getPaymentSchedule() {
        return paymentSchedule;
    }

    public Compensation getCompensation() {
        return compensation;
    }

    @Embeddable
    public static class Asset {
        @Column(name = "asset_name")
        private String name;
        @Column(name = "asset_specifications")
        private String specifications;
        @Column(name = "asset_delivery_date")
        private LocalDate deliveryDate;

        public Asset() { // JPA no-arg constructor
        }

        public Asset(String name, String specifications, LocalDate deliveryDate) {
            this.name = name;
            this.specifications = specifications;
            this.deliveryDate = deliveryDate;
        }

        // Getters

        public String getName() {
            return name;
        }

        public String getSpecifications() {
            return specifications;
        }

        public LocalDate getDeliveryDate() {
            return deliveryDate;
        }
    }

    @Embeddable
    public static class PaymentMilestone {
        @Column(name = "milestone_description")
        private String milestone;

        @Embedded
        @AttributeOverrides({
            @AttributeOverride(name = "amount", column = @Column(name = "milestone_amount")),
            @AttributeOverride(name = "currency", column = @Column(name = "milestone_currency"))
        })
        private Money amount;

        @Enumerated(EnumType.STRING)
        @Column(name = "milestone_status")
        private Status status;

        public PaymentMilestone() { // JPA no-arg constructor
        }

        public PaymentMilestone(String milestone, Money amount, Status status) {
            this.milestone = milestone;
            this.amount = amount;
            this.status = status;
        }

        // Getters

        public String getMilestone() {
            return milestone;
        }

        public Money getAmount() {
            return amount;
        }

        public Status getStatus() {
            return status;
        }

        public enum Status {
            PAID,
            PENDING
        }
    }

    @Embeddable
    public static class Compensation {
        @Column(name = "compensation_type")
        private String type;
        @Column(name = "compensation_percentage")
        private BigDecimal percentage;
        @Column(name = "compensation_duration_years")
        private int durationInYears;

        public Compensation() { // JPA no-arg constructor
        }

        public Compensation(String type, BigDecimal percentage, int durationInYears) {
            this.type = type;
            this.percentage = percentage;
            this.durationInYears = durationInYears;
        }

        // Getters

        public String getType() {
            return type;
        }

        public BigDecimal getPercentage() {
            return percentage;
        }

        public int getDurationInYears() {
            return durationInYears;
        }
    }
}

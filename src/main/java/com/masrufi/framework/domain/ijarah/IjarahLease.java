
package com.masrufi.framework.domain.ijarah;

import com.masrufi.framework.domain.common.Money;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "ijarah_leases")
public class IjarahLease {

    @Id
    private String id;

    public IjarahLease() {
        this.id = UUID.randomUUID().toString();
    }
    @Column(name = "lessor_id")
    private String lessorId;

    @Column(name = "lessee_id")
    private String lesseeId;

    @Embedded
    private Asset asset;

    @Column(name = "lease_term_months")
    private int leaseTermInMonths;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "amount", column = @Column(name = "monthly_rental_amount")),
        @AttributeOverride(name = "currency", column = @Column(name = "monthly_rental_currency"))
    })
    private Money monthlyRental;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "amount", column = @Column(name = "purchase_option_price_amount")),
        @AttributeOverride(name = "currency", column = @Column(name = "purchase_option_price_currency"))
    })
    private Money purchaseOptionPrice;

    public IjarahLease(String lessorId, String lesseeId, Asset asset, int leaseTermInMonths, Money monthlyRental, Money purchaseOptionPrice) {
        if (leaseTermInMonths <= 0) {
            throw new IllegalArgumentException("Lease term must be positive.");
        }
        if (monthlyRental.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Monthly rental must be positive.");
        }
        if (!monthlyRental.getCurrency().equals(purchaseOptionPrice.getCurrency())) {
            throw new IllegalArgumentException("Monthly rental and purchase option price must be in the same currency.");
        }
        this.lessorId = lessorId;
        this.lesseeId = lesseeId;
        this.asset = asset;
        this.leaseTermInMonths = leaseTermInMonths;
        this.monthlyRental = monthlyRental;
        this.purchaseOptionPrice = purchaseOptionPrice;
    }

    public Money getTotalLeaseCost() {
        return monthlyRental.multiply(new BigDecimal(leaseTermInMonths));
    }

    // Getters

    public String getId() {
        return id;
    }

    public String getLessorId() {
        return lessorId;
    }

    public String getLesseeId() {
        return lesseeId;
    }

    public Asset getAsset() {
        return asset;
    }

    public int getLeaseTermInMonths() {
        return leaseTermInMonths;
    }

    public Money getMonthlyRental() {
        return monthlyRental;
    }

    public Money getPurchaseOptionPrice() {
        return purchaseOptionPrice;
    }

    @Embeddable
    public static class Asset {
        @Column(name = "asset_type")
        private String type;
        @Column(name = "asset_name")
        private String name;
        @Column(name = "asset_quantity")
        private int quantity;

        @Embedded
        @AttributeOverrides({
            @AttributeOverride(name = "amount", column = @Column(name = "asset_cost_amount")),
            @AttributeOverride(name = "currency", column = @Column(name = "asset_cost_currency"))
        })
        private Money cost;

        public Asset() { // JPA no-arg constructor
        }

        public Asset(String type, String name, int quantity, Money cost) {
            this.type = type;
            this.name = name;
            this.quantity = quantity;
            this.cost = cost;
        }

        // Getters

        public String getType() {
            return type;
        }

        public String getName() {
            return name;
        }

        public int getQuantity() {
            return quantity;
        }

        public Money getCost() {
            return cost;
        }
    }
}

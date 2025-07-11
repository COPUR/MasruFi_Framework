
package com.masrufi.framework.domain.murabaha;

import com.masrufi.framework.domain.common.Money;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "murabaha_contracts")
public class MurabahaContract {

    @Id
    private String id;

    public MurabahaContract() {
        this.id = UUID.randomUUID().toString();
    }

    @Column(name = "customer_id")
    private String customerId;

    @Embedded
    private Asset asset;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "amount", column = @Column(name = "cost_price_amount")),
        @AttributeOverride(name = "currency", column = @Column(name = "cost_price_currency"))
    })
    private Money costPrice;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "amount", column = @Column(name = "markup_amount")),
        @AttributeOverride(name = "currency", column = @Column(name = "markup_currency"))
    })
    private Money markup;

    @Column(name = "number_of_installments")
    private int numberOfInstallments;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "amount", column = @Column(name = "sale_price_amount")),
        @AttributeOverride(name = "currency", column = @Column(name = "sale_price_currency"))
    })
    private Money salePrice;

    @Enumerated(EnumType.STRING)
    @Column(name = "status")
    private Status status;

    public MurabahaContract(String customerId, Asset asset, Money costPrice, Money markup, int numberOfInstallments) {
        if (costPrice == null || costPrice.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Asset cost must be positive.");
        }
        if (markup == null || markup.getAmount().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Markup cannot be negative.");
        }
        if (!costPrice.getCurrency().equals(markup.getCurrency())) {
            throw new IllegalArgumentException("Cost price and markup must be in the same currency.");
        }
        this.customerId = customerId;
        this.asset = asset;
        this.costPrice = costPrice;
        this.markup = markup;
        this.numberOfInstallments = numberOfInstallments;
        this.salePrice = costPrice.add(markup);
        this.status = Status.ACTIVE;
    }

    public Money getSalePrice() {
        return salePrice;
    }

    public Money getInstallmentAmount() {
        return salePrice.divide(BigDecimal.valueOf(numberOfInstallments));
    }

    // Getters

    public String getId() {
        return id;
    }

    public String getCustomerId() {
        return customerId;
    }

    public Asset getAsset() {
        return asset;
    }

    public Money getCostPrice() {
        return costPrice;
    }

    public Money getMarkup() {
        return markup;
    }

    public int getNumberOfInstallments() {
        return numberOfInstallments;
    }

    public Status getStatus() {
        return status;
    }

    @Embeddable
    public static class Asset {
        @Column(name = "asset_type")
        private String type;
        @Column(name = "asset_name")
        private String name;
        @Column(name = "asset_ticker")
        private String ticker;
        @Column(name = "asset_quantity")
        private int quantity;

        public Asset() { // JPA no-arg constructor
        }

        public Asset(String type, String name, String ticker, int quantity) {
            this.type = type;
            this.name = name;
            this.ticker = ticker;
            this.quantity = quantity;
        }

        // Getters

        public String getType() {
            return type;
        }

        public String getName() {
            return name;
        }

        public String getTicker() {
            return ticker;
        }

        public int getQuantity() {
            return quantity;
        }
    }

    public enum Status {
        ACTIVE,
        COMPLETED
    }
}

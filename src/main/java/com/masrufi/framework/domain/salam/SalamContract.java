
package com.masrufi.framework.domain.salam;

import com.masrufi.framework.domain.common.Money;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "salam_contracts")
public class SalamContract {

    @Id
    private String id;

    public SalamContract() {
        this.id = UUID.randomUUID().toString();
    }
    @Column(name = "buyer_id")
    private String buyerId;

    @Column(name = "seller_id")
    private String sellerId;

    @Embedded
    private Asset asset;

    @Column(name = "quantity")
    private BigDecimal quantity;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "amount", column = @Column(name = "total_price_amount")),
        @AttributeOverride(name = "currency", column = @Column(name = "total_price_currency"))
    })
    private Money totalPrice;

    @Column(name = "delivery_date")
    private LocalDate deliveryDate;

    public SalamContract(String buyerId, String sellerId, Asset asset, BigDecimal quantity, Money totalPrice, LocalDate deliveryDate) {
        if (deliveryDate == null || deliveryDate.isBefore(LocalDate.now())) {
            throw new IllegalArgumentException("Delivery date must be in the future.");
        }
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Quantity must be positive.");
        }
        if (totalPrice == null || totalPrice.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Total price must be positive.");
        }
        if (asset == null || asset.getSpecifications() == null || asset.getSpecifications().isEmpty()) {
            throw new IllegalArgumentException("Asset specifications must be detailed.");
        }

        this.buyerId = buyerId;
        this.sellerId = sellerId;
        this.asset = asset;
        this.quantity = quantity;
        this.totalPrice = totalPrice;
        this.deliveryDate = deliveryDate;
    }

    // Getters

    public String getId() {
        return id;
    }

    public String getBuyerId() {
        return buyerId;
    }

    public String getSellerId() {
        return sellerId;
    }

    public Asset getAsset() {
        return asset;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public Money getTotalPrice() {
        return totalPrice;
    }

    public LocalDate getDeliveryDate() {
        return deliveryDate;
    }

    @Embeddable
    public static class Asset {
        @Column(name = "asset_type")
        private String type;
        @Column(name = "asset_name")
        private String name;
        @Column(name = "asset_ticker")
        private String ticker;
        @Column(name = "asset_specifications")
        private String specifications;

        public Asset() { // JPA no-arg constructor
        }

        public Asset(String type, String name, String ticker, String specifications) {
            this.type = type;
            this.name = name;
            this.ticker = ticker;
            this.specifications = specifications;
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

        public String getSpecifications() {
            return specifications;
        }
    }
}

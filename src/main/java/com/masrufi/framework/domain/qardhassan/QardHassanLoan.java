
package com.masrufi.framework.domain.qardhassan;

import com.masrufi.framework.domain.common.Money;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "qard_hassan_loans")
public class QardHassanLoan {

    @Id
    private String id;

    public QardHassanLoan() {
        this.id = UUID.randomUUID().toString();
    }


    @Column(name = "lender_id")
    private String lenderId;

    @Column(name = "borrower_id")
    private String borrowerId;

    @Embedded
    private Asset asset;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "amount", column = @Column(name = "principal_amount")),
        @AttributeOverride(name = "currency", column = @Column(name = "principal_currency"))
    })
    private Money principalAmount;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "amount", column = @Column(name = "amount_repaid")),
        @AttributeOverride(name = "currency", column = @Column(name = "amount_repaid_currency"))
    })
    private Money amountRepaid;

    @Column(name = "repayment_date")
    private LocalDate repaymentDate;

    @Column(name = "purpose")
    private String purpose;

    public QardHassanLoan(String lenderId, String borrowerId, Asset asset, Money principalAmount, LocalDate repaymentDate, String purpose) {
        if (principalAmount == null || principalAmount.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Principal amount must be positive.");
        }
        this.id = UUID.randomUUID().toString();
        this.lenderId = lenderId;
        this.borrowerId = borrowerId;
        this.asset = asset;
        this.principalAmount = principalAmount;
        this.amountRepaid = Money.ofZero(principalAmount.getCurrency());
        this.repaymentDate = repaymentDate;
        this.purpose = purpose;
    }

    public void repay(Money amount) {
        if (amount.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Repayment amount must be positive.");
        }
        if (!amount.getCurrency().equals(this.principalAmount.getCurrency())) {
            throw new IllegalArgumentException("Repayment amount must be in the same currency as the principal.");
        }
        this.amountRepaid = this.amountRepaid.add(amount);
    }

    public Money getRemainingBalance() {
        return principalAmount.subtract(amountRepaid);
    }

    public void assertZeroRibaWaterfallEligibility(Money accruedInterestDue, Money principalDue) {
        if (accruedInterestDue != null && accruedInterestDue.getAmount().compareTo(BigDecimal.ZERO) > 0) {
            throw new IllegalArgumentException(
                "Qard Hassan loans strictly prohibit accrued interest; accruedInterestDue must be zero."
            );
        }
        String loanCurrency = this.principalAmount.getCurrency();
        if (accruedInterestDue != null && !loanCurrency.equals(accruedInterestDue.getCurrency())) {
            throw new IllegalArgumentException(
                "Interest currency " + accruedInterestDue.getCurrency() + " does not match loan currency " + loanCurrency + "."
            );
        }
        if (principalDue != null) {
            if (!loanCurrency.equals(principalDue.getCurrency())) {
                throw new IllegalArgumentException(
                    "Principal due currency " + principalDue.getCurrency() + " does not match loan currency " + loanCurrency + "."
                );
            }
            BigDecimal maxAllowedPrincipalDue = getRemainingBalance().getAmount().max(BigDecimal.ZERO);
            if (principalDue.getAmount().compareTo(maxAllowedPrincipalDue) > 0) {
                throw new IllegalArgumentException(
                    "principalDue (" + principalDue.getAmount() + ") exceeds remaining loan balance ("
                        + maxAllowedPrincipalDue + ")."
                );
            }
        }
    }

    // Getters

    public String getId() {
        return id;
    }

    public String getLenderId() {
        return lenderId;
    }

    public String getBorrowerId() {
        return borrowerId;
    }

    public Asset getAsset() {
        return asset;
    }

    public Money getPrincipalAmount() {
        return principalAmount;
    }

    public Money getAmountRepaid() {
        return amountRepaid;
    }

    public LocalDate getRepaymentDate() {
        return repaymentDate;
    }

    public String getPurpose() {
        return purpose;
    }

    @Embeddable
    public static class Asset {
        @Column(name = "asset_type")
        private String type;
        @Column(name = "asset_ticker")
        private String ticker;
        @Column(name = "asset_quantity")
        private BigDecimal quantity;

        public Asset() { // JPA no-arg constructor
        }

        public Asset(String type, String ticker, BigDecimal quantity) {
            this.type = type;
            this.ticker = ticker;
            this.quantity = quantity;
        }

        // Getters

        public String getType() {
            return type;
        }

        public String getTicker() {
            return ticker;
        }

        public BigDecimal getQuantity() {
            return quantity;
        }
    }
}

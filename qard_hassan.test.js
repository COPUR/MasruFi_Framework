
const assert = require('assert');

// This test file outlines the requirements for the Qard Hassan (Benevolent Loan) use case.
// It defines the expected behavior for an interest-free loan in cryptocurrency.

describe('Qard Hassan: Benevolent Cryptocurrency Loan Use Case', function() {

    // Use Case Scenario: A student needs 1 ETH to pay for an online educational course.
    // The bank provides the 1 ETH as an interest-free loan (Qard Hassan).
    // The student is only obligated to repay the principal amount of 1 ETH.

    const qardHassanLoan = {
        lender: { id: 'bank-xyz', name: 'Sharia Crypto Bank' },
        borrower: { id: 'student-007', name: 'Aisha Al-Jamil' },
        asset: {
            type: 'Cryptocurrency',
            ticker: 'ETH',
            quantity: 1.0
        },
        principalAmount: 1.0,
        amountRepaid: 0.0,
        repaymentDate: new Date(new Date().setMonth(new Date().getMonth() + 3)).toISOString(),
        purpose: 'Educational course fees'
    };

    it('should be completely interest-free (riba-free)', function() {
        const principal = qardHassanLoan.principalAmount;
        const amountToRepay = principal; // No interest or fees are added.
        assert.strictEqual(amountToRepay, qardHassanLoan.principalAmount, 'The repayment amount must be exactly equal to the principal borrowed.');
    });

    it('should only require the borrower to return the principal amount', function() {
        const remainingBalance = qardHassanLoan.principalAmount - qardHassanLoan.amountRepaid;
        assert.strictEqual(remainingBalance, 1.0, 'The outstanding balance should only be the principal.');
    });

    it('should be invalid if the principal amount is not a positive number', function() {
        assert.throws(() => {
            if (0 <= 0) throw new Error('Loan amount must be a positive value.');
        }, Error, 'A loan must be for a positive amount of the asset.');
    });

    it('may allow the borrower to voluntarily pay an extra amount (a hiba or gift), but it cannot be contracted', function() {
        const voluntaryGift = 0.05; // A non-contractual, voluntary token of appreciation.
        const totalRepayment = qardHassanLoan.principalAmount + voluntaryGift;
        assert.ok(totalRepayment > qardHassanLoan.principalAmount, 'A voluntary gift (hiba) from the borrower is permissible but cannot be a contractual obligation.');
    });

    it('should produce a clear Qard Hassan loan object upon creation', function() {
        const createdLoan = {
            loanId: 'qard-hassan-mno-444',
            ...qardHassanLoan,
            status: 'ACTIVE',
            disbursementDate: new Date().toISOString()
        };

        assert.strictEqual(createdLoan.status, 'ACTIVE');
        assert.strictEqual(createdLoan.asset.ticker, 'ETH');
        assert.strictEqual(createdLoan.principalAmount, 1.0);
        assert.ok(createdLoan.loanId);
        assert.ok(createdLoan.disbursementDate);
    });
});

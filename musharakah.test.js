

const assert = require('assert');

// This test file outlines the requirements for the Musharakah (Partnership Financing) use case.
// It follows a TDD approach, defining the expected behavior for a joint venture in cryptocurrency investment.

describe('Musharakah: Cryptocurrency Investment Fund Use Case', function() {

    // Use Case Scenario: A customer and the bank form a partnership to create a crypto investment fund.
    // The customer contributes 40,000 USDC (40%), and the bank contributes 60,000 USDC (60%).
    // They agree to share profits 50/50, while losses are shared according to capital contribution (40/60).

    const partnershipAgreement = {
        partners: {
            customer: { id: 'cust-456', contribution: 40000.00 },
            bank: { id: 'bank-xyz', contribution: 60000.00 }
        },
        totalCapital: 100000.00,
        profitSharingRatio: {
            customer: 0.50, // 50%
            bank: 0.50      // 50%
        },
        lossSharingRatio: {
            customer: 0.40, // 40%
            bank: 0.60      // 60%
        },
        investmentPortfolio: ['ETH', 'SOL', 'ADA'] // Sharia-compliant assets
    };

    it('should correctly calculate the total capital of the partnership', function() {
        const expectedCapital = 100000.00;
        const actualCapital = partnershipAgreement.partners.customer.contribution + partnershipAgreement.partners.bank.contribution;
        assert.strictEqual(actualCapital, expectedCapital, 'Total capital must be the sum of all partners\' contributions.');
    });

    it('should distribute profits according to the pre-agreed profit-sharing ratio', function() {
        const profit = 10000.00;
        const expectedCustomerShare = 5000.00; // 50% of profit
        const expectedBankShare = 5000.00;     // 50% of profit

        const actualCustomerShare = profit * partnershipAgreement.profitSharingRatio.customer;
        const actualBankShare = profit * partnershipAgreement.profitSharingRatio.bank;

        assert.strictEqual(actualCustomerShare, expectedCustomerShare, 'Customer\'s profit share is incorrect.');
        assert.strictEqual(actualBankShare, expectedBankShare, 'Bank\'s profit share is incorrect.');
    });

    it('should distribute losses according to the capital contribution ratio', function() {
        const loss = 10000.00;
        const expectedCustomerLoss = 4000.00; // 40% of loss
        const expectedBankLoss = 6000.00;     // 60% of loss

        const actualCustomerLoss = loss * partnershipAgreement.lossSharingRatio.customer;
        const actualBankLoss = loss * partnershipAgreement.lossSharingRatio.bank;

        assert.strictEqual(actualCustomerLoss, expectedCustomerLoss, 'Customer\'s loss share must match their capital contribution ratio.');
        assert.strictEqual(actualBankLoss, expectedBankLoss, 'Bank\'s loss share must match their capital contribution ratio.');
    });

    it('should be invalid if profit sharing ratios do not sum to 1 (100%)', function() {
        assert.throws(() => {
            const invalidRatioSum = partnershipAgreement.profitSharingRatio.customer + partnershipAgreement.profitSharingRatio.bank + 0.1;
            if (invalidRatioSum !== 1) {
                throw new Error('Total profit sharing ratio must equal 100%.');
            }
        }, Error, 'The sum of profit sharing percentages must be exactly 100%.');
    });

    it('should produce a clear partnership agreement object upon creation', function() {
        const createdPartnership = {
            partnershipId: 'musharakah-abc-123',
            ...partnershipAgreement,
            status: 'ACTIVE',
            startDate: new Date().toISOString()
        };

        assert.strictEqual(createdPartnership.status, 'ACTIVE');
        assert.deepStrictEqual(createdPartnership.investmentPortfolio, ['ETH', 'SOL', 'ADA']);
        assert.ok(createdPartnership.partnershipId);
        assert.ok(createdPartnership.startDate);
    });
});

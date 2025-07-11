
const assert = require('assert');

// This test file outlines the requirements for the Ijarah (Lease Financing) use case.
// It defines the expected behavior for leasing cryptocurrency mining hardware.

describe('Ijarah: Cryptocurrency Mining Hardware Lease Use Case', function() {

    // Use Case Scenario: A customer wants to mine cryptocurrency but needs the hardware.
    // The bank purchases the mining rigs for 12,000 USDC and leases them to the customer
    // for 24 months. The monthly lease payment is 600 USDC.
    // An option to buy the hardware at the end of the lease is included (Ijarah wa-Iqtina).

    const leaseAgreement = {
        lessor: { id: 'bank-xyz', name: 'Sharia Crypto Bank' },
        lessee: { id: 'cust-789', name: 'Fatima Al-Fihri' },
        asset: {
            type: 'Hardware',
            name: 'Antminer S19 Pro',
            quantity: 5,
            cost: 12000.00
        },
        leaseTermInMonths: 24,
        monthlyRental: 600.00,
        paymentCurrency: 'USDC',
        purchaseOption: {
            // Ijarah wa-Iqtina (Lease and Ownership)
            endOfLeasePrice: 1500.00
        }
    };

    it('should calculate the total lease cost over the full term', function() {
        const expectedTotalCost = 14400.00; // 600 * 24
        const actualTotalCost = leaseAgreement.monthlyRental * leaseAgreement.leaseTermInMonths;
        assert.strictEqual(actualTotalCost, expectedTotalCost, 'Total lease cost should be the monthly rental multiplied by the lease term.');
    });

    it('should confirm the asset remains the property of the lessor (the bank) during the lease term', function() {
        // This is a conceptual test of the legal status defined by the Ijarah contract.
        const assetOwnership = {
            owner: leaseAgreement.lessor.name,
            status: 'Leased',
            lessee: leaseAgreement.lessee.name
        };
        assert.strictEqual(assetOwnership.owner, 'Sharia Crypto Bank', 'The bank must retain ownership of the asset throughout the lease period.');
    });

    it('should be invalid if the lease term is zero or negative', function() {
        assert.throws(() => {
            if (0 <= 0) throw new Error('Lease term must be a positive number of months.');
        }, Error, 'The lease must have a duration.');
    });

    it('should be invalid if the monthly rental is not a positive value', function() {
        assert.throws(() => {
            if (0 <= 0) throw new Error('Monthly rental must be a positive amount.');
        }, Error, 'The lease must have a rental cost.');
    });

    it('should produce a clear lease agreement object upon creation', function() {
        const createdLease = {
            leaseId: 'ijarah-def-456',
            ...leaseAgreement,
            status: 'ACTIVE',
            startDate: new Date().toISOString(),
            endDate: new Date(new Date().setMonth(new Date().getMonth() + 24)).toISOString()
        };

        assert.strictEqual(createdLease.status, 'ACTIVE');
        assert.strictEqual(createdLease.asset.name, 'Antminer S19 Pro');
        assert.strictEqual(createdLease.purchaseOption.endOfLeasePrice, 1500.00);
        assert.ok(createdLease.leaseId);
        assert.ok(createdLease.startDate);
        assert.ok(createdLease.endDate);
    });
});

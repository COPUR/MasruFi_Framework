CREATE TABLE IF NOT EXISTS ijarah_leases (
    id VARCHAR(255) PRIMARY KEY,
    lessor_id VARCHAR(255),
    lessee_id VARCHAR(255),
    asset_type VARCHAR(255),
    asset_name VARCHAR(255),
    asset_quantity INTEGER,
    asset_cost_amount NUMERIC(38, 2),
    asset_cost_currency VARCHAR(255),
    lease_term_months INTEGER,
    monthly_rental_amount NUMERIC(38, 2),
    monthly_rental_currency VARCHAR(255),
    purchase_option_price_amount NUMERIC(38, 2),
    purchase_option_price_currency VARCHAR(255)
);

CREATE TABLE IF NOT EXISTS istisna_contracts (
    id VARCHAR(255) PRIMARY KEY,
    purchaser_id VARCHAR(255),
    manufacturer_id VARCHAR(255),
    asset_name VARCHAR(255),
    asset_specifications VARCHAR(255),
    asset_delivery_date DATE,
    total_price_amount NUMERIC(38, 2),
    total_price_currency VARCHAR(255),
    compensation_type VARCHAR(255),
    compensation_percentage NUMERIC(38, 2),
    compensation_duration_years INTEGER
);

CREATE TABLE IF NOT EXISTS istisna_payment_schedule (
    contract_id VARCHAR(255) NOT NULL,
    milestone_description VARCHAR(255),
    milestone_amount NUMERIC(38, 2),
    milestone_currency VARCHAR(255),
    milestone_status VARCHAR(255)
);

CREATE TABLE IF NOT EXISTS murabaha_contracts (
    id VARCHAR(255) PRIMARY KEY,
    customer_id VARCHAR(255),
    asset_type VARCHAR(255),
    asset_name VARCHAR(255),
    asset_ticker VARCHAR(255),
    asset_quantity INTEGER,
    cost_price_amount NUMERIC(38, 2),
    cost_price_currency VARCHAR(255),
    markup_amount NUMERIC(38, 2),
    markup_currency VARCHAR(255),
    number_of_installments INTEGER,
    sale_price_amount NUMERIC(38, 2),
    sale_price_currency VARCHAR(255),
    status VARCHAR(255)
);

CREATE TABLE IF NOT EXISTS musharakah_partnerships (
    id VARCHAR(255) PRIMARY KEY,
    total_capital_amount NUMERIC(38, 2),
    total_capital_currency VARCHAR(255)
);

CREATE TABLE IF NOT EXISTS musharakah_partners (
    partnership_id VARCHAR(255) NOT NULL,
    partner_id VARCHAR(255) NOT NULL,
    amount NUMERIC(38, 2),
    currency VARCHAR(255),
    PRIMARY KEY (partnership_id, partner_id)
);

CREATE TABLE IF NOT EXISTS musharakah_profit_sharing (
    partnership_id VARCHAR(255) NOT NULL,
    partner_id VARCHAR(255) NOT NULL,
    profit_ratio NUMERIC(38, 2),
    PRIMARY KEY (partnership_id, partner_id)
);

CREATE TABLE IF NOT EXISTS musharakah_loss_sharing (
    partnership_id VARCHAR(255) NOT NULL,
    partner_id VARCHAR(255) NOT NULL,
    loss_ratio NUMERIC(38, 2),
    PRIMARY KEY (partnership_id, partner_id)
);

CREATE TABLE IF NOT EXISTS qard_hassan_loans (
    id VARCHAR(255) PRIMARY KEY,
    lender_id VARCHAR(255),
    borrower_id VARCHAR(255),
    asset_type VARCHAR(255),
    asset_ticker VARCHAR(255),
    asset_quantity NUMERIC(38, 2),
    principal_amount NUMERIC(38, 2),
    principal_currency VARCHAR(255),
    amount_repaid NUMERIC(38, 2),
    amount_repaid_currency VARCHAR(255),
    repayment_date DATE,
    purpose VARCHAR(255)
);

CREATE TABLE IF NOT EXISTS salam_contracts (
    id VARCHAR(255) PRIMARY KEY,
    buyer_id VARCHAR(255),
    seller_id VARCHAR(255),
    asset_type VARCHAR(255),
    asset_name VARCHAR(255),
    asset_ticker VARCHAR(255),
    asset_specifications VARCHAR(255),
    quantity NUMERIC(38, 2),
    total_price_amount NUMERIC(38, 2),
    total_price_currency VARCHAR(255),
    delivery_date DATE
);

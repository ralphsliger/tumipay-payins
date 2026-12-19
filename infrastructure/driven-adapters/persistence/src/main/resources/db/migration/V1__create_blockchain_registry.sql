CREATE TABLE asset (
    code VARCHAR(16) PRIMARY KEY,
    CONSTRAINT asset_code_format CHECK (code ~ '^[A-Z][A-Z0-9]{0,15}$')
);

CREATE TABLE network (
    code VARCHAR(32) PRIMARY KEY,
    required_confirmations INTEGER NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT network_code_format CHECK (code ~ '^[A-Z][A-Z0-9_]{0,31}$'),
    CONSTRAINT network_confirmations_range CHECK (required_confirmations BETWEEN 1 AND 1000000)
);

CREATE TABLE asset_network (
    id UUID PRIMARY KEY,
    asset_code VARCHAR(16) NOT NULL REFERENCES asset(code),
    network_code VARCHAR(32) NOT NULL REFERENCES network(code),
    token_identifier VARCHAR(128) NOT NULL,
    deployment_version INTEGER NOT NULL,
    decimals INTEGER NOT NULL,
    max_amount NUMERIC(78, 0) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT deployment_version_positive CHECK (deployment_version > 0),
    CONSTRAINT deployment_decimals_range CHECK (decimals BETWEEN 0 AND 77),
    CONSTRAINT deployment_amount_range CHECK (
        max_amount > 0 AND
        max_amount <= 115792089237316195423570985008687907853269984665640564039457584007913129639935
    ),
    CONSTRAINT evm_token_identifier_format CHECK (token_identifier ~ '^0x[0-9a-f]{40}$'),
    CONSTRAINT deployment_identity_unique UNIQUE (asset_code, network_code, deployment_version),
    CONSTRAINT deployment_token_unique UNIQUE (network_code, token_identifier, deployment_version)
);

CREATE UNIQUE INDEX deployment_active_pair_unique
    ON asset_network (asset_code, network_code) WHERE active;

CREATE TABLE merchant (
    id UUID PRIMARY KEY,
    name VARCHAR(200) NOT NULL,
    signing_key_reference VARCHAR(128) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE
);

INSERT INTO asset (code) VALUES ('USDC'), ('USDT');
INSERT INTO network (code, required_confirmations) VALUES ('ETHEREUM', 12), ('POLYGON', 128);

INSERT INTO asset_network (
    id, asset_code, network_code, token_identifier, deployment_version, decimals, max_amount
)
VALUES
    ('00000000-0000-4000-8000-000000000001', 'USDC', 'ETHEREUM',
     '0x0000000000000000000000000000000000000001', 1, 6,
     115792089237316195423570985008687907853269984665640564039457584007913129639935),
    ('00000000-0000-4000-8000-000000000002', 'USDT', 'ETHEREUM',
     '0x0000000000000000000000000000000000000002', 1, 6,
     115792089237316195423570985008687907853269984665640564039457584007913129639935),
    ('00000000-0000-4000-8000-000000000003', 'USDC', 'POLYGON',
     '0x0000000000000000000000000000000000000003', 1, 6,
     115792089237316195423570985008687907853269984665640564039457584007913129639935),
    ('00000000-0000-4000-8000-000000000004', 'USDT', 'POLYGON',
     '0x0000000000000000000000000000000000000004', 1, 6,
     115792089237316195423570985008687907853269984665640564039457584007913129639935);

INSERT INTO merchant (id, name, signing_key_reference)
VALUES ('11111111-1111-4111-8111-111111111111',
        'Synthetic assessment merchant', 'TUMIPAY_MERCHANT_DEMO_WEBHOOK_SECRET');

GRANT USAGE ON SCHEMA public TO tumipay_runtime;
GRANT SELECT ON asset, network, asset_network, merchant TO tumipay_runtime;

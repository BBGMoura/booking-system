CREATE TABLE invoice (
    id BIGSERIAL PRIMARY KEY,
    uid UUID DEFAULT gen_random_uuid() NOT NULL UNIQUE,
    number VARCHAR(30) NOT NULL UNIQUE,
    user_id BIGINT NOT NULL,
    period_start DATE NOT NULL,
    period_end DATE NOT NULL,
    kind VARCHAR(20) NOT NULL,
    total DECIMAL(10, 2) NOT NULL,
    issued_at TIMESTAMPTZ NOT NULL,
    due_date DATE NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'OUTSTANDING',
    settled_at TIMESTAMPTZ,
    settled_by_id BIGINT,
    CONSTRAINT fk_invoice_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_invoice_settled_by FOREIGN KEY (settled_by_id) REFERENCES users (id),
    CONSTRAINT chk_invoice_kind CHECK (kind IN ('MONTHLY', 'FINAL')),
    CONSTRAINT chk_invoice_status CHECK (status IN ('OUTSTANDING', 'SETTLED')),
    CONSTRAINT chk_invoice_total CHECK (total >= 0),
    CONSTRAINT chk_invoice_period CHECK (period_end >= period_start),
    CONSTRAINT uq_invoice_user_period_kind UNIQUE (user_id, period_start, kind)
);

CREATE INDEX idx_invoice_user_id ON invoice (user_id);

CREATE TABLE invoice_charge (
    id BIGSERIAL PRIMARY KEY,
    uid UUID DEFAULT gen_random_uuid() NOT NULL UNIQUE,
    invoice_id BIGINT NOT NULL,
    booking_id BIGINT NOT NULL,
    kind VARCHAR(30) NOT NULL,
    amount DECIMAL(10, 2) NOT NULL,
    waived_at TIMESTAMPTZ,
    waived_by_id BIGINT,
    CONSTRAINT fk_invoice_charge_invoice FOREIGN KEY (invoice_id) REFERENCES invoice (id) ON DELETE CASCADE,
    CONSTRAINT fk_invoice_charge_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
    CONSTRAINT fk_invoice_charge_waived_by FOREIGN KEY (waived_by_id) REFERENCES users (id),
    CONSTRAINT chk_invoice_charge_kind CHECK (kind IN ('SESSION', 'LATE_CANCELLATION')),
    CONSTRAINT chk_invoice_charge_amount CHECK (amount >= 0),
    CONSTRAINT uq_invoice_charge_booking UNIQUE (booking_id)
);

CREATE INDEX idx_invoice_charge_invoice_id ON invoice_charge (invoice_id);
CREATE INDEX idx_invoice_charge_booking_id ON invoice_charge (booking_id);

-- A Postgres sequence would not roll back with a failed invoice and would leave gaps in the numbers.
CREATE TABLE invoice_number_sequence (
    year INT PRIMARY KEY,
    last_number INT NOT NULL
);

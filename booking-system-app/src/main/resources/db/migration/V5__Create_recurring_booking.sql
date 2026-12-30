CREATE TABLE recurring_booking (
    id BIGSERIAL PRIMARY KEY,
    uid UUID DEFAULT gen_random_uuid() NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    room VARCHAR(50) NOT NULL,
    booking_type VARCHAR(50) NOT NULL,
    shareable BOOLEAN NOT NULL DEFAULT FALSE,
    frequency VARCHAR(20) NOT NULL,
    start_time TIME NOT NULL,
    end_time TIME NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    excluded_dates DATE[] NOT NULL DEFAULT '{}',
    booked_for_id BIGINT,
    created_by_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_recurring_booking_user FOREIGN KEY (booked_for_id) REFERENCES users(id),
    CONSTRAINT fk_recurring_booking_created_by FOREIGN KEY (created_by_id) REFERENCES users(id)
);

CREATE INDEX idx_recurring_booking_booked_for_id ON recurring_booking (booked_for_id);
CREATE INDEX idx_recurring_booking_created_by_id ON recurring_booking (created_by_id);

ALTER TABLE recurring_booking ADD CONSTRAINT chk_recurring_booking_dates
    CHECK (end_date > start_date);

ALTER TABLE recurring_booking ADD CONSTRAINT chk_recurring_booking_times
    CHECK (end_time > start_time);

ALTER TABLE recurring_booking ADD CONSTRAINT chk_recurring_booking_frequency
    CHECK (frequency IN ('DAILY', 'WEEKLY'));

ALTER TABLE recurring_booking ADD CONSTRAINT chk_recurring_booking_room
    CHECK (room IN ('ASTAIRE', 'BUSSELL', 'ALEX_MOORE', 'FOSSE'));

-- Group classes only come from timetables, so a recurring booking is never GROUP.
ALTER TABLE recurring_booking ADD CONSTRAINT chk_recurring_booking_type
    CHECK (booking_type IN ('PRIVATE', 'PRACTICE', 'OTHER', 'UNAVAILABLE'));

ALTER TABLE recurring_booking ADD CONSTRAINT chk_recurring_booking_studio_has_no_person
    CHECK ((booking_type = 'UNAVAILABLE') = (booked_for_id IS NULL));

-- Closed is exactly the rows with no person, by the check above.
ALTER TABLE recurring_booking ADD CONSTRAINT chk_recurring_booking_closed_is_not_shared
    CHECK (booked_for_id IS NOT NULL OR NOT shareable);

ALTER TABLE booking ADD COLUMN recurring_booking_id BIGINT;
ALTER TABLE booking ADD CONSTRAINT fk_booking_recurring_booking
    FOREIGN KEY (recurring_booking_id) REFERENCES recurring_booking(id);
CREATE INDEX idx_booking_recurring_booking_id ON booking (recurring_booking_id);

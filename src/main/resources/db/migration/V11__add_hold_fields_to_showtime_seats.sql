ALTER TABLE showtime_seats
    ADD COLUMN hold_by BIGINT NULL AFTER booking_id,
    ADD COLUMN hold_expires_at DATETIME(6) NULL AFTER hold_by,
    ADD CONSTRAINT fk_showtime_seats_hold_by
        FOREIGN KEY (hold_by) REFERENCES users(id);

CREATE INDEX idx_showtime_seats_hold_expires
    ON showtime_seats(status, hold_expires_at);

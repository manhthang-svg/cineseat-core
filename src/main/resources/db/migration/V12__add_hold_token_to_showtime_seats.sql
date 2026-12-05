-- Stores which hold a HELD seat belongs to, so a hold can be found again by its token
-- (release it now, turn it into a booking later). Token format: "<uuid>:<userId>".
ALTER TABLE showtime_seats
    ADD COLUMN hold_token VARCHAR(64) NULL AFTER hold_expires_at;

CREATE INDEX idx_showtime_seats_hold_token
    ON showtime_seats(showtime_id, hold_token);

INSERT INTO seats (row_label, seat_number, seat_type, room_id, deleted)
WITH RECURSIVE seat_rows AS (
    SELECT 0 AS n
    UNION ALL
    SELECT n + 1 FROM seat_rows WHERE n < 5
), seat_numbers AS (
    SELECT 1 AS n
    UNION ALL
    SELECT n + 1 FROM seat_numbers WHERE n < 10
)
SELECT
    CHAR(65 + sr.n USING utf8mb4),
    sn.n,
    CASE WHEN sr.n >= 4 THEN 'VIP' ELSE 'REGULAR' END,
    r.id,
    FALSE
FROM rooms r
CROSS JOIN seat_rows sr
CROSS JOIN seat_numbers sn
WHERE r.id IN (3, 5, 7, 8)
  AND r.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM seats s WHERE s.room_id = r.id AND s.deleted = FALSE);

-- Times are UTC: 03:00, 07:30 and 12:30 UTC are 10:00, 14:30 and 19:30 in Vietnam.
INSERT INTO showtimes (start_time, end_time, movie_id, room_id, deleted)
WITH RECURSIVE days AS (
    SELECT 1 AS d
    UNION ALL
    SELECT d + 1 FROM days WHERE d < 90
), slots AS (
    SELECT 0 AS s, 180 AS start_minute
    UNION ALL SELECT 1, 450
    UNION ALL SELECT 2, 750
), active_movies AS (
    SELECT
        id,
        duration_minutes,
        ROW_NUMBER() OVER (ORDER BY id) - 1 AS idx,
        COUNT(*) OVER () AS total
    FROM movies
    WHERE status = 'ACTIVE' AND deleted = FALSE
), seated_rooms AS (
    SELECT r.id, ROW_NUMBER() OVER (ORDER BY r.id) - 1 AS idx
    FROM rooms r
    JOIN cinemas c ON c.id = r.cinema_id
    WHERE r.deleted = FALSE
      AND c.deleted = FALSE
      AND EXISTS (SELECT 1 FROM seats s WHERE s.room_id = r.id AND s.deleted = FALSE)
), planned AS (
    SELECT
        DATE_ADD(CAST(UTC_DATE() AS DATETIME), INTERVAL d.d * 1440 + sl.start_minute MINUTE) AS start_time,
        m.duration_minutes,
        m.id AS movie_id,
        r.id AS room_id
    FROM days d
    CROSS JOIN slots sl
    CROSS JOIN seated_rooms r
    JOIN active_movies m ON m.idx = MOD(d.d * 7 + r.idx * 3 + sl.s, m.total)
)
SELECT
    p.start_time,
    DATE_ADD(p.start_time, INTERVAL p.duration_minutes MINUTE),
    p.movie_id,
    p.room_id,
    FALSE
FROM planned p
WHERE NOT EXISTS (
    SELECT 1
    FROM showtimes x
    WHERE x.room_id = p.room_id
      AND x.deleted = FALSE
      AND x.start_time < DATE_ADD(p.start_time, INTERVAL p.duration_minutes + 15 MINUTE)
      AND x.end_time > DATE_SUB(p.start_time, INTERVAL 15 MINUTE)
);

INSERT INTO showtime_seats (showtime_id, seat_id, status, price)
SELECT
    st.id,
    s.id,
    'AVAILABLE',
    CASE s.seat_type
        WHEN 'VIP' THEN 120000
        WHEN 'COUPLE' THEN 180000
        ELSE 90000
    END
FROM showtimes st
JOIN seats s ON s.room_id = st.room_id AND s.deleted = FALSE
WHERE st.deleted = FALSE
  AND st.start_time > UTC_TIMESTAMP()
  AND NOT EXISTS (SELECT 1 FROM showtime_seats ss WHERE ss.showtime_id = st.id);

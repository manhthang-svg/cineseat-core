# CineSeat Core

[![CI](https://github.com/manhthang-svg/cineseat-core/actions/workflows/ci.yml/badge.svg)](https://github.com/manhthang-svg/cineseat-core/actions/workflows/ci.yml)

Backend for a cinema ticket booking system. Users pick seats on a seat map, the seats are held for 10 minutes, and the booking is confirmed once payment succeeds. The main goal is that **a seat can never be sold twice**, even when many users click the same seat at the same moment.

**Live demo:** https://metph.io.vn

Demo account: `demo@metph.io.vn` / `Demo@12345` (regular user). Showtimes are generated for the next 90 days after each fresh deploy, so you can pick a seat, hold it and pay (mock) right away.

| Movie catalog | Seat map with live hold status | My tickets |
|---|---|---|
| ![Movie catalog](docs/screenshots/catalog.jpg) | ![Seat map](docs/screenshots/seat-map.jpg) | ![My tickets](docs/screenshots/my-tickets.jpg) |

The frontend (React + TypeScript + Tailwind) lives in [cineseat-web](https://github.com/manhthang-svg/cineseat-web).

## Tech stack

| Area | Technology |
|---|---|
| Language / framework | Java 21, Spring Boot 4, Spring Data JPA, Spring Security |
| Storage | MySQL 8.4 (Flyway migrations), Redis 7.4 |
| Auth | JWT access token + rotating refresh token in an HttpOnly cookie, CSRF, role/permission-based access |
| Testing | JUnit 5, Mockito, Testcontainers (real MySQL + Redis) |
| Delivery | Docker (multi-stage build), Docker Compose, GitHub Actions CI, Cloudflare Tunnel |

## Technical highlights

### 1. No double booking: Redis lock + conditional SQL update

Holding seats goes through two layers:

1. **Redis `SET NX` per seat** (`seat:hold:{showtimeId}:{seatId}`, TTL 10 min). It rejects most conflicting requests quickly, before they reach the database.
2. **Conditional `UPDATE` in MySQL**, which is the source of truth:

   ```sql
   UPDATE showtime_seats SET status = 'HELD', ...
   WHERE showtime_id = ? AND seat_id = ?
     AND (status = 'AVAILABLE' OR (status = 'HELD' AND hold_expires_at <= now))
   ```

   If it updates 0 rows, someone else got the seat first. The whole transaction rolls back, and the Redis locks taken by this request are released.

Redis alone is not enough: a key can expire or be lost, and Redis and MySQL can disagree. The database condition is what actually guarantees correctness. Redis locks are released by a Lua script that deletes a key only if it still holds this request's token, so a slow request can never delete a lock that now belongs to another user.

### 2. Deadlock found by tests, fixed by lock ordering

Concurrency tests exposed a MySQL deadlock when two requests held overlapping seats in opposite order: request A locked seat 1 then waited for seat 2, while request B had seat 2 and waited for seat 1. Locking seats **always in ascending seat id order** (in both Redis and MySQL) removes the circular wait.

### 3. One state machine, one winner

```mermaid
stateDiagram-v2
    [*] --> PENDING: hold seats
    PENDING --> CONFIRMED: pay
    PENDING --> CANCELLED: cancel
    PENDING --> EXPIRED: expiry job (after 10 min)
    CONFIRMED --> [*]
    CANCELLED --> [*]
    EXPIRED --> [*]
```

Pay, cancel and expire can race each other. Each one is a single compare-and-set on the booking:

```sql
UPDATE bookings SET status = ? WHERE id = ? AND status = 'PENDING' [AND expires_at > now]
```

The row lock lets exactly one of them change the status; the others update 0 rows and react to the new status. All the steps of one transition (booking status, seat status, payment record) run in one transaction. If a late payment finds that its seats were already taken by someone else, the whole payment rolls back.

Operations are **idempotent**: paying an already confirmed booking returns it without charging again, and cancelling an already cancelled or expired booking does nothing.

### 4. Expiry job

A `@Scheduled` job runs every 30 seconds, picks overdue `PENDING` bookings in batches of 100, and expires each one in its own transaction, freeing its seats. Because every transition is a compare-and-set, the job is safe to run on several instances at once (tested with 5 concurrent runs) and needs no distributed scheduler lock.

### 5. Booking history without N+1

`GET /api/bookings/me` loads a page of bookings in **3 queries**, regardless of page size:

1. bookings + showtime + movie + room + cinema (`JOIN FETCH`, plus a count query for paging),
2. seats of all those bookings (`WHERE booking_id IN (...)`),
3. successful payments of all those bookings (`IN (...)`).

## Booking flow

```mermaid
sequenceDiagram
    actor U as User
    participant API as CineSeat API
    participant R as Redis
    participant DB as MySQL

    U->>API: POST /api/bookings {showtimeId, seatIds}
    API->>R: SET NX seat locks (sorted by seat id, TTL 10 min)
    API->>DB: create PENDING booking + conditional UPDATE seats to HELD
    API-->>U: 201 bookingId, expiresAt

    alt user pays in time
        U->>API: POST /api/bookings/{id}/pay
        API->>DB: PENDING -> CONFIRMED, seats HELD -> SOLD, save payment
        API-->>U: 200 CONFIRMED
    else user cancels
        U->>API: POST /api/bookings/{id}/cancel
        API->>DB: PENDING -> CANCELLED, seats -> AVAILABLE
        API->>R: release locks (Lua, token-checked)
    else 10 minutes pass
        Note over API,DB: expiry job: PENDING -> EXPIRED, seats -> AVAILABLE
    end
```

Payment in the UI is currently a **mock** (`"simulate": "FAILED"` produces a failed payment, to exercise the retry path). The backend can already create a signed VNPay sandbox payment URL (HMAC-SHA512); handling VNPay's IPN callback is the next step.

## Testing

**190 tests** run on every pull request in GitHub Actions.

- **Unit tests:** services, the expiry job and controllers, with Mockito.
- **Integration tests:** real MySQL 8.4 and Redis 7.4 in Docker via Testcontainers. The concurrency tests include:
  - 50 users holding the same seat at once: exactly one succeeds.
  - Overlapping multi-seat holds: all-or-nothing, no seat held twice.
  - With the Redis layer bypassed, the database alone still lets only one booking win, and overlapping holds in reverse order never deadlock.
  - 10 concurrent payments of one booking: exactly one payment is recorded.
  - Pay vs cancel, and pay vs expiry job, raced repeatedly: exactly one wins and seats end in a consistent state.
  - A late payment after another user took over the seats rolls back completely.
  - 5 expiry jobs at once expire each booking only once.

```bash
./mvnw verify   # needs Docker running
```

## API overview

| Method | Endpoint | Description |
|---|---|---|
| POST | `/api/auth/register`, `/login`, `/refresh-token`, `/logout` | Account and session |
| GET | `/api/movies`, `/api/movies/{id}/showtimes` | Movies and their showtimes |
| GET | `/api/cinemas`, `/api/cinemas/{id}/rooms` | Cinemas and rooms |
| GET | `/api/showtimes/{id}/seats` | Seat map with live status |
| POST | `/api/bookings` | Hold seats, create a `PENDING` booking |
| POST | `/api/bookings/{id}/pay` | Pay (mock) |
| POST | `/api/bookings/{id}/vnpay` | Create a VNPay sandbox payment URL |
| POST | `/api/bookings/{id}/cancel` | Cancel and release seats |
| GET | `/api/bookings/me`, `/api/bookings/{id}` | My booking history / detail |
| POST/PUT/DELETE | `/api/admin/...` | Manage movies, cinemas, rooms, seats, showtimes (`ADMIN`) |

Full interactive docs: Swagger UI at `http://localhost:8080/swagger-ui.html` (local profile only).

## Run locally

Requirements: JDK 21, Docker.

1. Copy `.env.example` to `.env` and fill in every value. Generate the JWT key with `openssl rand -base64 32`.
2. Start everything in Docker:

   ```bash
   docker compose up --build
   ```

   The API is at `http://localhost:8080`, health check at `/actuator/health`.

To run the app from your IDE instead:

1. Start only the databases: `docker compose up -d mysql redis`.
2. Copy `src/main/resources/application-local.example.yml` to `application-local.yml` and set the MySQL root password, the Redis password and a JWT key.
3. Run `./mvnw spring-boot:run`. Flyway creates the schema and sample data (movies, cinemas, seats, showtimes). The `local` profile also creates two demo accounts: `user@cinevault.demo` / `User123!` and `admin@cinevault.demo` / `Admin123!`.

## Configuration

The `prod` profile reads everything from environment variables:

| Variable | Purpose |
|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | MySQL connection |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Redis connection |
| `JWT_SECRET_KEY` | Base64 key, at least 32 bytes |
| `CORS_ALLOWED_ORIGINS` | Exact frontend origins, comma-separated |
| `BOOKING_EXPIRY_CRON`, `BOOKING_EXPIRY_BATCH_SIZE` | Expiry job schedule (default every 30 s) and batch size (default 100) |
| `VNPAY_TMN_CODE`, `VNPAY_HASH_SECRET`, `VNPAY_RETURN_URL` | VNPay sandbox merchant code, secret and return page (required) |

In production, Swagger is disabled and only `health` and `info` actuator endpoints are exposed.

## Project structure

```
src/main/java/com/manhthang/cineseat
├── controller   REST endpoints
├── service      business logic (booking, payment, expiry job, auth)
├── repository   Spring Data JPA, including the conditional UPDATE queries
├── entity       JPA entities
├── dto          request / response records
├── security     JWT filter, refresh token handling
└── config       Spring Security, Redis, CORS
src/main/resources
├── db/migration Flyway scripts (schema + sample data)
└── redis        Lua script for safe lock release
```

## Roadmap

- [x] Seat hold with Redis + MySQL, concurrency tests
- [x] Booking, mock payment, expiry job, booking history
- [x] CI with GitHub Actions
- [x] Deploy (Docker Compose behind Cloudflare Tunnel) at https://metph.io.vn
- [x] VNPay sandbox: signed payment URL
- [ ] VNPay sandbox: IPN callback with signature verification

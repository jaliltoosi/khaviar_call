# Khaviar Call API (Backend — Phase 2)

Laravel 12 + Sanctum REST API for accounts, devices, contacts and presence. It is a separate
service from the Android app and is designed for **MySQL + Redis** in production.

> Phase 2 scope: user identity (user UUID, device UUID), multi-device login, recovery codes,
> search by username/UUID, contacts, blocking and presence heartbeats.
> WebSocket signaling, WebRTC, offline messaging and calls are later phases.

## Requirements

- PHP 8.2+ (tested on PHP 8.4) with extensions: `openssl`, `mbstring`, `curl`, `fileinfo`,
  `pdo_mysql` (or `pdo_sqlite` for local/test), `zip`, `sodium`
- Composer 2
- MySQL 8 (production) / SQLite (local & tests)
- Redis 7 + `phpredis` extension (production for cache/queue/session; documented in `.env.example`)
- HTTPS reverse proxy (Nginx/Caddy) with a valid TLS certificate in production

## Local setup

```bash
cd backend
composer install
cp .env.example .env
# local development: set APP_ENV=local, APP_DEBUG=true, DB_CONNECTION=sqlite
php artisan key:generate
php artisan migrate
php artisan serve --host=127.0.0.1 --port=8010
```

The debug Android build defaults to `http://127.0.0.1:8010/api/v1`. For a physical phone
connected over USB run `adb reverse tcp:8010 tcp:8010` (or override the URL with
`-Pkhaviar.debugApiBaseUrl=...`). For an emulator use `http://10.0.2.2:8010/api/v1`.
Release builds must use an HTTPS URL (`-Pkhaviar.apiBaseUrl=https://api.example.com/api/v1`).

## Production setup (MySQL + Redis)

1. Create a MySQL database and user, fill `DB_*` values in `.env`.
2. Install/enable Redis and set `REDIS_*`, `CACHE_STORE=redis`, `QUEUE_CONNECTION=redis`,
   `SESSION_DRIVER=redis` (requires `phpredis` or `composer require predis/predis`).
3. Set `APP_ENV=production`, `APP_DEBUG=false`, `APP_KEY`, `APP_URL=https://api.example.com`.
4. Run `php artisan migrate --force` (all migrations are reversible with `migrate:rollback`).
5. Serve `public/` behind HTTPS; never expose `http://` in production (`usesCleartextTraffic=false`
   in the Android app).

## Database schema (Phase 2)

| Table | Purpose |
|---|---|
| `users` | `user_uuid` (UUIDv4, unique), `username` (unique, 3–20 `[a-z0-9_]`), `display_name`, `email` (nullable), password hash, `last_seen_at` |
| `devices` | `device_uuid` (UUIDv4, unique), `user_id`, name, platform, optional `public_key`, `push_token`, `last_seen_at`, `revoked_at` |
| `recovery_codes` | hashed single-use account recovery codes (`used_at`) |
| `contacts` | per-user contact list with optional `alias`, unique `(user_id, contact_user_id)` |
| `blocked_users` | blocks, unique `(user_id, blocked_user_id)` |
| `presence` | per-device status (`online`/`offline`) + `last_seen_at` |
| `personal_access_tokens` | Sanctum device-bound API tokens (token name `device:<device_uuid>`) |
| `password_reset_tokens`, `sessions`, `cache`, `jobs` | Laravel framework tables |

Laravel migrations: `database/migrations/*` (default users table extended in its initial migration
because this backend was created from scratch in Phase 2; no production data existed).

## API (prefix `/api/v1`)

| Method | Path | Auth | Description |
|---|---|---|---|
| POST | `/auth/register` | public, throttle 10/min/IP | Create account + first device, returns user/device/token + 8 single-use recovery codes |
| POST | `/auth/login` | public, throttle 10/min/IP | Login with username (or user UUID) + password; registers/updates the device and issues a device-bound token |
| POST | `/auth/recover` | public, throttle 10/min/IP | Reset password with username + recovery code; revokes all old tokens/devices and returns new codes |
| POST | `/auth/logout` | Bearer | Revoke current token, mark device offline |
| POST | `/auth/recovery-codes` | Bearer | Regenerate recovery codes (requires current password) |
| GET | `/me` | Bearer | Current user + devices (with `is_current` and presence) |
| GET | `/users/search?q=` | Bearer | Search by username/display name or exact user UUID; excludes self and blocked relations |
| GET | `/users/{uuid}` | Bearer | Find user by UUID (404 if blocked either way) |
| GET | `/devices` | Bearer | List devices |
| PATCH | `/devices/{deviceUuid}` | Bearer | Rename a device |
| DELETE | `/devices/{deviceUuid}` | Bearer | Revoke device + delete its tokens |
| GET | `/contacts` | Bearer | List contacts with presence |
| POST | `/contacts` | Bearer | Add contact (`user_uuid`, optional `alias`); forbidden if blocked either way |
| PATCH | `/contacts/{userUuid}` | Bearer | Update contact alias |
| DELETE | `/contacts/{userUuid}` | Bearer | Remove contact |
| GET | `/blocks` | Bearer | List blocked users |
| POST | `/blocks` | Bearer | Block user (`user_uuid`); removes contacts in both directions |
| DELETE | `/blocks/{userUuid}` | Bearer | Unblock user |
| POST | `/presence/heartbeat` | Bearer | Report `device_uuid` online (TTL 30s default) |

Device request payload for register/login/recover:

```json
{
  "device": {
    "device_uuid": "UUIDv4 generated once by the app installation",
    "name": "My Phone",
    "platform": "android",
    "public_key": "optional base64 public key for future E2EE"
  }
}
```

Identity rules:
- `user_uuid`, `device_uuid` are UUIDv4 identifiers only; authentication uses password + Sanctum
  tokens. A UUID alone never grants access.
- One `device_uuid` belongs to one account; max 10 active devices per user (configurable).
- Recovery uses 8 single-use high-entropy codes generated at registration (shown once, stored as
  SHA-256 hashes). This avoids requiring an email/SMTP provider in Phase 2.

## Security notes

- Transport security is expected from the HTTPS reverse proxy; DB/Redis must not be public.
- Passwords are hashed by Laravel (`bcrypt` default; `BCRYPT_ROUNDS=12`).
- Tokens are only returned once and stored hashed by Sanctum; device revocation deletes its tokens.
- Rate limits: auth 10/min/IP, search 30/min/user, API 120/min/user.
- Blocked users are hidden from search and lookup (404) and cannot add contacts.
- This API does not store call audio or media. Text E2EE and WebRTC identity verification will be
  added in the signaling/messaging phases.

## Verification results (Phase 2)

- Automated: `php artisan test` → **16 passed, 142 assertions** (PHP 8.4.29, Laravel 12.78.0,
  Sanctum 4.5, SQLite in-memory).
- Manual end-to-end with the Android app on a physical device (Xiaomi 21061110AG) through
  `adb reverse tcp:8010 tcp:8010` against `php artisan serve --port=8010`:
  register (creates user/device/recovery codes), login from a fresh install (same account gets a
  second device), `/me` device list with 2 online devices, `/presence/heartbeat`, `/contacts`,
  `/blocks` — verified in the app UI and server logs.
- Not yet verified in this environment: MySQL 8 and Redis runtime configuration (no local
  services installed during Phase 2; the schema/migrations are MySQL-compatible and the code uses
  standard Laravel database/cache APIs), HTTPS reverse proxy, FCM/APNs.

## Tests

```bash
php artisan test
```

Tests use SQLite in-memory (`phpunit.xml`) and cover:
- `tests/Feature/AuthTest.php`: registration + UUID structure + recovery codes, duplicate/invalid
  input, login, multi-device listing, wrong password, logout + token revocation + offline presence,
  recovery-code password reset + single use + old-token revocation, regenerating recovery codes,
  device rename/revoke, device limit, auth requirement.
- `tests/Feature/DiscoveryContactsTest.php`: search by username and UUID, self-exclusion, contacts
  add/list/alias/remove, blocking both directions (search/lookup hide, contact removal, forbidden
  re-add, unblock), presence heartbeat/logout/re-login.

## Not in Phase 2 yet

- WebSocket signaling server (Phase 3)
- WebRTC voice/video and TURN (Phase 3–4)
- Offline messaging/receipts tables and E2EE (Phase 5)
- Wi-Fi Direct / LAN discovery (Phase 6)
- FCM/APNs push delivery

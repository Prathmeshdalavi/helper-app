# Backup and restore drill (local, 10 December 2026)

**What:** `scripts/db-backup.ps1`, `db-restore.ps1` and `db-upgrade-rehearsal.ps1` were run end to end on an
isolated throwaway database.

**Where:**
- **Database:** the local test cluster (PostgreSQL 18, port 5434).
- **Files:** every backup, temporary file and log stayed on D: (`D:\Helper_App_data\step10\drill`). Nothing was committed.
- **Untouched:** the original `helper_app` database was not touched.

**Not real infrastructure:** this was not run on a server, a managed database or a real volume of data.

## Data used
| Item | Value |
|---|---|
| Database | `hercare_admin_dev_test`, schema version 18, 177 MB |
| Rows | 78 tables. 300,014 bookings: 300,000 from `scripts/audit/bulk.sql`, the rest through the APIs. Seven admin roles. |
| Seeding | `admin-web/e2e/seed.mjs` and `scripts/audit/race.mjs` (payments, wallet, coupons) |
| Ledger | 34 journals, 70 lines, ₹51,068.25 in debits. The bulk bookings bypass the ledger. |
| Encrypted uploads | 12 files; 10 of them are KYC documents |

The backend was stopped before the backup, so database and files match.

## Results
| Check | Result |
|---|---|
| Backup (`db-backup.ps1`) | **2.2 s**. Dump plus 12 encrypted files, 19.6 MB. |
| Restore into a new database (`db-restore.ps1`) | **7.5 s** |
| Restoring over an existing database | Refused (`database ... already exists`). Nothing was overwritten. |
| Every table, row by row (`scripts/audit/db-fingerprint.sql`) | **Identical.** Same 78 tables, same row counts, same md5 of every row's content. |
| Schema | Version 18 with no failed migration. 173 indexes and 794 constraints, the same as the source. |
| Sequences | `booking_code_seq` is the same (1014). New bookings went on from HC1015, with no duplicate codes. |
| Money (`scripts/audit/money-invariants.sql`) | Identical before and after, and after new activity on the restored copy. 0 unbalanced journals, debits equal credits. No double charges, and no refunds beyond the amount paid. |
| Encrypted files on disk | 12 of 12 byte-identical (SHA-256 of the sealed files) |
| Encrypted files read back by the restored backend | **10 of 10** KYC documents decrypted through `GET /admin/kyc/{id}/{type}/file`, with the SHA-256 and size recorded at upload |
| Same files with a different `DATA_ENCRYPTION_KEY` | **0 of 10** readable (HTTP 500). The key is required. |
| Restored backend start | 10.4 s; Flyway found nothing to migrate |
| Activity on the restored copy | `race.mjs` 5 of 5: single charge, no overdraw, coupon limits, balanced ledger |
| Upgrade rehearsal (`db-upgrade-rehearsal.ps1`) | **19.3 s**. 78 tables before and after, no table lost a row, the source was unchanged. The copy `hercare_rehearsal_test` was kept. |

**Steps taken during the drill:**
- **Authenticator reset (restored copy only):** to sign in as an administrator, the owner's authenticator was reset on the restored copy (`hercare_restore_test`), after its fingerprint had been compared.
- **TEMP on D::** the rehearsal script writes to `%TEMP%`, which is on C: here, so `TEMP` and `TMP` were pointed at the D: drill folder for that run.

## Migration compatibility
- **Step 10:** adds no migration, so a database from Step 8 (V18) runs unchanged. The rehearsal confirmed this on V18 data.
- **Upgrades from older versions:**
  - earlier steps upgraded copies of databases with data from V12→V13, V13→V14 and V14→V15 (see `docs/module-status.md`);
  - V15 to V18 were applied during Step 8 testing;
  - an upgrade from an older version with real data was not repeated here.

## Problems found
1. **A wrong encryption key goes unnoticed at start-up.**
   - With a different `DATA_ENCRYPTION_KEY`, the backend started and reported healthy. Every encrypted file and field then failed with HTTP 500.
   - After a restore with the wrong key, nothing warns until someone opens a document.
   - **Suggested:** a start-up check that decrypts one known value and refuses to start if it cannot. This is a code change, not made yet.
2. **The rehearsal writes a full copy of the source data to `%TEMP%`** (`source.dump`) and leaves it there.
   - It holds personal data, on C: by default.
   - **Suggested:** a parameter for the work folder, and removing the dump at the end. Not changed yet.
3. **Backups are not encrypted and have no checksum list.**
   - The dump holds names, phone numbers, addresses and chat text in readable form; only some fields are encrypted.
   - The storage copy is not checked after copying.
   - Store backups encrypted, off the server, and verify them.

## Still needed before real users (not testable here)
| Item | Why it is open |
|---|---|
| **Schedule and retention** | Daily dumps on a schedule, and continuous WAL archiving or a managed database with point-in-time recovery, as `backend/docs/deployment-and-operations.md` says. Depends on the hosting choice. |
| **Off-site copies and the key** | Encrypted off-site copies, with `DATA_ENCRYPTION_KEY` kept separately from them. |
| **Restore drill on real infrastructure** | At the real data size, with timings, and across PostgreSQL versions if the managed version differs (this drill was 18 to 18). |
| **Object storage** | Uploads on one disk are copied file by file. With an object store, its own versioning and backups apply instead. |
| **Monitoring** | Alerting when a backup fails or is missing. |

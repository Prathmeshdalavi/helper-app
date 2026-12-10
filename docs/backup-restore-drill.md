# Backup and restore drill (local, 10 December 2026)

**What:** `scripts/db-backup.ps1`, `db-restore.ps1` and `db-upgrade-rehearsal.ps1` were run end to end on an
isolated throwaway database, twice:
1. **First run:** the scripts as they were.
2. **[Second run](#second-run-encrypted-backups-and-the-key-check):** after fixing the three problems the first run found.

**Where:**
- **Database:** the local test cluster (PostgreSQL 18, port 5434).
- **Files:** every backup, temporary file and log stayed on D: (`D:\Helper_App_data\step10\drill` and `drill2`). Nothing was committed.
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

## First run: results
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

## First run: problems found (all three fixed, see the second run)
1. **A wrong encryption key goes unnoticed at start-up.**
   - With a different `DATA_ENCRYPTION_KEY`, the backend started and reported healthy. Every encrypted file and field then failed with HTTP 500.
   - After a restore with the wrong key, nothing warns until someone opens a document.
   - **Fixed:** `EncryptionKeyCheck` (below).
2. **The rehearsal writes a full copy of the source data to `%TEMP%`** (`source.dump`) and leaves it there.
   - It holds personal data, on C: by default.
   - **Fixed:** `-WorkDir` (default `backups\rehearsal`). Java's temp files go there too, and the dump is removed at the end.
3. **Backups are not encrypted and have no checksum list.**
   - The dump holds names, phone numbers, addresses and chat text in readable form; only some fields are encrypted.
   - The storage copy is not checked after copying.
   - **Fixed:** encrypted backups, `SHA256SUMS`, `manifest.json` and `db-backup-verify.ps1` (below).

## Second run: encrypted backups and the key check
**Setup:**
- **Data:** the same source database. Its fingerprint was unchanged since the first run.
- **Files:** everything under `D:\Helper_App_data\step10\drill2`.
- **Passphrase:** a random one made for this drill only.
- **Backend:** rebuilt with the key check.

### What changed
- **Startup key check (`EncryptionKeyCheck`):**
  - It runs after start-up, before the server takes requests and before `EncryptionMaintenance`, so a wrong key can never seal new data.
  - Every key id found in the encrypted columns and in `stored_files` must be configured, and one sample per key id must open.
  - If not, the backend refuses to start. The error names the table and key id, never a value or a key.
  - A missing stored file only gives a warning, because the storage folder may not be restored yet. So does a single damaged value under a configured key.
- **`db-backup.ps1`:**
  - The dump and the storage folder are piped through GnuPG (AES-256, integrity protected) into `.gpg` files, so nothing readable touches the disk.
  - It writes `SHA256SUMS` and `manifest.json`.
  - It reads the whole backup back before reporting success.
  - It refuses to run without `BACKUP_PASSPHRASE`, which is never put on a command line.
- **`db-backup-verify.ps1` (new):** checks the checksums, the passphrase and gpg's integrity check, and reads the dump and archive to the end against the manifest. It does not need a database.
- **`db-restore.ps1`:**
  - It runs the same full check before creating anything.
  - It restores through a pipe, into a new database and a new, empty storage folder.
- **`db-upgrade-rehearsal.ps1`:**
  - Its work folder is `-WorkDir`, default `backups\rehearsal`, and Java's temp files go there as well.
  - The source dump, storage and temp files are removed at the end, even after a failure.

### Results
| Check | Result |
|---|---|
| Encrypted backup, read back included | **3.1 to 3.5 s** over three runs. 19.6 MB dump, 20 KB storage archive. 473 dump entries, 78 tables of data, 12 files. |
| `db-backup-verify.ps1` | **0.8 s**, three of three OK |
| Interoperability | A backup made by the script decrypts with plain `gpg --decrypt` to a valid `PGDMP` dump |
| Restore with the full check first | **7.5 s** |
| Restored database | Every table identical: 78 tables, row counts and the md5 of every row. Indexes (173), constraints (794) and `booking_code_seq` (1014) match. Money invariants identical. |
| Restored files | 12 of 12 byte-identical. **10 of 10** KYC documents decrypted by the restored backend with their recorded SHA-256. |
| Activity on the restored copy | `race.mjs` 5 of 5; money invariants still 0 |
| One bit changed in the dump | Refused by the checksum check |
| One bit changed and `SHA256SUMS` forged to match | Refused by gpg ("encrypted message has been manipulated"). `db-restore.ps1` refused before creating the database or the folder. |
| Wrong passphrase | Refused ("Bad session key") |
| No passphrase | Backup refused |
| Restore over an existing database / into a non-empty storage folder | Both refused |
| Backend with a different `DATA_ENCRYPTION_KEY` | **Refused to start** before opening its port: `admin_accounts.totp_secret holds data sealed with key id …, which is not configured`. The key does not appear in the log, and the database fingerprint was unchanged afterwards. |
| Backend with the right key but an empty storage folder | Started, with a warning that a stored file is missing |
| Backend with the right key and the restored files | Started (15.0 s): "Encryption key check passed" |
| Upgrade rehearsal | **24.1 s**. 78 tables, no row lost, source unchanged. Logs only were left in `-WorkDir`, and nothing new appeared in `%TEMP%` on C:. |

**Found and fixed during this run:**
- **A tampered backup was partly restored.** In a first attempt, a tampered backup was refused only after `createdb` and part of the data, because gpg checks integrity at the end of a stream.
  - The restore now reads the whole backup first.
  - The half-restored test database from that attempt (`hercare_restore3_test`) was left for the user to drop.
- **Pipe bugs in the PowerShell helper:**
  - .NET's redirected input started with a UTF-8 byte-order mark;
  - a `$null` `[string]` parameter became `""` and sent an empty line;
  - `pg_restore --list` stops reading early.

  Each was reproduced and fixed. The checks above ran after the fixes.


## Still needed before real users (not testable here)
| Item | Why it is open |
|---|---|
| **Schedule and retention** | Daily dumps on a schedule, and continuous WAL archiving or a managed database with point-in-time recovery, as `backend/docs/deployment-and-operations.md` says. Depends on the hosting choice. |
| **Off-site copies and the secrets** | Copy the encrypted backups off the server, and run `db-backup-verify.ps1` on them. Keep `BACKUP_PASSPHRASE` and `DATA_ENCRYPTION_KEY` in a secret manager, apart from the backups. |
| **Restore drill on real infrastructure** | At the real data size, with timings, and across PostgreSQL versions if the managed version differs (this drill was 18 to 18). |
| **Object storage** | Uploads on one disk are copied file by file. With an object store, its own versioning and backups apply instead. |
| **Monitoring** | Alerting when a backup or its scheduled verification fails, or a backup is missing. |
| **Managed database snapshots** | A managed database's own snapshots do not use these scripts. Their restore needs its own drill. |

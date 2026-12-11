# Production readiness checklist

**Status on 10 December 2026:** Steps 6 to 8 are in PR #1, and Step 10 is in PR B. Step 9 (real
providers) is on hold. Every provider is simulated, and `StartupSafety` refuses to start in `prod` or
`staging` until each one is configured, so **the system cannot go live yet, by design.**

**Status marks:** ✅ done and verified · 🟡 done locally, still to repeat on the real infrastructure · ⬜ open

**How to read this:** the operations themselves are in
[deployment-and-operations.md](../backend/docs/deployment-and-operations.md). This list is the gate: every row
needs ✅ before real users.

## 1. Code and integration
| Item | Status | Evidence / next step |
|---|---|---|
| PR #1 (Steps 6–8) reviewed and merged with a merge commit | ⬜ | 14/14 checks green, mergeable. Waiting for review. |
| PR B (Step 10, `security/step10-audit`) reviewed and merged with a merge commit | ⬜ | Merges into `main` cleanly. Open it after PR #1. |
| CI green on `main` after both merges: backend, admin-web, mobile | ⬜ | PR B changes all three workflow files, so all three run on it. |
| Dev branches brought up to date with `main` | ⬜ | Only after both merges, see `docs/git-workflow.md`. |
| Backend tests | ✅ | 267 run, 0 failures, 0 skipped. CI: 3 jobs, Java 17/21, PostgreSQL 16/17, PostGIS. |
| Admin dashboard | ✅ | Locally against the final backend: typecheck, lint, 43 unit tests, build, and 36 browser tests. |
| Mobile apps | ✅ | `flutter analyze` and `flutter test` in CI on the final mobile code. Release APKs rebuilt with `allowBackup=false`. |
| Security probe, race tests, oversized bodies | ✅ | Final backend: 57/57 refused, 5/5 races, twenty 60 MB bodies refused with 413 and no memory error. |

## 2. Infrastructure (depends on the hosting choice)
| Item | Status | Notes |
|---|---|---|
| Hosting chosen: backend containers, managed PostgreSQL 16+ (PostGIS optional) | ⬜ | Size `max_connections` with the formula in the operations doc. |
| Object storage for uploads, or one server with a backed-up disk | ⬜ | `LocalBlobStore` only. Two backend servers need an object-store adapter. |
| Domains and TLS for the API and the admin dashboard; HSTS at the terminator | ⬜ | Replace the `api.example.com` placeholders in `mobile/*/env/prod.json` and `staging.json`. |
| `CORS_ALLOWED_ORIGINS` = the admin dashboard's exact origin | ⬜ | `StartupSafety` refuses `*`. |
| Staging environment, the same as production with simulated providers | ⬜ | Run the browser tests and a restore drill there first. |
| Monitoring and alerts: health, 5xx rate, DB pool, disk, backup and verification failures | ⬜ | No metrics endpoint is configured yet. |
| Logs kept centrally; no personal data in them | ⬜ | Request logs carry paths, ids and request ids. Review a day of staging logs before go-live. |

## 3. Secrets (never in the repository, never on a command line)
| Secret | Purpose | If it is lost | Status |
|---|---|---|---|
| `DATA_ENCRYPTION_KEY` (+ `DATA_ENCRYPTION_PREVIOUS_KEYS` during rotation) | Opens uploads, bank details, TOTP secrets and contacts | **That data is lost for good.** The backend refuses to start with a different key. | ⬜ Store it in a secret manager, plus an offline copy held by two owners. |
| `BACKUP_PASSPHRASE` | Opens backups | **All backups are lost.** Old backups keep the passphrase they were made with. | ⬜ Same as above. Keep it in a different place from the backups and from the key. |
| `JWT_SECRET` | Signs sessions | Everyone is signed out; no data is lost | ⬜ Secret manager |
| `OTP_PEPPER` | Hashes one-time codes | Codes in flight fail; no data is lost | ⬜ Secret manager |
| `DB_PASSWORD`, `ADMIN_PASSWORD` (first owner only) | Database and first sign-in | Reset at the provider | ⬜ Secret manager. Change the owner password after the first sign-in. |
| `PAYMENTS_WEBHOOK_SECRET`, `SMS_HTTP_TOKEN` | Step 9 | Re-issue at the provider | ⬜ On hold with Step 9 |

All secrets must be at least 32 bytes, all different, and none may be an example value. `StartupSafety`
enforces this in `prod`.

## 4. Data protection and recovery
| Item | Status | Evidence / next step |
|---|---|---|
| Encrypted backups with checksums, read back when written | 🟡 | Local drill passed. A changed bit, a forged checksum and a wrong passphrase are all refused. |
| Restore into a new database, checked before anything is created | 🟡 | 7.5 s for a 177 MB database, identical row by row, money invariants identical |
| Backend refuses to start with the wrong encryption key | ✅ | Unit and integration tests, and confirmed on a restored copy |
| Daily backups on a schedule, plus point-in-time recovery (WAL archiving or managed PITR) | ⬜ | A daily dump alone can lose up to 24 hours. |
| Off-site copy; `db-backup-verify.ps1` run on it on a schedule | ⬜ | |
| Retention period agreed, and old backups deleted on schedule | ⬜ | A business and legal decision |
| Restore drill on the real infrastructure, timed, with the real data size | ⬜ | Gives the real recovery time and recovery point |
| Encryption key rotation rehearsed on staging | ⬜ | Procedure in the operations doc |

## 5. Application release
| Item | Status | Notes |
|---|---|---|
| Android release signing with an upload key; Play Console account | ⬜ | Both apps are signed with the debug key today. |
| Privacy policy, terms, rate card and catalogue signed off | ⬜ | Owners |
| Admin dashboard image (nginx) with its security headers checked on the real domain | 🟡 | Checked in CI against the container |
| First owner account; authenticator enrolled; other roles invited | ⬜ | |
| Release and rollback runbook rehearsed on staging | ⬜ | Migrations are forward only; rollback means redeploy plus restore. |

## 6. Third-party providers (Step 9, on hold)
SMS OTP (DLT templates), payment gateway (charges, refunds, webhooks), payouts, push (FCM), masked calls,
WhatsApp and maps. Each one needs an account, credentials, a staging test and owner approval, following
[third-party-integration-guide.md](third-party-integration-guide.md). Until then, sign-in and UPI cannot
work in production.

## 7. Before go-live
| Item | Status |
|---|---|
| Independent penetration test, with its findings fixed | ⬜ |
| Load test on the real infrastructure | ⬜ |
| Go-live and rollback decision recorded by the owners | ⬜ |

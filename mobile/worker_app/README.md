# HerExpert (HerCare worker app)

The app HerCare experts use to go online, take jobs and see their pay.
Look for `TODO(...)` markers where maps, calling and sharing still plug in.

## Run

```bash
flutter pub get
flutter analyze
flutter test
```

## Backend

`main()` connects the app to the HerCare API (`backend/` on the `backend-dev`
branch; see its `docs/`). Widget tests leave `backendProvider` null and run on
bundled demo data.

```bash
flutter run --dart-define-from-file=env/dev.json
```

`env/dev.json` points at `http://10.0.2.2:8080/api/v1`, which is the host
machine seen from an Android emulator. On a real phone set `API_BASE_URL` to your
computer's address on the same network. Plain `http` is allowed in Android debug
builds only; iOS needs an `https` server. A development backend prints each OTP
in its console.

Going online needs verified documents: an administrator (a number in the
backend's `ADMIN_PHONES`) approves them.
Tests against a running development backend (skipped otherwise):

```powershell
$env:LIVE_API="http://localhost:8080/api/v1"; $env:OTP_LOG="C:\path\to\server.log"; $env:ADMIN_PHONE="<one of ADMIN_PHONES>"
flutter test test/live_backend_test.dart test/live_screens_test.dart
```

## Demo (widget tests, no backend)

| What | Value |
|---|---|
| Phone | `9876543210` (existing expert) |
| OTP | `1234` |
| Job start code | `1234` |

Any other 10 digit number goes through sign up (language, details, documents).
Going online brings a sample request after a few seconds.

## Layout

```
lib/
  app/            theme (all colours) and router
  core/utils/     formatting, "today"
  shared/widgets/ common UI, animations, painted artwork
  features/<name>/{data,domain,presentation}
```

Features: auth, onboarding, home, jobs, earnings, shifts, rewards, shop, benefits,
refer, updates, profile, support.

## Not built yet

Maps and navigation, phone and chat with the customer, SOS dialling and live
location, translations (the language choice is only remembered), lesson videos,
and a production Android signing config.

## iPhone signing

Bundle id `com.hercare.workerApp`. Do not commit your team id to
`project.pbxproj`.

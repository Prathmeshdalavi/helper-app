# HerCare (customer app)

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

Tests against a running development backend (skipped otherwise):

```powershell
$env:LIVE_API="http://localhost:8080/api/v1"; $env:OTP_LOG="C:\path\to\server.log"
flutter test test/live_backend_test.dart test/live_screens_test.dart
```

## Not built yet

Card, netbanking and pay-later payments, a real payment gateway (non-production
builds complete the sandbox one automatically), rescheduling, maps, discount
offers at checkout and written reviews.

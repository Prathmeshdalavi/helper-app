# HerCare Admin Dashboard

React + TypeScript, Vite, Ant Design, TanStack Query, Zustand, Axios, React Router, ECharts.

## Run it

Needs Node 22.12 or newer and the backend running locally (port 8080 by default).

```
npm ci
npm run dev
```

Open http://localhost:5173. Sign in with an administrator account; the first sign in sets up the
authenticator app. See `backend/docs/admin-integration-guide.md` for creating the first one.

## Settings

| Variable | Meaning |
| --- | --- |
| `VITE_API_BASE_URL` | Where the browser calls the API. Keep it `/api/v1`. |
| `API_PROXY_TARGET` | Development and preview only: the backend the Vite server forwards `/api` to. |
| `API_UPSTREAM` | Docker image only: the backend nginx forwards `/api/` to. |

The dashboard and the API must share one origin. The refresh cookie is `HttpOnly; SameSite=Strict` and
the backend does not allow credentials across origins, so a different API host would sign people out on
every reload. The Vite server and nginx forward `/api` for this reason.

In production serve it over HTTPS only, so the refresh cookie is sent.

## Checks

```
npm run typecheck
npm run lint
npm test
npm run build
npm audit
```

Browser tests need a backend on a throwaway database: see `e2e/README.md`.

## Layout

- `src/api` – one Axios client: token, refresh, error messages, downloads.
- `src/features/<area>` – one folder per part of the dashboard.
- `src/components` – the server-paged table, form dialog, confirmation and loading states.

Permissions in the dashboard only hide what would be refused. The backend checks every request.
Prices and money are never calculated here; the page shows what the server sends.

Known gaps in the backend are listed in `docs/backend-gaps.md`.

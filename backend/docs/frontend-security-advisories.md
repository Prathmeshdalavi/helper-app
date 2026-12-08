# Frontend dependency advisories (for the frontend developer)

Scanned on 2026-12-08 against the public OSV database. No frontend file was changed.

| Project | Packages checked | With advisories |
|---|---|---|
| `mobile/customer_app` | 75 | 0 |
| `mobile/worker_app` | 90 | 0 |
| `admin-web` | 147 | 3 |

## admin-web

| Package | Installed | Worst | Advisories | Fixed in | Affects |
|---|---|---|---|---|---|
| `react-router` (through `react-router-dom`) | 6.30.6 | High | GHSA-x8j4-g9rr-8j87 (slow path matching), GHSA-7m2v-44vx-v55w and GHSA-wrjc-x8rr-h8h6 (open redirect), GHSA-337j-9hxr-rhxg (server rendering only) | 7.18.3 | The built dashboard |
| `vite` | 5.4.21 | High | GHSA-587h-7wmj-h5pm, GHSA-4w7w-66w2-5vf9, GHSA-9jrq-w75r-8gcw, GHSA-fx2h-pf6j-xcff, GHSA-r825-w8mm-5pxw, GHSA-rq7h-c2jc-7f22, GHSA-v6wh-96g9-6wx3, GHSA-698v-4r3x-3vcv | 6.4.4 | The development server |
| `esbuild` (through `vite`) | 0.21.5 | Moderate | GHSA-67mh-4wv8-2f99 (any website can read the development server) | 0.25.0 | The development server |

The dashboard has one route and no redirects today, so fix this before building real screens on it.

## What to do

In `admin-web`:

```powershell
npm install react-router-dom@^7.18.3
```

```powershell
npm install --save-dev vite@^6.4.4
```

```powershell
npm run build
```

Then, from the repository root, check again (the first command lists the backend's packages, which the
scan also reads):

```powershell
.\backend\mvnw.cmd -f .\backend\pom.xml dependency:list "-DoutputFile=target/deps.txt"
```

```powershell
node scripts/dependency-scan.mjs
```

These upgrades have **not** been tried here. React Router 7 is a major version: read its upgrade notes and
check `src/app/router.tsx` and `src/app/App.tsx`. Until Vite is upgraded, do not expose the development
server to a network and do not browse untrusted sites while it runs.

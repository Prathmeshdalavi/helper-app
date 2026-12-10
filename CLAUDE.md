# Instructions for Claude

## Use the D: drive

Use the D: drive for all project work: development, builds, dependencies, caches, temporary files,
databases, Docker data, SDKs, APKs, logs and test artifacts. The C: drive is nearly full.

- Avoid the C: drive wherever technically possible.
- If using the C: drive cannot be avoided, tell the user first and wait for their answer before going ahead.
- Do not delete or move any existing file, on any drive, without the user's approval.

Already known to land on C: unless redirected (ask before relying on them):

- Docker Desktop keeps its data in `C:\Users\prathamesh\AppData\Local\Docker\wsl\disk\docker_data.vhdx`,
  so every `docker build` or `docker run` grows C:.
- Gradle (`~/.gradle`), the pub cache, the Flutter SDK (`C:\src\flutter`), the Android SDK and npm's cache are on C:.
- Claude's own scratchpad and task output live under `C:\Users\prathamesh\AppData\Local\Temp\claude`.
  Put scripts, logs, databases and build copies under `D:\Helper_App\.devtmp`, `D:\Helper_App_data` or
  `D:\Helper_App_evidence` instead.

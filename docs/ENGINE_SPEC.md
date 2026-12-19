# AVIK Engine — Permanent Rules

- **Package root:** `com.avik.engine.*`
- **Coordinates (2D → 2.5D ready):** World units, `+X` right, `+Y` down, `+Z` height/elevation.
- **Pure Core:** `:avik-core` must have zero Android, Compose, AdMob, or Firebase dependencies.
- **One-way Dependency Flow:** `core` -> optional pure-Kotlin modules (`fx`, `data`, `physics2d`) -> Android adapters (`render`, `audio`, `input`, `android-host`).
- **Safety Guarantees:** Clamped fixed timestep, deferred entity mutations (command queue), read-only render snapshot, collision lifecycle (`onEnter`/`onStay`/`onExit`).
- **Modularity:** Keep files focused (generally ~300–400 lines max). Every core feature must ship with headless JUnit tests.
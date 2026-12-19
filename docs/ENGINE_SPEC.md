# AVIK Engine — Specification (`v0.9.0-rc1`)

## Permanent Rules
- **Package root:** `com.avik.engine.*`
- **Coordinates (2D → 2.5D ready):** World units, `+X` right, `+Y` down, `+Z` height/elevation (`drawY = position.y - position.z`).
- **Pure Core:** `:avik-core` must have zero Android, Compose, AdMob, or Firebase dependencies.
- **One-way Dependency Flow:** `core` -> optional pure-Kotlin modules (`physics2d`, `input`, `fx`, `data`) -> Android adapters (`audio`, `render-compose`, `render-gles`).
- **Safety Guarantees:** Clamped fixed timestep, deferred entity mutations (`CommandBuffer`), read-only `RenderSnapshot`, collision lifecycle (`ENTER`/`STAY`/`EXIT`).
- **Modularity:** Keep files focused (generally ~300–400 lines max). Every core/JVM feature must ship with headless JUnit tests.

## Module Summary (8 Modules)
- **Pure JVM:**
  - `:avik-core`: `EngineLoop`, `GameClock`, generational `World` + `CommandBuffer`, `EventBus`, `TimerScheduler`, `TweenRunner`, `StateMachine`, `ObjectPool`, `TextureRegion`, `SpriteAtlas`, `SpriteAnimation`, `SpriteAnimator`, and `RenderSnapshot` / port interfaces.
  - `:avik-physics2d`: `PhysicsSystem2D`, `SpatialHashGrid`, `CollisionMath` (`BoxShape` / `CircleShape`), `Collider2D` bitmasks, `Rigidbody2D`, `CollisionEvent`.
  - `:avik-input`: Thread-safe `InputController` implementing `InputPort` with radial deadzone rescaling and action edge tracking.
  - `:avik-fx`: `Camera2D` (follow + trauma shake), `HitStop`, pooled `ParticleSystem2D`, pooled `FloatingTextSystem`.
  - `:avik-data`: Zero-dependency RFC-8259 `MiniJson` (`JsonParser`/`JsonWriter`), `LevelModels`, `SpriteAtlasJson`, `FileSaveStore`, `VersionedSaveManager`.
- **Android Adapters (`minSdk 26`, `compileSdk 37`):**
  - `:avik-audio`: `ProceduralSynth` (`SynthGenerator`, `DefaultSfxPresets`) + `AndroidAudioEngine` (`SoundPool` WAV cache, `AudioTrack` fallback, `MediaPlayer` BGM, `AudioFocusRequest`).
  - `:avik-render-compose`: `AvikGameCanvas` + `ComposeSnapshotRenderer` (`DrawScope.drawRenderSnapshot`).
  - `:avik-render-gles`: `AvikGlesCanvas` + `AvikGlesRenderer` (GLES 3.0 `GlesQuadBatch`, `GlesShapeAtlas`, `GlesTextCache`, `GlesSpriteCache`).

## Key Additions (v0.8 – v0.9.0-rc1)
- **UV Sub-Rects & Sprite Animation:** `RenderCommand.Sprite` carries backwards-compatible `u0/v0/u1/v1`; `TextureRegion` (with `halfPixelInset`), `SpriteAtlas` (`sliceGrid`, `sliceNames`), `SpriteAnimation` (`SpriteAnimation.single(...)` for static frames), `SpriteAnimator`, `RenderSnapshotBuilder.addSprite`, and `SpriteAtlasJson`.
- **Render Batching & Snapshot Fast Paths:** `RenderSnapshotBuilder.build(..., sort = ...)` with primitive `Comparator`; `VboRingCursor` in `GlesQuadBatch` to avoid full-buffer orphaning on small flushes; Compose `drawSpriteCommand` sub-rect & UV-flip parity.
- **GLES Thread-Safety & Main-Thread Stats:** `AvikGlesRenderer.invalidateSprite(...)`, `@Volatile` renderer configs, and `AvikGlesCanvas` main-thread `Handler(Looper.getMainLooper())` dispatch for `onStatsUpdate`.
- **Audio Robustness:** `AndroidAudioEngine` defaults to `44.1 kHz` `SoundPool` playback via CRC32 content-hashed WAV cache files (auto-cleaning stale hashes), `AudioTrack` loading fallback, and `debugLogging: Boolean = false` constructor flag (keeping `Log.w` active for real failures).
- **FSM & Input Ergonomics:** `StateMachine.reset(initialState = null, notifyEnter = false)` and `InputController.clear(emitReleases = false)`.

## Design Decisions & Known Scope (Pre-1.0)
- **Trigger-only Multi-Hit Collisions:** `PhysicsSystem2D` emits `CollisionPhase.ENTER` for every intersecting pair before `CommandBuffer.destroy()` flushes; games guard double-scoring/damage via a per-step `destroyedThisStep` set or `hp <= 0` check.
- **Explicit Timers & Tweens:** `TimerScheduler` and `TweenRunner` remain explicit (not `GameSystem`s) so games control pause/`HitStop` scoping independently.
- **Hardware-Agnostic Input:** `InputController` normalizes axes/actions (`InputPort`); screen-to-world relative drag calibration lives in the game/UI layer.
- **Text Cache Usage:** `GlesTextCache` is designed for static/repeated world popups (`"+10"`, `"BOSS!"`); rapidly changing per-frame HUD numbers belong in Compose HUD to avoid texture churn.
- **Deferred Post-1.0 Scope:** Tangential friction, CCD, and rotated colliders in `:avik-physics2d`; bitmap font glyph atlas; `GameClock` accumulator headroom for high `timeScale` (`> 1.67x` at 50ms frame delta).

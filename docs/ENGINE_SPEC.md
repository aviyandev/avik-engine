# AVIK Engine — Specification (`v1.0.0` — API Freeze)

## Permanent Rules
- **Package root:** `com.avik.engine.*` (`groupId = "io.github.aviyandev"`, `version = "1.0.0"`)
- **Coordinates (2D → 2.5D ready):** World units, `+X` right, `+Y` down, `+Z` height/elevation (`drawY = position.y - position.z`).
- **Pure Core:** `:avik-core` must have zero Android, Compose, AdMob, or Firebase dependencies.
- **One-way Dependency Flow:** `core` -> optional pure-Kotlin modules (`physics2d`, `input`, `fx`, `data`) -> Android adapters (`audio`, `render-compose`, `render-gles`).
- **Safety Guarantees:** Clamped fixed timestep (`GameClock` with `MAX_SCALED_STEPS = 32` when `timeScale > 1.0`), deferred entity mutations (`CommandBuffer`), read-only `RenderSnapshot`, collision lifecycle (`ENTER`/`STAY`/`EXIT`).
- **Modularity:** Keep files focused (generally ~300–400 lines max). Every core/JVM feature must ship with headless JUnit tests.

## Module Summary (8 Modules)
- **Pure JVM:**
  - `:avik-core`: `EngineLoop`, `GameClock` (`MAX_SCALED_STEPS = 32` at high `timeScale`), generational `World` + `CommandBuffer`, `EventBus`, `TimerScheduler`, `TweenRunner`, `StateMachine`, `ObjectPool`, `Vec2`/`Vec3` (`cleanZero`), `Rect`/`Circle` (`isFinite()` checks), `TextureRegion`, `SpriteAtlas`, `SpriteAnimation`, `SpriteAnimator`, and `RenderSnapshot` / port interfaces.
  - `:avik-physics2d`: `PhysicsSystem2D` (exponential `exp(-linearDamping * dt)`), `SpatialHashGrid`, `CollisionMath` (`BoxShape` / `CircleShape`), `Collider2D` bitmasks, `Rigidbody2D` (finite `applyImpulse` guard), `CollisionEvent`.
  - `:avik-input`: Thread-safe `InputController` implementing `InputPort` with radial deadzone rescaling and action edge tracking.
  - `:avik-fx`: `Camera2D` (follow + trauma shake + `zoom` bounds re-clamping), `HitStop`, pooled `ParticleSystem2D`, pooled `FloatingTextSystem`.
  - `:avik-data`: Zero-dependency RFC-8259 `MiniJson` (`JsonParser`/`JsonWriter`), `LevelModels`, `SpriteAtlasJson`, `FileSaveStore` (`try/finally` `.json.tmp` cleanup), `VersionedSaveManager`.
- **Android Adapters (`minSdk 26`, `compileSdk 37`):**
  - `:avik-audio`: `ProceduralSynth` (`SynthGenerator`, `DefaultSfxPresets`, `encodeWav16Mono`) + `AndroidAudioEngine` (`AvikAudioWorker` daemon `HandlerThread` at `Process.THREAD_PRIORITY_AUDIO`, `AudioQueuePolicy.kt` with `SfxCooldownTracker` 45ms cooldown & 120ms stale drop, `BoundedSfxQueue` 24-entry drop-oldest, `SoundPool` `44.1 kHz` CRC32 WAV cache with `debugLogging` flag, `AudioTrack` fallback only on explicit load failure, `MediaPlayer` BGM, `AudioFocusRequest`).
  - `:avik-render-compose`: `AvikGameCanvas` + `ComposeSnapshotRenderer` (`DrawScope.drawRenderSnapshot`).
  - `:avik-render-gles`: `AvikGlesCanvas` + `AvikGlesRenderer` (GLES 3.0 `GlesQuadBatch`, `GlesShapeAtlas`, `GlesTextCache`, `GlesSpriteCache`).

## Key Additions (v0.8 – v1.0.0)
- **UV Sub-Rects & Sprite Animation:** `RenderCommand.Sprite` carries backwards-compatible `u0/v0/u1/v1`; `TextureRegion` (with `halfPixelInset`), `SpriteAtlas` (`sliceGrid`, `sliceNames`), `SpriteAnimation` (`SpriteAnimation.single(...)` for static frames), `SpriteAnimator`, `RenderSnapshotBuilder.addSprite`, and `SpriteAtlasJson`.
- **Render Batching & Snapshot Fast Paths:** `RenderSnapshotBuilder.build(..., sort = ...)` with primitive `Comparator`; `VboRingCursor` in `GlesQuadBatch` to avoid full-buffer orphaning on small flushes; Compose `drawSpriteCommand` sub-rect & UV-flip parity.
- **GLES Thread-Safety & Main-Thread Stats:** `AvikGlesRenderer.invalidateSprite(...)`, `@Volatile` renderer configs, and `AvikGlesCanvas` main-thread `Handler(Looper.getMainLooper())` dispatch for `onStatsUpdate`.
- **Non-Blocking Audio & Hardening:** `AndroidAudioEngine` runs all `SoundPool`/`AudioTrack`/`MediaPlayer`/`AudioManager` IPC on `AvikAudioWorker`, `Vec2`/`Vec3` normalize `-0.0f`, `Rect`/`Circle` enforce finiteness, `PhysicsSystem2D` uses frame-rate-independent exponential damping, `Camera2D.zoom` re-clamps bounds, and `FileSaveStore.save(...)` cleans `.json.tmp` in `finally`.
- **FSM & Input Ergonomics:** `StateMachine.reset(initialState = null, notifyEnter = false)` and `InputController.clear(emitReleases = false)`.

## Integration & Publishing (`v1.0.0`)
- **API Stability Guarantee (SemVer):** Public APIs across all 8 modules are frozen for `1.x`. Breaking changes will only occur in `2.x`.
- **Publish Locally:**
  ```powershell
  .\gradlew.bat publishToMavenLocal --console=plain
  ```
- **Consume from Maven Central** (no extra repository URL or token required once published):
  ```kotlin
  dependencies {
      implementation("io.github.aviyandev:avik-core:1.0.0")
      implementation("io.github.aviyandev:avik-physics2d:1.0.0")
      implementation("io.github.aviyandev:avik-input:1.0.0")
      implementation("io.github.aviyandev:avik-fx:1.0.0")
      implementation("io.github.aviyandev:avik-data:1.0.0")
      implementation("io.github.aviyandev:avik-audio:1.0.0")
      implementation("io.github.aviyandev:avik-render-compose:1.0.0")
      implementation("io.github.aviyandev:avik-render-gles:1.0.0")
  }
  ```
- **ProGuard / R8 Consumer Rules:** All 3 Android library AARs bundle `consumer-rules.pro` with zero blanket `-keep` rules (no reflection/JNI is used), allowing host apps to shrink unused engine classes freely.

## Design Decisions & Deferred Post-1.0 Scope
- **Trigger-only Multi-Hit Collisions:** `PhysicsSystem2D` emits `CollisionPhase.ENTER` for every intersecting pair before `CommandBuffer.destroy()` flushes; games guard double-scoring/damage via a per-step `destroyedThisStep` set or `hp <= 0` check.
- **Explicit Timers & Tweens:** `TimerScheduler` and `TweenRunner` remain explicit (not `GameSystem`s) so games control pause/`HitStop` scoping independently.
- **Hardware-Agnostic Input:** `InputController` normalizes axes/actions (`InputPort`); screen-to-world relative drag calibration lives in the game/UI layer.
- **Text Cache Usage:** `GlesTextCache` is designed for static/repeated world popups (`"+10"`, `"BOSS!"`); rapidly changing per-frame HUD numbers belong in Compose HUD to avoid texture churn.
- **Deferred Post-1.0 Features:** Tangential friction, CCD, and rotated colliders in `:avik-physics2d`; bitmap font glyph atlas; optional Robolectric adapter tests.

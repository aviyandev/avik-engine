# AVIK Engine

![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)
![Maven Central](https://img.shields.io/maven-central/v/io.github.aviyandev/avik-core)

A lightweight, modular 2D/2.5D Kotlin game engine for Android with a pure-JVM simulation core and interchangeable Jetpack Compose / OpenGL ES 3.0 rendering adapters.

## Installation (Maven Central)

No extra Maven repository or authentication token is required — `mavenCentral()` is included by default in standard Android Studio projects.

```kotlin
dependencies {
    // Pure-JVM simulation & utility modules
    implementation("io.github.aviyandev:avik-core:1.0.0")
    implementation("io.github.aviyandev:avik-physics2d:1.0.0")
    implementation("io.github.aviyandev:avik-input:1.0.0")
    implementation("io.github.aviyandev:avik-fx:1.0.0")
    implementation("io.github.aviyandev:avik-data:1.0.0")

    // Android audio adapter
    implementation("io.github.aviyandev:avik-audio:1.0.0")

    // Pick the renderer adapter you need (either or both)
    implementation("io.github.aviyandev:avik-render-gles:1.0.0")
    implementation("io.github.aviyandev:avik-render-compose:1.0.0")
}
```

## Modules

| Module | Type | Role |
| :--- | :--- | :--- |
| `avik-core` | Pure JVM | Core math, timing, state, and simulation primitives |
| `avik-physics2d` | Pure JVM | 2D trigger/solid physics with spatial hash broad-phase and collision lifecycle events |
| `avik-input` | Pure JVM | Platform-agnostic input abstractions |
| `avik-fx` | Pure JVM | Camera and visual effects helpers |
| `avik-data` | Pure JVM | Serialization and save-store utilities |
| `avik-audio` | Android (`.aar`) | Off-main-thread `SoundPool` audio worker with cooldown/queue policies and `AudioTrack` fallback |
| `avik-render-gles` | Android (`.aar`) | OpenGL ES 3.0 rendering adapter |
| `avik-render-compose` | Android (`.aar`) | Jetpack Compose Canvas rendering adapter |

## ProGuard / R8

The Android library modules (`avik-audio`, `avik-render-gles`, `avik-render-compose`) bundle minimal `consumer-rules.pro` rules (preserving `@androidx.annotation.Keep` members only) with no blanket `-keep` rules.

## Documentation

- Architecture, module contracts, and v1.0.0 API baseline: [`docs/ENGINE_SPEC.md`](docs/ENGINE_SPEC.md)
- Source code and KDoc comments are bundled in each module's `-sources.jar`.

## Releasing (Maintainers)

1. Update `avikVersion` in `gradle.properties` and confirm `avikGroupId=io.github.aviyandev`.
2. Ensure GitHub Actions repository secrets are set: `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`, `SIGNING_KEY`, `SIGNING_PASSWORD`.
3. Push a matching `v<version>` tag (e.g., `v1.0.1`) to trigger `.github/workflows/publish-maven-central.yml`.

## License

Licensed under the [Apache License, Version 2.0](LICENSE).

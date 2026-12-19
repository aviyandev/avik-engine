# AVIK Engine (`v1.0.0`)

A lightweight, modular 2D/2.5D Kotlin game engine for Android with a pure-JVM simulation core and interchangeable Jetpack Compose / OpenGL ES 3.0 rendering adapters.

## Gradle Dependencies (Maven Central)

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

## Documentation
- Architecture, module contracts, and v1.0.0 API baseline: [docs/ENGINE_SPEC.md](docs/ENGINE_SPEC.md)
- Source code and KDoc comments are bundled in each module's `-sources.jar`.

## Publishing Setup Checklist
1. Verify `avikGroupId` (`io.github.aviyandev`) and `avikVersion` (`1.0.0`) in [gradle.properties](gradle.properties).
2. Configure GitHub Actions repository secrets:
   - `MAVEN_CENTRAL_USERNAME` (Sonatype Central Portal user token username)
   - `MAVEN_CENTRAL_PASSWORD` (Sonatype Central Portal user token password)
   - `SIGNING_KEY` (ASCII-armored GPG private key)
   - `SIGNING_PASSWORD` (GPG key passphrase)
3. Push a `v1.0.0` tag to trigger `.github/workflows/publish-maven-central.yml`.

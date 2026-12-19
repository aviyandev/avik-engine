import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.tasks.bundling.Jar
import org.gradle.plugins.signing.SigningExtension

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

val avikGroupId = (findProperty("avikGroupId") as String?) ?: "io.github.aviyandev"
val avikVersion = (findProperty("avikVersion") as String?) ?: "1.0.0"
val avikRepoUrl = (findProperty("avikRepoUrl") as String?) ?: "https://github.com/aviyandev/avik-engine"
val avikDeveloperId = (findProperty("avikDeveloperId") as String?) ?: "aviyandev"
val avikDeveloperName = (findProperty("avikDeveloperName") as String?) ?: "Vineet Kumar"

val moduleDescriptions = mapOf(
    "avik-core" to "Pure-Kotlin ECS, fixed-timestep loop, events, timers, tweens, FSM, pooling, and sprite atlas/animation.",
    "avik-physics2d" to "Pure-Kotlin 2D trigger/solid physics with spatial hash broad-phase and collision lifecycle events.",
    "avik-input" to "Thread-safe pure-Kotlin InputPort controller with radial deadzone rescaling and action edge tracking.",
    "avik-fx" to "Pure-Kotlin 2D/2.5D camera, trauma shake, hit-stop, pooled particles, and floating text popups.",
    "avik-data" to "Zero-dependency RFC-8259 JSON parser/writer, level/atlas schemas, and atomic versioned save store.",
    "avik-audio" to "Android AudioPort with procedural PCM synth, SoundPool WAV cache, MediaPlayer BGM, and AudioFocus.",
    "avik-render-compose" to "Jetpack Compose Canvas renderer adapter for immutable AVIK Engine RenderSnapshots.",
    "avik-render-gles" to "OpenGL ES 3.0 batched quad renderer and Compose GLSurfaceView host for AVIK Engine."
)

subprojects {
    group = avikGroupId
    version = avikVersion

    plugins.withId("maven-publish") {
        apply(plugin = "signing")

        val javadocJar = tasks.register<Jar>("javadocJar") {
            archiveClassifier.set("javadoc")
        }

        val publishing = extensions.getByType<PublishingExtension>()
        publishing.repositories {
            maven {
                name = "CentralStaging"
                url = uri(rootProject.layout.buildDirectory.dir("central-staging"))
            }
        }

        publishing.publications.withType<MavenPublication>().configureEach {
            groupId = avikGroupId
            artifactId = project.name
            version = avikVersion
            artifact(javadocJar)

            pom {
                name.set(project.name)
                description.set(moduleDescriptions[project.name] ?: "AVIK Engine module ${project.name}")
                url.set(avikRepoUrl)
                licenses {
                    license {
                        name.set("The Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                developers {
                    developer {
                        id.set(avikDeveloperId)
                        name.set(avikDeveloperName)
                        url.set("https://github.com/$avikDeveloperId")
                    }
                }
                scm {
                    val scmBase = avikRepoUrl.removePrefix("https://")
                    connection.set("scm:git:git://$scmBase.git")
                    developerConnection.set("scm:git:ssh://git@$scmBase.git")
                    url.set(avikRepoUrl)
                }
            }
        }

        val signingKey = (findProperty("SIGNING_KEY") as String?)
            ?: System.getenv("SIGNING_KEY")
        val signingPassword = (findProperty("SIGNING_PASSWORD") as String?)
            ?: System.getenv("SIGNING_PASSWORD")

        if (!signingKey.isNullOrBlank() && !signingPassword.isNullOrBlank()) {
            val signing = extensions.getByType<SigningExtension>()
            signing.useInMemoryPgpKeys(signingKey, signingPassword)
            signing.sign(publishing.publications)
        }
    }
}

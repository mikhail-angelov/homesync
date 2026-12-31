import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application") version "9.1.0"
}

val archive = rootProject.file("vendor/libsyncthingnative.zip")
val engineUrl = "https://github.com/researchxxl/syncthing-android/releases/download/v2.2.0.2/libsyncthingnative.zip"
val engineSha256 = "ea30a7d6d0589b390384ffc60cace9398107ed09b2541e644db25d513e76cdd0"
val offline = gradle.startParameter.isOffline

val fetchEngine = tasks.register("fetchEngine") {
    inputs.property("url", engineUrl)
    inputs.property("sha256", engineSha256)
    outputs.file(archive)
    doLast {
        fun verify(file: File) {
            val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            check(hash.joinToString("") { "%02x".format(it) } == engineSha256) {
                "Unexpected Syncthing archive checksum. Remove $file and retry."
            }
        }
        if (archive.isFile) {
            verify(archive)
        } else {
            check(!offline) { "Download $engineUrl to $archive before building offline." }
            archive.parentFile.mkdirs()
            val temp = File.createTempFile("syncthing-", ".zip", archive.parentFile)
            try {
                URI(engineUrl).toURL().openStream().use { input ->
                    temp.outputStream().use { input.copyTo(it) }
                }
                verify(temp)
                check(temp.renameTo(archive)) { "Cannot install $archive" }
            } finally {
                temp.delete()
            }
        }
    }
}

val unpackEngine = tasks.register<Sync>("unpackEngine") {
    dependsOn(fetchEngine)
    from(zipTree(archive))
    include("arm64-v8a/libsyncthingnative.so")
    into(layout.buildDirectory.dir("engine"))
}

android {
    namespace = "com.bconf.homesync"
    compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig {
        applicationId = "com.bconf.homesync"
        minSdk = 29
        targetSdk = 37
        versionCode = 11
        versionName = "0.9"
    }
    sourceSets["main"].apply {
        jniLibs.directories.add("build/engine")
        assets.directories.add("../docs/privacy")
    }
    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/libsyncthingnative.so"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
tasks.named("preBuild").configure { dependsOn(unpackEngine) }
dependencies {
    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.core:core:1.17.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
}

import java.security.MessageDigest
import java.util.zip.ZipInputStream

plugins {
    id("com.android.library")
    kotlin("android")
}

// Experimental: off by default. Enable with -Pmusichub.nodeRuntime=true
// (downloads libnode, builds the JNI bridge, packages arm64-v8a only).
val nodeRuntime = providers.gradleProperty("musichub.nodeRuntime").orNull == "true"

val libnodeVersion = "v18.20.4"
val libnodeZipSha256 = "bd7321eaa1a7602fbe0bb87302df2d79d87835cf4363fbdd17c350dbb485c2af"
val libnodeDir = layout.projectDirectory.dir("libnode")

android {
    namespace = "com.musichub.nodebridge"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }
    ndkVersion = "27.1.12297006"
    defaultConfig {
        minSdk = 26
        buildConfigField("boolean", "NODE_RUNTIME_EXPERIMENTAL", nodeRuntime.toString())
        if (nodeRuntime) {
            ndk { abiFilters += "arm64-v8a" }
            externalNativeBuild {
                cmake {
                    abiFilters += "arm64-v8a"
                    arguments += "-DLIBNODE_DIR=${libnodeDir.asFile.absolutePath}"
                    arguments += "-DANDROID_STL=c++_shared" // libnode itself links libc++_shared
                }
            }
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    if (nodeRuntime) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
        sourceSets.getByName("main").jniLibs.srcDir(libnodeDir.dir("jniLibs"))
    }
}
kotlin { jvmToolchain(17) }

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}

if (nodeRuntime) {
    val fetchLibnode = tasks.register("fetchLibnode") {
        val out = libnodeDir.asFile
        outputs.dir(out)
        onlyIf { !out.resolve("jniLibs/arm64-v8a/libnode.so").exists() }
        doLast {
            val url = "https://github.com/nodejs-mobile/nodejs-mobile/releases/download/" +
                "$libnodeVersion/nodejs-mobile-$libnodeVersion-android.zip"
            val bytes = uri(url).toURL().openStream().use { it.readBytes() }
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            check(sha == libnodeZipSha256) { "libnode archive checksum mismatch: $sha" }
            out.deleteRecursively()
            // Only fixed, known entries are extracted; archive paths are never trusted.
            ZipInputStream(bytes.inputStream()).use { zip ->
                generateSequence { zip.nextEntry }.forEach { e ->
                    val target = when {
                        e.name == "bin/arm64-v8a/libnode.so" -> out.resolve("jniLibs/arm64-v8a/libnode.so")
                        e.name.startsWith("include/node/") && !e.isDirectory &&
                            e.name.removePrefix("include/node/").matches(Regex("[A-Za-z0-9_.\\-]+")) ->
                            out.resolve(e.name)
                        else -> null
                    }
                    if (target != null) {
                        target.parentFile.mkdirs()
                        target.outputStream().use { zip.copyTo(it) }
                    }
                }
            }
        }
    }
    tasks.named("preBuild") { dependsOn(fetchLibnode) }
}

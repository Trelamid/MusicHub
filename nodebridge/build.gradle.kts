import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

plugins {
    id("com.android.library")
    kotlin("android")
}

// Experimental: off by default. Enable with -Pmusichub.nodeRuntime=true
// (downloads libnode, builds the JNI bridge, packages arm64-v8a only).
val nodeRuntime = providers.gradleProperty("musichub.nodeRuntime").orNull == "true"

// The original nodejs-mobile project does not publish Node 22+ Android binaries.
// Pin the full (not lite) Android build and keep its cache separate from older releases.
val libnodeVersion = "24.22.1-0"
val libnodeZipSha256 = "d6fd9f610fe5d81fede8f0d400c5a62723247725a19831835f15abf4f0604250"
val libnodeDir = layout.projectDirectory.dir("libnode/$libnodeVersion-${libnodeZipSha256.take(12)}")

android {
    namespace = "com.musichub.nodebridge"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }
    ndkVersion = "27.3.13750724" // r27d, matches the prebuilt libnode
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
        // AGP packages the imported CMake target automatically; a second jniLibs source
        // would duplicate libnode.so at mergeNativeLibs.
    }
}
kotlin { jvmToolchain(17) }

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}

if (nodeRuntime) {
    val fetchLibnode = tasks.register("fetchLibnode") {
        val out = libnodeDir.asFile
        val requiredFiles = listOf(
            "jniLibs/arm64-v8a/libnode.so",
            "include/node/node_api.h",
            "include/node/node_api_types.h",
            "include/node/js_native_api.h",
            "include/node/js_native_api_types.h",
            "include/node/node_version.h",
        )
        val marker = out.resolve(".archive-sha256")
        inputs.property("version", libnodeVersion)
        inputs.property("sha256", libnodeZipSha256)
        outputs.dir(out)
        outputs.upToDateWhen {
            marker.isFile && marker.readText().trim() == libnodeZipSha256 &&
                requiredFiles.all { out.resolve(it).let { file -> file.isFile && file.length() > 0 } }
        }
        doLast {
            val url = "https://github.com/fogtape/nodejs-mobile/releases/download/" +
                "v$libnodeVersion/nodejs-mobile-android-$libnodeVersion.zip"
            val archive = temporaryDir.resolve("libnode.zip")
            val stage = temporaryDir.resolve("extracted")
            try {
                // Stream the archive to disk instead of retaining all Android ABIs in memory.
                val digest = MessageDigest.getInstance("SHA-256")
                val connection = uri(url).toURL().openConnection().apply {
                    connectTimeout = 30_000
                    readTimeout = 60_000
                }
                DigestInputStream(connection.getInputStream(), digest).use { input ->
                    archive.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                }
                val sha = digest.digest().joinToString("") { "%02x".format(it) }
                check(sha == libnodeZipSha256) { "libnode archive checksum mismatch: $sha" }
                check(stage.deleteRecursively()) { "Cannot clear temporary libnode directory" }
                // Extract only ARM64 and safe, flat Node headers used by the JNI bridge.
                ZipInputStream(archive.inputStream().buffered()).use { zip ->
                    generateSequence { zip.nextEntry }.forEach { e ->
                        val target = when {
                            e.name == "bin/arm64-v8a/libnode.so" -> stage.resolve("jniLibs/arm64-v8a/libnode.so")
                            e.name.startsWith("include/node/") && !e.isDirectory &&
                                e.name.removePrefix("include/node/").matches(Regex("[A-Za-z0-9_][A-Za-z0-9_.-]*\\.h")) ->
                                stage.resolve(e.name)
                            else -> null
                        }
                        if (target != null) {
                            check(!target.exists()) { "Duplicate libnode archive entry: ${e.name}" }
                            target.parentFile.mkdirs()
                            target.outputStream().use { zip.copyTo(it) }
                        }
                    }
                }
                check(requiredFiles.all { stage.resolve(it).let { file -> file.isFile && file.length() > 0 } }) {
                    "libnode archive is missing the ARM64 library or required Node headers"
                }
                val elf = stage.resolve("jniLibs/arm64-v8a/libnode.so").inputStream().use { it.readNBytes(20) }
                check(elf.size == 20 && elf.take(6) == listOf<Byte>(0x7f, 0x45, 0x4c, 0x46, 2, 1) &&
                    (elf[18].toInt() and 0xff) == 183 && elf[19] == 0.toByte()) {
                    "libnode is not an ELF64 little-endian AArch64 library"
                }
                // Publish only verified files, marking the cache complete after the copy succeeds.
                check(out.deleteRecursively()) { "Cannot clear libnode cache: $out" }
                check(stage.copyRecursively(out)) { "Cannot populate libnode cache: $out" }
                marker.writeText("$libnodeZipSha256\n")
            } finally {
                archive.delete()
                stage.deleteRecursively()
            }
        }
    }
    tasks.named("preBuild") { dependsOn(fetchLibnode) }
    // CMake configuration/linking can run independently of preBuild in AGP's task graph.
    tasks.configureEach {
        if (name.startsWith("configureCMake") || name.startsWith("buildCMake") ||
            (name.startsWith("externalNativeBuild") && !name.startsWith("externalNativeBuildClean"))) {
            dependsOn(fetchLibnode)
        }
    }
}

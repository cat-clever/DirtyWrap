import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val dwrootBinaryFile = file("src/main/jniLibs/arm64-v8a/libdwroot.so")
val dwrootExpectedSha256: String = if (dwrootBinaryFile.isFile) {
    val md = MessageDigest.getInstance("SHA-256")
    dwrootBinaryFile.inputStream().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
    }
    md.digest().joinToString("") { "%02x".format(it) }
} else {
    ""
}

// libdwroot.so keeps the SukiSU-Nova ksud executable embedded in .rodata.  Other
// root front-ends expect a manager-provided libksud.so; ship the same bytes under
// a less heavily fingerprinted name instead of duplicating them in the source tree.
@CacheableTask
abstract class ExtractDwksudTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val inputBinary: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun extract() {
        val bytes = inputBinary.get().asFile.readBytes()

        fun u8(buf: ByteArray, off: Int): Int {
            require(off in buf.indices) { "ELF read out of bounds at $off" }
            return buf[off].toInt() and 0xff
        }
        fun u16(buf: ByteArray, off: Int): Int = u8(buf, off) or (u8(buf, off + 1) shl 8)
        fun u32(buf: ByteArray, off: Int): Long =
            u16(buf, off).toLong() or (u16(buf, off + 2).toLong() shl 16)
        fun u64(buf: ByteArray, off: Int): Long =
            u32(buf, off) or (u32(buf, off + 4) shl 32)
        fun checkedEnd(offset: Long, size: Long, limit: Int, label: String): Long {
            require(offset >= 0 && size >= 0 && offset <= limit && size <= limit - offset) {
                "$label out of range (offset=0x${offset.toString(16)}, size=0x${size.toString(16)}, limit=$limit)"
            }
            return offset + size
        }

        require(
            bytes.size >= 64 &&
                u8(bytes, 0) == 0x7f && u8(bytes, 1) == 'E'.code &&
                u8(bytes, 2) == 'L'.code && u8(bytes, 3) == 'F'.code
        ) {
            "libdwroot.so is not an ELF file"
        }
        require(u8(bytes, 4) == 2 && u8(bytes, 5) == 1 && u16(bytes, 18) == 183) {
            "libdwroot.so is not a little-endian ELF64 aarch64 image"
        }

        val phoff = u64(bytes, 0x20)
        val shoff = u64(bytes, 0x28)
        val phentsize = u16(bytes, 0x36)
        val phnum = u16(bytes, 0x38)
        val shentsize = u16(bytes, 0x3a)
        val shnum = u16(bytes, 0x3c)
        require(phnum > 0 && phentsize >= 56) { "libdwroot.so: invalid program header table" }
        checkedEnd(phoff, phnum.toLong() * phentsize, bytes.size, "libdwroot.so: program header table")
        require(shnum > 0 && shentsize >= 64) { "libdwroot.so: invalid section header table" }
        checkedEnd(shoff, shnum.toLong() * shentsize, bytes.size, "libdwroot.so: section header table")

        var symtabOffset = -1L
        var symtabSize = 0L
        var symtabEntSize = 0
        var strtabOffset = -1L
        var strtabSize = 0L
        for (i in 0 until shnum) {
            val sh = (shoff + i.toLong() * shentsize).toInt()
            if (u32(bytes, sh + 4) != 2L) continue // SHT_SYMTAB
            symtabOffset = u64(bytes, sh + 24)
            symtabSize = u64(bytes, sh + 32)
            val rawEntSize = u64(bytes, sh + 56)
            require(rawEntSize in 24L..Int.MAX_VALUE.toLong()) {
                "libdwroot.so: invalid symtab entry size $rawEntSize"
            }
            symtabEntSize = rawEntSize.toInt()
            val link = u32(bytes, sh + 40)
            require(link in 0L until shnum.toLong()) { "libdwroot.so: bad symtab string-table link" }
            val strSh = (shoff + link * shentsize).toInt()
            strtabOffset = u64(bytes, strSh + 24)
            strtabSize = u64(bytes, strSh + 32)
            break
        }
        require(symtabOffset >= 0 && symtabEntSize >= 24 && strtabOffset >= 0) {
            "libdwroot.so: no usable symbol table; cannot locate g_ksud_start/g_ksud_end"
        }
        val symtabEnd = checkedEnd(symtabOffset, symtabSize, bytes.size, "libdwroot.so: symtab")
        val strtabEnd = checkedEnd(strtabOffset, strtabSize, bytes.size, "libdwroot.so: strtab")

        fun symbolValue(name: String): Long {
            val target = name.toByteArray(Charsets.UTF_8)
            var off = symtabOffset
            while (off + symtabEntSize <= symtabEnd) {
                val i = off.toInt()
                val shndx = u16(bytes, i + 6)
                if (shndx != 0) { // skip SHN_UNDEF
                    val nameIdx = u32(bytes, i)
                    if (nameIdx < strtabSize) {
                        val nameStart = (strtabOffset + nameIdx).toInt()
                        val maxLen = (strtabEnd - (strtabOffset + nameIdx)).toInt()
                        if (target.size < maxLen && bytes[nameStart + target.size].toInt() == 0) {
                            var match = true
                            for (k in target.indices) {
                                if (bytes[nameStart + k] != target[k]) {
                                    match = false
                                    break
                                }
                            }
                            if (match) return u64(bytes, i + 8) // st_value
                        }
                    }
                }
                off += symtabEntSize
            }
            error("libdwroot.so: symbol $name not found")
        }

        val startVaddr = symbolValue("g_ksud_start")
        val endVaddr = symbolValue("g_ksud_end")
        require(endVaddr.toULong() > startVaddr.toULong()) {
            "libdwroot.so: invalid ksud vaddr range 0x${startVaddr.toULong().toString(16)}..0x${endVaddr.toULong().toString(16)}"
        }

        // Map [startVaddr, endVaddr) within a single PT_LOAD segment; endVaddr is
        // exclusive and may legitimately sit at p_vaddr + p_filesz.
        var startFileOff = -1L
        var endFileOff = -1L
        for (i in 0 until phnum) {
            val ph = (phoff + i.toLong() * phentsize).toInt()
            if (u32(bytes, ph) != 1L) continue // PT_LOAD
            val pOffset = u64(bytes, ph + 8)
            val pVaddr = u64(bytes, ph + 16)
            val pFilesz = u64(bytes, ph + 32)
            checkedEnd(pOffset, pFilesz, bytes.size, "libdwroot.so: PT_LOAD[$i]")
            val segDeltaStart = startVaddr - pVaddr
            val segDeltaEnd = endVaddr - pVaddr
            if (startVaddr.toULong() >= pVaddr.toULong() &&
                segDeltaStart.toULong() < pFilesz.toULong() &&
                endVaddr.toULong() >= pVaddr.toULong() &&
                segDeltaEnd.toULong() <= pFilesz.toULong()
            ) {
                startFileOff = pOffset + segDeltaStart
                endFileOff = pOffset + segDeltaEnd
                break
            }
        }
        require(startFileOff >= 0 && endFileOff > startFileOff && endFileOff <= bytes.size) {
            "libdwroot.so: vaddr range 0x${startVaddr.toULong().toString(16)}..0x${endVaddr.toULong().toString(16)} is not backed by a single PT_LOAD segment"
        }

        val ksud = bytes.copyOfRange(startFileOff.toInt(), endFileOff.toInt())
        require(
            ksud.size >= 64 &&
                u8(ksud, 0) == 0x7f && u8(ksud, 1) == 'E'.code &&
                u8(ksud, 2) == 'L'.code && u8(ksud, 3) == 'F'.code
        ) {
            "libdwroot.so: embedded ksud range does not start with an ELF header"
        }
        require(u8(ksud, 4) == 2 && u8(ksud, 5) == 1 && u16(ksud, 18) == 183) {
            "libdwroot.so: embedded ksud is not a little-endian ELF64 aarch64 image"
        }

        // Verify all PT_LOAD segments fit inside ksud (catches truncation even if
        // section headers are stripped in a future build).
        val kPhoff = u64(ksud, 0x20)
        val kPhentsize = u16(ksud, 0x36)
        val kPhnum = u16(ksud, 0x38)
        require(kPhnum > 0 && kPhentsize >= 56) { "libdwroot.so: embedded ksud has no valid program headers" }
        checkedEnd(kPhoff, kPhnum.toLong() * kPhentsize, ksud.size, "libdwroot.so: embedded ksud phdr")
        var kLoadCount = 0
        for (i in 0 until kPhnum) {
            val ph = (kPhoff + i.toLong() * kPhentsize).toInt()
            if (u32(ksud, ph) != 1L) continue // PT_LOAD
            kLoadCount++
            checkedEnd(u64(ksud, ph + 8), u64(ksud, ph + 32), ksud.size, "libdwroot.so: embedded ksud PT_LOAD[$i]")
        }
        require(kLoadCount > 0) { "libdwroot.so: embedded ksud has no PT_LOAD segments" }

        // If section headers are present, verify both the table and every file-backed
        // section end at or before the symbol boundary.
        val kShoff = u64(ksud, 0x28)
        val kShentsize = u16(ksud, 0x3a)
        val kShnum = u16(ksud, 0x3c)
        if (kShoff != 0L || kShnum != 0) {
            require(kShentsize >= 64) { "libdwroot.so: embedded ksud has invalid section header entry size $kShentsize" }
            checkedEnd(kShoff, kShnum.toLong() * kShentsize, ksud.size, "libdwroot.so: embedded ksud shdr")
            for (i in 0 until kShnum) {
                val sh = (kShoff + i.toLong() * kShentsize).toInt()
                if (u32(ksud, sh + 4) == 8L) continue // SHT_NOBITS
                checkedEnd(u64(ksud, sh + 24), u64(ksud, sh + 32), ksud.size, "libdwroot.so: embedded ksud section[$i]")
            }
        }

        val rootOut = outputDir.get().asFile
        if (rootOut.exists()) {
            check(rootOut.deleteRecursively()) { "Failed to clean ${rootOut.absolutePath}" }
        }
        val outDir = File(rootOut, "arm64-v8a").apply { mkdirs() }
        File(outDir, "libdwksud.so").apply {
            writeBytes(ksud)
            setExecutable(true, false)
        }
        logger.lifecycle(
            "extractDwksud: wrote ${ksud.size} bytes " +
                "(vaddr=0x${startVaddr.toULong().toString(16)}..0x${endVaddr.toULong().toString(16)}, " +
                "fileOffset=0x${startFileOff.toString(16)}..0x${endFileOff.toString(16)})"
        )
    }
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.isFile) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}
val releaseStoreFilePath = System.getenv("RELEASE_STORE_FILE")?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }
    ?: "release.keystore"
val releaseStorePassword = System.getenv("RELEASE_STORE_PASSWORD")?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("storePassword")?.takeIf { it.isNotBlank() }
    ?: "dirtywrap-release"
val releaseKeyAlias = System.getenv("RELEASE_KEY_ALIAS")?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
    ?: "dirtywrap"
val releaseKeyPassword = System.getenv("RELEASE_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty("keyPassword")?.takeIf { it.isNotBlank() }
    ?: "dirtywrap-release"
val hasReleaseSigning = releaseStoreFilePath.isNotBlank() &&
    releaseStorePassword.isNotBlank() &&
    releaseKeyAlias.isNotBlank() &&
    releaseKeyPassword.isNotBlank() &&
    file(releaseStoreFilePath).isFile

android {
    namespace = "com.dirtywrap.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.dirtywrap.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "1.0.8"

        buildConfigField("String", "DWROOT_SHA256", "\"$dwrootExpectedSha256\"")

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFilePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // 默认使用仓库内置的固定 release.keystore 签名，保证本地与 CI 构建签名一致、可覆盖升级；
            // 如需自定义签名，可通过 keystore.properties 或 RELEASE_* 环境变量覆盖。
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            // 防止安装有匹配 NDK 的构建环境（含 CI）对可执行载荷执行 llvm-strip：
            // libdwroot.so 运行前会校验 BuildConfig.DWROOT_SHA256，libdwksud.so 需与内嵌 ksud 逐字节一致，
            // 四个新增引擎二进制（含静态 ET_EXEC 与自定义段）也保持原样，避免本地与 CI 产物漂移或损坏。
            keepDebugSymbols += "**/libdwroot.so"
            keepDebugSymbols += "**/libdwksud.so"
            keepDebugSymbols += "**/libdwuhid.so"
            keepDebugSymbols += "**/libdwchillet.so"
            keepDebugSymbols += "**/libdwlspriv.so"
            keepDebugSymbols += "**/libdwksup_*.so"
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

androidComponents {
    onVariants { variant ->
        val capName = variant.name.replaceFirstChar { it.uppercaseChar() }
        val extractTask = tasks.register<ExtractDwksudTask>("extract${capName}Dwksud") {
            group = "build"
            description = "Extract the embedded ksud ELF from libdwroot.so as libdwksud.so (${variant.name})"
            inputBinary.set(dwrootBinaryFile)
        }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(
            extractTask,
            ExtractDwksudTask::outputDir,
        )
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Shizuku API：通过已运行的 Shizuku / Shevery 服务以 uid 2000 (shell) 执行命令
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")

    debugImplementation("androidx.compose.ui:ui-tooling")
}

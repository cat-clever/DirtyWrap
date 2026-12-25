package com.dirtywrap.app.core

/**
 * 内核版本解析与 DirtyWrap (CVE-2026-145930) 影响范围判断。
 *
 * 受影响范围（来自 DirtyWrap-Android 文档）:
 *   v4.20 .. 修复点 6.1.195 / 6.6.165 / 6.12.122 / 6.18.68 / 7.3.9 / 7.4-rc6
 */
data class KernelInfo(
    val release: String = "",
    val major: Int = -1,
    val minor: Int = -1,
    val patch: Int = -1,
    val androidTag: Int? = null,
    val kmi: String? = null,
    val kmiGuessed: Boolean = false,
    val inAffectedRange: Boolean? = null,
    val rangeNote: String = "",
) {
    val display: String get() = release.ifEmpty { "未知" }
    val kernelShort: String get() = if (major < 0) "—" else "$major.$minor.$patch"
}

object KernelCompat {

    /** 主二进制内嵌的 9 个 dfroot.ko KMI 变体 */
    val KMI_LIST: List<String> = listOf(
        "android12-5.10",
        "android13-5.10",
        "android13-5.15",
        "android13-6.1",
        "android14-5.15",
        "android14-6.1",
        "android15-6.6",
        "android16-6.12",
        "android17-6.18",
    )

    private val tagRegex = Regex("""android(\d+)(?:-|$)""")
    private val verRegex = Regex("""^(\d+)\.(\d+)(?:\.(\d+))?""")
    private val rcRegex = Regex("""-rc(\d+)""")

    fun parse(release: String): KernelInfo {
        val raw = release.trim()
        val v = verRegex.find(raw) ?: return KernelInfo(release = raw)
        val major = v.groupValues[1].toIntOrNull() ?: return KernelInfo(release = raw)
        val minor = v.groupValues[2].toIntOrNull() ?: return KernelInfo(release = raw)
        val patch = v.groupValues[3].toIntOrNull() ?: 0

        val tag = tagRegex.find(raw)?.groupValues?.get(1)?.toIntOrNull()
        var kmi: String? = null
        var guessed = false
        if (tag != null) {
            val candidate = "android$tag-$major.$minor"
            if (candidate in KMI_LIST) kmi = candidate
        }
        if (kmi == null) {
            // 无 androidN 标签（部分 OEM 内核）时按内核分支启发式匹配
            val fallback = when {
                major == 5 && minor == 10 -> "android12-5.10"
                major == 5 && minor == 15 -> "android13-5.15"
                major == 6 && minor == 1 -> "android13-6.1"
                major == 6 && minor == 6 -> "android15-6.6"
                major == 6 && minor == 12 -> "android16-6.12"
                major == 6 && minor == 18 -> "android17-6.18"
                else -> null
            }
            if (fallback != null) {
                kmi = fallback
                guessed = true
            }
        }
        val (affected, note) = affected(major, minor, patch, raw)
        return KernelInfo(
            release = raw,
            major = major,
            minor = minor,
            patch = patch,
            androidTag = tag,
            kmi = kmi,
            kmiGuessed = guessed,
            inAffectedRange = affected,
            rangeNote = note,
        )
    }

    private fun affected(major: Int, minor: Int, patch: Int, release: String): Pair<Boolean?, String> {
        if (major < 4 || (major == 4 && minor < 20)) {
            return false to "内核早于受影响范围 (v4.20)"
        }
        val fixes: Map<Int, Map<Int, Int>> = mapOf(
            6 to mapOf(1 to 195, 6 to 165, 12 to 122, 18 to 68),
            7 to mapOf(3 to 9),
        )
        val fix = fixes[major]?.get(minor)
        return when {
            fix != null ->
                if (patch < fix) true to "在受影响范围 (< $major.$minor.$fix)"
                else false to "已包含修复 (>= $major.$minor.$fix)"

            major <= 5 -> true to "在受影响范围 (v4.20 – 5.x)"
            major == 6 && minor == 0 -> true to "在受影响范围 (6.0 < 6.1.195)"
            major == 7 && minor < 3 -> true to "在受影响范围 (7.x < 7.3.9)"
            major == 7 && minor == 4 -> {
                val rc = rcRegex.find(release)?.groupValues?.get(1)?.toIntOrNull()
                when {
                    rc == null -> false to "已包含修复 (7.4 正式版 >= 7.4-rc6)"
                    rc < 6 -> true to "在受影响范围 (7.4-rc$rc < 7.4-rc6)"
                    else -> false to "已包含修复 (7.4-rc$rc >= 7.4-rc6)"
                }
            }
            major == 7 && minor > 4 -> false to "高于修复版本 7.4-rc6"
            major > 7 -> false to "高于 7.x 系列，未列入受影响版本"
            else -> null to "该内核分支未列入修复表，需实测"
        }
    }
}

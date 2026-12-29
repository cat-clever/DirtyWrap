package com.dirtywrap.app.core

/**
 * 「一键提权」使用的取 Root 引擎。
 *
 * - BUILTIN：DirtyWrap 自带的 Stage 0 / Stage 1（libdwroot.so）；
 * - UHIDROOT：CVE-2026-99491 内核提权（原生 tool + 内核 release 精确匹配的配置档）；
 * - CHILLET：TimerUAF 内核提权（原生 timer + 按内核 release / 设备身份挑选的 conf）；
 * - LSPRIVILEGE：CVE-2026-43499 futex PI 提权（预编译偏移档，仅精确 uname -r 命中）。
 * - KSUPRELOAD：CVE-2026-43499 同源 KernelSU late-load 预加载器（仅按本机指纹精确命中预编译 target，复用统一的 libdwksud.so）。
 *
 * 后四个引擎的二进制与配置档全部随 APK 打包，不联网下载；没有匹配本机内核/指纹的配置档时直接报错，不会盲跑。
 */
enum class AcquireEngine(val key: String, val label: String, val summary: String) {
    BUILTIN(
        key = "builtin",
        label = "DirtyWrap 内置",
        summary = "标准方案 Stage 0 + 备用方案 Stage 1（内置 libdwroot.so），失败自动回退。",
    ),
    UHIDROOT(
        key = "uhidroot",
        label = "UHIDRoot",
        summary = "CVE-2026-99491 · 仅 6.6 / 6.12 / 6.18 内核且有同 release 配置档 · 需开机满 90s（建议 3 分钟）。",
    ),
    CHILLET(
        key = "chillet",
        label = "Chillet",
        summary = "TimerUAF · 按本机内核与设备身份自动从内置 conf 中挑选，支持通用/脏内核配置档。",
    ),
    LSPRIVILEGE(
        key = "lspriv",
        label = "LSPrivilege",
        summary = "CVE-2026-43499 · 预编译偏移档需精确命中本机 uname -r（内置 87 个）。",
    ),
    KSUPRELOAD(
        key = "ksupreload",
        label = "KernelSU Preload",
        summary = "CVE-2026-43499 · KernelSU late-load 预加载器 · 仅按本机指纹精确命中预编译目标（内置 9 个，未知/未核实指纹不随包、不按代号盲跑）· 同开机仅可尝试一次。",
    ),
    ;

    companion object {
        fun fromKey(key: String?): AcquireEngine = entries.firstOrNull { it.key == key } ?: BUILTIN
    }
}

/** 一次引擎会话的启动描述：命令文本与可接受的退出码。 */
data class EngineLaunch(
    val engine: AcquireEngine,
    val command: String,
    val successExitCodes: Set<Int> = setOf(0),
)

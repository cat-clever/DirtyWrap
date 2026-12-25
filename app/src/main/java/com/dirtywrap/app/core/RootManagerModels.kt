package com.dirtywrap.app.core

/** KernelSU 特性 ID（与 SukiSU-Nova uapi/feature.h 一致） */
object KsuFeatureIds {
    const val KERNEL_UMOUNT = 1
    const val SELINUX_HIDE = 4
    const val MOUNT_HIDE = 16
    const val AVC_SPOOF = 10003

    /** 做应用级隐藏时需要打开的全局特性 */
    val STEALTH_IDS = listOf(KERNEL_UMOUNT, MOUNT_HIDE, SELINUX_HIDE, AVC_SPOOF)
}

/** Root 管理页里的一个应用条目 */
data class ManagedApp(
    val packageName: String,
    val label: String,
    val uid: Int,
    val system: Boolean,
)

/**
 * Root 管理页面状态。
 * active = 当前 App 进程已拿到内核 ksu_driver fd，可以直接读写授权 / 隐藏配置。
 *
 * 「Root 授权」= app_profile.allow_su
 * 「隐藏 Root 痕迹」= app_profile 非 root（allow_su=false）+ umount_modules=true，并配合全局隐藏增强
 */
data class RootManagerState(
    val active: Boolean = false,
    val loading: Boolean = false,
    val initializing: Boolean = false,
    /** 本次内核信息，例如 "3.0.0 · uapi 6" */
    val kernelLabel: String? = null,
    /** 之前已经向内核注册过管理器（SharedPreferences 记录），但当前进程尚未加载接口 */
    val registered: Boolean = false,
    /** 是否处于「已注册，需要重启应用激活」状态 */
    val needRestart: Boolean = false,
    val apps: List<ManagedApp> = emptyList(),
    /** allow_su=true 的 uid 集合 */
    val grants: Set<Int> = emptySet(),
    /** 被标记为隐藏的应用 uid 集合（非 root profile 且 umount_modules=true） */
    val hidden: Set<Int> = emptySet(),
    val features: Map<Int, KsuNative.FeatureState> = emptyMap(),
    val busyUids: Set<Int> = emptySet(),
    val featureBusy: Boolean = false,
    /** 仅在管理页列表中隐藏系统应用（纯本地显示偏好，持久化保存） */
    val excludeSystem: Boolean = false,
    val error: String? = null,
)

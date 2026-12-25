package com.dirtywrap.app.core

/**
 * KernelSU / SukiSU-Nova 管理接口的轻量 Kotlin 封装（对应 libdwksu.so）。
 *
 * 只有 App 进程被内核识别为 dynamic manager 并在进程启动时拿到 anon_inode:[ksu_driver] fd 后，
 * 这里的调用才会成功；未激活时所有方法都安全返回失败/null，不会抛出。
 */
object KsuNative {
    private val libLoaded: Boolean = runCatching { System.loadLibrary("dwksu") }.isSuccess

    private external fun nativeInfo(): IntArray
    private external fun nativeGetAppProfile(key: String, uid: Int): IntArray
    private external fun nativeSetAppProfile(key: String, uid: Int, allowSu: Boolean, hide: Boolean): Int
    private external fun nativeGetAllowList(): IntArray?
    private external fun nativeGetDenyList(): IntArray?
    private external fun nativeGetFeature(id: Int): LongArray
    private external fun nativeSetFeature(id: Int, enabled: Boolean): Int

    data class Info(
        val fd: Int,
        val version: Int,
        val flags: Int,
        val features: Int,
        val uapi: Int,
    )

    data class AppProfile(
        val exists: Boolean,
        val allowSu: Boolean,
        /** 非 root profile 且 umount_modules=true：对该应用隐藏模块挂载 */
        val hidden: Boolean,
        val useDefault: Boolean,
    )

    data class FeatureState(val supported: Boolean, val enabled: Boolean)

    /** fd 存在且 GET_INFO 成功时返回内核信息，否则 null */
    fun info(): Info? {
        if (!libLoaded) return null
        return runCatching {
            val a = nativeInfo()
            if (a.size >= 6 && a[0] == 1 && a[1] >= 0) {
                Info(fd = a[1], version = a[2], flags = a[3], features = a[4], uapi = a[5])
            } else null
        }.getOrNull()
    }

    fun ready(): Boolean = info() != null

    /** 查询指定 uid 的 profile；返回 null 表示 ioctl 失败（无驱动/权限不足） */
    fun getAppProfile(pkg: String, uid: Int): AppProfile? {
        if (!libLoaded) return null
        return runCatching {
            val a = nativeGetAppProfile(pkg, uid)
            if (a.size >= 5 && a[0] == 0) {
                AppProfile(exists = a[1] == 1, allowSu = a[2] == 1, hidden = a[3] == 1, useDefault = a[4] == 1)
            } else null
        }.getOrNull()
    }

    /** 返回 0 成功，负值为 -errno */
    fun setAppProfile(pkg: String, uid: Int, allowSu: Boolean, hide: Boolean): Int {
        if (!libLoaded) return -19 // ENODEV
        return runCatching { nativeSetAppProfile(pkg, uid, allowSu, hide) }.getOrDefault(-1)
    }

    fun allowList(): Set<Int>? {
        if (!libLoaded) return null
        return runCatching { nativeGetAllowList()?.toSet() }.getOrNull()
    }

    /** 内核中所有 allow_su=false 的显式 profile uid（含 umount 隐藏与普通非 root profile） */
    fun denyList(): Set<Int>? {
        if (!libLoaded) return null
        return runCatching { nativeGetDenyList()?.toSet() }.getOrNull()
    }

    fun getFeature(id: Int): FeatureState? {
        if (!libLoaded) return null
        return runCatching {
            val a = nativeGetFeature(id)
            if (a.size >= 3 && a[0] == 0L) FeatureState(supported = a[2] != 0L, enabled = a[1] != 0L) else null
        }.getOrNull()
    }

    /** 返回 0 成功，负值为 -errno */
    fun setFeature(id: Int, enabled: Boolean): Int {
        if (!libLoaded) return -19
        return runCatching { nativeSetFeature(id, enabled) }.getOrDefault(-1)
    }

    fun errnoText(rc: Int): String = when (-rc) {
        1 -> "无权限 (EPERM)"
        13 -> "权限不足 (EACCES)"
        19 -> "未检测到 Root 管理接口 (ENODEV)"
        22 -> "参数无效 (EINVAL)"
        38 -> "内核不支持该接口 (ENOSYS)"
        95 -> "内核不支持该功能 (EOPNOTSUPP)"
        else -> "errno=${-rc}"
    }
}

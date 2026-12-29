package com.dirtywrap.app.core

import com.dirtywrap.app.core.AcquireEngineRunner.ParkVerdict
import com.dirtywrap.app.core.AcquireEngineRunner.KsupGuardVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class AcquireEngineRunnerTest {

    companion object {
        private const val BOOT_UUID_1 = "11111111-1111-4111-8111-111111111111"
        private const val BOOT_UUID_2 = "22222222-2222-4222-8222-222222222222"
        private const val BOOT_UUID_3 = "33333333-3333-4333-8333-333333333333"
        private const val BOOT_UUID_0 = "00000000-0000-4000-8000-000000000000"
        private const val BOOT_UUID_9 = "99999999-9999-4999-8999-999999999999"
    }

    @Test
    fun evaluateUhidParkCheck_allVerdicts() {
        assertEquals(
            ParkVerdict.CLEAR,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=$BOOT_UUID_1\n", "")),
        )
        assertEquals(
            ParkVerdict.BLOCKED_PARKED,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=$BOOT_UUID_1\nPARK=$BOOT_UUID_1\n", "")),
        )
        assertEquals(
            ParkVerdict.BLOCKED_PARKED,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=$BOOT_UUID_1\nPARK=$BOOT_UUID_0\nPARK=$BOOT_UUID_1\n", "")),
        )
        // 另一个合法 UUID -> 明确跨重启，允许 CLEAR
        assertEquals(
            ParkVerdict.CLEAR,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=$BOOT_UUID_2\nPARK=$BOOT_UUID_1\n", "")),
        )
        // 非法 boot_id 占位符（unknown）或截断值：即使 BOOT= 可读，也不能当作旧 boot 放行（fail-closed）
        assertEquals(
            ParkVerdict.BLOCKED_PARKED,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=$BOOT_UUID_1\nPARK=unknown\n", "")),
        )
        assertEquals(
            ParkVerdict.BLOCKED_PARKED,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=$BOOT_UUID_1\nPARK=11111111-1111\n", "")),
        )
        assertEquals(
            ParkVerdict.BLOCKED_PARKED,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=$BOOT_UUID_1\nINVALID=/x/park\n", "")),
        )
        // boot_id 不可读或非法时，任何 PARKED 标记都保守拦截
        assertEquals(
            ParkVerdict.BLOCKED_PARKED,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=\nPARK=unknown\n", "")),
        )
        assertEquals(
            ParkVerdict.BLOCKED_PARKED,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=not-a-uuid\nPARK=$BOOT_UUID_1\n", "")),
        )
        assertEquals(
            ParkVerdict.CLEAR,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=\n", "")),
        )
        // park 文件存在但不可读 / 内容为空 -> 保守拦截（fail-closed）
        assertEquals(
            ParkVerdict.BLOCKED_PARKED,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=$BOOT_UUID_1\nUNREADABLE=/x/park\n", "")),
        )
        assertEquals(
            ParkVerdict.BLOCKED_PARKED,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=$BOOT_UUID_1\nEMPTY=/x/park\n", "")),
        )
        assertEquals(
            ParkVerdict.BLOCKED_PARKED,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(0, "BOOT=$BOOT_UUID_1\nPARK=\n", "")),
        )
        // 超时或命令执行失败 -> fail-closed
        assertEquals(
            ParkVerdict.BLOCKED_CHECK_ERROR,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(-1, "", "", timedOut = true)),
        )
        assertEquals(
            ParkVerdict.BLOCKED_CHECK_ERROR,
            AcquireEngineRunner.evaluateUhidParkCheck(ShellResult(1, "", "sh error", timedOut = false)),
        )
    }

    @Test
    fun buildUhidParkCheckCmd_includesAllCandidatesAndDeduplicates() {
        val custom = AcquireEngineRunner.buildUhidParkCheckCmd("/ext/files/uhidroot-parked")
        assertTrue(custom.contains("'/ext/files/uhidroot-parked'"))
        assertTrue(custom.contains("'${AcquireEngineRunner.UHID_PARK_FALLBACK}'"))
        assertTrue(custom.contains("'/data/local/tmp/dw_engine/uhidroot/PARKED'"))
        assertTrue(custom.contains("'/data/local/tmp/cve99491/PARKED'"))

        val fallbackOnly = AcquireEngineRunner.buildUhidParkCheckCmd(AcquireEngineRunner.UHID_PARK_FALLBACK)
        val occurrences = Regex(Regex.escape("'${AcquireEngineRunner.UHID_PARK_FALLBACK}'"))
            .findAll(fallbackOnly).count()
        assertEquals(1, occurrences)
    }

    @Test
    fun commandBuilders_containHardenedCleanupAndWaitSemantics() {
        val staging = AcquireEngineRunner.stagingCleanupCmd("/ext/files/uhidroot-parked")
        assertTrue(staging.contains("_dw_rescue_dir '/data/local/tmp/dw_engine/uhidroot'"))
        assertTrue(staging.contains("_dw_rescue_dir '/data/local/tmp/cve99491'"))
        assertTrue(staging.contains("_p=\"\$_d/PARKED\""))
        assertTrue(staging.contains("mkdir -p '/ext/files'"))
        assertTrue(staging.contains("|| cp"))
        assertTrue(staging.contains(AcquireEngineRunner.UHID_PARK_FALLBACK))
        assertTrue(staging.contains("/data/local/tmp/uhidroot-ksud.* /data/local/tmp/ksud.* /data/local/tmp/ksud"))

        val uhid = AcquireEngineRunner.buildUhidrootCommand("/ext/files/engine-logs", "/ext/files/uhidroot-parked")
        assertTrue(uhid.contains("_DW_CLEANED"))
        assertTrue(uhid.contains("elif [ -e '/data/local/tmp/dw_engine/uhidroot/PARKED' ] || [ \"\$_dw_bg_alive\" = 1 ]; then"))
        assertTrue(uhid.contains("if [ \"\$_dw_bg_alive\" = 0 ]; then"))
        assertTrue(uhid.contains("rmdir '/data/local/tmp/dw_engine'"))
        assertFalse(uhid.contains("rm -rf '/data/local/tmp/dw_engine'"))
        assertTrue(uhid.contains("_dw_bid=unknown"))
        assertTrue(uhid.contains("mkdir -p '/ext/files'"))
        assertTrue(uhid.contains(AcquireEngineRunner.UHID_PARK_FALLBACK))
        assertTrue(uhid.contains("2>&1 & tp=\$!; wait \"\$tp\"; rc=\$?; tp='';"))
        assertTrue(uhid.contains("''|0|*[!0-9]*)"))
        assertTrue(uhid.contains("sleep 1 >/dev/null 2>&1 & _sp=\$!; wait \"\$_sp\" 2>/dev/null; _sp='';"))
        assertTrue(uhid.contains("[ -n \"\$_sp\" ] && kill \"\$_sp\" 2>/dev/null;"))
        // 不再对本应用自身调用 monkey/am start；/proc/modules 需先检查可读；严重 SELinux 异常应退出 5
        assertFalse(uhid.contains("monkey -p"))
        assertFalse(uhid.contains("am start"))
        assertTrue(uhid.contains("[ -r /proc/modules ]"))
        assertTrue(uhid.contains("grep -c '^kernelsu ' /proc/modules 2>/dev/null"))
        assertTrue(uhid.contains("fatal=1"))
        assertTrue(uhid.contains("exit 5"))
        assertTrue(uhid.contains("late-load.txt 尾部"))

        val chillet = AcquireEngineRunner.chilletSupervisorScript("/tmp/timer", "/tmp/active.conf", "/ext/files/engine-logs")
        assertTrue(chillet.contains("_dw_wait1() { sleep 1 >/dev/null 2>&1 & _dw_sp=\$!; wait \"\$_dw_sp\" 2>/dev/null; _dw_sp=''; }"))
        assertTrue(chillet.contains("[ -n \"\$_dw_sp\" ] && kill \"\$_dw_sp\" 2>/dev/null"))
        assertTrue(chillet.contains("rmdir '/data/local/tmp/dw_engine'"))
        assertFalse(chillet.contains("rm -rf '/data/local/tmp/dw_engine'"))
        assertTrue(chillet.contains("case \"\$fp\" in ''|0|*[!0-9]*) fp='' ;; esac"))
        assertTrue(chillet.contains("'echo \$\$ > \"\$1\"; shift; exec \"\$@\"' _ \"\$PIDF\""))
        assertTrue(chillet.contains("u:r:ksu:s0"))
        assertTrue(chillet.contains("u:r:su:s0"))
        // Chillet 只需要 fake 阶段（late-load KernelSU）；shell 阶段既不转发命令也不被读取，不应再出现
        assertTrue(chillet.contains("fake 阶段"))
        assertFalse(chillet.contains("--protocol 3 shell"))
        assertFalse(chillet.contains("ROOT_SHELL_OK"))
        // parking without reap 只停止轮询，停驻后复查 KSU_* 并仅认 late-load rc=0；失败时要打印完整日志尾部
        assertTrue(chillet.contains("parking without reap"))
        assertTrue(chillet.contains("late-load rc=0"))
        assertTrue(chillet.contains("tail -n 30 \"\$LOG\""))
        assertTrue(chillet.contains("selinux write failed"))

        val lspriv = AcquireEngineRunner.buildLsPrivilegeCommand("/tmp/libdwlspriv.so", "/ext/files/engine-logs", "/app/lib/arm64/libdwksud.so")
        assertTrue(lspriv.contains("_DW_CLEANED"))
        assertFalse(lspriv.contains("mkdir -p"))
        assertTrue(lspriv.contains("LSPRIVILEGE_KSUD='/app/lib/arm64/libdwksud.so'"))
        assertTrue(lspriv.contains("if [ -n \"\$tp\" ] && kill -0 \"\$tp\" 2>/dev/null; then return 0; fi;"))
        assertTrue(lspriv.contains("rmdir '/data/local/tmp/dw_engine'"))
        assertFalse(lspriv.contains("rm -rf '/data/local/tmp/dw_engine'"))
        assertTrue(lspriv.contains("2>&1 & tp=\$!; wait \"\$tp\"; rc=\$?; tp='';"))
        assertTrue(lspriv.contains("ksu.log 尾部"))
    }

    @Test
    fun chilletMatchRank_dirtyIdentityBeatsGenericAndExactBeatsPrefix() {
        val release = "6.18.21-android16-5-g96f274a16f90-4k"
        val model = "CPH2831"
        val android = "16"
        val sdk = 36
        val genericExact = mapOf("release" to release, "source" to "generic")
        val genericPrefix = mapOf("release_prefix" to "6.18.21-android16-5", "source" to "generic")
        val dirty = mapOf(
            "release" to release,
            "device_model" to model,
            "android_release" to android,
            "sdk_int" to "36",
        )
        fun rank(fields: Map<String, String>, kind: String, page: Long = 4096L) =
            AcquireEngineRunner.chilletMatchRank(fields, kind, release, page, model, android, sdk)

        // 机型专用档 rank 0 必须高于同 release 的通用档 rank 1，避免字典序让通用档抢走
        val dirtyRank = rank(dirty, "dirty")
        val genericRank = rank(genericExact, "generic")
        assertEquals(0, dirtyRank)
        assertEquals(1, genericRank)
        assertTrue(dirtyRank < genericRank)

        // 通用档：精确 release 命中高于仅 release_prefix 命中
        val prefixRank = rank(genericPrefix, "generic")
        assertEquals(2, prefixRank)
        assertTrue(genericRank < prefixRank)

        // 设备身份不匹配的 dirty 档不可用；Samsung 档排除
        assertEquals(-1, rank(dirty + ("device_model" to "OTHER"), "dirty"))
        assertEquals(-1, rank(dirty + ("samsung_mode" to "1"), "dirty"))
        // page_size：显式声明必须与运行时一致；缺省按 4096 处理
        val k16k = genericExact + ("page_size" to "16384")
        assertEquals(-1, rank(k16k, "generic", page = 4096L))
        assertEquals(1, rank(k16k, "generic", page = 16384L))
        assertEquals(-1, rank(genericExact, "generic", page = 16384L))
        // 未知目录类型不参与匹配
        assertEquals(-1, rank(genericExact, "other"))
    }

    @Test
    fun sandbox_parkCheckCleanupAndFallbackInRealShell() {
        assumeTrue(File("/bin/sh").canExecute())
        val root = Files.createTempDirectory("dw-engine-test").toFile()
        try {
            val tmp = File(root, "tmp").apply { mkdirs() }
            val extRo = File(root, "ext-ro").apply { mkdirs() }
            val extRw = File(root, "ext-rw").apply { mkdirs() }
            val bootFile = File(root, "boot_id").apply { writeText("$BOOT_UUID_1\n") }
            val uptimeFile = File(root, "uptime").apply { writeText("300.00 100.00\n") }

            fun rewrite(
                cmd: String,
                fakeBootPath: String = bootFile.absolutePath,
                fakeUptimePath: String = uptimeFile.absolutePath,
            ): String = cmd
                .replace("/data/local/tmp", tmp.absolutePath)
                .replace("/proc/sys/kernel/random/boot_id", fakeBootPath)
                .replace("/proc/uptime", fakeUptimePath)

            // 1) 外部目录不可写时，stagingCleanupCmd 自动回退到 UHID_PARK_FALLBACK 并保留 PARKED
            val uhidWork = File(tmp, "dw_engine/uhidroot").apply { mkdirs() }
            File(uhidWork, "PARKED").writeText("$BOOT_UUID_1\n")
            val ksudDir = File(tmp, "ksud").apply { mkdirs() }
            File(ksudDir, "nested").writeText("x")
            extRo.setWritable(false)
            try {
                val primaryRo = File(extRo, "sub/uhidroot-parked").absolutePath
                val r1 = runSh(rewrite(AcquireEngineRunner.stagingCleanupCmd(primaryRo)))
                assertEquals(0, r1.exitCode)
                assertFalse(File(tmp, "dw_engine").exists())
                assertFalse(ksudDir.exists())
                val fallback = File(tmp, ".dw_uhidroot_parked")
                assertTrue("fallback park file must be written when external dir is unwritable", fallback.isFile)
                assertEquals(BOOT_UUID_1, fallback.readText().trim())

                // 2) buildUhidParkCheckCmd 识别回退路径上的同 boot 标记 -> BLOCKED_PARKED
                val checkSame = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRo)))
                assertEquals(ParkVerdict.BLOCKED_PARKED, AcquireEngineRunner.evaluateUhidParkCheck(checkSame))
                assertTrue("same-boot park file must NOT be deleted", fallback.isFile)

                // 3) 模拟重启（boot_id 变化为另一个合法 UUID）-> CLEAR 且自动清理过期的回退护栏文件
                bootFile.writeText("$BOOT_UUID_2\n")
                val checkReboot = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRo)))
                assertEquals(ParkVerdict.CLEAR, AcquireEngineRunner.evaluateUhidParkCheck(checkReboot))
                assertFalse("stale fallback park file should be removed after reboot", fallback.isFile)
            } finally {
                extRo.setWritable(true)
            }

            // 4) 清理旧路径 /data/local/tmp/cve99491 前也能抢救其 PARKED
            val legacyDir = File(tmp, "cve99491").apply { mkdirs() }
            File(legacyDir, "PARKED").writeText("$BOOT_UUID_2\n")
            val primaryRw = File(extRw, "nested/uhidroot-parked").absolutePath
            val rLegacy = runSh(rewrite(AcquireEngineRunner.stagingCleanupCmd(primaryRw)))
            assertEquals(0, rLegacy.exitCode)
            assertFalse(legacyDir.exists())
            assertEquals(BOOT_UUID_2, File(primaryRw).readText().trim())
            File(primaryRw).delete()

            // 5) UHIDRoot _dw_clean：boot_id 不可读且 tool 存活时，写入非空 unknown 而不是 0 字节文件；
            //    且当 $w/PARKED 已存在时，elif 不会将其截断或覆盖。
            val missingBoot = File(root, "no_such_boot_id").absolutePath
            val uhidCmd = rewrite(
                AcquireEngineRunner.buildUhidrootCommand(File(extRw, "logs").absolutePath, primaryRw),
                fakeBootPath = missingBoot,
            )
            // 提取 _dw_clean 函数定义测试两条路径
            val cleanFn = uhidCmd.substringBefore("trap _dw_clean 0;")
            val work2 = File(tmp, "dw_engine/uhidroot").apply { mkdirs() }
            // 5a: 无 PARKED + tp 存活 + boot_id 不可读 -> 写出 "unknown"
            val rUnknown = runSh(
                "$cleanFn sleep 5 >/dev/null 2>&1 & tp=\$!; _dw_clean; kill \"\$tp\" 2>/dev/null; wait \"\$tp\" 2>/dev/null; true",
            )
            assertEquals(0, rUnknown.exitCode)
            assertEquals("unknown", File(primaryRw).readText().trim())
            val checkMissingBoot = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRw), fakeBootPath = missingBoot))
            assertEquals(ParkVerdict.BLOCKED_PARKED, AcquireEngineRunner.evaluateUhidParkCheck(checkMissingBoot))
            // 5a-2: 即使随后 boot_id 恢复可读，unknown 占位符也绝不能被当成旧 boot 删除或放行
            val checkUnknownWithValidBoot = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRw)))
            assertTrue("expected INVALID= for unknown marker: ${checkUnknownWithValidBoot.stdout}", checkUnknownWithValidBoot.stdout.contains("INVALID="))
            assertEquals(ParkVerdict.BLOCKED_PARKED, AcquireEngineRunner.evaluateUhidParkCheck(checkUnknownWithValidBoot))
            assertTrue("unknown marker must NOT be deleted as stale", File(primaryRw).isFile)
            File(primaryRw).delete()

            // 5b: 已有 PARKED + tp 存活 + boot_id 不可读 -> 保留原 PARKED 内容不被截断
            work2.mkdirs()
            File(work2, "PARKED").writeText("$BOOT_UUID_2\n")
            val rKeep = runSh(
                "$cleanFn sleep 5 >/dev/null 2>&1 & tp=\$!; _dw_clean; kill \"\$tp\" 2>/dev/null; wait \"\$tp\" 2>/dev/null; true",
            )
            assertEquals(0, rKeep.exitCode)
            assertEquals(BOOT_UUID_2, File(primaryRw).readText().trim())
            File(primaryRw).delete()

            // 6) 旧 boot（合法旧 UUID）的 cve99491/PARKED 绝不能覆盖 primaryRw 里已有的当前 boot_id 护栏
            bootFile.writeText("$BOOT_UUID_3\n")
            File(primaryRw).apply {
                parentFile?.mkdirs()
                writeText("$BOOT_UUID_3\n")
            }
            val staleLegacy = File(tmp, "cve99491").apply { mkdirs() }
            File(staleLegacy, "PARKED").writeText("$BOOT_UUID_1\n")
            val rNoOverwrite = runSh(rewrite(AcquireEngineRunner.stagingCleanupCmd(primaryRw)))
            assertEquals(0, rNoOverwrite.exitCode)
            assertFalse(staleLegacy.exists())
            assertEquals(BOOT_UUID_3, File(primaryRw).readText().trim())
            val checkStillBlocked = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRw)))
            assertEquals(ParkVerdict.BLOCKED_PARKED, AcquireEngineRunner.evaluateUhidParkCheck(checkStillBlocked))
            File(primaryRw).delete()

            // 7) 不可读的 PARKED 绝不能被 stagingCleanupCmd 删掉（fail-closed）；buildUhidParkCheckCmd 必须拦截
            val unreadableWork = File(tmp, "dw_engine/uhidroot").apply { mkdirs() }
            val unreadablePark = File(unreadableWork, "PARKED").apply {
                writeText("$BOOT_UUID_3\n")
                setReadable(false, false)
            }
            val chilletJunk = File(tmp, "dw_engine/chillet").apply { mkdirs() }
            File(chilletJunk, "junk").writeText("x")
            try {
                // root 测试环境下 chmod 000 仍可读，因此仅在当前用户确实无读权限时断言
                if (!unreadablePark.canRead()) {
                    val rUnreadable = runSh(rewrite(AcquireEngineRunner.stagingCleanupCmd(primaryRw)))
                    assertEquals(0, rUnreadable.exitCode)
                    assertTrue("unreadable PARKED must be preserved", unreadablePark.exists())
                    assertFalse("unrelated chillet staging should still be cleaned", chilletJunk.exists())
                    val checkUnreadable = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRw)))
                    assertEquals(ParkVerdict.BLOCKED_PARKED, AcquireEngineRunner.evaluateUhidParkCheck(checkUnreadable))
                }
            } finally {
                unreadablePark.setReadable(true, false)
            }
            unreadableWork.deleteRecursively()

            // 8) 0 字节（空内容）PARKED：stagingCleanupCmd 必须保留源目录（fail-closed），
            //    buildUhidParkCheckCmd 必须输出 EMPTY= 并返回 BLOCKED_PARKED
            val emptyWork = File(tmp, "dw_engine/uhidroot").apply { mkdirs() }
            val emptyPark = File(emptyWork, "PARKED").apply { writeText("") }
            val rEmptyClean = runSh(rewrite(AcquireEngineRunner.stagingCleanupCmd(primaryRw)))
            assertEquals(0, rEmptyClean.exitCode)
            assertTrue("empty PARKED must be preserved by stagingCleanupCmd", emptyPark.exists())
            val checkEmptyStaging = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRw)))
            assertTrue("expected EMPTY= in stdout: ${checkEmptyStaging.stdout}", checkEmptyStaging.stdout.contains("EMPTY="))
            assertEquals(ParkVerdict.BLOCKED_PARKED, AcquireEngineRunner.evaluateUhidParkCheck(checkEmptyStaging))

            // 9) UHIDRoot _dw_clean：PARKED 存在但为 0 字节且 tp 已清空 -> 写入当前 boot_id（不留空文件也不放行）
            val uhidCmdValidBoot = rewrite(
                AcquireEngineRunner.buildUhidrootCommand(File(extRw, "logs").absolutePath, primaryRw),
            )
            val cleanFnValidBoot = uhidCmdValidBoot.substringBefore("trap _dw_clean 0;")
            val rEmptyTrap = runSh("$cleanFnValidBoot tp=''; _dw_clean; true")
            assertEquals(0, rEmptyTrap.exitCode)
            assertEquals(BOOT_UUID_3, File(primaryRw).readText().trim())
            val checkAfterTrap = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRw)))
            assertEquals(ParkVerdict.BLOCKED_PARKED, AcquireEngineRunner.evaluateUhidParkCheck(checkAfterTrap))

            // 10) 护栏目标文件本身被写空（或纯空白）-> buildUhidParkCheckCmd 仍返回 BLOCKED_PARKED
            File(primaryRw).writeText("   \n")
            val checkWhitespacePark = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRw)))
            assertEquals(ParkVerdict.BLOCKED_PARKED, AcquireEngineRunner.evaluateUhidParkCheck(checkWhitespacePark))
            File(primaryRw).delete()

            // 11) 暂存目录里是本次 boot 的 unknown 或截断 UUID -> stagingCleanupCmd 必须保留目录，buildUhidParkCheckCmd 必须拦截且不删除
            for (badMarker in listOf("unknown", "33333333-3333")) {
                val badWork = File(tmp, "dw_engine/uhidroot").apply { mkdirs() }
                val badPark = File(badWork, "PARKED").apply { writeText("$badMarker\n") }
                val rBadClean = runSh(rewrite(AcquireEngineRunner.stagingCleanupCmd(primaryRw)))
                assertEquals(0, rBadClean.exitCode)
                assertTrue("invalid marker '$badMarker' must be preserved by stagingCleanupCmd", badPark.exists())
                val checkBad = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRw)))
                assertTrue("expected INVALID= for '$badMarker': ${checkBad.stdout}", checkBad.stdout.contains("INVALID="))
                assertEquals(ParkVerdict.BLOCKED_PARKED, AcquireEngineRunner.evaluateUhidParkCheck(checkBad))
                assertTrue("invalid marker '$badMarker' must NOT be deleted by park check", badPark.exists())
                badWork.deleteRecursively()
            }

            // 12) UHIDRoot _dw_clean：若 $w/PARKED 是截断/非 UUID 且 boot_id 可读，不得原样拷贝非法值，应改写合法 boot_id
            val truncWork = File(tmp, "dw_engine/uhidroot").apply { mkdirs() }
            File(truncWork, "PARKED").writeText("33333333-3333\n")
            val rTruncTrap = runSh("$cleanFnValidBoot tp=''; _dw_clean; true")
            assertEquals(0, rTruncTrap.exitCode)
            assertEquals(BOOT_UUID_3, File(primaryRw).readText().trim())
            File(primaryRw).delete()

            // 13) 跨重启后的 unknown / 空文件 / 截断 UUID（mtime 早于 now - uptime - 10s）应自动清理解锁，避免永久锁死；
            //     但 1970 年时钟归零文件（mtime <= 1000000000）绝不能被误删。
            val nowMs = System.currentTimeMillis()
            val prebootMs = nowMs - 600_000L // uptime=300s，600s 前明确早于本次开机
            for (staleBad in listOf("unknown", "", "33333333-3333")) {
                File(primaryRw).apply {
                    parentFile?.mkdirs()
                    writeText(staleBad)
                    setLastModified(prebootMs)
                }
                val checkPreboot = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRw)))
                assertEquals("preboot marker '$staleBad' should expire after reboot", ParkVerdict.CLEAR, AcquireEngineRunner.evaluateUhidParkCheck(checkPreboot))
                assertFalse("preboot marker '$staleBad' should be removed", File(primaryRw).exists())
            }
            // 时钟归零（1970）不误删
            File(primaryRw).apply {
                parentFile?.mkdirs()
                writeText("unknown\n")
                setLastModified(100_000L)
            }
            val checkEpochZero = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRw)))
            assertEquals(ParkVerdict.BLOCKED_PARKED, AcquireEngineRunner.evaluateUhidParkCheck(checkEpochZero))
            assertTrue("epoch-zero marker must NOT be deleted", File(primaryRw).isFile)
            File(primaryRw).delete()

            // 14) 大写 UUID 与小写 UUID 视为同一 boot（大小写无关）
            bootFile.writeText(BOOT_UUID_3.uppercase() + "\n")
            File(primaryRw).writeText(BOOT_UUID_3.lowercase() + "\n")
            val checkCase = runSh(rewrite(AcquireEngineRunner.buildUhidParkCheckCmd(primaryRw)))
            assertEquals(ParkVerdict.BLOCKED_PARKED, AcquireEngineRunner.evaluateUhidParkCheck(checkCase))
            assertTrue(File(primaryRw).isFile)
            File(primaryRw).delete()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sandbox_engineCleanupIsolationAndRunningBackgroundPreservation() {
        assumeTrue(File("/bin/sh").canExecute())
        val root = Files.createTempDirectory("dw-isolation-test").toFile()
        val lsPidFile = File(root, "lspriv.pid")
        try {
            val tmp = File(root, "tmp").apply { mkdirs() }
            // 预先放入刻意保留的 uhidroot/PARKED，验证 Chillet 和 LSPrivilege 清理绝不会击穿它
            val uhidGuard = File(tmp, "dw_engine/uhidroot/PARKED").apply {
                parentFile?.mkdirs()
                writeText("$BOOT_UUID_1\n")
            }

            // 1) LSPrivilege 正常退出只删 dw_engine/lspriv，必须保留 dw_engine/uhidroot/PARKED
            val lsWork = File(tmp, "dw_engine/lspriv").apply { mkdirs() }
            val fastLs = File(lsWork, "libdwlspriv.so").apply {
                writeText("#!/bin/sh\nexit 0\n")
                setExecutable(true)
            }
            val rFastLs = runSh(
                AcquireEngineRunner.buildLsPrivilegeCommand(fastLs.absolutePath, "")
                    .replace("/data/local/tmp", tmp.absolutePath),
            )
            assertEquals(0, rFastLs.exitCode)
            assertFalse("lspriv subdir should be removed on exit", lsWork.exists())
            assertTrue("uhidroot/PARKED must survive lspriv cleanup", uhidGuard.isFile)

            // 2) Chillet 退出（含 exit 6：KSU_LOADED 但 shell 侧 su 不可用）只删 dw_engine/chillet，必须保留 uhidroot/PARKED
            val chWork = File(tmp, "dw_engine/chillet").apply { mkdirs() }
            val fakeTimerPid = File(root, "timer6.pid")
            val fakeTimer = File(chWork, "timer").apply {
                writeText("#!/bin/sh\necho \$\$ > '${fakeTimerPid.absolutePath}'\necho 'KSU_LOADED'\nexec sleep 5\n")
                setExecutable(true)
            }
            val fakeConf = File(chWork, "conf/active.conf").apply {
                parentFile?.mkdirs()
                writeText("release=test\n")
            }
            val failSu = File(root, "fail-su").apply {
                writeText("#!/bin/sh\nexit 1\n")
                setExecutable(true)
            }
            try {
                val script = AcquireEngineRunner.chilletSupervisorScript(fakeTimer.absolutePath, fakeConf.absolutePath, "")
                    .replace("/data/local/tmp", tmp.absolutePath)
                    .replace("#!/system/bin/sh", "#!/bin/sh")
                    .replace("/system/bin/sh", "/bin/sh")
                    .replace("/system/bin/su", failSu.absolutePath)
                    .replace("setsid ", "")
                    .replace("\"_dw_wait1\"", "_dw_wait1")
                    .replace("while [ \"\$j\" -lt 10 ]; do", "while [ \"\$j\" -lt 1 ]; do")
                val runShFile = File(chWork, "run.sh").apply {
                    writeText(script)
                    setExecutable(true)
                }
                val rCh6 = runSh("/bin/sh '${runShFile.absolutePath}'")
                assertEquals("output: ${rCh6.stdout}\n${rCh6.stderr}", 6, rCh6.exitCode)
                assertTrue(rCh6.stdout.contains("退出码=6"))
                assertTrue(rCh6.stdout.contains("KSU_LOADED"))
                assertFalse("chillet subdir should be removed after KSU_LOADED", chWork.exists())
                assertTrue("uhidroot/PARKED must survive chillet cleanup", uhidGuard.isFile)
            } finally {
                runCatching {
                    val p = fakeTimerPid.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
                    if (p != null && p > 1) killPid(p)
                }
            }

            // 3) LSPrivilege 后台仍在跑时收到 SIGTERM：外层快速 143 退出，但保留 dw_engine/lspriv 不抽走运行时文件
            lsWork.mkdirs()
            val slowLs = File(lsWork, "libdwlspriv.so").apply {
                writeText("#!/bin/sh\necho \$\$ > '${lsPidFile.absolutePath}'\necho 'ls-started'\nsleep 3 >/dev/null 2>&1\n")
                setExecutable(true)
            }
            val lsState = File(lsWork, ".lsprivilege_root.sh").apply { writeText("#!/bin/sh\n") }
            val shPidFile = File(root, "ls-sh.pid")
            val lsTermCmd = "echo \$\$ > '${shPidFile.absolutePath}'; " +
                AcquireEngineRunner.buildLsPrivilegeCommand(slowLs.absolutePath, "")
                    .replace("/data/local/tmp", tmp.absolutePath)
            val proc = ProcessBuilder("/bin/sh", "-c", lsTermCmd).start()
            try {
                val line = proc.inputStream.bufferedReader().readLine()
                assertEquals("ls-started", line)
                val shPid = shPidFile.readText().trim().toLong()
                val t0 = System.nanoTime()
                runSh("kill -TERM $shPid")
                assertTrue(proc.waitFor(2, TimeUnit.SECONDS))
                assertEquals(143, proc.exitValue())
                assertTrue((System.nanoTime() - t0) / 1_000_000L < 800L)
                val bgPid = lsPidFile.readText().trim().toLong()
                assertTrue("background lspriv should still be alive", isPidAlive(bgPid))
                assertTrue("running lspriv workdir must NOT be deleted mid-flight", lsState.isFile)
            } finally {
                proc.destroyForcibly()
                proc.waitFor(2, TimeUnit.SECONDS)
                runCatching {
                    val p = lsPidFile.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
                    if (p != null && p > 1) killPid(p)
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sandbox_uhidrootFatalExit5ToolRc4AndLsprivKsuLogTail() {
        assumeTrue(File("/bin/sh").canExecute())
        val root = Files.createTempDirectory("dw-exit-test").toFile()
        try {
            val tmp = File(root, "tmp").apply { mkdirs() }
            val bootFile = File(root, "boot_id").apply { writeText("boot-exit-1\n") }
            val parkFile = File(root, "park/uhidroot-parked").absolutePath

            fun runUhidFakeTool(toolScript: String): ShellResult {
                val work = File(tmp, "dw_engine/uhidroot").apply { mkdirs() }
                File(work, "profile.json").writeText("{}\n")
                File(work, "late-load.sh").apply {
                    writeText("#!/bin/sh\nexit 0\n")
                    setExecutable(true)
                }
                File(work, "tool").apply {
                    writeText("#!/bin/sh\n$toolScript\n")
                    setExecutable(true)
                }
                val fakeSu = File(root, "fake-su").apply {
                    writeText("#!/bin/sh\nexit 0\n")
                    setExecutable(true)
                }
                val cmd = AcquireEngineRunner.buildUhidrootCommand("", parkFile)
                    .replace("/data/local/tmp", tmp.absolutePath)
                    .replace("/proc/sys/kernel/random/boot_id", bootFile.absolutePath)
                    .replace("/system/bin/su", fakeSu.absolutePath)
                    .replace("/proc/modules", File(root, "missing_modules").absolutePath)
                return runSh(cmd)
            }

            // 1) tool 退出 0 但 tool.log 出现 initialized still 0 -> 必须返回 5（严重异常，不按成功 4 放行）并打印 late-load.txt 尾部
            val rFatal = runUhidFakeTool(
                "echo 'run ts=1' > tool.log\n" +
                    "echo '[!] initialized still 0: leaving enforcing at 0' >> tool.log\n" +
                    "echo '[id] uid=0 attr=u:r:kernel:s0' > late-load.txt\n" +
                    "echo 'ksu-tail-marker' >> late-load.txt\n" +
                    "exit 0",
            )
            assertEquals("output: ${rFatal.stdout}\n${rFatal.stderr}", 5, rFatal.exitCode)
            assertTrue(rFatal.stdout.contains("ksu-tail-marker"))
            assertTrue(rFatal.stdout.contains("退出码=5"))

            // 2) tool 自身非零退出且恰为 rc=4 -> 不能返回 4 冒充成功，必须映射为 1，且未生成 late-load.txt 时不误报缺少 late-load.txt
            val rTool4 = runUhidFakeTool("echo 'preflight fail'\nexit 4")
            assertEquals("output: ${rTool4.stdout}\n${rTool4.stderr}", 1, rTool4.exitCode)
            assertFalse("rc!=0 should not emit bogus missing late-load.txt warning", rTool4.stdout.contains("未找到 late-load.txt"))

            // 3) LSPrivilege 失败时将 ksu.log 尾部回显到控制台，并清理暂存目录
            val lsWork = File(tmp, "dw_engine/lspriv").apply { mkdirs() }
            val fakeLsBin = File(lsWork, "libdwlspriv.so").apply {
                writeText(
                    "#!/bin/sh\n" +
                        "echo '[!] load_policy failed on test' > \"\$LSPRIVILEGE_KSU_LOG\"\n" +
                        "exit 2\n",
                )
                setExecutable(true)
            }
            val lsCmd = AcquireEngineRunner.buildLsPrivilegeCommand(fakeLsBin.absolutePath, "")
                .replace("/data/local/tmp", tmp.absolutePath)
            val rLs = runSh(lsCmd)
            assertEquals("output: ${rLs.stdout}\n${rLs.stderr}", 2, rLs.exitCode)
            assertTrue("expected ksu.log tail in stdout: ${rLs.stdout}", rLs.stdout.contains("load_policy failed on test"))
            assertFalse(File(tmp, "dw_engine").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sandbox_chilletHandlesSpacesInLogDirAndSuDomain() {
        assumeTrue(File("/bin/sh").canExecute())
        val root = Files.createTempDirectory("dw-chillet-space-test").toFile()
        val fakePid = File(root, "timer.pid")
        try {
            val tmp = File(root, "tmp").apply { mkdirs() }
            val spacedLogDir = File(root, "logs with space").apply { mkdirs() }
            val fakeBin = File(tmp, "dw_engine/chillet/timer").apply {
                parentFile?.mkdirs()
                writeText("#!/bin/sh\necho \$\$ > '${fakePid.absolutePath}'\necho 'KSU_LOADED'\nexec sleep 5\n")
                setExecutable(true)
            }
            val fakeConf = File(tmp, "dw_engine/chillet/conf/active.conf").apply {
                parentFile?.mkdirs()
                writeText("release=test\n")
            }
            val fakeSu = File(root, "su").apply {
                writeText("#!/bin/sh\necho 'uid=0(root) gid=0(root) context=u:r:su:s0'\nexit 0\n")
                setExecutable(true)
            }
            val script = AcquireEngineRunner.chilletSupervisorScript(
                fakeBin.absolutePath,
                fakeConf.absolutePath,
                spacedLogDir.absolutePath,
            ).replace("/data/local/tmp", tmp.absolutePath)
                .replace("#!/system/bin/sh", "#!/bin/sh")
                .replace("/system/bin/sh", "/bin/sh")
                .replace("/system/bin/su", fakeSu.absolutePath)
                .replace("setsid ", "")
            val runShFile = File(tmp, "dw_engine/chillet/run.sh").apply {
                writeText(script)
                setExecutable(true)
            }
            val r = runSh("/bin/sh '${runShFile.absolutePath}'")
            assertEquals("output: ${r.stdout}\n${r.stderr}", 0, r.exitCode)
            assertTrue(r.stdout.contains("KSU_READY") && r.stdout.contains("u:r:su:s0"))
            assertTrue(File(spacedLogDir, "chillet-timer.log").isFile)
            assertFalse(File(tmp, "dw_engine").exists())
        } finally {
            runCatching {
                val pid = fakePid.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
                if (pid != null && pid > 1) killPid(pid)
            }
            root.deleteRecursively()
        }
    }

    @Test
    fun sandbox_sigtermInterruptsWaitAndClosesPipesImmediately() {
        assumeTrue(File("/bin/sh").canExecute())
        val root = Files.createTempDirectory("dw-term-test").toFile()
        val pidFile = File(root, "fake-bin.pid")
        try {
            val tmp = File(root, "tmp").apply { mkdirs() }
            val logDir = File(root, "logs").apply { mkdirs() }
            val fakeBin = File(tmp, "dw_engine/chillet/timer").apply {
                parentFile?.mkdirs()
                writeText("#!/bin/sh\necho \$\$ > '${pidFile.absolutePath}'\nsleep 2 >/dev/null 2>&1\n")
                setExecutable(true)
            }
            val fakeConf = File(tmp, "dw_engine/chillet/conf/active.conf").apply {
                parentFile?.mkdirs()
                writeText("release=test\n")
            }
            val script = AcquireEngineRunner.chilletSupervisorScript(
                fakeBin.absolutePath,
                fakeConf.absolutePath,
                logDir.absolutePath,
            ).replace("/data/local/tmp", tmp.absolutePath)
                .replace("#!/system/bin/sh", "#!/bin/sh")
                .replace("/system/bin/sh", "/bin/sh")
                .replace("setsid ", "")
            val runShFile = File(tmp, "dw_engine/chillet/run.sh").apply {
                writeText(script)
                setExecutable(true)
            }
            val shPidFile = File(root, "sh.pid")
            val proc = ProcessBuilder(
                "/bin/sh",
                "-c",
                "echo \$\$ > '${shPidFile.absolutePath}'; exec /bin/sh '${runShFile.absolutePath}'",
            ).start()
            try {
                // 等待脚本进入 _dw_wait1 轮询（看到第一行输出即已装好 trap）
                val reader = proc.inputStream.bufferedReader()
                val firstLine = reader.readLine()
                assertTrue("expected fake-stage log, got: $firstLine", firstLine?.contains("fake 阶段") == true)
                val shPid = shPidFile.readText().trim().toLong()
                Thread.sleep(150)
                val t0 = System.nanoTime()
                // 直接发 SIGTERM（不经 JVM Process.destroy() 关闭包装流），真实检验管道 EOF 延迟
                runSh("kill -TERM $shPid")
                assertTrue("chillet supervisor must exit promptly on SIGTERM", proc.waitFor(2, TimeUnit.SECONDS))
                val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
                assertEquals(143, proc.exitValue())
                assertTrue("expected fast SIGTERM exit, took ${elapsedMs}ms", elapsedMs < 800L)
                // _dw_clean 已杀掉 _dw_sp，管道应立即 EOF 而非卡满 1s；
                // 但后台 timer 尚未完成/停驻且仍存活，因此必须保留 dw_engine/chillet 不抽走其运行时文件。
                assertEquals(null, reader.readLine())
                val eofMs = (System.nanoTime() - t0) / 1_000_000L
                assertTrue("expected prompt pipe EOF after SIGTERM, took ${eofMs}ms", eofMs < 800L)
                assertTrue("chillet workdir must stay while background timer is still running", File(tmp, "dw_engine/chillet").isDirectory)
            } finally {
                proc.destroyForcibly()
                proc.waitFor(2, TimeUnit.SECONDS)
                runCatching {
                    val childPid = pidFile.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
                    if (childPid != null && childPid > 1) killPid(childPid)
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sandbox_uhidrootSigtermWritesFallbackParkAndMergesStderr() {
        assumeTrue(File("/bin/sh").canExecute())
        val root = Files.createTempDirectory("dw-uhid-term-test").toFile()
        val toolPidFile = File(root, "tool.pid")
        try {
            val tmp = File(root, "tmp").apply { mkdirs() }
            val extRo = File(root, "ext-ro").apply { mkdirs() }
            val bootFile = File(root, "boot_id").apply { writeText("$BOOT_UUID_9\n") }
            val work = File(tmp, "dw_engine/uhidroot").apply { mkdirs() }
            File(work, "profile.json").writeText("{}\n")
            File(work, "late-load.sh").apply {
                writeText("#!/bin/sh\nexit 0\n")
                setExecutable(true)
            }
            File(work, "tool").apply {
                writeText(
                    "#!/bin/sh\n" +
                        "echo \$\$ > '${toolPidFile.absolutePath}'\n" +
                        "echo 'stderr-line' >&2\n" +
                        "echo 'tool-started'\n" +
                        "sleep 3 >/dev/null 2>&1\n",
                )
                setExecutable(true)
            }
            extRo.setWritable(false)
            try {
                val primaryRo = File(extRo, "uhidroot-parked").absolutePath
                val shPidFile = File(root, "uhid-sh.pid")
                val cmd = "echo \$\$ > '${shPidFile.absolutePath}'; " +
                    AcquireEngineRunner.buildUhidrootCommand("", primaryRo)
                        .replace("/data/local/tmp", tmp.absolutePath)
                        .replace("/proc/sys/kernel/random/boot_id", bootFile.absolutePath)
                val proc = ProcessBuilder("/bin/sh", "-c", cmd).start()
                try {
                    val outReader = proc.inputStream.bufferedReader()
                    // stderr 已通过 2>&1 合并进 stdout，两条输出都应在 stdout 可见
                    val l1 = outReader.readLine()
                    val l2 = outReader.readLine()
                    val combined = listOfNotNull(l1, l2).joinToString("\n")
                    assertTrue("expected merged stderr+stdout, got: $combined", combined.contains("stderr-line"))
                    assertTrue("expected tool-started, got: $combined", combined.contains("tool-started"))
                    val shPid = shPidFile.readText().trim().toLong()

                    val t0 = System.nanoTime()
                    runSh("kill -TERM $shPid")
                    assertTrue("uhidroot shell must exit promptly on SIGTERM", proc.waitFor(2, TimeUnit.SECONDS))
                    val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
                    assertEquals(143, proc.exitValue())
                    assertTrue("expected fast SIGTERM exit, took ${elapsedMs}ms", elapsedMs < 800L)
                    // 后台 tool 仍存活，但因已合并 2>&1，errorStream 在外层 shell 退出后应立即 EOF（不阻塞）
                    val tp = toolPidFile.readText().trim().toLong()
                    assertTrue("background tool should still be alive", isPidAlive(tp))
                    assertEquals(-1, proc.errorStream.read())
                    val errEofMs = (System.nanoTime() - t0) / 1_000_000L
                    assertTrue("expected immediate stderr EOF, took ${errEofMs}ms", errEofMs < 800L)
                    // 后台 tool 仍在运行，必须保留其工作目录（含 late-load.sh / tool）不抽走脚下文件，同时立即写好 fallback PARKED 护栏。
                    assertTrue("running tool workdir must be preserved on SIGTERM", File(work, "late-load.sh").isFile)
                    val fallback = File(tmp, ".dw_uhidroot_parked")
                    assertTrue("fallback park file must exist when external dir is unwritable", fallback.isFile)
                    assertEquals(BOOT_UUID_9, fallback.readText().trim())
                } finally {
                    proc.destroyForcibly()
                    proc.waitFor(2, TimeUnit.SECONDS)
                    runCatching {
                        val tp = toolPidFile.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
                        if (tp != null && tp > 1) killPid(tp)
                    }
                }
            } finally {
                extRo.setWritable(true)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sandbox_chilletParkedBranchesDistinguishLateLoadResult() {
        assumeTrue(File("/bin/sh").canExecute())

        fun runCase(scriptBody: String, expectExit: Int, expectOutput: String) {
            val root = Files.createTempDirectory("dw-chillet-park-test").toFile()
            val fakePid = File(root, "timer.pid")
            try {
                val tmp = File(root, "tmp").apply { mkdirs() }
                val logDir = File(root, "logs").apply { mkdirs() }
                val fakeBin = File(tmp, "dw_engine/chillet/timer").apply {
                    parentFile?.mkdirs()
                    writeText("#!/bin/sh\necho \$\$ > '${fakePid.absolutePath}'\n" + scriptBody)
                    setExecutable(true)
                }
                val fakeConf = File(tmp, "dw_engine/chillet/conf/active.conf").apply {
                    parentFile?.mkdirs()
                    writeText("release=test\n")
                }
                val fakeSu = File(root, "su").apply {
                    writeText("#!/bin/sh\necho 'uid=0(root) context=u:r:ksu:s0'\nexit 0\n")
                    setExecutable(true)
                }
                val script = AcquireEngineRunner.chilletSupervisorScript(
                    fakeBin.absolutePath,
                    fakeConf.absolutePath,
                    logDir.absolutePath,
                ).replace("/data/local/tmp", tmp.absolutePath)
                    .replace("#!/system/bin/sh", "#!/bin/sh")
                    .replace("/system/bin/sh", "/bin/sh")
                    .replace("/system/bin/su", fakeSu.absolutePath)
                    .replace("setsid ", "")
                val runShFile = File(tmp, "dw_engine/chillet/run.sh").apply {
                    writeText(script)
                    setExecutable(true)
                }
                val t0 = System.nanoTime()
                val r = runSh("/bin/sh '${runShFile.absolutePath}'")
                val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
                assertEquals("output: ${r.stdout}\n${r.stderr}", expectExit, r.exitCode)
                assertTrue("expected '$expectOutput' in: ${r.stdout}", r.stdout.contains(expectOutput))
                assertTrue("parked branch must stop polling early, took ${elapsedMs}ms", elapsedMs < 4000L)
                // 监督器退出后暂存已清，timer 仍常驻（由测试负责按 PID 结束）
                assertFalse(File(tmp, "dw_engine").exists())
            } finally {
                runCatching {
                    val pid = fakePid.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
                    if (pid != null && pid > 1) killPid(pid)
                }
                root.deleteRecursively()
            }
        }

        // 植入失败后常驻：日志只有 parking without reap、没有 late-load 结果行 -> 立即判失败（不再盲等 8 分钟）
        runCase(
            "echo 'fake: child did not reach euid 0'\necho '[!] fake -- parking without reap (zombie held)'\nexec sleep 5\n",
            4,
            "植入失败后常驻",
        )
        // late-load 非 0 失败后常驻（且无 KSU_MISSING）-> 绝不能误判为已加载，必须 exit 4
        runCase(
            "echo '[ksu] late-load rc=1'\necho '[!] fake -- parking without reap (zombie held)'\nexec sleep 5\n",
            4,
            "植入失败后常驻",
        )
        // late-load rc=10 也不能被 rc=0 前缀误匹配
        runCase(
            "echo '[ksu] late-load rc=10'\necho '[!] fake -- parking without reap (zombie held)'\nexec sleep 5\n",
            4,
            "植入失败后常驻",
        )
        // KSU_STALE（已加载模块 UAPI 不兼容）+ parking -> exit 3
        runCase(
            "echo '[ksu] loaded module is incompatible'\necho 'KSU_STALE'\necho '[!] fake -- parking without reap (zombie held)'\nexec sleep 5\n",
            3,
            "UAPI 版本与当前管理器不兼容",
        )
        // PRELOADED=1（无 late-load rc= 行，直接 KSU_LOADED）+ parking -> 正常校验 su 并成功
        runCase(
            "echo 'KSU_LOADED'\necho '[!] fake -- parking without reap (zombie held)'\nexec sleep 5\n",
            0,
            "KSU_READY",
        )
        // 植入成功并常驻：有 [ksu] late-load rc=0 兜底 -> 视为已 late-load，继续 su 校验并成功
        runCase(
            "echo '[ksu] late-load rc=0'\necho '[!] fake -- parking without reap (zombie held)'\nexec sleep 5\n",
            0,
            "KSU_READY",
        )
    }

    @Test
    fun ksupParseAndMatchTargets() {
        val json = """
            {"targets":[
              {"target":"rodin","variant":"rodin_unknown","fingerprint":"unknown","device":"rodin","lib":"libdwksup_rodin.so"},
              {"target":"caiman","variant":"v1","fingerprint":"google/caiman/caiman:17/X/1:user/release-keys","device":"caiman","lib":"libdwksup_caiman.so"},
              {"target":"evil","variant":"v","fingerprint":"fp","device":"d","lib":"../evil.so"},
              {"target":"evil2","variant":"v","fingerprint":"fp","device":"d","lib":"libdwksup_x.so; rm -rf /"},
              {"target":"","variant":"v","fingerprint":"fp","device":"d","lib":"libdwksup_a.so"},
              {"target":"dup1","variant":"v","fingerprint":"DUP-FP","device":"d","lib":"libdwksup_dup1.so"},
              {"target":"dup2","variant":"v","fingerprint":"dup-fp","device":"d","lib":"libdwksup_dup2.so"}
            ]}
        """.trimIndent()
        val targets = AcquireEngineRunner.parseKsupIndex(json)
        // fingerprint=unknown 的参考目标（rodin/beryl）一律不进入候选，杜绝按设备代号盲跑
        assertEquals(listOf("caiman", "dup1", "dup2"), targets.map { it.target })
        assertTrue(AcquireEngineRunner.parseKsupIndex("{oops").isEmpty())
        assertTrue(AcquireEngineRunner.parseKsupIndex("{\"targets\":[]}").isEmpty())

        val fp = "google/caiman/caiman:17/X/1:user/release-keys"
        // 仅精确指纹匹配（忽略大小写）
        val m1 = AcquireEngineRunner.matchKsupTarget(targets, fp.uppercase())!!
        assertEquals("caiman", m1.target)
        // 指纹未知/缺失/unknown 一律不命中：不做设备代号或模糊回退
        assertNull(AcquireEngineRunner.matchKsupTarget(targets, "unknown"))
        assertNull(AcquireEngineRunner.matchKsupTarget(targets, ""))
        assertNull(AcquireEngineRunner.matchKsupTarget(targets, "  "))
        // 重复指纹直接拒绝；无命中返回 null
        assertNull(AcquireEngineRunner.matchKsupTarget(targets, "dup-fp"))
        assertNull(AcquireEngineRunner.matchKsupTarget(targets, "other-fp"))
    }

    @Test
    fun ksupGuardCheckVerdictsAndCommand() {
        val cmd = AcquireEngineRunner.buildKsupGuardCheckCmd("/ext/files/ksupreload-attempted")
        assertTrue(cmd.contains("'/ext/files/ksupreload-attempted'"))
        assertTrue(cmd.contains("'${AcquireEngineRunner.KSUP_GUARD_FALLBACK}'"))
        val fallbackOnly = AcquireEngineRunner.buildKsupGuardCheckCmd(AcquireEngineRunner.KSUP_GUARD_FALLBACK)
        val occurrences = Regex(Regex.escape("'${AcquireEngineRunner.KSUP_GUARD_FALLBACK}'"))
            .findAll(fallbackOnly).count()
        assertEquals(1, occurrences)

        fun eval(r: ShellResult) = AcquireEngineRunner.evaluateKsupGuardCheck(r)
        assertEquals(KsupGuardVerdict.CLEAR, eval(ShellResult(0, "BOOT=$BOOT_UUID_1\n", "")))
        assertEquals(KsupGuardVerdict.CLEAR, eval(ShellResult(0, "BOOT=$BOOT_UUID_2\nATTEMPT=$BOOT_UUID_1\n", "")))
        assertEquals(KsupGuardVerdict.CLEAR, eval(ShellResult(0, "BOOT=\n", "")))
        assertEquals(KsupGuardVerdict.BLOCKED_ATTEMPTED, eval(ShellResult(0, "BOOT=$BOOT_UUID_1\nATTEMPT=$BOOT_UUID_1\n", "")))
        assertEquals(KsupGuardVerdict.BLOCKED_ATTEMPTED, eval(ShellResult(0, "BOOT=$BOOT_UUID_1\nATTEMPT=${BOOT_UUID_1.uppercase()}\n", "")))
        assertEquals(KsupGuardVerdict.BLOCKED_ATTEMPTED, eval(ShellResult(0, "BOOT=\nATTEMPT=$BOOT_UUID_1\n", "")))
        assertEquals(KsupGuardVerdict.BLOCKED_ATTEMPTED, eval(ShellResult(0, "BOOT=not-a-uuid\nATTEMPT=$BOOT_UUID_1\n", "")))
        for (bad in listOf("UNREADABLE=/x/g", "EMPTY=/x/g", "INVALID=/x/g", "ATTEMPT=unknown", "ATTEMPT=", "ATTEMPT=11111111-1111")) {
            assertEquals(bad, KsupGuardVerdict.BLOCKED_ATTEMPTED, eval(ShellResult(0, "BOOT=$BOOT_UUID_1\n$bad\n", "")))
        }
        assertEquals(KsupGuardVerdict.BLOCKED_CHECK_ERROR, eval(ShellResult(-1, "", "", timedOut = true)))
        assertEquals(KsupGuardVerdict.BLOCKED_CHECK_ERROR, eval(ShellResult(1, "", "sh error", timedOut = false)))
    }

    @Test
    fun ksupCommandBuilderHardenedSemantics() {
        val c = AcquireEngineRunner.buildKsupreloadCommand("/ext/files/ksupreload-attempted", "/ext/files/engine-logs")
        assertTrue(c.contains("KSUD_SKIP_WRITE=1 KSUD_LATE_LOAD=1 KSUD_ALLOW_SHELL=1 KSUD_STAGE_EARLY=0"))
        assertTrue(c.contains("KSUD_PACKAGE='com.dirtywrap.app'"))
        assertTrue(c.contains("KSUD_DST='/data/local/tmp/dw_engine/ksupreload/ksud'"))
        assertTrue(c.contains("KSUD_LOG='/data/local/tmp/dw_engine/ksupreload/ksud.preload.log'"))
        assertTrue(c.contains("LD_PRELOAD='/data/local/tmp/dw_engine/ksupreload/preload.so'"))
        assertTrue(c.contains("/system/bin/toybox id"))
        val preloadIdx = c.indexOf("LD_PRELOAD=")
        val stageIdx = c.indexOf("stage files missing or unreadable")
        val guardIdx = c.indexOf("无法写入本次开机尝试护栏")
        assertTrue(stageIdx in 1 until guardIdx)
        assertTrue(guardIdx in 1 until preloadIdx)
        // 触发前预热 SELinux status 页，避免 selinux_hide 首次加载后不再重试
        assertTrue(c.contains("cat /sys/fs/selinux/status >/dev/null 2>&1 || true;"))
        val preheatIdx = c.indexOf("cat /sys/fs/selinux/status")
        assertTrue(preheatIdx in 1 until preloadIdx)
        // 护栏必须先成功写入再触发 preload；写不进直接 7 退出
        assertTrue(c.contains("mkdir -p '/ext/files'"))
        assertTrue(c.contains("'${AcquireEngineRunner.KSUP_GUARD_FALLBACK}'"))
        assertTrue(c.contains("exit 7"))
        // 不能把 toybox 的 rc 当成功：合并轮询 /proc/modules 与 su 实测，su 返回 uid=0 才算成功
        assertTrue(c.contains("grep -q '^kernelsu ' /proc/modules"))
        assertTrue(c.contains("u:r:ksu:s0"))
        assertTrue(c.contains("KSU_READY"))
        assertTrue(c.contains("exit 4"))
        assertTrue(c.contains("exit 6"))
        assertTrue(c.contains("while [ \"\$i\" -lt 30 ]"))
        assertTrue(c.contains("if [ \"\$rc\" -ne 0 ] && [ \"\$i\" -ge 1 ] && ! _dw_ksud_alive; then break; fi;"))
        assertFalse(c.contains("继续以 su 实测为准"))
        // 等待后台 ll_ksud_inst / ksud late-load 结束再复测并回显日志：先用零 fork 的 read 过滤 comm，再锚定 cmdline 开头
        assertTrue(c.contains("read -r _dw_cm < \"\$_dw_kd/comm\""))
        assertTrue(c.contains("[ \"\$_dw_cm\" = ll_ksud_inst ] && return 0;"))
        assertTrue(c.contains("[ \"\$_dw_cm\" = ksud ]"))
        assertTrue(c.contains("'ksud late-load '*com.dirtywrap.app*"))
        assertFalse(c.contains("*ksud*late-load*"))
        assertTrue(c.contains("while _dw_ksud_alive && [ \"\$j\" -lt 15 ]"))
        val jLoopIdx = c.indexOf("while _dw_ksud_alive && [ \"\$j\" -lt 15 ]")
        val finalRecheckIdx = c.indexOf("if [ \"\$ok\" -ne 1 ]; then", jLoopIdx)
        assertTrue("expected final su/modules recheck after ksud wait loop", finalRecheckIdx > jLoopIdx)
        // 清理：防重入、复制 ksud 日志、toybox 或后台 ksud late-load 存活时不删 workdir、只删自己的子目录
        assertTrue(c.contains("_DW_CLEANED"))
        assertTrue(c.contains("ksupreload-ksud.log"))
        assertTrue(c.contains("if [ -n \"\$tp\" ] && kill -0 \"\$tp\" 2>/dev/null; then return 0; fi;"))
        assertTrue(c.contains("if _dw_ksud_alive; then return 0; fi;"))
        assertTrue(c.contains("rmdir '/data/local/tmp/dw_engine'"))
        assertFalse(c.contains("rm -rf '/data/local/tmp/dw_engine'"))
        // 日志目录为空时不应生成 cp 到空路径的片段
        val noLog = AcquireEngineRunner.buildKsupreloadCommand(AcquireEngineRunner.KSUP_GUARD_FALLBACK, "")
        assertFalse(noLog.contains("ksupreload-ksud.log"))
        // 主护栏就是回退路径时，不应重复写两次回退文件
        val fbCount = Regex(Regex.escape("> '${AcquireEngineRunner.KSUP_GUARD_FALLBACK}'")).findAll(noLog).count()
        assertEquals(1, fbCount)
    }

    @Test
    fun sandbox_ksupGuardCheckInRealShell() {
        assumeTrue(File("/bin/sh").canExecute())
        val root = Files.createTempDirectory("dw-ksup-test").toFile()
        try {
            val tmp = File(root, "tmp").apply { mkdirs() }
            val extDir = File(root, "ext").apply { mkdirs() }
            val bootFile = File(root, "boot_id").apply { writeText("$BOOT_UUID_1\n") }
            val uptimeFile = File(root, "uptime").apply { writeText("300.00 100.00\n") }
            fun rewrite(cmd: String): String = cmd
                .replace("/data/local/tmp", tmp.absolutePath)
                .replace("/proc/sys/kernel/random/boot_id", bootFile.absolutePath)
                .replace("/proc/uptime", uptimeFile.absolutePath)
            val primary = File(extDir, "ksupreload-attempted")
            val fallback = File(tmp, ".dw_ksupreload_attempted")
            fun check() = AcquireEngineRunner.evaluateKsupGuardCheck(
                runSh(rewrite(AcquireEngineRunner.buildKsupGuardCheckCmd(primary.absolutePath))),
            )
            // 1) 无护栏 -> CLEAR
            assertEquals(KsupGuardVerdict.CLEAR, check())
            // 2) 回退路径存在同 boot 尝试 -> BLOCKED 且不删除
            fallback.writeText("$BOOT_UUID_1\n")
            assertEquals(KsupGuardVerdict.BLOCKED_ATTEMPTED, check())
            assertTrue(fallback.isFile)
            // 3) 重启（新 boot_id）-> CLEAR 且清理旧的合法 UUID 护栏
            bootFile.writeText("$BOOT_UUID_2\n")
            assertEquals(KsupGuardVerdict.CLEAR, check())
            assertFalse(fallback.exists())
            // 4) 外部目录护栏为当前 boot -> BLOCKED
            primary.writeText("$BOOT_UUID_2\n")
            assertEquals(KsupGuardVerdict.BLOCKED_ATTEMPTED, check())
            // 5) 本次开机内的空文件/非法内容 -> 保守 BLOCKED
            primary.writeText("")
            assertEquals(KsupGuardVerdict.BLOCKED_ATTEMPTED, check())
            primary.writeText("not-a-uuid\n")
            assertEquals(KsupGuardVerdict.BLOCKED_ATTEMPTED, check())
            // 6) 异常旧文件（mtime 早于本次开机）在重启后可自动清理 -> CLEAR
            assertTrue(primary.setLastModified(System.currentTimeMillis() - 3_600_000L))
            bootFile.writeText("$BOOT_UUID_3\n")
            assertEquals(KsupGuardVerdict.CLEAR, check())
            assertFalse(primary.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sandbox_ksupCommandExecutionAndCleanup() {
        assumeTrue(File("/bin/sh").canExecute())
        val root = Files.createTempDirectory("dw-ksup-exec-test").toFile()
        try {
            val tmp = File(root, "tmp").apply { mkdirs() }
            val extDir = File(root, "ext").apply { mkdirs() }
            val logDir = File(root, "logs").apply { mkdirs() }
            val fakeProc = File(root, "proc").apply { mkdirs() }
            val bootFile = File(root, "boot_id").apply { writeText("$BOOT_UUID_1\n") }
            val modulesFile = File(root, "modules").apply { writeText("") }
            val selinuxStatus = File(root, "selinux_status").apply { writeText("ok\n") }
            val toybox = File(root, "fake-toybox")
            val fakeSu = File(root, "fake-su")
            val primaryGuard = File(extDir, "ksupreload-attempted")
            // 放入一个无关的 uhidroot/PARKED，验证 ksupreload 清理只删自己的子目录
            val uhidGuard = File(tmp, "dw_engine/uhidroot/PARKED").apply {
                parentFile?.mkdirs()
                writeText("$BOOT_UUID_1\n")
            }

            fun stageKsup() {
                val ksupDir = File(tmp, "dw_engine/ksupreload").apply { mkdirs() }
                File(ksupDir, "ksud").apply {
                    writeText("#!/bin/sh\nexit 0\n")
                    setExecutable(true)
                }
                File(ksupDir, "preload.so").writeText("dummy")
            }

            fun writeExec(file: File, body: String) {
                file.writeText("#!/bin/sh\n$body\n")
                file.setExecutable(true)
            }

            fun buildRewrittenCmd(guard: String = primaryGuard.absolutePath, logs: String = logDir.absolutePath): String =
                AcquireEngineRunner.buildKsupreloadCommand(guard, logs)
                    .replace("/data/local/tmp", tmp.absolutePath)
                    .replace("/proc/sys/kernel/random/boot_id", bootFile.absolutePath)
                    .replace("/proc/modules", modulesFile.absolutePath)
                    .replace("/proc/[0-9]*", "${fakeProc.absolutePath}/[0-9]*")
                    .replace("/sys/fs/selinux/status", selinuxStatus.absolutePath)
                    .replace("/system/bin/toybox", toybox.absolutePath)
                    .replace("/system/bin/su", fakeSu.absolutePath)
                    // macOS dyld 遇到非 Mach-O 的 LD_PRELOAD 会忽略但避免干扰，去掉 LD_PRELOAD= 前缀仅保留环境变量测试流程
                    .replace("LD_PRELOAD=", "DW_TEST_PRELOAD=")

            // 1) 暂存文件缺失时在写护栏前即 exit 1，不白白消耗本 boot 的一次机会
            File(tmp, "dw_engine/ksupreload").mkdirs()
            primaryGuard.delete()
            val rMissingStage = runSh(buildRewrittenCmd())
            assertEquals(1, rMissingStage.exitCode)
            assertFalse("guard must NOT be written when stage files are missing", primaryGuard.exists())

            // 2) boot_id 非法 -> exit 7，且绝不执行 toybox
            stageKsup()
            bootFile.writeText("not-a-uuid\n")
            val ranMarker = File(root, "toybox-ran")
            writeExec(toybox, "touch '${ranMarker.absolutePath}'; exit 0")
            writeExec(fakeSu, "exit 1")
            val rBadBoot = runSh(buildRewrittenCmd())
            assertEquals(7, rBadBoot.exitCode)
            assertFalse("toybox must NOT run when boot_id is invalid", ranMarker.exists())
            assertFalse(primaryGuard.exists())
            bootFile.writeText("$BOOT_UUID_1\n")

            // 2b) 护栏写入失败（主路径父级被普通文件占位、回退路径被目录占位）-> exit 7；
            //     绝不执行 toybox、不留残留护栏、stderr 不泄露 sh 重定向报错（重定向失败必须被 2>/dev/null 吞掉）
            val guardParentFile = File(root, "guard-parent-is-file").apply { writeText("x") }
            val impossibleGuard = File(guardParentFile, "ksupreload-attempted")
            val fallbackGuard = File(tmp, ".dw_ksupreload_attempted").apply { mkdirs() }
            stageKsup()
            ranMarker.delete()
            writeExec(toybox, "touch '${ranMarker.absolutePath}'; exit 0")
            val rGuardFail = runSh(buildRewrittenCmd(guard = impossibleGuard.absolutePath))
            assertEquals("output: ${rGuardFail.stdout}\n${rGuardFail.stderr}", 7, rGuardFail.exitCode)
            assertTrue("stderr must stay clean: ${rGuardFail.stderr}", rGuardFail.stderr.isEmpty())
            assertFalse("toybox must NOT run when guard cannot be written", ranMarker.exists())
            assertFalse(impossibleGuard.exists())
            fallbackGuard.delete()
            guardParentFile.delete()

            // 3) 正常成功：假 /proc 里存在一个带 ksud/late-load/com.dirtywrap.app 字样的 sh 进程，
            //    _dw_ksud_alive 必须不误匹配它（不会白等 15s），su 就绪即 exit 0、回显日志、清理 KSUP_HOME、保留 uhidroot
            //    另放入两个 SELinux 下不可读的进程目录：无 comm 的 77777、cmdline 不可读的 ksud 77778，扫描时必须静默跳过
            File(fakeProc, "77777").mkdirs()
            File(fakeProc, "77778").apply {
                mkdirs()
                File(this, "comm").writeText("ksud\n")
            }
            val decoyProc = File(fakeProc, "4242").apply { mkdirs() }
            File(decoyProc, "comm").writeText("sh\n")
            File(decoyProc, "cmdline").writeBytes("sh\u0000-c\u0000ksud late-load --package-name com.dirtywrap.app\u0000".toByteArray())
            stageKsup()
            writeExec(toybox, "echo 'preload-ok-marker' > \"\$KSUD_LOG\"\nexit 0")
            writeExec(fakeSu, "echo 'uid=0(root) gid=0(root) context=u:r:ksu:s0'\nexit 0")
            val tOk0 = System.nanoTime()
            val rOk = runSh(buildRewrittenCmd())
            val okMs = (System.nanoTime() - tOk0) / 1_000_000L
            assertEquals("output: ${rOk.stdout}\n${rOk.stderr}", 0, rOk.exitCode)
            assertTrue("stderr must stay clean when /proc/<pid>/comm|cmdline unreadable: ${rOk.stderr}", rOk.stderr.isEmpty())
            assertTrue("decoy sh process must not stall ksud wait, took ${okMs}ms", okMs < 3000L)
            assertTrue(rOk.stdout.contains("KSU_READY"))
            assertTrue(rOk.stdout.contains("preload-ok-marker"))
            assertEquals(BOOT_UUID_1, primaryGuard.readText().trim())
            assertTrue(File(logDir, "ksupreload-ksud.log").readText().contains("preload-ok-marker"))
            assertFalse("KSUP_HOME should be cleaned on exit", File(tmp, "dw_engine/ksupreload").exists())
            assertTrue("uhidroot/PARKED must survive ksupreload cleanup", uhidGuard.isFile)
            primaryGuard.delete()

            // 4) /proc/modules 出现 kernelsu 但 shell 侧 su 被拒 -> exit 6
            stageKsup()
            modulesFile.writeText("kernelsu 123456 0 - Live 0x0\n")
            writeExec(toybox, "exit 0")
            writeExec(fakeSu, "exit 1")
            val rModOnly = runSh(buildRewrittenCmd().replace("while [ \"\$i\" -lt 30 ]; do", "while [ \"\$i\" -lt 1 ]; do"))
            assertEquals("output: ${rModOnly.stdout}\n${rModOnly.stderr}", 6, rModOnly.exitCode)
            assertTrue(rModOnly.stdout.contains("退出码=6"))
            assertFalse(File(tmp, "dw_engine/ksupreload").exists())
            modulesFile.writeText("")
            primaryGuard.delete()

            // 5) preload 进程 rc!=0 且无后台 ksud 存活 -> 只给 1 轮宽限提前失败（不盲等 30s），exit 4
            stageKsup()
            writeExec(toybox, "exit 2")
            writeExec(fakeSu, "exit 1")
            val tFail0 = System.nanoTime()
            val rEarlyFail = runSh(buildRewrittenCmd())
            val earlyFailMs = (System.nanoTime() - tFail0) / 1_000_000L
            assertEquals("output: ${rEarlyFail.stdout}\n${rEarlyFail.stderr}", 4, rEarlyFail.exitCode)
            assertTrue("rc!=0 without live ksud should fail fast, took ${earlyFailMs}ms", earlyFailMs < 4000L)
            assertTrue(rEarlyFail.stdout.contains("rc=2"))
            primaryGuard.delete()

            // 6a) preload rc!=0 但后台 ksud late-load 仍在运行：i=1 时不得提前判死，等 ksud 完成并使 su 就绪后在主循环内 exit 0
            stageKsup()
            val suReadyFlag = File(root, "su-ready-flag").apply { delete() }
            val fakeKsudProc = File(fakeProc, "99999")
            writeExec(
                toybox,
                "mkdir -p '${fakeKsudProc.absolutePath}'\n" +
                    "echo ksud > '${fakeKsudProc.absolutePath}/comm'\n" +
                    "printf 'ksud\\0late-load\\0--allow-shell\\0--package-name\\0com.dirtywrap.app\\0' > '${fakeKsudProc.absolutePath}/cmdline'\n" +
                    "( sleep 2; touch '${suReadyFlag.absolutePath}'; rm -rf '${fakeKsudProc.absolutePath}' ) >/dev/null 2>&1 &\n" +
                    "exit 2",
            )
            writeExec(
                fakeSu,
                "if [ -f '${suReadyFlag.absolutePath}' ]; then echo 'uid=0(root) context=u:r:ksu:s0'; exit 0; fi; exit 1",
            )
            val rRc2AliveSuccess = runSh(buildRewrittenCmd())
            assertEquals("output: ${rRc2AliveSuccess.stdout}\n${rRc2AliveSuccess.stderr}", 0, rRc2AliveSuccess.exitCode)
            assertTrue(rRc2AliveSuccess.stdout.contains("KSU_READY"))
            assertFalse(File(tmp, "dw_engine/ksupreload").exists())
            primaryGuard.delete()

            // 6b) 主循环次数耗尽时后台 ksud 仍在运行，在 j 等待循环期间才完成并使 su 就绪 -> 必须经最终复测 exit 0
            stageKsup()
            suReadyFlag.delete()
            fakeKsudProc.deleteRecursively()
            val rLateSuccess = runSh(buildRewrittenCmd().replace("while [ \"\$i\" -lt 30 ]; do", "while [ \"\$i\" -lt 1 ]; do"))
            assertEquals("output: ${rLateSuccess.stdout}\n${rLateSuccess.stderr}", 0, rLateSuccess.exitCode)
            assertTrue(rLateSuccess.stdout.contains("KSU_READY"))
            assertFalse(File(tmp, "dw_engine/ksupreload").exists())
            primaryGuard.delete()

            // 7) 后台 ksud 或尚未 exec ksud 的 ll_ksud_inst 超过等待上限仍存活时，_dw_clean 必须保留 KSUP_HOME
            stageKsup()
            val stuckKsud = File(fakeProc, "88888").apply { mkdirs() }
            File(stuckKsud, "comm").writeText("ksud\n")
            File(stuckKsud, "cmdline").writeBytes("ksud\u0000late-load\u0000--allow-shell\u0000--package-name\u0000com.dirtywrap.app\u0000".toByteArray())
            writeExec(toybox, "exit 0")
            writeExec(fakeSu, "echo 'uid=0(root) context=u:r:ksu:s0'\nexit 0")
            val rStuck = runSh(buildRewrittenCmd().replace("[ \"\$j\" -lt 15 ]", "[ \"\$j\" -lt 1 ]"))
            assertEquals("output: ${rStuck.stdout}\n${rStuck.stderr}", 0, rStuck.exitCode)
            assertTrue("KSUP_HOME/ksud must be preserved while ksud late-load is still alive", File(tmp, "dw_engine/ksupreload/ksud").isFile)
            stuckKsud.deleteRecursively()
            primaryGuard.delete()

            stageKsup()
            val stuckInst = File(fakeProc, "88889").apply { mkdirs() }
            File(stuckInst, "comm").writeText("ll_ksud_inst\n")
            File(stuckInst, "cmdline").writeBytes("/system/bin/toybox\u0000id\u0000".toByteArray())
            val rStuckInst = runSh(buildRewrittenCmd().replace("[ \"\$j\" -lt 15 ]", "[ \"\$j\" -lt 1 ]"))
            assertEquals("output: ${rStuckInst.stdout}\n${rStuckInst.stderr}", 0, rStuckInst.exitCode)
            assertTrue("KSUP_HOME/ksud must be preserved while ll_ksud_inst is still alive", File(tmp, "dw_engine/ksupreload/ksud").isFile)
            stuckInst.deleteRecursively()
            primaryGuard.delete()

            // 8) 运行中收到 SIGTERM：外层快速 143 退出，且保留 KSUP_HOME
            stageKsup()
            val bgPidFile = File(root, "ksup-bg.pid")
            val shPidFile = File(root, "ksup-sh.pid")
            writeExec(toybox, "echo \$\$ > '${bgPidFile.absolutePath}'\necho 'ksup-started'\nsleep 3 >/dev/null 2>&1")
            val termCmd = "echo \$\$ > '${shPidFile.absolutePath}'; " + buildRewrittenCmd()
            val proc = ProcessBuilder("/bin/sh", "-c", termCmd).start()
            try {
                val reader = proc.inputStream.bufferedReader()
                var sawStarted = false
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.contains("ksup-started")) {
                        sawStarted = true
                        break
                    }
                }
                assertTrue("expected ksup-started", sawStarted)
                val shPid = shPidFile.readText().trim().toLong()
                val tTerm = System.nanoTime()
                runSh("kill -TERM $shPid")
                assertTrue(proc.waitFor(2, TimeUnit.SECONDS))
                val termMs = (System.nanoTime() - tTerm) / 1_000_000L
                assertEquals(143, proc.exitValue())
                assertTrue("expected fast SIGTERM exit, took ${termMs}ms", termMs < 800L)
                assertTrue("KSUP_HOME must stay while preload toybox is still running", File(tmp, "dw_engine/ksupreload/ksud").isFile)
            } finally {
                proc.destroyForcibly()
                proc.waitFor(2, TimeUnit.SECONDS)
                runCatching {
                    val p = bgPidFile.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
                    if (p != null && p > 1) killPid(p)
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun isPidAlive(pid: Long): Boolean = runSh("kill -0 $pid 2>/dev/null").exitCode == 0

    @Test
    fun sandbox_ksupCommandsPassShSyntaxCheck() {
        assumeTrue(File("/bin/sh").canExecute())
        val cmds = listOf(
            AcquireEngineRunner.buildKsupGuardCheckCmd("/ext/files/ksupreload-attempted"),
            AcquireEngineRunner.buildKsupreloadCommand("/ext/files/ksupreload-attempted", "/ext/files/engine-logs"),
            AcquireEngineRunner.buildKsupreloadCommand(AcquireEngineRunner.KSUP_GUARD_FALLBACK, ""),
            AcquireEngineRunner.stagingCleanupCmd("/ext/files/uhidroot-parked"),
        )
        for ((i, cmd) in cmds.withIndex()) {
            val p = ProcessBuilder("/bin/sh", "-n").redirectErrorStream(true).start()
            p.outputStream.bufferedWriter().use { it.write(cmd) }
            assertTrue("sh -n timeout on cmd#$i", p.waitFor(10, TimeUnit.SECONDS))
            val out = p.inputStream.bufferedReader().readText()
            assertEquals("cmd#$i syntax error: $out", 0, p.exitValue())
        }
    }

    private fun killPid(pid: Long) {
        runSh("kill -9 $pid 2>/dev/null; true")
    }

    private fun runSh(cmd: String): ShellResult {
        val p = ProcessBuilder("/bin/sh", "-c", cmd).start()
        val ok = p.waitFor(10, TimeUnit.SECONDS)
        if (!ok) {
            p.destroyForcibly()
            return ShellResult(-1, "", "timeout", timedOut = true)
        }
        val stdout = p.inputStream.bufferedReader().readText()
        val stderr = p.errorStream.bufferedReader().readText()
        return ShellResult(p.exitValue(), stdout, stderr, timedOut = false)
    }
}

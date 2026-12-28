package com.dirtywrap.app.core

import com.dirtywrap.app.core.AcquireEngineRunner.ParkVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private fun isPidAlive(pid: Long): Boolean = runSh("kill -0 $pid 2>/dev/null").exitCode == 0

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

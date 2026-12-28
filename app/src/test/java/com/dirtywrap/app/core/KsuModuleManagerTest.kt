package com.dirtywrap.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KsuModuleManagerTest {

    @Test
    fun isValidModuleId_rejectsUnsafePaths() {
        assertTrue(KsuModuleManager.isValidModuleId("zygisk_lsposed"))
        assertTrue(KsuModuleManager.isValidModuleId("my-module.v2"))
        assertFalse(KsuModuleManager.isValidModuleId(""))
        assertFalse(KsuModuleManager.isValidModuleId("../etc"))
        assertFalse(KsuModuleManager.isValidModuleId("foo/bar"))
        assertFalse(KsuModuleManager.isValidModuleId("foo;rm -rf /"))
        assertFalse(KsuModuleManager.isValidModuleId(".hidden"))
    }

    @Test
    fun parseModuleListJson_handlesStringAndBooleanFieldsAndNoise() {
        val raw = """
            [warn] some diagnostic line before json
            [
              {
                "id": "disabled_mod",
                "name": "Disabled Mod",
                "version": "v1.0",
                "versionCode": "10",
                "author": "alice",
                "description": "Original desc",
                "enabled": "false",
                "update": "false",
                "remove": "false",
                "action": "false",
                "web": "false"
              },
              {
                "id": "active_mod",
                "name": "Active Mod",
                "version": "2.3.1",
                "versionCode": 231,
                "author": "bob",
                "description": "Base desc",
                "override.description": "Runtime status OK",
                "enabled": true,
                "update": false,
                "remove": false,
                "action": "true",
                "web": true,
                "metamodule": "1"
              },
              {
                "id": "removed_mod",
                "name": "Removed Mod",
                "version": "0.9",
                "versionCode": 9,
                "author": "carol",
                "description": "Marked for removal",
                "enabled": true,
                "remove": true
              }
            ]
            [info] trailing diagnostic line
        """.trimIndent()

        val result = KsuModuleManager.parseModuleListJson(raw)
        assertTrue(result.isSuccess)
        val list = result.getOrThrow()
        assertEquals(3, list.size)

        // Sorted: enabled first, then disabled, then remove-marked
        assertEquals("active_mod", list[0].id)
        assertTrue(list[0].enabled)
        assertTrue(list[0].hasActionScript)
        assertTrue(list[0].hasWebUi)
        assertTrue(list[0].metamodule)
        assertEquals("Runtime status OK", list[0].description)
        assertEquals(231, list[0].versionCode)

        assertEquals("disabled_mod", list[1].id)
        assertFalse(list[1].enabled)
        assertEquals(10, list[1].versionCode)

        assertEquals("removed_mod", list[2].id)
        assertTrue(list[2].remove)
    }

    @Test
    fun parseModuleListJson_emptyArrayReturnsEmptyList() {
        assertEquals(emptyList<KsuModule>(), KsuModuleManager.parseModuleListJson("[]").getOrThrow())
        assertEquals(emptyList<KsuModule>(), KsuModuleManager.parseModuleListJson("").getOrThrow())
    }

    @Test
    fun hasZipMagic_detectsPkHeader() {
        assertTrue(KsuModuleManager.hasZipMagic(byteArrayOf(0x50, 0x4B, 0x03, 0x04)))
        assertFalse(KsuModuleManager.hasZipMagic("<html>".toByteArray()))
        assertFalse(KsuModuleManager.hasZipMagic(byteArrayOf(0x50, 0x4B)))
    }

    @Test
    fun parseModuleListJson_parsesZygiskProviderFlags() {
        val raw = """
            [
              {
                "id": "zygisksu",
                "name": "Zygisk Next",
                "version": "1.2.8",
                "versionCode": 128,
                "author": "Dr-TSNG",
                "description": "Standalone Zygisk",
                "enabled": "true",
                "zygisk_provider": "true",
                "zygisk_running": "false",
                "suppressed_by_builtin": "true"
              }
            ]
        """.trimIndent()
        val list = KsuModuleManager.parseModuleListJson(raw).getOrThrow()
        assertEquals(1, list.size)
        assertTrue(list[0].zygiskProvider)
        assertFalse(list[0].zygiskRunning)
        assertTrue(list[0].suppressedByBuiltin)
    }

    @Test
    fun parseZygiskInspectOutput_parsesStatusActiveConfigAndModules() {
        val out = """
            @@Z_STATUS@@
            {
              "enabled": true,
              "monitor_running": true,
              "daemon_running": true,
              "zygote_injected": true,
              "fully_active": true,
              "version": "1.0.0",
              "version_code": 100,
              "monitor": { "pid": 4321, "name": "zygisk-ptrace64" },
              "daemons": [ { "pid": 4322, "name": "zn-daemon" } ],
              "zygotes": [ { "abi": "64", "status": "injected" } ]
            }
            @@Z_STATUS_RC=0
            @@Z_ACTIVE@@
            {"state":"running","id":"builtin","name":"NyaZygisk"}
            @@Z_CONFIG@@
            {"custom_linker":"1","plt_engine":"yukiplt"}
            @@Z_MODULES@@
            [
              {
                "id": "zygisk_lsposed",
                "name": "LSPosed",
                "loaded": true,
                "abi": "arm64-v8a",
                "processes": [ { "pid": 5000, "name": "lsposed" } ]
              }
            ]
        """.trimIndent()

        val state = KsuModuleManager.parseZygiskInspectOutput(out)
        assertTrue(state.supported)
        assertTrue(state.loaded)
        assertTrue(state.enabled)
        assertTrue(state.monitorRunning)
        assertTrue(state.daemonRunning)
        assertTrue(state.zygoteInjected)
        assertTrue(state.fullyActive)
        assertEquals("1.0.0", state.version)
        assertEquals(4321, state.monitorPid)
        assertEquals(1, state.daemonCount)
        assertEquals("running", state.activeState)
        assertEquals("builtin", state.activeTarget)
        assertTrue(state.customLinkerEnabled)
        assertEquals("yukiplt", state.pltEngine)
        assertEquals(1, state.servedModules.size)
        assertEquals("zygisk_lsposed", state.servedModules[0].id)
        assertEquals(1, state.servedModules[0].processCount)
    }

    @Test
    fun parseZygiskInspectOutput_detectsUnsupportedKsud() {
        val out = """
            @@Z_STATUS@@
            error: unrecognized subcommand 'zygisk'
            @@Z_STATUS_RC=2
            @@Z_ACTIVE@@
            @@Z_CONFIG@@
            @@Z_MODULES@@
        """.trimIndent()
        val state = KsuModuleManager.parseZygiskInspectOutput(out)
        assertFalse(state.supported)
        assertTrue(state.loaded)
    }
}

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
}

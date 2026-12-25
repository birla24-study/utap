package dev.utap

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureLiveIslandTest {
    @Test fun formatsChipAcrossCountBoundaries() {
        val cases = mapOf(
            -1 to "Live", 0 to "Live", 1 to "1 req", 999 to "999 req",
            1000 to "1.0k", 1234 to "1.2k", 9999 to "10.0k", 10_000 to "10k",
            10_999 to "10k", 999_999_999 to "999999k", Int.MAX_VALUE to "2147M",
        )
        for ((count, expected) in cases) {
            val chip = CaptureLiveIsland.shortChipText(count)
            assertEquals("count=$count", expected, chip)
            assertTrue(chip.length <= 7)
        }
    }

    @Test fun detectsManufacturersAndSubBrandsFromEitherField() {
        val aliases = mapOf(
            IslandVendor.HYPEROS to listOf("Xiaomi Communications Co., Ltd.", "REDMI", "pOcO"),
            IslandVendor.FLYME to listOf("Meizu"),
            IslandVendor.COLOROS to listOf(" OPPO ", "OnePlus", "realme"),
            IslandVendor.ORIGINOS to listOf("vivo", "iQOO"),
        )
        for ((vendor, names) in aliases) for (name in names) {
            assertEquals(vendor, CaptureLiveIsland.detectVendor(name, "unknown"))
            assertEquals(vendor, CaptureLiveIsland.detectVendor("unknown", name))
        }
        for (name in listOf("Samsung", "Google", "pocophonecase", "")) {
            assertEquals(IslandVendor.STANDARD_LIVE_UPDATE, CaptureLiveIsland.detectVendor(name, name))
        }
    }

    @Test fun hyperOsTemplateRoundTripsLabelsAndIncludesBothIslandSizes() {
        val title = "uTap · \"浏览器\""
        val label = "目标\\应用"
        val content = "已捕获 42 条\n1.25 MB"
        val json = CaptureLiveIsland.buildHyperOsFocusParam(title, content, "42条", label)
        val params = JSONObject(json).getJSONObject("param_v2")
        assertEquals("capture", params.getString("business"))
        assertTrue(params.getBoolean("updatable"))
        assertEquals("$title · 42条", params.getString("ticker"))
        assertEquals("$title · 42条", params.getString("aodTitle"))
        assertEquals(title, params.getJSONObject("baseInfo").getString("title"))
        assertEquals(content, params.getJSONObject("baseInfo").getString("content"))
        val island = params.getJSONObject("param_island")
        assertEquals(1, island.getInt("islandProperty"))
        val large = island.getJSONObject("bigIslandArea").getJSONObject("imageTextInfoLeft")
        val text = large.getJSONObject("textInfo")
        assertEquals(label, text.getString("frontTitle"))
        assertEquals("42条", text.getString("title"))
        assertEquals(content, text.getString("content"))
        val small = island.getJSONObject("smallIslandArea").getJSONObject("picInfo")
        assertEquals("miui.focus.pic_utap", small.getString("pic"))
        assertEquals(small.getString("pic"), large.getJSONObject("picInfo").getString("pic"))
    }

    @Test fun notificationShowsByteGrowthWithUnchangedCount() {
        val first = CaptureLiveIsland.notificationText(42, 512, "浏览器", starting = false)
        val updated = CaptureLiveIsland.notificationText(42, 1_310_720, "浏览器", starting = false)
        assertEquals("uTap · 浏览器", first.title)
        assertEquals("Captured 42 req · 512 B", first.content)
        assertEquals("Captured 42 req · 1.25 MB", updated.content)
        assertEquals("42 req", updated.chip)
    }

    @Test fun mountingHasDistinctTextBeforeTheEngineIsReady() {
        val mounting = CaptureLiveIsland.notificationText(0, 0, "", starting = true)
        assertEquals("uTap · Network Capture", mounting.title)
        assertEquals("Attaching probes…", mounting.content)
        assertEquals("Starting", mounting.chip)
    }

    @Test fun autoLaunchIsOffByDefault() {
        assertFalse(UiState().autoLaunchTarget)
    }
}

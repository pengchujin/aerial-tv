package app.orchard.tv.system

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DeviceProfileTest {
    private val json = java.io.File("src/main/assets/devices.json").readText()

    /** The entries as the Kotlin table had them before they moved to devices.json. */
    @Test fun builtInEntriesMatchTheOldTable() {
        val nsop0 = DeviceProfile.match(json, "MiTV-NSOP0", 22)!!
        assertEquals(mapOf(6 to "HDMI 1", 5 to "HDMI 2", 4 to "HDMI 3", 3 to "TV", 1 to "DTMB", 0 to "AV"), nsop0.labels)
        assertEquals(mapOf(6 to 23, 5 to 24, 4 to 25), nsop0.xiaomiSourceIds)

        val mftr0 = DeviceProfile.match(json, "MiTV_MFTR0", 0)!!
        assertEquals(setOf(8), mftr0.hiddenHardware)
        assertEquals(mapOf(1 to "ATV", 0 to "DTMB", 2 to "AV", 6 to "HDMI 2 (eARC)"), mftr0.labels)

        val mffu1 = DeviceProfile.match(json, "MiTV-MFFU1", 0)!!
        assertEquals(mapOf(9 to "DP", 10 to "USB-C"), mffu1.labels)
        assertEquals(mapOf(9 to 29, 10 to 30), mffu1.xiaomiSourceIds)

        assertEquals(mapOf(6 to 23), DeviceProfile.match(json, "MiTV_ANTL0", 0)!!.xiaomiSourceIds)

        val mfzp0 = DeviceProfile.match(json, "MiTV-MFZP0", 0)!!
        assertEquals(setOf(7), mfzp0.hiddenHardware)
        assertEquals(mapOf(4 to 23, 5 to 24, 6 to 25), mfzp0.xiaomiSourceIds)

        assertTrue(DeviceProfile.match(json, "MiTV_MFTP0", 0)!!.ignoresPictureBacklight)
        // Whaley WTV43K1J lets its launcher show at boot (#902); nothing else does.
        assertEquals(1000, DeviceProfile.match(json, "WTV43K1J", 0)!!.bootStockMs)
        assertEquals(0, DeviceProfile.match(json, "MiTV-NSOP0", 22)!!.bootStockMs)
        assertNull(DeviceProfile.match(json, "MiTV-MFTP1", 0))
    }

    /** MiTV4-ANSM0: the fallback only below firmware 22 (#375). */
    @Test fun firmwareConditionHolds() {
        assertEquals(mapOf(7 to 23), DeviceProfile.match(json, "MiTV4-ANSM0", 8)!!.xiaomiFallbackSourceIds)
        assertEquals(mapOf(7 to 23), DeviceProfile.match(json, "MiTV4A", 21)!!.xiaomiFallbackSourceIds)
        assertNull(DeviceProfile.match(json, "MiTV4-ANSM0", 22, 4))
        // From 22.8 the registered HDMI3 service is the HDMI 1 port, source 23 (#592, #584).
        assertEquals(mapOf(7 to 23, 6 to 24, 5 to 25), DeviceProfile.match(json, "MiTV4-ANSM0", 22, 8)!!.xiaomiSourceIds)
        assertEquals(mapOf(7 to 23, 6 to 24, 5 to 25), DeviceProfile.match(json, "MiTV4-ANSM0", 22, 11)!!.xiaomiSourceIds)
        assertEquals("HDMI 1", DeviceProfile.match(json, "MiTV4-ANSM0", 23, 0)!!.labels[7])
    }

    /** Every Hisense VIDAA TV is "VIDAA_TV"; only the MSD6A348 one boots without sound (#1880). */
    @Test fun deviceConditionHolds() {
        assertTrue(DeviceProfile.match(json, "VIDAA_TV", 0, 0, "MSD6A348")!!.bootUnmute)
        assertNull(DeviceProfile.match(json, "VIDAA_TV", 0, 0, "MTK9652"))
        assertTrue(DeviceProfile.parse(DeviceProfile(bootUnmute = true).toJson()).bootUnmute)
        assertFalse(DeviceProfile(bootUnmute = true).isEmpty)
    }

    /** TCL MT5879 drops the filtered power key from firmware 2026100921 on (#1839). */
    @Test fun incrementalConditionHolds() {
        fun at(incremental: String) = DeviceProfile.match(json, "tcl_mt5879_cn", 0, 0, "tcl_mt5879_cn", incremental)
        assertTrue(at("2026100921")!!.neverFilterKeys)
        assertTrue(at("2026122001")!!.neverFilterKeys)
        assertNull(at("2025103118"))
        assertNull(at(""))
        assertNull(at("eng.root.1"))
        assertNull(DeviceProfile.match(json, "tc8000_ay30a2", 0, 0, "tc8000_ay30a2", "2026101617"))
    }

    /** "Coocaa Android TV" is many sets; only the 5S21 names its MStar ports wrongly (#2171). */
    @Test fun mstarPortsOfTheCoocaa5s21() {
        val ports = DeviceProfile.match(json, "Coocaa Android TV", 0, 0, "sky638_5s21")!!.mstarPorts
        assertEquals(listOf("HDMI", "HDMI2", "CVBS", "ATV", "DTV"), ports)
        assertNull(DeviceProfile.match(json, "Coocaa Android TV", 0, 0, "sky648_5s05"))
        val p = DeviceProfile(mstarPorts = ports)
        assertFalse(p.isEmpty)
        assertEquals(ports, DeviceProfile.parse(JSONObject(p.toJson().toString())).mstarPorts)
    }

    @Test fun jsonRoundTrips() {
        val p = DeviceProfile(setOf(8, 3), mapOf(6 to "HDMI 1"), mapOf(6 to 23), mapOf(7 to 25), true, bootStockMs = 1500)
        val back = DeviceProfile.parse(JSONObject(p.toJson().toString()))
        assertEquals(p.hiddenHardware, back.hiddenHardware)
        assertEquals(p.labels, back.labels)
        assertEquals(p.xiaomiSourceIds, back.xiaomiSourceIds)
        assertEquals(p.xiaomiFallbackSourceIds, back.xiaomiFallbackSourceIds)
        assertTrue(back.ignoresPictureBacklight)
        assertEquals(1500, back.bootStockMs)
        assertTrue(DeviceProfile().isEmpty)
        assertFalse(DeviceProfile(bootStockMs = 1000).isEmpty)
        assertFalse(DeviceProfile(neverFilterKeys = true).isEmpty)
        assertTrue(DeviceProfile(neverFilterKeys = true).toJson().optBoolean("neverFilterKeys"))
        assertFalse(DeviceProfile(filterHomeAlways = true).isEmpty)
        assertTrue(DeviceProfile.parse(JSONObject(DeviceProfile(filterHomeAlways = true).toJson().toString())).filterHomeAlways)
        assertFalse(back.filterHomeAlways)
        assertEquals("{}", DeviceProfile().toJson().toString())
    }

    @Test fun ownProfileReplacesAndResets() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(DeviceProfile.setOwn(context, """{"hidden":[8],"xiaomiSources":{"6":24}}"""))
        assertEquals(DeviceProfile.Origin.ThisTv, DeviceProfile.origin(context))
        assertEquals(mapOf(6 to 24), DeviceProfile.current(context).xiaomiSourceIds)

        assertFalse(DeviceProfile.setOwn(context, "not json"))
        assertEquals(mapOf(6 to 24), DeviceProfile.current(context).xiaomiSourceIds)
        assertFalse(DeviceProfile.setOwn(context, """{"labels":{"HW6":"x"}}"""))

        assertTrue(DeviceProfile.setOwn(context, null as String?))
        assertTrue(DeviceProfile.origin(context) != DeviceProfile.Origin.ThisTv)
    }
}

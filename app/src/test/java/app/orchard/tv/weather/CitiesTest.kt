package app.orchard.tv.weather

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CitiesTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private fun find(typed: String) = Cities.find(app, typed)?.name

    @Test fun shortNames() {
        assertEquals("商丘", find("商丘"))
        assertEquals("商丘", find("商丘市"))
        assertEquals("商丘", find("河南商丘"))
        assertEquals("商丘", find("河南省商丘市"))
    }

    @Test fun autonomousRegionsByTheirFullNames() {
        assertEquals("南宁", find("广西壮族自治区南宁市"))
        assertEquals("呼和浩特", find("内蒙古自治区呼和浩特市"))
        assertEquals("拉萨", find("西藏自治区拉萨市"))
        assertEquals("乌鲁木齐", find("新疆维吾尔自治区乌鲁木齐市"))
        assertEquals("银川", find("宁夏回族自治区银川市"))
    }
}

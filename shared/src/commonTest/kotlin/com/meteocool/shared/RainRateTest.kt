package com.meteocool.shared

import com.meteocool.shared.settings.UnitSystem
import com.meteocool.shared.units.RainRate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RainRateTest {
    @Test fun `metric shows millimetres with one decimal`() {
        assertEquals("4.2 mm/h", RainRate.format(4.2, UnitSystem.METRIC, "en"))
        assertEquals("12.0 mm/h", RainRate.format(11.96, UnitSystem.METRIC, "en"))
    }

    @Test fun `imperial shows inches with two decimals`() {
        assertEquals("1.00 in/h", RainRate.format(25.4, UnitSystem.IMPERIAL, "en"))
        assertEquals("0.17 in/h", RainRate.format(4.2, UnitSystem.IMPERIAL, "en"))
    }

    @Test fun `tiny rates never round down to zero`() {
        assertEquals("0.1 mm/h", RainRate.format(0.01, UnitSystem.METRIC, "en"))
        assertEquals("0.01 in/h", RainRate.format(0.01, UnitSystem.IMPERIAL, "en"))
    }

    @Test fun `reflectivity converts through Marshall-Palmer`() {
        // 23 dBZ is about 1.0 mm/h.
        assertEquals("1.0 mm/h", RainRate.ofDbz(23.0, UnitSystem.METRIC, "en"))
        assertNull(RainRate.ofDbz(null, UnitSystem.METRIC, "en"))
        assertNull(RainRate.ofDbz(Double.NaN, UnitSystem.METRIC, "en"))
    }

    @Test fun `the decimal separator follows the reader's language`() {
        assertEquals("4,2 mm/h", RainRate.format(4.2, UnitSystem.METRIC, "de"))
        assertEquals("0,17 in/h", RainRate.format(4.2, UnitSystem.IMPERIAL, "fr"))
        assertEquals("4.2 mm/h", RainRate.format(4.2, UnitSystem.METRIC, "en"))
        assertEquals("1,0 mm/h", RainRate.ofDbz(23.0, UnitSystem.METRIC, "pl"))
    }
}

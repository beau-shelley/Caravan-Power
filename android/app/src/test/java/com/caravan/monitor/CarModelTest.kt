package com.caravan.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarModelTest {
    @Test fun notLiveShowsDashesOnly() {
        val v = WidgetView(water = WidgetTile("Fresh"), inside = WidgetTile("Inside"), fridge = WidgetTile("Fridge"))
            .blanked(lastAt = 0, now = 0)
        val rows = CarModel.rows(v)
        assertEquals(2, rows.size)
        assertEquals("Battery --", rows[0].title)
        assertEquals("", rows[0].text)
        assertEquals("Fresh --  ·  Gas --", rows[1].title)
        assertEquals("Inside --  ·  Fridge --", rows[1].text)
        assertEquals("Caravan · No connection", CarModel.title(v))
        assertFalse(rows.any { it.title.any(Char::isDigit) || it.text.any(Char::isDigit) })
    }

    @Test fun liveShowsWidgetValues() {
        val v = WidgetView(
            live = true, status = "Live · 2:34 pm", soc = "78%", socPct = 78, flow = "Charging", net = "+12.4 A",
            time = "Full in 1 h 20 min", water = WidgetTile("Water", "60%"), gas = WidgetTile("Gas", "45%"),
            inside = WidgetTile("Inside", "21°"), fridge = WidgetTile("Fridge", "3.4°"),
        )
        val rows = CarModel.rows(v)
        assertEquals("Battery 78%  ·  +12.4 A", rows[0].title)
        assertEquals("Charging  ·  Full in 1 h 20 min", rows[0].text)
        assertEquals("Water 60%  ·  Gas 45%", rows[1].title)
        assertEquals("Inside 21°  ·  Fridge 3.4°", rows[1].text)
        assertEquals("Caravan · Live 2:34 pm", CarModel.title(v))
    }

    @Test fun alertsTakeTheTitle() {
        val v = WidgetView(live = true, status = "Live · 2:34 pm", alerts = "2 alerts", alertColor = WidgetColors.ALARM)
        assertEquals("Caravan · ⚠ 2 alerts", CarModel.title(v))
    }

    @Test fun signatureIgnoresDataTime() {
        val a = WidgetView(live = true, soc = "78%", dataAt = 1)
        assertEquals(CarModel.signature(a), CarModel.signature(a.copy(dataAt = 2)))
    }
}

class CarLevelTest {
    @Test fun notLiveShowsNoAngles() {
        val rows = CarLevel.rows(LevelData(online = true, zeroed = true, roll = 2.0, pitch = 1.0), live = false)
        assertEquals(1, rows.size)
        assertFalse(rows.any { it.title.any(Char::isDigit) || it.text.any(Char::isDigit) })
    }

    @Test fun adviceMatchesLevelPage() {
        val l = LevelData(online = true, zeroed = true, roll = -1.0, pitch = 0.1)
        val rows = CarLevel.rows(l, live = true)
        assertEquals("Left wheel: up ${l.wheelMm} mm", rows[0].title)
        assertEquals("✓ Jockey level", rows[1].title)
    }

    @Test fun levelSaysSo() {
        val l = LevelData(online = true, zeroed = true)
        assertEquals(2, CarLevel.rows(l, live = true).size)
        assertTrue(CarLevel.title(l, live = true).startsWith("Level ✓"))
    }
}

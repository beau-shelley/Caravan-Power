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
        assertEquals(4, rows.size)
        assertEquals("Battery --", rows[0].title)
        assertEquals("", rows[0].text)
        assertEquals("Fresh --  ·  Gas --", rows[1].title)
        assertEquals("Inside --  ·  Fridge --", rows[2].title)
        assertEquals("No connection", rows[3].title)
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
        assertEquals("Inside 21°  ·  Fridge 3.4°", rows[2].title)
        assertEquals("Live · 2:34 pm", rows[3].title)
    }

    @Test fun alertsTakeTheStatusRow() {
        val v = WidgetView(live = true, status = "Live · 2:34 pm", alerts = "2 alerts", alertColor = WidgetColors.ALARM)
        val r = CarModel.rows(v)[3]
        assertTrue(r.title.contains("2 alerts"))
        assertEquals("Live · 2:34 pm", r.text)
        assertEquals(WidgetColors.ALARM, r.color)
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
        val rows = CarLevel.rows(LevelData(online = true, zeroed = true), live = true)
        assertTrue(rows[2].title.startsWith("Level."))
    }
}

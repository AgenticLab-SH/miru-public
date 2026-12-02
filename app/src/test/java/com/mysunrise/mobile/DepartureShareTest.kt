package com.mysunrise.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DepartureShareTest {
    @Test fun acceptsWeatherFairySummaryAndRejectsUnrelatedClipboardContent() {
        val suffix = " 출발 전에 최신 교통·날씨를 다시 확인하세요."
        val transit = "[출발의 요정] 대중교통 기준 약 35분 걸리는 계획입니다."
        assertEquals(DepartureShare("대중교통", 35, "비"),
            parseDepartureShare("$transit 도착 무렵 날씨: 비.$suffix"))
        assertEquals(DepartureShare("대중교통", 35, null), parseDepartureShare(transit + suffix))
        assertNull(parseDepartureShare(transit.replace("35", "36") + suffix))
        assertNull(parseDepartureShare(transit + suffix + " https://example.com"))
        assertNull(parseDepartureShare("45분"))
    }
}

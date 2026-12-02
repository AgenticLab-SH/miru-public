package com.mysunrise.mobile

internal data class DepartureShare(val mode: String, val minutes: Int, val weather: String?)

internal fun parseDepartureShare(text: String): DepartureShare? {
    if (text.length > 240) return null
    val match = departureShareFormat.matchEntire(text.trim()) ?: return null
    val (mode, minutesText, weather) = match.destructured
    val minutes = minutesText.toInt()
    if (minutes !in 5..1440 || minutes % 5 != 0) return null
    return DepartureShare(mode, minutes, weather.ifEmpty { null })
}

private val departureShareFormat = Regex(
    """\[출발의 요정\] (대중교통|자전거|택시) 기준 약 ([0-9]{1,4})분 걸리는 계획입니다\.(?: 도착 무렵 날씨: (맑음|구름 많음|흐림|안개|이슬비|비|눈|소나기|뇌우)\.)? 출발 전에 최신 교통·날씨를 다시 확인하세요\.""",
)

package com.mysunrise.mobile

import org.json.JSONObject

internal data class LightDraft(val on: Boolean, val brightness: Int?, val kelvin: Int?)

internal fun parseLightDraft(text: String): LightDraft {
    require(text.length <= 256)
    val json = JSONObject(text.trim())
    val keys = json.keys().asSequence().toSet()
    val on = json.get("on") as? Boolean ?: error("on must be Boolean")
    if (!on) {
        require(keys == setOf("on"))
        return LightDraft(false, null, null)
    }
    require(keys == setOf("on", "brightness", "kelvin"))
    val brightness = json.get("brightness") as? Int ?: error("brightness must be an integer")
    val kelvin = json.get("kelvin") as? Int ?: error("kelvin must be an integer")
    require(brightness in 10..100 && kelvin in 2200..6500)
    return LightDraft(true, brightness, kelvin)
}

package com.watchbridge.phone

import org.json.JSONObject

/** Today's verse from the Quran, as the iPhone sends it: Arabic, English and where it's from. */
data class Verse(val arabic: String, val english: String, val reference: String, val day: String) {
    companion object {
        fun parse(json: JSONObject) = Verse(
            json.getString("ar"), json.getString("en"), json.getString("ref"), json.optString("day")
        )
    }
}

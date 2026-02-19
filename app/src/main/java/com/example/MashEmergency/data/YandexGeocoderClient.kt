package com.example.MashEmergency.data

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

class YandexGeocoderClient(
    private val apiKey: String,
    private val http: OkHttpClient = OkHttpClient()
) {
    fun reverseGeocodeToFormattedAddress(lon: Double, lat: Double): String? {
        val url = "https://geocode-maps.yandex.ru/v1/?" +
                "apikey=$apiKey" +
                "&geocode=$lon,$lat" +       // lon,lat
                "&kind=house" +              // просим адрес уровня дома
                "&format=json" +
                "&lang=ru_RU" +
                "&results=1"

        val req = Request.Builder().url(url).get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null

            val root = JSONObject(body)
            val members = root
                .getJSONObject("response")
                .getJSONObject("GeoObjectCollection")
                .getJSONArray("featureMember")

            if (members.length() == 0) return null

            val geoObject = members.getJSONObject(0).getJSONObject("GeoObject")
            return geoObject
                .getJSONObject("metaDataProperty")
                .getJSONObject("GeocoderMetaData")
                .getJSONObject("Address")
                .optString("formatted", null)
        }
    }
}

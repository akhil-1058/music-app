package com.openwave.player

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Discovery only uses the provider's documented public API. No audio is copied or hosted. */
interface CatalogProvider {
    suspend fun trending(): List<Song>
    suspend fun search(query: String): List<Song>
}

class AudiusCatalog : CatalogProvider {
    private val base = "https://api.audius.co/v1"

    override suspend fun trending() = request("tracks/trending", null)
    override suspend fun search(query: String) = request("tracks/search", query)

    private suspend fun request(path: String, query: String?): List<Song> = withContext(Dispatchers.IO) {
        val uri = Uri.parse("$base/$path").buildUpon()
            .appendQueryParameter("app_name", "OpenWave")
            .apply { if (query != null) appendQueryParameter("query", query) }
            .build()
        val connection = URL(uri.toString()).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "OpenWaveAndroid/0.2")
            val status = connection.responseCode
            check(status in 200..299) { "Catalogue unavailable (HTTP $status)" }
            val data = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                .optJSONArray("data") ?: return@withContext emptyList()
            (0 until data.length()).mapNotNull { index ->
                val track = data.optJSONObject(index) ?: return@mapNotNull null
                // Only expose publicly streamable, non-gated tracks. The server enforces
                // access again at playback. Never substitute another source for a denied track.
                if (!track.optBoolean("is_streamable", false) ||
                    track.optBoolean("is_stream_gated", false) ||
                    track.optBoolean("is_unlisted", false) ||
                    track.optJSONObject("access")?.let { it.has("stream") && !it.optBoolean("stream") } == true
                ) return@mapNotNull null
                val id = track.optString("id")
                val title = track.optString("title")
                if (!id.matches(Regex("[A-Za-z0-9_-]+")) || title.isBlank()) return@mapNotNull null
                val artist = track.optJSONObject("user")?.optString("name").orEmpty()
                val art = track.optJSONObject("artwork")
                val artwork = listOf("480x480", "150x150", "1000x1000")
                    .mapNotNull { key -> art?.optString(key)?.takeIf { it.startsWith("https://") } }
                    .firstOrNull().orEmpty()
                val permalink = track.optString("permalink")
                val page = if (permalink.startsWith("/") && !permalink.startsWith("//")) "https://audius.co$permalink" else "https://audius.co"
                Song(
                    uri = "$base/tracks/$id/stream",
                    title = title,
                    artist = artist,
                    artwork = artwork,
                    sourcePage = page
                )
            }.distinctBy { it.uri }
        } finally {
            connection.disconnect()
        }
    }
}

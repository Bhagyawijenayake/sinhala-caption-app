package app.sinhalacaptions.core

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A published version, as described by latest.json next to the APK. */
data class Release(val code: Int, val name: String, val notes: String, val apkUrl: String, val sha256: String)

object Updates {
    /** The newest published version, or null when this one is up to date. */
    fun newer(latestUrl: String, currentCode: Int): Release? {
        val text = open(latestUrl) { it.inputStream.readBytes().decodeToString() }
        val release = try {
            val json = JSONObject(text)
            Release(
                json.getInt("versionCode"), json.getString("versionName"), json.optString("notes"),
                URL(URL(latestUrl), json.getString("apk")).toString(), json.getString("sha256").lowercase(),
            )
        } catch (e: JSONException) {
            throw CaptionException("The update information could not be read. Please try again later.")
        }
        return release.takeIf { it.code > currentCode }
    }

    fun download(release: Release, to: File, onProgress: (Int) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            open(release.apkUrl) { connection ->
                val total = connection.contentLengthLong
                var done = 0L
                to.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        if (Thread.interrupted()) throw InterruptedException()
                        val n = connection.inputStream.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        if (total > 0) onProgress((done * 100 / total).toInt())
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (hash != release.sha256) throw CaptionException("The update did not download correctly. Please try again.")
        } catch (e: Exception) {
            to.delete()
            throw e
        }
    }

    private fun <T> open(url: String, read: (HttpURLConnection) -> T): T {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.useCaches = false
        try {
            if (connection.responseCode != 200) throw CaptionException("The update page is not available right now.")
            return read(connection)
        } catch (e: IOException) {
            throw CaptionException("Could not reach the update page. Check your internet connection.")
        } finally {
            connection.disconnect()
        }
    }
}

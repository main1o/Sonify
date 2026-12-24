package yos.music.player.data.repositories

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * 酷狗登录移除后的播放兜底音源：按歌名/歌手匹配酷我曲库，再经 SPlayer 同款
 * Bodian 接口取完整播放地址。仅用于未登录酷狗时播放首页/画廊/榜单等酷狗内容。
 */
object ExternalAudioResolver {

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Sonify) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .writeTimeout(18, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val deviceId: String by lazy {
        SecureRandom().nextLong(100_000_000_000L).toString()
    }

    fun resolve(songName: String, artist: String): String? {
        if (songName.isBlank()) return null
        val musicId = resolveKuwoId(songName, artist) ?: return null
        // 酷我直连返回的通常是完整歌曲地址，也不再依赖波点广告解锁；
        // 先走这条，波点只作为第二兜底。
        return resolveKuwoDirectAudio(musicId) ?: resolveBodianAudio(musicId)
    }

    private fun resolveKuwoDirectAudio(musicId: String): String? = runCatching {
        val packageName = "kwplayer_ar_5.1.0.0_B_jiakong_vh.apk"
        val query = "corp=kuwo&source=$packageName&p2p=1&type=convert_url2&sig=0&format=mp3&rid=$musicId"
        val url = "https://mobi.kuwo.cn/mobi.s".toHttpUrl().newBuilder()
            .addQueryParameter("f", "kuwo")
            .addQueryParameter("q", KuwoDes.encryptQuery(query))
            .build()
        val request = Request.Builder().url(url)
            .header("User-Agent", "okhttp/3.10.0")
            .get().build()
        val text = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@runCatching null
            response.body?.string().orEmpty()
        }
        val raw = Regex("http[^\\s$\"]+").find(text)?.value?.trim().orEmpty()
        when {
            raw.startsWith("https://") -> raw
            raw.startsWith("http://") -> "https://" + raw.removePrefix("http://")
            else -> null
        }
    }.getOrNull()

    private fun resolveKuwoId(songName: String, artist: String): String? = runCatching {
        val url = "https://search.kuwo.cn/r.s".toHttpUrl().newBuilder()
            .addQueryParameter("correct", "1")
            .addQueryParameter("vipver", "1")
            .addQueryParameter("stype", "comprehensive")
            .addQueryParameter("encoding", "utf8")
            .addQueryParameter("rformat", "json")
            .addQueryParameter("mobi", "1")
            .addQueryParameter("show_copyright_off", "1")
            .addQueryParameter("searchapi", "6")
            .addQueryParameter("all", listOf(songName, artist).filter { it.isNotBlank() }.joinToString(" "))
            .build()
        val request = Request.Builder().url(url)
            .header("User-Agent", DEFAULT_UA)
            .header("Accept", "application/json,text/plain,*/*")
            .get().build()
        val body = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@runCatching null
            JSONObject(response.body?.string().orEmpty())
        }
        val list = body.optJSONArray("content")
            ?.optJSONObject(1)
            ?.optJSONObject("musicpage")
            ?.optJSONArray("abslist")
            ?: return@runCatching null
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val name = item.optString("SONGNAME").trim()
            val singer = item.optString("ARTIST").trim()
            if (!isSongMatch(name, singer, songName, artist)) continue
            val rid = item.optString("MUSICRID").removePrefix("MUSIC_").trim()
            if (rid.isNotEmpty()) return@runCatching rid
        }
        null
    }.getOrNull()

    private fun resolveBodianAudio(musicId: String): String? = runCatching {
        runCatching { sendAdFreeRequest() }
        val raw = "https://bd-api.kuwo.cn/api/play/music/v2/audioUrl?&br=320kmp3&musicId=$musicId"
        val signed = signBodian(raw)
        val request = Request.Builder().url(signed)
            .header("user-agent", "Dart/2.19 (dart:io)")
            .header("plat", "ar")
            .header("channel", "aliopen")
            .header("devid", deviceId)
            .header("ver", "3.9.0")
            .header("host", "bd-api.kuwo.cn")
            .header("X-Forwarded-For", "1.0.1.114")
            .get().build()
        val body = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@runCatching null
            JSONObject(response.body?.string().orEmpty())
        }
        val value = (body.optJSONObject("data")?.opt("audioUrl") as? String)?.trim().orEmpty()
        when {
            value.startsWith("https://") -> value
            value.startsWith("http://") -> "https://" + value.removePrefix("http://")
            else -> null
        }
    }.getOrNull()

    private fun sendAdFreeRequest() {
        val url = "https://bd-api.kuwo.cn/api/service/advert/watch" +
            "?uid=-1&token=&timestamp=1724306124436&sign=15a676d66285117ad714e8c8371691da"
        val body = "{\"type\":5,\"subType\":5,\"musicId\":0,\"adToken\":\"\"}"
        val request = Request.Builder().url(url)
            .header("user-agent", "Dart/2.19 (dart:io)")
            .header("plat", "ar")
            .header("channel", "aliopen")
            .header("devid", deviceId)
            .header("ver", "3.9.0")
            .header("host", "bd-api.kuwo.cn")
            .header("qimei36", "1e9970cbcdc20a031dee9f37100017e1840e")
            .header("content-type", "application/json; charset=utf-8")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { it.body?.string() }
    }

    private fun signBodian(raw: String): String {
        val url = URL(raw)
        val timestamped = "$raw&timestamp=${System.currentTimeMillis()}"
        val filtered = timestamped.substringAfter('?')
            .replace(Regex("[^a-zA-Z0-9]"), "")
            .toCharArray()
            .sorted()
            .joinToString("")
        val digest = MessageDigest.getInstance("MD5")
            .digest("kuwotest$filtered${url.path}".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "$timestamped&sign=$digest"
    }

    private fun isSongMatch(resultName: String, resultArtist: String, targetName: String, targetArtist: String): Boolean {
        val normalizedResult = normalizeName(resultName)
        val normalizedTarget = normalizeName(targetName)
        if (normalizedResult.isEmpty()) return false
        if (normalizedTarget.isNotEmpty() &&
            !normalizedResult.contains(normalizedTarget) &&
            !normalizedTarget.contains(normalizedResult)
        ) return false
        if (resultArtist.isBlank() || targetArtist.isBlank()) return true
        val resultArtistText = normalizeArtist(resultArtist)
        val targetParts = targetArtist.split(Regex("[&/、，,;；]"))
            .map(::normalizeArtist)
            .filter { it.isNotEmpty() }
        if (targetParts.isEmpty() || resultArtistText.isEmpty()) return true
        return targetParts.any { part ->
            resultArtistText.contains(part) || part.contains(resultArtistText)
        }
    }

    private fun normalizeName(name: String): String =
        name.lowercase().replace(Regex("[（(][^）)]*[）)]"), "").trim()

    private fun normalizeArtist(artist: String): String =
        artist.lowercase()
            .replace(Regex("[&/、，,;；]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}

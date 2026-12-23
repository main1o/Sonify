package yos.music.player.data.repositories

import android.net.Uri
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.objects.NeteaseAccountState

/** 网易云搜索命中的歌曲（duration 单位毫秒）。 */
data class NeteaseSong(
    val id: Long,
    val name: String,
    val artists: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String? = null,
    val fee: Int = 0
)

data class NeteaseProfile(
    val userId: String,
    val nickname: String,
    val avatarUrl: String?
)

data class NeteaseResolvedUrl(
    val url: String,
    val level: String?,
    val trial: Boolean = false
)

data class NeteaseLyrics(
    val lrc: String,
    val translation: String? = null
)

enum class NeteaseQrStatus { WAITING, SCANNED, SUCCESS, EXPIRED, ERROR }

data class NeteaseQrCheck(
    val status: NeteaseQrStatus,
    val nickname: String? = null,
    val avatarUrl: String? = null,
    val message: String? = null
)

/** 网易云音质档位（接口 level 参数与设置页共用同一词表）。 */
object NeteaseQuality {
    const val STANDARD = "standard"
    const val HIGHER = "higher"
    const val EXHIGH = "exhigh"
    const val LOSSLESS = "lossless"
    const val HIRES = "hires"

    val ALL = listOf(STANDARD, HIGHER, EXHIGH, LOSSLESS, HIRES)

    fun label(level: String?): String = when (level) {
        STANDARD -> "标准"
        HIGHER -> "较高"
        EXHIGH -> "极高"
        LOSSLESS -> "无损"
        HIRES -> "Hi-Res"
        else -> "极高"
    }

    /** 请求档位不可用时按网易云支持的档位逐级回退，最终兜底标准音质。 */
    fun downgradeChain(level: String?): List<String> {
        val normalized = level?.takeIf { it in ALL } ?: EXHIGH
        return ALL.subList(0, ALL.indexOf(normalized) + 1).reversed()
    }
}

/**
 * 网易云音乐数据访问层。
 *
 * 接口选择与 SPlayer 的登录/播放链保持一致：二维码登录使用 unikey +
 * client/login，搜索、账号与歌曲链接使用 music.163.com 的公开 Web 端点，
 * 登录后的 Cookie（MUSIC_U 等）持久化在独立 MMKV 中，不写入设置存储。
 */
object NeteaseRepository {

    /** 队列占位符 scheme：netease://song/<id>，真实 URL 由播放器惰性解析。 */
    const val PLACEHOLDER_SCHEME = "netease"

    private const val API_BASE = "https://music.163.com"
    private const val MMKV_ID = "netease_auth"
    private const val KEY_COOKIE = "cookie"
    private const val KEY_UID = "user_id"
    private const val KEY_NICKNAME = "nickname"
    private const val KEY_AVATAR = "avatar_url"
    private const val KEY_QUALITY = "quality"
    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Sonify) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val mmkv: MMKV by lazy { MMKV.mmkvWithID(MMKV_ID) }
    private val lock = Any()

    @Volatile
    private var cookie: String = ""
    @Volatile
    private var restored = false

    fun restoreSession() {
        synchronized(lock) {
            if (restored) return
            cookie = mmkv.decodeString(KEY_COOKIE).orEmpty()
            val loggedIn = cookie.split(';').any { it.trim().startsWith("MUSIC_U=", ignoreCase = false) }
            NeteaseAccountState.apply(
                loggedIn = loggedIn,
                userId = mmkv.decodeString(KEY_UID),
                nickname = mmkv.decodeString(KEY_NICKNAME),
                avatarUrl = mmkv.decodeString(KEY_AVATAR)
            )
            restored = true
        }
    }

    private fun ensureRestored() {
        if (!restored) restoreSession()
    }

    fun currentQuality(): String = runCatching {
        mmkv.decodeString(KEY_QUALITY)?.takeIf { it in NeteaseQuality.ALL } ?: NeteaseQuality.EXHIGH
    }.getOrDefault(NeteaseQuality.EXHIGH)

    fun setQuality(level: String) {
        if (level !in NeteaseQuality.ALL) return
        runCatching { mmkv.encode(KEY_QUALITY, level) }
    }

    fun placeholderUri(songId: String): Uri =
        Uri.parse("$PLACEHOLDER_SCHEME://song/${songId.trim()}")

    fun onlineMediaId(songId: String): String = "netease-online-${songId.trim()}"

    fun toQueueMediaItem(song: NeteaseSong): YosMediaItem = YosMediaItem(
        uri = placeholderUri(song.id.toString()),
        mediaId = onlineMediaId(song.id.toString()),
        mimeType = null,
        title = song.name,
        writer = null,
        compilation = null,
        composer = null,
        artists = song.artists,
        album = song.album,
        albumArtists = null,
        thumb = song.artworkUrl?.let { Uri.parse(it) },
        trackNumber = null,
        discNumber = null,
        genre = null,
        recordingDay = null,
        recordingMonth = null,
        recordingYear = null,
        releaseYear = null,
        artistId = null,
        albumId = null,
        genreId = null,
        author = song.artists,
        addDate = null,
        duration = song.durationMs,
        modifiedDate = null,
        cdTrackNumber = null
    )

    // ---------- 二维码登录 ----------

    /** 生成二维码 key（对应 SPlayer 的 qrKey）。 */
    suspend fun createQrKey(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRestored()
            val body = getJson(
                apiUrl(
                    "/api/login/qrcode/unikey",
                    "type" to "3",
                    "timestamp" to System.currentTimeMillis().toString()
                ),
                withCookie = false
            )
            val key = body.optString("unikey").trim()
            if (body.optInt("code") != 200 || key.isEmpty()) {
                throw IOException(body.optString("message").ifBlank { "获取网易云二维码失败" })
            }
            key
        }
    }

    fun qrContent(key: String): String = "https://music.163.com/login?codekey=$key"

    /** 扫码状态查询；803 时自动落盘 Cookie 并刷新账号状态。 */
    suspend fun checkQr(key: String): NeteaseQrCheck = withContext(Dispatchers.IO) {
        try {
            ensureRestored()
            val body = getJson(
                apiUrl(
                    "/api/login/qrcode/client/login",
                    "key" to key,
                    "type" to "3",
                    "timestamp" to System.currentTimeMillis().toString()
                ),
                withCookie = false
            )
            when (val code = body.optInt("code")) {
                800, 0 -> NeteaseQrCheck(
                    NeteaseQrStatus.EXPIRED,
                    message = body.optString("message").ifBlank { "二维码已过期" }
                )

                801 -> NeteaseQrCheck(NeteaseQrStatus.WAITING)
                802 -> NeteaseQrCheck(
                    NeteaseQrStatus.SCANNED,
                    nickname = body.optString("nickname").takeIf { it.isNotBlank() },
                    avatarUrl = body.optString("avatarUrl").takeIf { it.isNotBlank() }
                )

                803 -> {
                    val raw = body.opt("cookie") as? String ?: ""
                    val normalized = normalizeCookie(raw)
                    if (!normalized.contains("MUSIC_U=")) {
                        return@withContext NeteaseQrCheck(
                            NeteaseQrStatus.ERROR,
                            message = "登录响应缺少 MUSIC_U"
                        )
                    }
                    applySession(normalized, fetchProfile())
                    NeteaseQrCheck(NeteaseQrStatus.SUCCESS)
                }

                else -> NeteaseQrCheck(
                    NeteaseQrStatus.ERROR,
                    message = body.optString("message").ifBlank { "网易云扫码状态 $code" }
                )
            }
        } catch (e: Exception) {
            NeteaseQrCheck(
                NeteaseQrStatus.ERROR,
                message = e.message ?: "网易云扫码检查失败"
            )
        }
    }

    private fun applySession(rawCookie: String, profile: NeteaseProfile?) {
        synchronized(lock) {
            cookie = rawCookie
            mmkv.encode(KEY_COOKIE, rawCookie)
            if (profile != null) {
                mmkv.encode(KEY_UID, profile.userId)
                mmkv.encode(KEY_NICKNAME, profile.nickname)
                mmkv.encode(KEY_AVATAR, profile.avatarUrl.orEmpty())
            }
        }
        NeteaseAccountState.apply(
            loggedIn = true,
            userId = profile?.userId ?: NeteaseAccountState.userId,
            nickname = profile?.nickname ?: NeteaseAccountState.nickname,
            avatarUrl = profile?.avatarUrl ?: NeteaseAccountState.avatarUrl
        )
    }

    /** 用本地 Cookie 刷新账号资料；失败保留当前登录态，避免瞬时网络错误退出账号。 */
    suspend fun refreshAccount(): Result<NeteaseProfile?> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRestored()
            if (cookie.isBlank()) return@runCatching null
            val profile = fetchProfile()
            if (profile != null) {
                synchronized(lock) {
                    mmkv.encode(KEY_UID, profile.userId)
                    mmkv.encode(KEY_NICKNAME, profile.nickname)
                    mmkv.encode(KEY_AVATAR, profile.avatarUrl.orEmpty())
                }
                NeteaseAccountState.apply(true, profile.userId, profile.nickname, profile.avatarUrl)
            }
            profile
        }
    }

    suspend fun logout() {
        withContext(Dispatchers.IO) {
            ensureRestored()
            runCatching { getJson(apiUrl("/api/logout"), withCookie = true) }
        }
        synchronized(lock) {
            cookie = ""
            mmkv.removeValueForKey(KEY_COOKIE)
            mmkv.removeValueForKey(KEY_UID)
            mmkv.removeValueForKey(KEY_NICKNAME)
            mmkv.removeValueForKey(KEY_AVATAR)
        }
        NeteaseAccountState.clear()
    }

    private fun fetchProfile(): NeteaseProfile? {
        return runCatching {
            val body = getJson(apiUrl("/api/nuser/account/get"), withCookie = true)
            val profile = body.optJSONObject("profile") ?: return@runCatching null
            val userId = profile.optLong("userId", 0L).takeIf { it > 0L }?.toString()
                ?: return@runCatching null
            NeteaseProfile(
                userId = userId,
                nickname = profile.optString("nickname").takeIf { it.isNotBlank() } ?: "网易云用户",
                avatarUrl = profile.optString("avatarUrl").takeIf { it.isNotBlank() }
            )
        }.getOrNull()
    }

    // ---------- 搜索 ----------

    suspend fun searchSongs(
        keyword: String,
        limit: Int = 30,
        offset: Int = 0
    ): Result<List<NeteaseSong>> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRestored()
            val body = getJson(
                apiUrl(
                    "/api/search/get",
                    "s" to keyword,
                    "type" to "1",
                    "limit" to limit.toString(),
                    "offset" to offset.toString()
                ),
                withCookie = true
            )
            val songs = body.optJSONObject("result")?.optJSONArray("songs") ?: JSONArray()
            (0 until songs.length()).mapNotNull { index ->
                parseSong(songs.optJSONObject(index))
            }
        }
    }

    private fun parseSong(song: JSONObject?): NeteaseSong? {
        if (song == null) return null
        val id = song.optLong("id", 0L).takeIf { it > 0L } ?: return null
        val name = song.optString("name").takeIf { it.isNotBlank() } ?: return null
        val artistsArray = song.optJSONArray("artists")
        val artists = buildList {
            if (artistsArray != null) {
                for (i in 0 until artistsArray.length()) {
                    val artist = artistsArray.optJSONObject(i)?.optString("name").orEmpty().trim()
                    if (artist.isNotEmpty()) add(artist)
                }
            }
        }.joinToString("、").ifBlank { "未知歌手" }
        val albumObject = song.optJSONObject("album")
        val album = albumObject?.optString("name").orEmpty().trim().ifBlank { "未知专辑" }
        val artwork = albumObject?.optString("picUrl").orEmpty().trim().ifEmpty { null }
        return NeteaseSong(
            id = id,
            name = name.trim(),
            artists = artists,
            album = album,
            durationMs = song.optLong("duration", 0L),
            artworkUrl = artwork,
            fee = song.optInt("fee", 0)
        )
    }

    // ---------- 播放地址 ----------

    /**
     * 解析歌曲 URL。该方法是 ExoPlayer 数据源线程使用的阻塞入口：按请求档位
     * 逐级降级，任一档拿到地址即返回；CDN 地址统一升级为 HTTPS。
     */
    @Throws(IOException::class)
    fun resolvePlayUrlBlocking(
        songId: String,
        requestedLevel: String = currentQuality()
    ): NeteaseResolvedUrl {
        ensureRestored()
        val cleanId = songId.trim().toLongOrNull()
            ?: throw IOException("网易云歌曲 id 无效: $songId")
        var lastMessage = "接口未返回播放地址"
        for (level in NeteaseQuality.downgradeChain(requestedLevel)) {
            val body = try {
                getJson(
                    apiUrl(
                        "/api/song/enhance/player/url/v1",
                        "ids" to "[$cleanId]",
                        "level" to level,
                        "encodeType" to "flac"
                    ),
                    withCookie = true
                )
            } catch (e: IOException) {
                lastMessage = e.message ?: lastMessage
                continue
            }
            val item = body.optJSONArray("data")?.optJSONObject(0)
            val url = item?.optString("url").orEmpty().trim()
            if (item == null || url.isEmpty()) {
                lastMessage = body.optString("message").ifBlank { "requested=$level" }
                continue
            }
            val trialInfo = item.opt("freeTrialInfo")
            val trial = trialInfo != null && trialInfo != JSONObject.NULL &&
                trialInfo.toString() != "null"
            return NeteaseResolvedUrl(
                url = if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url,
                level = item.optString("level").takeIf { it.isNotBlank() } ?: level,
                trial = trial
            )
        }
        // 对应 SPlayer /api/unblock/netease：官方接口因版权/VIP 拿不到地址时，
        // 用 GD 音乐台按网易云歌曲 id 取备用地址。外发请求不携带用户 Cookie。
        val fallback = resolveGdFallback(songId)
        if (fallback != null) {
            return NeteaseResolvedUrl(url = fallback, level = "standard", trial = false)
        }
        throw IOException("网易云播放地址不可用: $lastMessage")
    }

    private fun resolveGdFallback(songId: String): String? = runCatching {
        val url = "https://music-api.gdstudio.xyz/api.php".toHttpUrl().newBuilder()
            .addQueryParameter("types", "url")
            .addQueryParameter("id", songId)
            .build()
        val body = getJson(url, withCookie = false)
        val value = body.optString("url").trim()
        when {
            value.isEmpty() -> null
            value.startsWith("http://") -> "https://" + value.removePrefix("http://")
            else -> value
        }
    }.getOrNull()

    // ---------- 歌词 ----------

    suspend fun fetchLyrics(songId: String): Result<NeteaseLyrics> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRestored()
            val body = getJson(
                apiUrl(
                    "/api/song/lyric",
                    "id" to songId,
                    "lv" to "-1",
                    "kv" to "-1",
                    "tv" to "-1"
                ),
                withCookie = true
            )
            val lrc = body.optJSONObject("lrc")?.optString("lyric").orEmpty()
            if (lrc.isBlank()) throw IOException("网易云歌词为空")
            NeteaseLyrics(
                lrc = lrc,
                translation = body.optJSONObject("tlyric")
                    ?.optString("lyric")
                    ?.takeIf { it.isNotBlank() }
            )
        }
    }

    // ---------- HTTP ----------

    private fun apiUrl(path: String, vararg params: Pair<String, String>): HttpUrl {
        val builder = "$API_BASE$path".toHttpUrl().newBuilder()
        params.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build()
    }

    private fun normalizeCookie(raw: String): String =
        raw.split(';')
            .map { it.trim() }
            .filter { it.contains('=') && !it.startsWith("=") }
            .joinToString("; ")

    private fun getJson(url: HttpUrl, withCookie: Boolean = true): JSONObject {
        ensureRestored()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_UA)
            .header("Referer", "https://music.163.com/")
            .header("Accept", "application/json, text/plain, */*")
            .apply {
                if (withCookie) {
                    val current = cookie
                    if (current.isNotBlank()) {
                        // SPlayer 的请求层固定补 os=pc：高码率歌曲链接依赖该客户端标记。
                        val hasOs = current.split(';').any { it.trim().startsWith("os=") }
                        header("Cookie", if (hasOs) current else "$current; os=pc")
                    }
                }
            }
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("网易云 HTTP ${response.code}: ${text.take(160)}")
            }
            val json = runCatching { JSONObject(text) }.getOrNull()
                ?: throw IOException("网易云响应不是 JSON: ${text.take(160)}")
            return json
        }
    }
}

package yos.music.player.data.repositories

import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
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
    val fee: Int = 0,
    val albumId: Long? = null
)

data class NeteaseProfile(
    val userId: String,
    val nickname: String,
    val avatarUrl: String?,
    val vipType: Int = 0
) {
    val isVip: Boolean get() = vipType > 0
}

/** 网易云用户歌单；[liked] 对应 specialType=5（我喜欢的音乐）。 */
data class NeteasePlaylist(
    val id: Long,
    val name: String,
    val coverUrl: String?,
    val trackCount: Int,
    val liked: Boolean,
    val creatorName: String? = null
)

/** 网易云榜单；id 可直接作为歌单 id 拉取完整曲目。 */
data class NeteaseChart(
    val id: Long,
    val name: String,
    val coverUrl: String?,
    val trackCount: Int,
    val updateFrequency: String? = null,
    val topSongs: List<String> = emptyList()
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
    private const val EAPI_BASE = "https://interface.music.163.com"
    private const val EAPI_KEY = "e82ckenh8dichen8"
    private const val EAPI_UA = "NeteaseMusic 9.0.90/5038 (iPhone; iOS 16.2; zh_CN)"
    private const val WEAPI_PRESET_KEY = "0CoJUm6Qyw8W8jud"
    private const val WEAPI_IV = "0102030405060708"
    private const val WEAPI_BASE62 =
        "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private const val WEAPI_PUBLIC_KEY_B64 =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDgtQn2JZ34ZC28NWYpAUd98iZ37BUrX/aKzmFbt7clFSs6sXqHauqKWqdtLkF2KexO40H1YTX8z2lSgBBOAxLsvaklV8k4cBFK9snQXE9/DDaFt6Rr7iVZMldczhC0JNgTz+SHXT6CBHuX3e9SdB1Ua44oncaTWz7OBGLbCiK45wIDAQAB"
    private const val ANON_XOR_KEY = "3go8&\$8*3*3h0k(2)2"
    private const val MMKV_ID = "netease_auth"
    private const val KEY_COOKIE = "cookie"
    private const val KEY_UID = "user_id"
    private const val KEY_NICKNAME = "nickname"
    private const val KEY_AVATAR = "avatar_url"
    private const val KEY_QUALITY = "quality"
    private const val KEY_VIP = "vip"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_ANON = "anonymous_token"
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
    private val anonymousLock = Any()
    private val songMetaCache = ConcurrentHashMap<String, Pair<String, String>>()

    /** EAPI 登录需要稳定的客户端设备标识；同一安装内复用，避免每次换设备触发风控。 */
    private val deviceId: String by lazy {
        mmkv.decodeString(KEY_DEVICE_ID)?.takeIf { it.length >= 16 }
            ?: generateDeviceId().also { mmkv.encode(KEY_DEVICE_ID, it) }
    }

    @Volatile
    private var cookie: String = ""
    @Volatile
    private var anonymousToken: String = ""
    @Volatile
    private var restored = false

    /** 当前账号「我喜欢的音乐」中的歌曲 id，供红心状态与喜欢操作 O(1) 查询。 */
    val favoriteIds = mutableStateOf<Set<Long>>(emptySet())

    /** 红心变更信号：喜欢页据此静默重新拉取歌单，避免切回时仍显示旧列表。 */
    val favoritesRevision = mutableStateOf(0)

    /** 最近一次列表响应里的「我喜欢的音乐」，喜欢页刷新时省掉一次 user/playlist 请求。 */
    @Volatile
    var likedPlaylist: NeteasePlaylist? = null
        private set

    @Volatile
    private var requestedPlaylist: NeteasePlaylist? = null

    /** 首页/榜单/资料库点击歌单时写入，NeteaseHome 自动打开（可来自任意网易云歌单）。 */
    fun requestPlaylist(playlist: NeteasePlaylist) {
        requestedPlaylist = playlist
    }

    fun consumeRequestedPlaylist(): NeteasePlaylist? = synchronized(lock) {
        val playlist = requestedPlaylist
        requestedPlaylist = null
        playlist
    }

    private data class EapiResponse(val body: JSONObject, val cookie: String)

    fun restoreSession() {
        synchronized(lock) {
            if (restored) return
            cookie = mmkv.decodeString(KEY_COOKIE).orEmpty()
            anonymousToken = mmkv.decodeString(KEY_ANON).orEmpty()
            val loggedIn = cookie.split(';').any { it.trim().startsWith("MUSIC_U=", ignoreCase = false) }
            NeteaseAccountState.apply(
                loggedIn = loggedIn,
                userId = mmkv.decodeString(KEY_UID),
                nickname = mmkv.decodeString(KEY_NICKNAME),
                avatarUrl = mmkv.decodeString(KEY_AVATAR),
                isVip = mmkv.decodeBool(KEY_VIP, false)
            )
            restored = true
        }
    }

    private fun ensureRestored() {
        if (!restored) restoreSession()
    }

    private fun generateDeviceId(): String {
        val bytes = ByteArray(26)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02X".format(it) }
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

    fun toQueueMediaItem(song: NeteaseSong): YosMediaItem {
        songMetaCache[song.id.toString()] = song.name to song.artists
        return YosMediaItem(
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
    }

    // ---------- 二维码登录 ----------

    /** 生成二维码 key（对应 SPlayer 的 qrKey）。 */
    suspend fun createQrKey(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRestored()
            val body = eapiPost(
                "/api/login/qrcode/unikey",
                JSONObject().put("type", 3),
                includeUserCookie = false
            ).body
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
            val response = eapiPost(
                "/api/login/qrcode/client/login",
                JSONObject().put("key", key).put("type", 3),
                includeUserCookie = false
            )
            val body = response.body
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
                    val bodyCookie = normalizeCookie(body.opt("cookie") as? String ?: "")
                    val successCookie = mergeCookies(response.cookie, bodyCookie)
                    if (!successCookie.contains("MUSIC_U=")) {
                        return@withContext NeteaseQrCheck(
                            NeteaseQrStatus.ERROR,
                            message = "登录响应缺少 MUSIC_U"
                        )
                    }
                    applySession(successCookie, fetchProfile())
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
                mmkv.encode(KEY_VIP, profile.isVip)
            }
        }
        NeteaseAccountState.apply(
            loggedIn = true,
            userId = profile?.userId ?: NeteaseAccountState.userId,
            nickname = profile?.nickname ?: NeteaseAccountState.nickname,
            avatarUrl = profile?.avatarUrl ?: NeteaseAccountState.avatarUrl,
            isVip = profile?.isVip ?: NeteaseAccountState.isVip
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
                    mmkv.encode(KEY_VIP, profile.isVip)
                }
                NeteaseAccountState.apply(
                    true,
                    profile.userId,
                    profile.nickname,
                    profile.avatarUrl,
                    profile.isVip
                )
            }
            profile
        }
    }

    suspend fun logout() {
        withContext(Dispatchers.IO) {
            ensureRestored()
            runCatching { eapiPost("/api/logout", JSONObject(), includeUserCookie = true) }
        }
        synchronized(lock) {
            cookie = ""
            mmkv.removeValueForKey(KEY_COOKIE)
            mmkv.removeValueForKey(KEY_UID)
            mmkv.removeValueForKey(KEY_NICKNAME)
            mmkv.removeValueForKey(KEY_AVATAR)
            mmkv.removeValueForKey(KEY_VIP)
        }
        favoriteIds.value = emptySet()
        likedPlaylist = null
        favoritesRevision.value++
        NeteaseAccountState.clear()
    }

    private fun fetchProfile(): NeteaseProfile? {
        return runCatching {
            val body = runCatching {
                eapiPost("/api/nuser/account/get", JSONObject(), includeUserCookie = true).body
            }.getOrNull() ?: getJson(apiUrl("/api/nuser/account/get"), withCookie = true)
            val profile = body.optJSONObject("profile") ?: return@runCatching null
            val userId = profile.optLong("userId", 0L).takeIf { it > 0L }?.toString()
                ?: return@runCatching null
            val vipType = maxOf(
                body.optJSONObject("account")?.optInt("vipType", 0) ?: 0,
                profile.optInt("vipType", 0)
            )
            NeteaseProfile(
                userId = userId,
                nickname = profile.optString("nickname").takeIf { it.isNotBlank() } ?: "网易云用户",
                avatarUrl = normalizeArtwork(profile.optString("avatarUrl")),
                vipType = vipType
            )
        }.getOrNull()
    }

    // ---------- 用户歌单 / 我喜欢的音乐 ----------

    /**
     * 拉取当前网易云账号的歌单列表。specialType=5 即「我喜欢的音乐」，
     * 其余条目按用户歌单原样展示。
     */
    suspend fun fetchUserPlaylists(): Result<List<NeteasePlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRestored()
            val uid = NeteaseAccountState.userId
                ?: refreshAccount().getOrNull()?.userId
                ?: throw IOException("请先登录网易云音乐")
            val body = getJson(
                apiUrl(
                    "/api/user/playlist",
                    "uid" to uid,
                    "limit" to "1000",
                    "offset" to "0",
                    "includeVideo" to "true"
                ),
                withCookie = true
            )
            val array = body.optJSONArray("playlist") ?: JSONArray()
            val list = (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optLong("id", 0L).takeIf { it > 0L } ?: return@mapNotNull null
                val name = item.optString("name").trim().ifEmpty { "未命名歌单" }
                NeteasePlaylist(
                    id = id,
                    name = name,
                    coverUrl = normalizeArtwork(item.optString("coverImgUrl")),
                    trackCount = item.optInt("trackCount", 0).coerceAtLeast(0),
                    liked = item.optInt("specialType", 0) == 5 || name == "我喜欢的音乐",
                    creatorName = item.optJSONObject("creator")
                        ?.optString("nickname")
                        ?.takeIf { it.isNotBlank() }
                )
            }
            likedPlaylist = list.firstOrNull { it.liked }
            list
        }
    }

    /** 按 playlist detail 的 trackIds 分批取歌曲详情，兼容搜索接口字段与 v3 的 ar/al/dt 字段。 */
    suspend fun fetchPlaylistSongs(playlistId: Long): Result<List<NeteaseSong>> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRestored()
            val detail = getJson(
                apiUrl(
                    "/api/v6/playlist/detail",
                    "id" to playlistId.toString(),
                    "n" to "100000",
                    "s" to "8"
                ),
                withCookie = true
            )
            val playlist = detail.optJSONObject("playlist")
                ?: throw IOException("网易云歌单详情为空")
            val trackIds = playlist.optJSONArray("trackIds")
            if (trackIds != null && trackIds.length() > 0) {
                val ids = ArrayList<Long>(trackIds.length())
                for (i in 0 until trackIds.length()) {
                    val id = trackIds.optJSONObject(i)?.optLong("id", 0L) ?: 0L
                    if (id > 0L) ids.add(id)
                }
                val out = ArrayList<NeteaseSong>(ids.size)
                for (chunk in ids.chunked(100)) {
                    val c = chunk.joinToString(prefix = "[", postfix = "]") { id ->
                        "{\"id\":$id}"
                    }
                    val songsBody = getJson(
                        apiUrl("/api/v3/song/detail", "c" to c),
                        withCookie = true
                    )
                    val songs = songsBody.optJSONArray("songs") ?: JSONArray()
                    for (i in 0 until songs.length()) {
                        parseSong(songs.optJSONObject(i))?.let { out.add(it) }
                    }
                }
                return@runCatching out
            }
            val tracks = playlist.optJSONArray("tracks") ?: JSONArray()
            (0 until tracks.length()).mapNotNull { index ->
                parseSong(tracks.optJSONObject(index))
            }
        }
    }

    /** 刷新当前账号喜欢的歌曲 id；可传入已拿到的「我喜欢的音乐」歌单 id 省一次列表请求。 */
    suspend fun refreshFavoriteIds(playlistId: Long? = null): Result<Set<Long>> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureRestored()
                val id = playlistId ?: fetchUserPlaylists().getOrThrow()
                    .firstOrNull { it.liked }?.id
                    ?: throw IOException("未找到「我喜欢的音乐」歌单")
                val detail = getJson(
                    apiUrl(
                        "/api/v6/playlist/detail",
                        "id" to id.toString(),
                        "n" to "100000",
                        "s" to "8"
                    ),
                    withCookie = true
                )
                val array = detail.optJSONObject("playlist")?.optJSONArray("trackIds")
                val ids = HashSet<Long>()
                if (array != null) {
                    for (i in 0 until array.length()) {
                        val trackId = array.optJSONObject(i)?.optLong("id", 0L) ?: 0L
                        if (trackId > 0L) ids.add(trackId)
                    }
                }
                favoriteIds.value = ids
                ids
            }
        }

    /** 网易云红心：写入 /api/radio/like 并同步本地状态（失败不改集合）。 */
    suspend fun setSongLike(songId: Long, like: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRestored()
            val data = JSONObject()
                .put("alg", "itembased")
                .put("trackId", songId)
                .put("like", like)
                .put("time", "3")
            val body = weapiPost("/api/radio/like", data, includeUserCookie = true).body
            val code = body.optInt("code")
            if (code != 200) {
                throw IOException(body.optString("message").ifBlank { "网易云喜欢操作失败: $code" })
            }
            favoriteIds.value = if (like) favoriteIds.value + songId else favoriteIds.value - songId
            favoritesRevision.value++
            Unit
        }
    }

    // ---------- 首页 / 榜单 / FM ----------

    suspend fun fetchPersonalizedPlaylists(limit: Int = 10): Result<List<NeteasePlaylist>> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureRestored()
                val body = getJson(
                    apiUrl("/api/personalized/playlist", "limit" to limit.toString()),
                    withCookie = true
                )
                val array = body.optJSONArray("result") ?: JSONArray()
                (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val id = item.optLong("id", 0L).takeIf { it > 0L } ?: return@mapNotNull null
                    NeteasePlaylist(
                        id = id,
                        name = item.optString("name").trim().ifEmpty { "推荐歌单" },
                        coverUrl = normalizeArtwork(item.opt("picUrl") as? String),
                        trackCount = item.optInt("trackCount", 0).coerceAtLeast(0),
                        liked = false,
                        creatorName = item.optJSONObject("creator")
                            ?.optString("nickname")
                            ?.takeIf { it.isNotBlank() }
                    )
                }
            }
        }

    suspend fun fetchToplists(): Result<List<NeteaseChart>> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRestored()
            val body = getJson(apiUrl("/api/toplist/detail"), withCookie = true)
            val array = body.optJSONArray("list") ?: JSONArray()
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optLong("id", 0L).takeIf { it > 0L } ?: return@mapNotNull null
                val topSongs = ArrayList<String>()
                val tracks = item.optJSONArray("tracks")
                if (tracks != null) {
                    for (i in 0 until tracks.length()) {
                        val track = tracks.optJSONObject(i) ?: continue
                        val first = track.optString("first").trim()
                        val second = track.optString("second").trim()
                        if (first.isNotEmpty()) {
                            topSongs.add(if (second.isNotEmpty()) "$first - $second" else first)
                        }
                    }
                }
                NeteaseChart(
                    id = id,
                    name = item.optString("name").trim().ifEmpty { "榜单" },
                    coverUrl = normalizeArtwork(item.opt("coverImgUrl") as? String),
                    trackCount = item.optInt("trackCount", 0).coerceAtLeast(0),
                    updateFrequency = item.optString("updateFrequency").takeIf { it.isNotBlank() },
                    topSongs = topSongs
                )
            }
        }
    }

    suspend fun fetchNewSongs(limit: Int = 20): Result<List<NeteaseSong>> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRestored()
            val body = getJson(
                apiUrl(
                    "/api/personalized/newsong",
                    "type" to "recommend",
                    "limit" to limit.toString()
                ),
                withCookie = true
            )
            val array = body.optJSONArray("result") ?: JSONArray()
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val song = parseSong(item.optJSONObject("song")) ?: return@mapNotNull null
                val picUrl = normalizeArtwork(item.opt("picUrl") as? String)
                if (picUrl == null) song else song.copy(artworkUrl = song.artworkUrl ?: picUrl)
            }
        }
    }

    suspend fun fetchPersonalFm(): Result<List<NeteaseSong>> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRestored()
            val body = getJson(apiUrl("/api/v1/radio/get"), withCookie = true)
            val array = body.optJSONArray("data") ?: JSONArray()
            (0 until array.length()).mapNotNull { index ->
                parseSong(array.optJSONObject(index))
            }
        }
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
                    // cloudsearch 返回 al.picUrl/ar/dt；旧 search/get 只给 album.picId，
                    // 搜索页因此没有专辑封面。
                    "/api/cloudsearch/pc",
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
        val artistsArray = song.optJSONArray("artists") ?: song.optJSONArray("ar")
        val artists = buildList {
            if (artistsArray != null) {
                for (i in 0 until artistsArray.length()) {
                    val artist = artistsArray.optJSONObject(i)?.optString("name").orEmpty().trim()
                    if (artist.isNotEmpty()) add(artist)
                }
            }
        }.joinToString("、").ifBlank { "未知歌手" }
        val albumObject = song.optJSONObject("album") ?: song.optJSONObject("al")
        val album = albumObject?.optString("name").orEmpty().trim().ifBlank { "未知专辑" }
        val artwork = normalizeArtwork(
            albumObject?.optString("picUrl").orEmpty().trim()
                .ifEmpty { albumObject?.optString("blurPicUrl").orEmpty().trim() }
        )
        val duration = song.optLong("duration", 0L).takeIf { it > 0L }
            ?: song.optLong("dt", 0L)
        songMetaCache[id.toString()] = name.trim() to artists
        return NeteaseSong(
            id = id,
            name = name.trim(),
            artists = artists,
            album = album,
            durationMs = duration,
            artworkUrl = artwork,
            fee = song.optInt("fee", 0),
            albumId = albumObject?.optLong("id", 0L)?.takeIf { it > 0L }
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
        // 账号有 VIP：只使用网易云官方音源，官方拿不到也不回退第三方；
        // 非 VIP：官方只有试听/无地址时，才走备用音源链。
        val isVip = NeteaseAccountState.isVip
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
            val url = (item?.opt("url") as? String)?.trim().orEmpty()
            if (item == null || !url.startsWith("http://") && !url.startsWith("https://")) {
                lastMessage = body.optString("message").ifBlank { "requested=$level" }
                continue
            }
            val trialInfo = item.opt("freeTrialInfo")
            val trial = trialInfo != null && trialInfo != JSONObject.NULL &&
                trialInfo.toString() != "null"
            val resolved = NeteaseResolvedUrl(
                url = if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url,
                level = item.optString("level").takeIf { it.isNotBlank() } ?: level,
                trial = trial
            )
            if (trial && !isVip) {
                // 非 VIP 遇到会员试听片段：走备用音源拿完整歌曲，失败才退回试听。
                val fallback = resolveAlternativeFallback(songId)
                if (fallback != null) return NeteaseResolvedUrl(fallback, "standard", trial = false)
            }
            return resolved
        }
        // 对应 SPlayer /api/unblock/netease：官方接口因版权/VIP 拿不到地址时，
        // 用 GD 音乐台按网易云歌曲 id 取备用地址。外发请求不携带用户 Cookie。
        if (!isVip) {
            val fallback = resolveAlternativeFallback(songId)
            if (fallback != null) {
                return NeteaseResolvedUrl(url = fallback, level = "standard", trial = false)
            }
        }
        throw IOException("网易云播放地址不可用: $lastMessage")
    }

    /**
     * 网易云官方不可用时的备用音源链：
     * 1) GD 音乐台按网易云 id 取地址；
     * 2) GD 没有该曲时，按歌名/歌手搜索结果走 Kuwo/Bodian 完整音源。
     */
    private fun resolveAlternativeFallback(songId: String): String? {
        resolveGdFallback(songId)?.let { return it }
        val meta = songMetaCache[songId] ?: return null
        return runCatching {
            ExternalAudioResolver.resolve(meta.first, meta.second)
        }.getOrNull()
    }

    private fun resolveGdFallback(songId: String): String? {
        val url = "https://music-api.gdstudio.xyz/api.php".toHttpUrl().newBuilder()
            .addQueryParameter("types", "url")
            .addQueryParameter("id", songId)
            .build()
        repeat(2) { attempt ->
            val value = runCatching {
                val body = getJson(url, withCookie = false)
                val parsed = (body.opt("url") as? String)?.trim().orEmpty()
                parsed
            }.getOrDefault("")
            if (value.startsWith("http://") || value.startsWith("https://")) {
                return if (value.startsWith("http://")) {
                    "https://" + value.removePrefix("http://")
                } else {
                    value
                }
            }
            if (attempt == 0) Thread.sleep(250)
        }
        return null
    }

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

    private fun normalizeArtwork(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty() || value == "null") return null
        return if (value.startsWith("http://")) "https://" + value.removePrefix("http://") else value
    }

    private fun normalizeCookie(raw: String): String =
        raw.split(';')
            .map { it.trim() }
            .filter { it.contains('=') && !it.startsWith("=") }
            .joinToString("; ")

    /** 同名 Cookie 以后出现的为准（Set-Cookie 刷新覆盖旧值）。 */
    private fun mergeCookies(vararg raw: String): String {
        val map = LinkedHashMap<String, String>()
        raw.forEach { part ->
            part.split(';').forEach { segment ->
                val trimmed = segment.trim()
                val index = trimmed.indexOf('=')
                if (index > 0) {
                    map[trimmed.substring(0, index).trim()] = trimmed.substring(index + 1).trim()
                }
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun cookieValue(name: String): String = cookieValueOf(cookie, name)

    private fun cookieValueOf(raw: String, name: String): String =
        raw.split(';')
            .asSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=')
            .orEmpty()

    private fun cookieHeader(header: JSONObject): String {
        val parts = ArrayList<String>()
        val keys = header.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            parts.add("${encodeCookie(key)}=${encodeCookie(header.opt(key)?.toString().orEmpty())}")
        }
        return parts.joinToString("; ")
    }

    private fun encodeCookie(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun eapiHeader(): JSONObject {
        val header = JSONObject()
        // 与 SPlayer 的 NcmAPI 默认值对齐：登录二维码按 PC 客户端签发。
        header.put("osver", "Microsoft-Windows-10-Professional-build-19045-64bit")
        header.put("deviceId", deviceId)
        header.put("os", "pc")
        header.put("appver", "3.1.17.204416")
        header.put("versioncode", "140")
        header.put("mobilename", "")
        header.put("buildver", System.currentTimeMillis().toString().take(10))
        header.put("resolution", "1920x1080")
        header.put("__csrf", cookieValue("__csrf"))
        header.put("channel", "netease")
        val random = java.util.concurrent.ThreadLocalRandom.current().nextInt(1000)
            .toString().padStart(4, '0')
        header.put("requestId", "${System.currentTimeMillis()}_$random")
        return header
    }

    private fun eapiEncrypt(uri: String, text: String): String {
        val digest = MessageDigest.getInstance("MD5")
            .digest("nobody${uri}use${text}md5forencrypt".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val payload = "$uri-36cd479b6b5-$text-36cd479b6b5-$digest"
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(EAPI_KEY.toByteArray(Charsets.UTF_8), "AES")
        )
        return cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .uppercase()
    }

    private fun ensureAnonymousToken() {
        if (anonymousToken.isNotBlank() || cookieValue("MUSIC_U").isNotBlank()) return
        synchronized(anonymousLock) {
            if (anonymousToken.isNotBlank() || cookieValue("MUSIC_U").isNotBlank()) return
            runCatching { registerAnonymousToken() }
        }
    }

    /**
     * 与 SPlayer generateConfig() 一致：先用 WEAPI 注册匿名设备，拿到 MUSIC_A。
     * 登录二维码由这个匿名会话签发，缺它时扫码端可能直接判为无效登录方式。
     */
    private fun registerAnonymousToken() {
        val encodedId = Base64.getEncoder().encodeToString(
            run {
                val digest = cloudMusicDllEncodeId(deviceId)
                "$deviceId $digest".toByteArray(Charsets.UTF_8)
            }
        )
        val data = JSONObject()
            .put("username", encodedId)
            .put("e_r", false)
            .put("csrf_token", cookieValue("__csrf"))
        val (params, encSecKey) = weapiEncrypt(data.toString())
        val header = eapiHeader()
        val request = Request.Builder()
            .url("$API_BASE/weapi/register/anonimous")
            .header("User-Agent", DEFAULT_UA)
            .header("Referer", "https://music.163.com/")
            .header("Cookie", cookieHeader(header))
            .post(
                FormBody.Builder()
                    .add("params", params)
                    .add("encSecKey", encSecKey)
                    .build()
            )
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("网易云匿名注册 HTTP ${response.code}")
            val body = JSONObject(text)
            if (body.optInt("code") != 200) {
                throw IOException("网易云匿名注册失败: ${body.optString("message").ifBlank { body.optString("msg") }}")
            }
            val setCookie = response.headers("Set-Cookie")
                .joinToString("; ") { it.substringBefore(';') }
            val token = cookieValueOf(normalizeCookie(setCookie), "MUSIC_A")
            if (token.isBlank()) throw IOException("网易云匿名注册未返回 MUSIC_A")
            anonymousToken = token
            mmkv.encode(KEY_ANON, token)
        }
    }

    private fun cloudMusicDllEncodeId(input: String): String {
        val key = ANON_XOR_KEY.toByteArray(Charsets.UTF_8)
        val chars = StringBuilder(input.length)
        for (i in input.indices) {
            chars.append((input[i].code xor key[i % key.size].toInt()).toChar())
        }
        val digest = MessageDigest.getInstance("MD5")
            .digest(chars.toString().toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(digest)
    }

    private fun weapiEncrypt(text: String): Pair<String, String> {
        val random = SecureRandom()
        val secretKey = buildString(16) {
            repeat(16) { append(WEAPI_BASE62[random.nextInt(WEAPI_BASE62.length)]) }
        }
        val params = aesCbcBase64(
            aesCbcBase64(text, WEAPI_PRESET_KEY),
            secretKey
        )
        return params to rsaEncryptNoPadding(secretKey.reversed())
    }

    private fun aesCbcBase64(text: String, key: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(WEAPI_IV.toByteArray(Charsets.UTF_8))
        )
        return Base64.getEncoder().encodeToString(cipher.doFinal(text.toByteArray(Charsets.UTF_8)))
    }

    private fun rsaEncryptNoPadding(text: String): String {
        val keyBytes = Base64.getDecoder().decode(WEAPI_PUBLIC_KEY_B64)
        val publicKey = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(keyBytes)) as RSAPublicKey
        val size = (publicKey.modulus.bitLength() + 7) / 8
        val input = ByteArray(size)
        val raw = text.toByteArray(Charsets.UTF_8)
        System.arraycopy(raw, 0, input, size - raw.size, raw.size)
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        return cipher.doFinal(input).joinToString("") { "%02x".format(it) }
    }

    /**
     * SPlayer 使用的 EAPI 登录请求。二维码 key / 状态查询必须走这条链路：
     * 裸 GET 返回的 unikey 与客户端登录会话不一致，手机端会直接提示
     * “登录失败，请切换其他登录方式”。
     */
    private fun eapiPost(
        uri: String,
        data: JSONObject,
        includeUserCookie: Boolean
    ): EapiResponse {
        ensureRestored()
        val header = eapiHeader()
        val musicU = cookieValue("MUSIC_U")
        if (includeUserCookie && musicU.isNotBlank()) header.put("MUSIC_U", musicU)
        if (musicU.isBlank()) {
            ensureAnonymousToken()
            if (anonymousToken.isNotBlank()) header.put("MUSIC_A", anonymousToken)
        }
        val payload = JSONObject()
            .put("e_r", false)
            .put("header", header)
        val keys = data.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            payload.put(key, data.opt(key))
        }
        val encrypted = eapiEncrypt(uri, payload.toString())
        val path = uri.removePrefix("/api/")
        val request = Request.Builder()
            .url("$EAPI_BASE/eapi/$path")
            .header("User-Agent", EAPI_UA)
            .header("Referer", "https://music.163.com/")
            .header("Cookie", cookieHeader(header))
            .post(FormBody.Builder().add("params", encrypted).build())
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("网易云 EAPI HTTP ${response.code}: ${text.take(160)}")
            }
            val json = runCatching { JSONObject(text) }.getOrNull()
                ?: throw IOException("网易云 EAPI 响应不是 JSON: ${text.take(160)}")
            val setCookie = response.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
            return EapiResponse(json, normalizeCookie(setCookie))
        }
    }

    /** 登录态 WEAPI 请求（红心等写操作与 SPlayer 使用同一链路）。 */
    private fun weapiPost(
        uri: String,
        data: JSONObject,
        includeUserCookie: Boolean
    ): EapiResponse {
        ensureRestored()
        val header = eapiHeader()
        val musicU = cookieValue("MUSIC_U")
        if (includeUserCookie && musicU.isNotBlank()) header.put("MUSIC_U", musicU)
        val musicA = cookieValue("MUSIC_A")
        val anon = if (musicA.isNotBlank()) musicA else anonymousToken
        if (musicU.isBlank() && anon.isNotBlank()) header.put("MUSIC_A", anon)
        val payload = JSONObject()
            .put("e_r", false)
            .put("csrf_token", cookieValue("__csrf"))
        val keys = data.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            payload.put(key, data.opt(key))
        }
        val (params, encSecKey) = weapiEncrypt(payload.toString())
        val request = Request.Builder()
            .url("$API_BASE/weapi/${uri.removePrefix("/api/")}")
            .header("User-Agent", DEFAULT_UA)
            .header("Referer", "https://music.163.com/")
            .header("Cookie", cookieHeader(header))
            .post(
                FormBody.Builder()
                    .add("params", params)
                    .add("encSecKey", encSecKey)
                    .build()
            )
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("网易云 WEAPI HTTP ${response.code}: ${text.take(160)}")
            }
            val json = runCatching { JSONObject(text) }.getOrNull()
                ?: throw IOException("网易云 WEAPI 响应不是 JSON: ${text.take(160)}")
            val setCookie = response.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
            return EapiResponse(json, normalizeCookie(setCookie))
        }
    }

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

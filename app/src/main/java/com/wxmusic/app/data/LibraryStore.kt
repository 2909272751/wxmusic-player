package com.wxmusic.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Src
import com.wxmusic.app.core.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 本地曲库：
 * 1. 「我的歌单」（原入库记录，只存歌曲信息，不下载文件，0 积分）：JSON 持久化在 SharedPreferences
 * 2. 已下载到手机的本地文件：扫描 MediaStore（Music/万象点歌台/、Download/wxmusic/）+ 私有下载目录；
 *    同时维护一份 sidecar 元数据（歌手/专辑/封面/来源/音质），离线也能完整展示
 */
class LibraryStore(private val app: Context) {

    companion object {
        const val ALBUM_DIR = "聚合音乐"
        /** 旧版下载目录（v1.0–1.2 用过），扫描本地文件时一并兼容 */
        const val LEGACY_ALBUM_DIR = "万象点歌台"
        private const val TAG = "LibraryStore"
        private const val PREF = "wx_library"
        private const val KEY_RECORDS = "records_json"
        /** v2.2.18：「入库记录 → 我的歌单」迁移标记（幂等） */
        private const val KEY_MIGRATED_MY = "migrated_my_playlist_v1"
        private const val KEY_META = "local_meta_json"
        const val COVER_DIR = "covers"
        val AUDIO_EXTS = setOf("flac", "mp3", "m4a", "wav", "ogg", "opus", "ape", "aac")
    }

    private val prefs = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** v2.2.18：records 收敛为「我的歌单」的只读镜像（供推荐/媒体元数据等旧调用点使用） */
    private val _records = MutableStateFlow<List<Song>>(emptyList())
    val records: StateFlow<List<Song>> = _records.asStateFlow()

    private val _local = MutableStateFlow<List<Song>>(emptyList())
    val local: StateFlow<List<Song>> = _local.asStateFlow()

    /** 本地歌单（可含任意来源 Song，存完整字段；持久化在 SharedPreferences） */
    private val _playlists = MutableStateFlow<List<com.wxmusic.app.core.LocalPlaylist>>(emptyList())
    val playlists: StateFlow<List<com.wxmusic.app.core.LocalPlaylist>> = _playlists.asStateFlow()
    private val _recent = MutableStateFlow<List<Song>>(emptyList())
    /** 最近播放（点击过的歌：来自播放记录，跨重启保留） */
    val recent: StateFlow<List<Song>> = _recent.asStateFlow()
    private val _searchHistory = MutableStateFlow<List<String>>(emptyList())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    private val localMeta = HashMap<String, Song>()   // 文件名(不含扩展名) -> 元数据

    init {
        loadRecords()
        loadLocalMeta()
        loadPlaylists()
        // v2.2.18：「入库记录」并入「我的歌单」（幂等：按 key 去重，重复启动不重复加歌）
        migrateRecordsIntoMyPlaylist()
    }

    private fun migrateRecordsIntoMyPlaylist() {
        if (!migrationDone()) {
            val migrated = com.wxmusic.app.core.MyPlaylist.migrateRecords(_records.value, _playlists.value)
            _playlists.value = migrated
            // 清掉旧 records，避免两处维护同一份数据
            markMigrationDone()
            prefs.edit().remove(KEY_RECORDS).apply()
            _records.value = _playlists.value.firstOrNull { it.id == com.wxmusic.app.core.MyPlaylist.ID }?.songs.orEmpty()
            savePlaylists()
        } else if (com.wxmusic.app.core.MyPlaylist.ensure(_playlists.value).first().id != _playlists.value.firstOrNull()?.id) {
            _playlists.value = com.wxmusic.app.core.MyPlaylist.ensure(_playlists.value)
            savePlaylists()
        }
        if (_playlists.value.none { it.id == com.wxmusic.app.core.MyPlaylist.ID }) {
            _playlists.value = com.wxmusic.app.core.MyPlaylist.ensure(_playlists.value)
            savePlaylists()
        }
    }

    private fun migrationDone(): Boolean = prefs.getBoolean(KEY_MIGRATED_MY, false)
    private fun markMigrationDone() = prefs.edit().putBoolean(KEY_MIGRATED_MY, true).apply()

    // ------------------------------------------------------------- records

    private fun loadRecords() {
        val raw = prefs.getString(KEY_RECORDS, null) ?: return
        runCatching { _records.value = json.decodeFromString(ListSerializer(Song.serializer()), raw) }
            .onFailure { Log.w(TAG, "records decode failed", it) }
    }

    /** v2.2.18：收藏 = 加入「我的歌单」（只保存歌曲信息，不下载文件、不调用 API、0 积分） */
    @Synchronized
    fun addRecord(song: Song): Song {
        val rec = song.copy(
            recordedAt = System.currentTimeMillis(),
            localUri = "", localPath = "", localSize = 0L, localQuality = ""
        )
        val mine = _playlists.value.firstOrNull { it.id == com.wxmusic.app.core.MyPlaylist.ID }
            ?: com.wxmusic.app.core.LocalPlaylist(id = com.wxmusic.app.core.MyPlaylist.ID, name = com.wxmusic.app.core.MyPlaylist.NAME, createdAt = System.currentTimeMillis())
        val rest = mine.songs.filter { !(it.source == rec.source && it.id == rec.id) }
        val updated = mine.copy(songs = listOf(rec) + rest, updatedAt = System.currentTimeMillis())
        _playlists.value = listOf(updated) + _playlists.value.filter { it.id != com.wxmusic.app.core.MyPlaylist.ID }
        savePlaylists()
        return rec
    }

    @Synchronized
    fun removeRecord(source: String, id: String) {
        val mine = _playlists.value.firstOrNull { it.id == com.wxmusic.app.core.MyPlaylist.ID } ?: return
        val rest = mine.songs.filter { !(it.source == source && it.id == id) }
        if (rest.size == mine.songs.size) return
        _playlists.value = _playlists.value.map {
            if (it.id == com.wxmusic.app.core.MyPlaylist.ID) it.copy(songs = rest, updatedAt = System.currentTimeMillis()) else it
        }
        savePlaylists()
    }

    /** v2.2.18：全部本地歌单里的歌（先去重，按歌单顺序）——搜索「歌单命中 0 积分」用 */
    fun allPlaylistSongs(): List<Song> {
        val seen = HashSet<String>()
        val out = ArrayList<Song>()
        for (pl in _playlists.value) for (s in pl.songs) if (seen.add(s.key)) out.add(s)
        return out
    }

    /** v2.2.18：整张外部歌单加入本地歌单（使用外部原名，同名复用并按 key 去重）。返回 (歌单名, 实际新增数) */
    @Synchronized
    fun addToPlaylistNamed(name: String, songs: List<Song>): Pair<String, Int> {
        val clean = songs.filter { !it.isLocal || it.localUri.isNotBlank() }.map { it.copy(queueTag = "") }
        val id = "pl_" + System.currentTimeMillis().toString(36) + (100..999).random()
        val (pl, created) = com.wxmusic.app.core.MyPlaylist.byNameOrCreate(name, _playlists.value, id)
        if (clean.isEmpty()) {
            if (created) { _playlists.value = _playlists.value + pl; savePlaylists() }
            return pl.name to 0
        }
        val keys = pl.songs.map { it.key }.toHashSet()
        val fresh = clean.filter { keys.add(it.key) }
        val updated = pl.copy(songs = pl.songs + fresh, updatedAt = System.currentTimeMillis())
        _playlists.value = if (created) _playlists.value + updated
            else _playlists.value.map { if (it.id == pl.id) updated else it }
        savePlaylists()
        return pl.name to fresh.size
    }

    // v2.2.18：以下 API 是「我的歌单」的薄封装（入库概念已并入歌单）
    fun isRecorded(source: String, id: String): Boolean = myPlaylist()?.songs?.any { it.source == source && it.id == id } == true

    fun findRecord(source: String, id: String): Song? = myPlaylist()?.songs?.firstOrNull { it.source == source && it.id == id }

    /** 「我的歌单」（系统歌单，恒置顶） */
    fun myPlaylist(): com.wxmusic.app.core.LocalPlaylist? = _playlists.value.firstOrNull { it.id == com.wxmusic.app.core.MyPlaylist.ID }

    // ------------------------------------------------------------- playlists / recent / search history

    private fun loadPlaylists() {
        val raw = prefs.getString("playlists_json", null)
        if (raw != null) {
            runCatching { _playlists.value = json.decodeFromString(ListSerializer(com.wxmusic.app.core.LocalPlaylist.serializer()), raw) }
                .onFailure { Log.w(TAG, "playlists decode failed", it) }
        }
        // v2.2.18：确保「我的歌单」存在并置顶
        _playlists.value = com.wxmusic.app.core.MyPlaylist.ensure(_playlists.value)
        _records.value = _playlists.value.firstOrNull { it.id == com.wxmusic.app.core.MyPlaylist.ID }?.songs.orEmpty()
    }

    private fun savePlaylists() {
        // v2.2.18：records 与「我的歌单」保持一致
        _records.value = _playlists.value.firstOrNull { it.id == com.wxmusic.app.core.MyPlaylist.ID }?.songs.orEmpty()
        prefs.edit().putString("playlists_json", json.encodeToString(ListSerializer(com.wxmusic.app.core.LocalPlaylist.serializer()), _playlists.value)).apply()
    }

    /** 新建歌单 */
    @Synchronized
    fun createPlaylist(name: String): com.wxmusic.app.core.LocalPlaylist {
        val n = name.trim().ifBlank { "我的歌单" }.take(30)
        val pl = com.wxmusic.app.core.LocalPlaylist(id = "pl_" + System.currentTimeMillis().toString(36), name = n, createdAt = System.currentTimeMillis())
        // v2.2.18：「我的歌单」始终置顶
        _playlists.value = com.wxmusic.app.core.MyPlaylist.ensure(_playlists.value) + pl
        savePlaylists()
        return pl
    }

    @Synchronized
    fun renamePlaylist(id: String, name: String) {
        if (!com.wxmusic.app.core.MyPlaylist.canModify(id)) return   // 「我的歌单」不可重命名
        val n = name.trim().take(30).ifBlank { return }
        _playlists.value = _playlists.value.map { if (it.id == id) it.copy(name = n) else it }
        savePlaylists()
    }

    @Synchronized
    fun deletePlaylist(id: String) {
        if (!com.wxmusic.app.core.MyPlaylist.canModify(id)) return   // 「我的歌单」不可删除
        _playlists.value = _playlists.value.filter { it.id != id }
        savePlaylists()
    }

    /** 添加歌曲到歌单（去重、保留顺序）；返回实际新增数量 */
    @Synchronized
    fun addToPlaylist(id: String, songs: List<Song>): Int {
        val clean = songs.filter { !it.isLocal || it.localUri.isNotBlank() }.map { it.copy(queueTag = "") }
        if (clean.isEmpty()) return 0
        var added = 0
        _playlists.value = _playlists.value.map { pl ->
            if (pl.id != id) pl else {
                val keys = pl.songs.map { it.key }.toHashSet()
                val fresh = clean.filter { keys.add(it.key) }
                added = fresh.size
                if (fresh.isEmpty()) pl else pl.copy(songs = pl.songs + fresh, updatedAt = System.currentTimeMillis())
            }
        }
        if (added > 0) savePlaylists()
        return added
    }

    @Synchronized
    fun removeFromPlaylist(id: String, songKey: String) {
        removeFromPlaylist(id, listOf(songKey))
    }

    /** v2.2.18：批量从歌单移除（不存在的 key 容错）；返回实际移除数量 */
    @Synchronized
    fun removeFromPlaylist(id: String, songKeys: List<String>): Int {
        if (songKeys.isEmpty()) return 0
        var removed = 0
        _playlists.value = _playlists.value.map { pl ->
            if (pl.id != id) pl else {
                val (rest, n) = com.wxmusic.app.core.MyPlaylist.removeKeys(pl.songs, songKeys)
                removed = n
                if (n == 0) pl else pl.copy(songs = rest, updatedAt = System.currentTimeMillis())
            }
        }
        if (removed > 0) savePlaylists()
        return removed
    }

    /**
     * v2.2.20：合并歌单（去重追加后删除源歌单；「我的歌单」不可作为源被删除）。
     * @return (实际新增数（-1 = 源是系统歌单，拒绝）, 目标合并后总数)
     */
    @Synchronized
    fun mergePlaylist(sourceId: String, targetId: String): Pair<Int, Int> {
        val (out, res) = com.wxmusic.app.core.MyPlaylist.merge(sourceId, targetId, _playlists.value)
        if (res.added < 0) return -1 to 0
        _playlists.value = com.wxmusic.app.core.MyPlaylist.ensure(out)
        savePlaylists()
        return res.added to res.total
    }

    fun playlist(id: String): com.wxmusic.app.core.LocalPlaylist? = _playlists.value.firstOrNull { it.id == id }

    /** 记录搜索历史（去重置顶，最多 30 条，持久化） */
    @Synchronized
    fun pushSearch(q: String) {
        val s = q.trim()
        if (s.isEmpty()) return
        val next = (listOf(s) + _searchHistory.value.filter { it != s }).take(30)
        _searchHistory.value = next
        prefs.edit().putString("search_history", next.joinToString("\n")).apply()
    }

    // ------------------------------------------------------------- local meta

    private fun loadLocalMeta() {
        val raw = prefs.getString(KEY_META, null) ?: return
        runCatching {
            val list = json.decodeFromString(ListSerializer(Song.serializer()), raw)
            for (s in list) localMeta[fileBase(s.localPath)] = s
        }.onFailure { Log.w(TAG, "local meta decode failed", it) }
    }

    private fun saveLocalMeta() {
        prefs.edit().putString(KEY_META, json.encodeToString(ListSerializer(Song.serializer()), localMeta.values.toList())).apply()
    }

    private fun fileBase(path: String): String = path.substringAfterLast('/').substringBeforeLast('.')

    /** 下载完成后登记元数据（歌手/专辑/封面等） */
    fun putLocalMeta(song: Song, path: String, uri: String, size: Long, quality: String) {
        val meta = song.copy(
            source = Src.LOCAL, id = path, localPath = path, localUri = uri, localSize = size,
            localQuality = quality, recordedAt = 0L
        )
        synchronized(localMeta) {
            localMeta[fileBase(path)] = meta
            saveLocalMeta()
        }
    }

    fun removeLocalMeta(path: String) {
        synchronized(localMeta) {
            if (localMeta.remove(fileBase(path)) != null) saveLocalMeta()
        }
    }

    fun metaFor(path: String): Song? = synchronized(localMeta) { localMeta[fileBase(path)] }

    // ------------------------------------------------------------- local scan

    suspend fun refreshLocal() = withContext(Dispatchers.IO) {
        val out = ArrayList<Song>()
        val seenPaths = HashSet<String>()
        for (row in queryMediaStore()) {
            val path = row.path.ifBlank { row.displayName }
            if (path.isBlank() || !seenPaths.add(path)) continue
            out += buildLocalSong(path, row.uri, row.size, row.title, row.artist, row.album, row.durSec, row.albumArt)
        }
        val dir = File(app.filesDir, "downloads")
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.length() > 4096 && f.extension.lowercase() in AUDIO_EXTS) {
                val path = "private:" + f.name
                if (seenPaths.add(path)) out += buildLocalSong(path, Uri.fromFile(f).toString(), f.length(), "", "", "", 0, "")
            }
        }
        out.sortByDescending { it.localPath.lowercase() }
        _local.value = out
    }

    private fun buildLocalSong(path: String, uri: String, size: Long, title: String, artist: String, album: String, dur: Int, albumArt: String): Song {
        val meta = metaFor(path)
        val fileName = path.substringAfterLast('/')
        val base = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "").uppercase()
        // 文件名约定「歌手 - 歌名.ext」：元数据缺失时从文件名拆出歌手/歌名
        val sep = base.indexOf(" - ")
        val nameArtist = if (sep > 0) base.substring(0, sep).trim() else ""
        val nameTitle = if (sep > 0) base.substring(sep + 3).trim() else base
        return Song(
            source = Src.LOCAL, id = path,
            title = meta?.title ?: nameTitle.ifBlank { base },
            artist = meta?.artist ?: artist.ifBlank { nameArtist.ifBlank { "未知歌手" } },
            album = meta?.album ?: album,
            duration = meta?.duration?.takeIf { it > 0 } ?: dur,
            artwork = meta?.artwork?.takeIf { it.isNotBlank() } ?: albumArt,
            qualities = listOf(ext.ifBlank { "audio" }),
            platform = "本地文件",
            localUri = uri, localPath = path, localSize = size,
            localQuality = meta?.localQuality ?: ext.lowercase()
        )
    }

    private data class MsRow(val path: String, val displayName: String, val uri: String, val size: Long, val title: String, val artist: String, val album: String, val durSec: Int, val albumArt: String)

    private fun queryMediaStore(): List<MsRow> {
        val res = ArrayList<MsRow>()
        try {
            val collection: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val proj = arrayOf(
                MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.DISPLAY_NAME
            )
            val sel = "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Audio.Media.DATA} LIKE ? OR ${MediaStore.Audio.Media.DATA} LIKE ?"
            val args = arrayOf("%Music/$ALBUM_DIR%", "%/$ALBUM_DIR/%", "%/$LEGACY_ALBUM_DIR/%")
            app.contentResolver.query(collection, proj, sel, args, "${MediaStore.Audio.Media.DATE_ADDED} DESC")?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val iData = c.getColumnIndex(MediaStore.Audio.Media.DATA)
                val iSize = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val iAlbum = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val iRel = c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                val iName = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val data = if (iData >= 0) c.getString(iData) else null
                    val rel = if (iRel >= 0) c.getString(iRel) else null
                    val name = if (iName >= 0) c.getString(iName) else null
                    val path = data?.takeIf { it.isNotBlank() } ?: ((rel ?: "") + (name ?: ""))
                    val uri = android.content.ContentUris.withAppendedId(collection, id).toString()
                    val artistRaw = c.getString(iArtist) ?: ""
                    val artist = if (artistRaw == "<unknown>") "" else artistRaw
                    val albumRaw = c.getString(iAlbum) ?: ""
                    val album = if (albumRaw == "<unknown>") "" else albumRaw
                    res += MsRow(path, name ?: path.substringAfterLast('/'), uri, c.getLong(iSize), c.getString(iTitle) ?: "", artist, album, (c.getLong(iDur) / 1000L).toInt(), "")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore query failed", e)
        }
        return res
    }

    /**
     * 本地已下载同名文件（播放时优先本地、0 积分）：
     * 先按 歌名+歌手 精确匹配，再按规范化歌名+歌手包含匹配。
     */
    fun findLocalFor(song: Song): Song? {
        val list = _local.value
        if (list.isEmpty()) return null
        val tn = Text.norm(song.title)
        val an = Text.norm(song.artist)
        val exact = list.firstOrNull { l -> Text.norm(l.title) == tn && (an.isEmpty() || Text.norm(l.artist) == an) }
        if (exact != null) return exact
        return list.firstOrNull { l -> Text.norm(l.title) == tn && an.isNotEmpty() && Text.norm(l.artist).contains(an) }
    }

    /** 公共 Music 目录下的相对路径与显示路径 */
    fun publicRelDir(): String = "${Environment.DIRECTORY_MUSIC}/$ALBUM_DIR/"
    fun fileNameFor(song: Song, ext: String): String = "${Text.safeName(song.artist, "未知歌手")} - ${Text.safeName(song.title, "track")}.$ext"
    fun publicDisplayPath(song: Song, ext: String): String = "Music/$ALBUM_DIR/${fileNameFor(song, ext)}"

    /** 私有目录下载文件（公共目录写入失败时兜底） */
    fun privateFile(song: Song, ext: String): File = File(File(app.filesDir, "downloads").apply { mkdirs() }, fileNameFor(song, ext))

    /** 封面缓存文件（离线也能显示） */
    fun coverFile(song: Song): File {
        val dir = File(app.filesDir, COVER_DIR).apply { mkdirs() }
        return File(dir, Text.norm(song.artist + song.title).take(40) + "_" + (song.artwork.hashCode() and 0x7fffffff) + ".img")
    }

    /**
     * 删除一个已下载的本地文件（同时清理媒体库记录与元数据）。
     * 优先用 MediaStore 的 Uri 删除；设备重启后 Uri 失效时按文件路径再查一次。
     * @return true 删除成功
     */
    fun deleteLocal(song: Song): Boolean {
        var ok = false
        try {
            if (song.localUri.startsWith("file://")) {
                ok = File(Uri.parse(song.localUri).path ?: "").delete()
            } else if (song.localUri.startsWith("content://")) {
                ok = app.contentResolver.delete(Uri.parse(song.localUri), null, null) > 0
            }
            if (!ok && !song.localPath.startsWith("private:")) {
                // 重新按 DATA 路径定位 MediaStore 记录
                val collection: Uri = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                app.contentResolver.query(collection, arrayOf(MediaStore.Audio.Media._ID), "${MediaStore.Audio.Media.DATA} = ?", arrayOf(song.localPath), null)?.use { c ->
                    if (c.moveToFirst()) {
                        val uri = android.content.ContentUris.withAppendedId(collection, c.getLong(0))
                        ok = app.contentResolver.delete(uri, null, null) > 0
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "deleteLocal failed", e)
        }
        removeLocalMeta(song.localPath)
        return ok
    }
}

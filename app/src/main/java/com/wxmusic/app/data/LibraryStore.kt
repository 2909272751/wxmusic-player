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
 * 1. 入库记录（只存歌曲信息，不下载文件，0 积分）：JSON 持久化在 SharedPreferences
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
        private const val KEY_META = "local_meta_json"
        const val COVER_DIR = "covers"
        val AUDIO_EXTS = setOf("flac", "mp3", "m4a", "wav", "ogg", "opus", "ape", "aac")
    }

    private val prefs = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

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
    }

    // ------------------------------------------------------------- records

    private fun loadRecords() {
        val raw = prefs.getString(KEY_RECORDS, null) ?: return
        runCatching { _records.value = json.decodeFromString(ListSerializer(Song.serializer()), raw) }
            .onFailure { Log.w(TAG, "records decode failed", it) }
    }

    private fun saveRecords() {
        prefs.edit().putString(KEY_RECORDS, json.encodeToString(ListSerializer(Song.serializer()), _records.value)).apply()
    }

    /** 入库：只保存歌曲信息（不下载文件、不调用 API、0 积分） */
    @Synchronized
    fun addRecord(song: Song): Song {
        val rec = song.copy(
            recordedAt = System.currentTimeMillis(),
            localUri = "", localPath = "", localSize = 0L, localQuality = ""
        )
        val cur = _records.value.toMutableList()
        cur.removeAll { it.source == rec.source && it.id == rec.id }
        cur.add(0, rec)
        _records.value = cur
        saveRecords()
        return rec
    }

    @Synchronized
    fun removeRecord(source: String, id: String) {
        val cur = _records.value.toMutableList()
        if (cur.removeAll { it.source == source && it.id == id }) {
            _records.value = cur
            saveRecords()
        }
    }

    fun isRecorded(source: String, id: String): Boolean = _records.value.any { it.source == source && it.id == id }

    fun findRecord(source: String, id: String): Song? = _records.value.firstOrNull { it.source == source && it.id == id }

    // ------------------------------------------------------------- playlists / recent / search history

    private fun loadPlaylists() {
        val raw = prefs.getString("playlists_json", null) ?: return
        runCatching { _playlists.value = json.decodeFromString(ListSerializer(com.wxmusic.app.core.LocalPlaylist.serializer()), raw) }
            .onFailure { Log.w(TAG, "playlists decode failed", it) }
    }

    private fun savePlaylists() {
        prefs.edit().putString("playlists_json", json.encodeToString(ListSerializer(com.wxmusic.app.core.LocalPlaylist.serializer()), _playlists.value)).apply()
    }

    /** 新建歌单 */
    @Synchronized
    fun createPlaylist(name: String): com.wxmusic.app.core.LocalPlaylist {
        val n = name.trim().ifBlank { "我的歌单" }.take(30)
        val pl = com.wxmusic.app.core.LocalPlaylist(id = "pl_" + System.currentTimeMillis().toString(36), name = n, createdAt = System.currentTimeMillis())
        _playlists.value = _playlists.value + pl
        savePlaylists()
        return pl
    }

    @Synchronized
    fun renamePlaylist(id: String, name: String) {
        val n = name.trim().take(30).ifBlank { return }
        _playlists.value = _playlists.value.map { if (it.id == id) it.copy(name = n) else it }
        savePlaylists()
    }

    @Synchronized
    fun deletePlaylist(id: String) {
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
        _playlists.value = _playlists.value.map { pl -> if (pl.id == id) pl.copy(songs = pl.songs.filter { it.key != songKey }, updatedAt = System.currentTimeMillis()) else pl }
        savePlaylists()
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

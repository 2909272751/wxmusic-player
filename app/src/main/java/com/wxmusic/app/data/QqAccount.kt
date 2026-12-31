package com.wxmusic.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.wxmusic.app.core.QqCodec
import com.wxmusic.app.core.QqCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * QQ 音乐账号的登录态管理：
 * - 凭证用 Android Keystore 中的 AES-GCM 密钥加密后存 SharedPreferences（不写日志、不外传）
 * - 提供 保存 / 退出登录 / 过期自动刷新（单飞）/ 失效标记
 */
class QqAccount(app: Context, private val client: QqClient) {
    companion object {
        private const val TAG = "QqAccount"
        private const val PREF = "wx_qq_account"
        private const val KEY_BLOB = "cred_blob"
        private const val KEY_ALIAS = "wxmusic_qq_cred_key"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }

    private val prefs = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private val _credential = MutableStateFlow<QqCredential?>(null)
    val credential: StateFlow<QqCredential?> = _credential.asStateFlow()
    private val _status = MutableStateFlow("")
    /** 最近一次状态提示（例如“登录已过期/刷新失败，请重新登录”） */
    val status: StateFlow<String> = _status.asStateFlow()
    private val refreshMutex = Mutex()

    init {
        _credential.value = load()
    }

    val isLoggedIn: Boolean get() = _credential.value?.isValid == true

    // ---------------------------------------------------------------- secure store

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(blob: String): String? = try {
        val parts = blob.split(":")
        if (parts.size != 2) null else {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ct = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }
    } catch (e: Exception) {
        Log.w(TAG, "decrypt failed")
        null
    }

    private fun load(): QqCredential? {
        val blob = prefs.getString(KEY_BLOB, null) ?: return null
        val plain = decrypt(blob) ?: return null
        return runCatching { json.decodeFromString(QqCredential.serializer(), plain) }.getOrNull()?.takeIf { it.isValid }
    }

    private fun persist(c: QqCredential?) {
        if (c == null || !c.isValid) {
            prefs.edit().remove(KEY_BLOB).apply()
        } else {
            val blob = runCatching { encrypt(json.encodeToString(QqCredential.serializer(), c)) }.getOrNull()
            prefs.edit().apply { if (blob != null) putString(KEY_BLOB, blob) else remove(KEY_BLOB) }.apply()
        }
        _credential.value = c?.takeIf { it.isValid }
    }

    // ---------------------------------------------------------------- public ops

    @Synchronized
    fun save(cred: QqCredential) {
        _status.value = ""
        persist(cred)
    }

    @Synchronized
    fun logout() {
        _status.value = ""
        persist(null)
    }

    fun markExpired(reason: String = "QQ 音乐登录已过期，请到「设置 → QQ 音乐账号」重新登录") {
        _status.value = reason
    }

    /** 确保拿到一个可用凭证：接近过期时自动刷新；刷新失败标记过期并返回 null */
    suspend fun ensureFresh(): QqCredential? {
        val cur = _credential.value ?: return null
        val now = System.currentTimeMillis() / 1000
        if (!cur.isExpiring(now)) return cur
        return refreshMutex.withLock {
            val again = _credential.value ?: return@withLock null
            if (!again.isExpiring(System.currentTimeMillis() / 1000)) return@withLock again
            val refreshed = withContext(Dispatchers.IO) { client.refresh(again) }
            // v2.3.0 审计 #7：刷新期间用户可能已退出登录 → 不再写回凭证（否则会被静默重新登录）
            if (_credential.value !== again) return@withLock null
            if (refreshed != null && refreshed.isValid) {
                persist(refreshed.copy(nickname = again.nickname, vipText = again.vipText))
                return@withLock refreshed
            }
            markExpired("QQ 音乐登录已过期且自动刷新失败，请重新登录")
            null
        }
    }

    /** 校验登录态并带出昵称/VIP 文案；返回是否有效 */
    /**
     * 校验登录态并带出昵称/VIP 文案；返回是否有效。
     * v2.3.2：只有服务端明确判定凭证无效才 markExpired；网络/超时/服务异常不清凭证、不误报「登录态已失效」
     * （之前冷启动离线校验会把正常凭证标成失效，用户被引导重新扫码）。
     */
    suspend fun verifyAndEnrich(): Boolean {
        val cur = ensureFresh() ?: return false
        val res: Triple<Boolean, String, String>? = try {
            withContext(Dispatchers.IO) { client.checkLogin(cur) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: com.wxmusic.app.core.QqCheckException) {
            null
        }
        val outcome = com.wxmusic.app.core.QqLoginCheck.classify(parseOk = res?.first == true, networkFailed = res == null)
        if (_credential.value !== cur) return false   // v2.3.0 审计 #7：校验期间已退出登录
        when (outcome) {
            com.wxmusic.app.core.QqLoginCheck.Outcome.VALID -> {
                val (_, nick, vip) = res!!
                val merged = cur.copy(nickname = nick.ifBlank { cur.nickname }, vipText = vip.ifBlank { cur.vipText })
                if (merged != cur) persist(merged)
                _status.value = "登录有效"
                return true
            }
            com.wxmusic.app.core.QqLoginCheck.Outcome.NETWORK -> {
                // 网络/超时/服务异常：凭证保留，不误报失效
                _status.value = "网络异常，暂时无法校验 QQ 登录（凭证保留，稍后自动重试）"
                return false
            }
            com.wxmusic.app.core.QqLoginCheck.Outcome.INVALID -> {
                markExpired("登录态已失效，请重新登录")
                return false
            }
        }
    }

    /**
     * v2.0.5：导出当前登录凭据为可粘贴导入的 Cookie 文本（换机免扫码）。
     * 返回 null 表示未登录；调用方负责只在用户主动展开时展示（明文凭据，不写日志）。
     */
    fun exportCookie(): String? {
        val c = _credential.value?.takeIf { it.isValid } ?: return null
        return QqCodec.exportCookie(c)
    }

    /** 解析用户粘贴的 Cookie 并保存；失败返回错误文案 */
    fun importCookie(text: String): String? {
        val c = QqCodec.parseCookie(text) ?: return "没有识别到 uin 和 qqmusic_key（或 p_skey / skey）。请在 y.qq.com 登录后，从开发者工具 Application → Cookies 复制完整 Cookie。"
        save(c)
        return null
    }
}

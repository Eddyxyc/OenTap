package com.oentap.ledger.transfer.webdav

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.oentap.ledger.app.LegacyNames

/**
 * WebDAV（坚果云 / 群晖 / Nextcloud …）配置。
 *
 * 安全要求（原版这里是明文 + TrustAll 的旧实现，本工程按规范重写）：
 * 1. **凭据存储**：优先 [androidx.security.crypto.EncryptedSharedPreferences]（AES256_SIV/GCM + Android Keystore）；
 *    若设备/依赖不可用，退回普通 SharedPreferences，但密码用 [CryptoUtils] 的 AES/GCM 加密后再落盘。
 * 2. **传输安全**：见 [WebDavClient] —— 标准 OkHttpClient，不禁用任何证书校验，不覆盖 HostnameVerifier。
 * 3. 默认要求 HTTPS；`http://` 仅用于局域网自建服务，保存时由设置页显式二次确认。
 */
data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    /** 远端目录（相对服务器根），默认 `/一点记备份`（与原生版 g4/j.java:100 一致）。 */
    val path: String = DEFAULT_PATH
) {

    val isConfigured: Boolean
        get() = url.isNotBlank() && username.isNotBlank() && password.isNotBlank()

    val isHttps: Boolean
        get() = normalizedUrl().startsWith("https://", true)

    /** 去掉末尾斜杠与多余空白。 */
    fun normalizedUrl(): String = url.trim().trimEnd('/')

    /** 目录地址（以 / 结尾）。 */
    fun baseUrl(): String {
        val root = normalizedUrl()
        val dir = path.trim().trim('/')
        return if (dir.isEmpty()) {
            if (root.endsWith("/")) root else root + "/"
        } else {
            root + "/" + dir + "/"
        }
    }

    /** 某个远端文件的完整 URL（文件名做 URL 编码）。 */
    fun fileUrl(name: String): String = baseUrl() + Uri.encode(name)

    /** 目录格式校验：只允许相对服务器根目录的路径，不允许查询串/锚点。 */
    fun hasValidPath(): Boolean {
        val value = path.trim()
        return !value.contains('?') && !value.contains('#') && !value.contains("://")
    }

    /** 判断地址是否可用（必须是 http/https）。 */
    fun hasValidScheme(): Boolean {
        val value = normalizedUrl()
        return value.startsWith("http://", true) || value.startsWith("https://", true)
    }

    companion object {
        const val DEFAULT_PATH = "/一点记备份"
        const val DEFAULT_JGY_URL = "https://dav.jianguoyun.com/dav/"

        /** 规范化远端目录：空值使用默认目录，其余保证以 / 开头、不以 / 结尾（根目录为 /）。 */
        fun normalizePath(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return DEFAULT_PATH
            val core = trimmed.trim('/')
            return if (core.isEmpty()) "/" else "/$core"
        }

        fun load(context: Context): WebDavConfig = SecureStore.load(context.applicationContext)

        fun migrateLegacy(context: Context) = SecureStore.migrateLegacy(context.applicationContext)

        fun save(context: Context, config: WebDavConfig): Boolean = SecureStore.save(
            context.applicationContext,
            config.copy(
                url = config.normalizedUrl(),
                username = config.username.trim(),
                path = normalizePath(config.path)
            )
        )

        fun clear(context: Context) = SecureStore.clear(context.applicationContext)
    }
}

/** AndroidX 使用偏好文件名作为关联数据。迁移时用原文件名读取，再通过新存储写入。 */
private object SecureStore {
    private const val FILE = "oentap_webdav"
    private val previousFile = LegacyNames.previous(FILE)
    private const val KEY_URL = "url"
    private const val KEY_USERNAME = "username"
    private const val KEY_PASSWORD = "password"
    private const val KEY_PATH = "path"

    private class Store(val prefs: SharedPreferences, val encrypted: Boolean) {
        fun read(previous: Boolean = false): WebDavConfig? {
            if (!prefs.contains(KEY_URL) && !prefs.contains(KEY_PASSWORD)) return null
            val password = prefs.getString(KEY_PASSWORD, "").orEmpty()
            return WebDavConfig(
                url = prefs.getString(KEY_URL, "").orEmpty(),
                username = prefs.getString(KEY_USERNAME, "").orEmpty(),
                password = if (encrypted) password else CryptoUtils.decrypt(password, previous),
                path = prefs.getString(KEY_PATH, null) ?: WebDavConfig.DEFAULT_PATH
            )
        }

        fun write(config: WebDavConfig): Boolean {
            val password = if (encrypted) config.password else CryptoUtils.encrypt(config.password)
            val committed = prefs.edit()
                .putString(KEY_URL, config.url)
                .putString(KEY_USERNAME, config.username)
                .putString(KEY_PATH, config.path)
                .putString(KEY_PASSWORD, password)
                .commit()
            return committed && read() == config
        }
    }

    private var current: Store? = null

    private fun open(app: Context, name: String, create: Boolean): Store? {
        if (name == FILE) current?.let { return it }
        val raw = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val empty = raw.all.isEmpty()
        if (empty && !create) return null
        // 旧降级存储有明文键名，不能用 AndroidX 的加密键名读取。
        val store = if (raw.contains(KEY_PASSWORD) || raw.contains(KEY_URL)) {
            Store(raw, encrypted = false)
        } else try {
            val master = androidx.security.crypto.MasterKey.Builder(app)
                .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                .build()
            val prefs = androidx.security.crypto.EncryptedSharedPreferences.create(
                app, name, master,
                androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            Store(prefs, encrypted = true)
        } catch (e: Exception) {
            // 已有加密文件暂时无法打开时，保留原文件，待设备恢复后重试。
            if (!empty) throw e
            Store(raw, encrypted = false)
        }
        if (name == FILE) current = store
        return store
    }

    @Synchronized
    fun load(app: Context): WebDavConfig = try {
        open(app, FILE, create = false)?.read()
            ?: open(app, previousFile, create = false)?.read(previous = true)
            ?: WebDavConfig()
    } catch (_: Exception) {
        current = null
        WebDavConfig()
    }

    /** 在启动的 IO 协程执行。上次写入后若被中断，以新配置为准，重新提交成功后再清理旧文件。 */
    @Synchronized
    fun migrateLegacy(app: Context) {
        try {
            val previous = open(app, previousFile, create = false) ?: return
            val config = open(app, FILE, create = false)?.read() ?: previous.read(previous = true)
            if (config == null) {
                // 退出过的账号可能仅剩 AndroidX 的密钥集。
                if (previous.prefs.all.isEmpty()) removePrevious(app)
            } else if (config.isConfigured) {
                save(app, config)
            }
        } catch (_: Exception) {
            current = null
        }
    }

    @Synchronized
    fun save(app: Context, config: WebDavConfig): Boolean = try {
        val saved = open(app, FILE, create = true)?.write(config) == true
        if (saved) removePrevious(app)
        saved
    } catch (_: Exception) {
        current = null
        false
    }

    @Synchronized
    fun clear(app: Context) {
        if (!removePrevious(app)) return
        current = null
        app.deleteSharedPreferences(FILE)
    }

    private fun removePrevious(app: Context): Boolean {
        if (!app.deleteSharedPreferences(previousFile)) return false
        CryptoUtils.removePreviousKey()
        return true
    }
}

/** Android Keystore 支撑的 AES/GCM 加解密（仅用于 EncryptedSharedPreferences 不可用时的降级路径）。 */
private object CryptoUtils {

    private const val KEY_ALIAS = "oentap_transfer_secret_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val PREFIX = "gcm1:"
    private const val IV_LENGTH = 12
    private const val TAG_BITS = 128

    private fun keyStore() = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val cipher = javax.crypto.Cipher.getInstance(TRANSFORMATION)
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, obtainKey())
        val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + android.util.Base64.encodeToString(cipher.iv + data, android.util.Base64.NO_WRAP)
    }

    fun decrypt(value: String, previous: Boolean): String {
        if (!value.startsWith(PREFIX)) return value
        // 读取时仅查找原密钥，设备暂时无法访问时交由上层重试。
        val alias = if (previous) LegacyNames.previous(KEY_ALIAS) else KEY_ALIAS
        val key = checkNotNull(keyStore().getKey(alias, null))
        val combined = android.util.Base64.decode(value.substring(PREFIX.length), android.util.Base64.NO_WRAP)
        require(combined.size > IV_LENGTH)
        val cipher = javax.crypto.Cipher.getInstance(TRANSFORMATION)
        val params = javax.crypto.spec.GCMParameterSpec(TAG_BITS, combined, 0, IV_LENGTH)
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key, params)
        return String(cipher.doFinal(combined, IV_LENGTH, combined.size - IV_LENGTH), Charsets.UTF_8)
    }

    fun removePreviousKey() {
        try {
            keyStore().deleteEntry(LegacyNames.previous(KEY_ALIAS))
        } catch (_: Exception) {
            // 旧别名仅用于降级存储。保留 AndroidX 共用的主密钥。
        }
    }

    private fun obtainKey(): javax.crypto.SecretKey {
        val existing = keyStore().getEntry(KEY_ALIAS, null)
        if (existing is java.security.KeyStore.SecretKeyEntry) {
            return existing.secretKey
        }
        val generator = javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore")
        val spec = android.security.keystore.KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                android.security.keystore.KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}

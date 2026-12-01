package com.luxxcas.tickhub.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Stores the OAuth access token encrypted at rest using Android Keystore-backed
 * EncryptedSharedPreferences. Never log or expose the token.
 *
 * If Keystore becomes unavailable at any point (device migration / corrupted
 * keys / locked keyguard), degrades to a transient in-memory token: never
 * persists in plaintext, never crashes. The user is asked to sign in again on
 * next launch.
 */
class TokenStore(context: Context) {

    private val appContext = context.applicationContext

    fun getToken(): String? {
        prefsFor(appContext) // 首次读取时才初始化进程级 Keystore/EncryptedSharedPreferences
        val stored = runCatching { sharedPrefs?.getString(KEY_TOKEN, null) }
            .getOrElse { demote(); null }
        return (stored ?: transientToken)?.takeIf { it.isNotBlank() }
    }

    /** Returns true if the token was securely persisted; false means Keystore is
     *  unavailable and the token lives only in process memory (lost on restart). */
    fun saveToken(token: String): Boolean {
        prefsFor(appContext) // 首次写入时才初始化，构造 TokenStore 不再阻塞调用方
        val p = sharedPrefs
        if (p == null) {
            transientToken = token
            return false
        }
        // commit() 同步落盘：apply() 的异常发生在后台线程，调用方永远看不到失败。
        return try {
            if (p.edit().putString(KEY_TOKEN, token).commit()) true
            else {
                // commit() 返回 false 也是落盘失败，同样降级为进程内 token。
                demote()
                transientToken = token
                false
            }
        } catch (e: Exception) {
            demote()
            transientToken = token
            false
        }
    }

    /** Synchronous clear — guarantees the token is gone before logout returns. */
    fun clearSync() {
        try {
            sharedPrefs?.edit()?.remove(KEY_TOKEN)?.commit()
        } catch (e: Exception) {
            demote()
        } finally {
            // Must happen even if the Keystore write threw.
            transientToken = null
        }
    }

    companion object {
        private const val KEY_TOKEN = "github_access_token"

        // Keystore/EncryptedSharedPreferences setup is expensive; RunTrackerWorker
        // constructs a TokenStore every 5s poll. Cache ONE instance per process.
        @Volatile
        private var cachedContext: Context? = null
        @Volatile
        private var sharedPrefs: SharedPreferences? = null
        private val prefsLock = Any()

        // Keystore-unavailable fallback is PROCESS-WIDE, not per-instance:
        // VMs / DispatchEngine / RunTrackerWorker / BootReceiver each construct
        // their own TokenStore — an instance field lost the token for all
        // background paths. Lost on process death (never written to disk).
        @Volatile
        private var transientToken: String? = null

        private fun demote() {
            // Once the encrypted prefs start throwing, stop using them for the
            // rest of this process. cachedContext stays set so prefsFor() does
            // not keep retrying an expensive, failing MasterKey build.
            sharedPrefs = null
            android.util.Log.e("TokenStore", "Keystore unavailable at runtime, token will be transient")
        }

        private fun prefsFor(context: Context): SharedPreferences? {
            cachedContext?.let { return sharedPrefs }
            return synchronized(prefsLock) {
                cachedContext?.let { return@synchronized sharedPrefs }
                val appCtx = context.applicationContext
                val result = runCatching {
                    val masterKey = MasterKey.Builder(appCtx)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                        .build()
                    EncryptedSharedPreferences.create(
                        appCtx, "tickhub_secure_prefs", masterKey,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                    )
                }.getOrElse {
                    android.util.Log.e("TokenStore", "Keystore unavailable, token will be transient", it)
                    null
                }
                sharedPrefs = result
                cachedContext = appCtx
                result
            }
        }
    }
}

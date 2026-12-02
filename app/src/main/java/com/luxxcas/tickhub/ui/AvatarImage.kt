package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.util.t

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/** 顶层共享 client：与 GitHubApi 复用连接池/TLS，避免每次下载新建实例。 */
private val AVATAR_HTTP_CLIENT: OkHttpClient by lazy {
    com.luxxcas.tickhub.network.GitHubApi.sharedAvatarClient()
}

private const val CURRENT_AVATAR_KEY = "__current__"

/** exact=true 表示这张图确实来自当前 url 的缓存，不需要再走网络。 */
private data class AvatarSnapshot(val bitmap: Bitmap?, val exact: Boolean)

/** Two-tier avatar cache: bounded memory LRU + a small on-disk copy. */
internal object AvatarCache {
    private const val TARGET_PX = 128
    private const val DISK_DIR = "avatar_cache"
    private const val CURRENT_FILE = "current.png"
    private const val MAX_DISK_FILES = 12
    private const val TTL_MS = 30L * 24 * 60 * 60 * 1000
    private val maxKb = (Runtime.getRuntime().maxMemory() / 1024 / 16).toInt().coerceAtMost(2 * 1024)
    private val lru = object : android.util.LruCache<String, Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun get(url: String): Bitmap? = synchronized(lru) { lru.get(url) }
    fun put(url: String, bmp: Bitmap) = synchronized(lru) { lru.put(url, bmp) }

    private fun diskDir(context: Context) = File(context.filesDir, DISK_DIR)

    /** Stable on-disk name for a URL (no slashes / query characters). */
    private fun diskFile(context: Context, url: String): File {
        val hex = MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return File(diskDir(context), "$hex.png")
    }

    private fun currentFile(context: Context) = File(diskDir(context), CURRENT_FILE)

    /** Exact URL cache: used when DataStore has already supplied avatarUrl. */
    fun diskGet(context: Context, url: String): Bitmap? = runCatching {
        diskFile(context, url).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) }
    }.getOrNull()

    /**
     * Stable fallback: readable even when the cold DataStore Flow has not
     * emitted avatarUrl yet, so the first frame can show the real avatar.
     */
    fun currentGet(context: Context): Bitmap? = runCatching {
        currentFile(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) }
    }.getOrNull()?.also { put(CURRENT_AVATAR_KEY, it) }

    private fun write(bmp: Bitmap, file: File) = runCatching {
        file.parentFile?.mkdirs()
        file.outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
    }

    fun diskPut(context: Context, url: String, bmp: Bitmap) = runCatching {
        write(bmp, diskFile(context, url))
        write(bmp, currentFile(context))
        pruneDisk(context)
    }

    /** Keep only the current avatar plus a small bounded, recent URL cache. */
    private fun pruneDisk(context: Context) = runCatching {
        val files = diskDir(context).listFiles()?.filter { it.isFile }.orEmpty()
        if (files.size <= MAX_DISK_FILES) return@runCatching
        val cutoff = System.currentTimeMillis() - TTL_MS
        files.filter { it.name == CURRENT_FILE || it.lastModified() >= cutoff }
            .sortedByDescending { it.lastModified() }
            .take(MAX_DISK_FILES)
            .map { it.name }
            .toSet()
            .let { keep -> files.forEach { if (it.name !in keep) runCatching { it.delete() } } }
    }

    fun clearMemory() = synchronized(lru) { lru.evictAll() }

    fun clearDisk(context: Context) = runCatching { diskDir(context).deleteRecursively() }

    /** Full clear for logout or account switch. */
    fun clear(context: Context) {
        clearMemory()
        clearDisk(context)
    }

    /** Decode with inSampleSize so a 460px GitHub avatar never fills memory. */
    fun decodeSampled(bytes: ByteArray): Bitmap? {
        val boundsStream = java.io.ByteArrayInputStream(bytes)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(boundsStream, null, bounds)
        var sample = 1
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxDim / sample > TARGET_PX) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeStream(java.io.ByteArrayInputStream(bytes), null, opts)
    }
}

private fun initialAvatar(context: Context, url: String?): AvatarSnapshot {
    if (url.isNullOrBlank()) return AvatarSnapshot(AvatarCache.currentGet(context), false)
    val exact = AvatarCache.get(url) ?: AvatarCache.diskGet(context, url)
    if (exact != null) {
        AvatarCache.put(url, exact)
        return AvatarSnapshot(exact, true)
    }
    // 当前账号上一次成功下载的头像；不算 exact，url 到达后仍会尝试网络刷新。
    return AvatarSnapshot(AvatarCache.currentGet(context), false)
}

/** Avatar with letter fallback. Current-disk cache, exact-URL cache, then network. */
@Composable
fun AvatarImage(url: String?, name: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val state = remember(url) { mutableStateOf(initialAvatar(context, url)) }

    LaunchedEffect(url) {
        if (url.isNullOrBlank()) return@LaunchedEffect
        if (state.value.exact) return@LaunchedEffect
        val bmp = withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url(url).build()
                AVATAR_HTTP_CLIENT.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) null
                    else resp.body?.bytes()?.let { AvatarCache.decodeSampled(it) }
                }
            }.getOrNull()?.also { decoded -> AvatarCache.diskPut(context, url, decoded) }
        }
        // url 可能在下载期间切换：已取消的协程不能再写回状态。
        if (!isActive) return@LaunchedEffect
        if (bmp != null) {
            AvatarCache.put(url, bmp)
            state.value = AvatarSnapshot(bmp, true)
        }
    }

    Box(
        modifier = modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        val imageBitmap = remember(state.value.bitmap) { state.value.bitmap?.asImageBitmap() }
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = t("头像"),
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(36.dp).clip(CircleShape)
            )
        } else {
            Text(
                name.take(1).uppercase(),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                style = MaterialTheme.typography.titleMedium
            )
        }
    }
}

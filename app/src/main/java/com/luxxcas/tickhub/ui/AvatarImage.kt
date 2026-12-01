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
    com.luxxcas.tickhub.network.GitHubApi().sharedClient()
}

/** Two-tier avatar cache: bounded memory LRU + a small on-disk copy.
 *
 *  The memory-only cache was wiped on every process start, so reopening the app
 *  always fell back to the letter and waited for a full network download. The
 *  disk copy is sampled to ~128px (a few KB), which lets the first frame after
 *  a cold start show the real avatar again without touching the network.
 */
internal object AvatarCache {
    private const val TARGET_PX = 128 // 36dp 显示约 108px，采样到 128px 足够清晰
    private const val DISK_DIR = "avatar_cache"
    private val maxKb = (Runtime.getRuntime().maxMemory() / 1024 / 16).toInt().coerceAtMost(2 * 1024) // ≤2MB or 1/16 heap
    private val lru = object : android.util.LruCache<String, Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            value.byteCount / 1024 // size in KB, matches maxKb
    }

    fun get(url: String): Bitmap? = synchronized(lru) { lru.get(url) }
    fun put(url: String, bmp: Bitmap) = synchronized(lru) { lru.put(url, bmp) }

    /** Stable on-disk name for a URL (no slashes / query characters). */
    private fun diskFile(context: Context, url: String): File {
        val hex = MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return File(File(context.filesDir, DISK_DIR), "$hex.png")
    }

    /** Cheap synchronous read for the first frame; a sampled avatar is only a few KB. */
    fun diskGet(context: Context, url: String): Bitmap? = runCatching {
        diskFile(context, url).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) }
    }.getOrNull()

    fun diskPut(context: Context, url: String, bmp: Bitmap) = runCatching {
        val dir = File(context.filesDir, DISK_DIR)
        if (!dir.exists()) dir.mkdirs()
        diskFile(context, url).outputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    /** On logout, drop the previous account's avatar so it never lingers on disk. */
    fun clearDisk(context: Context) = runCatching {
        File(context.filesDir, DISK_DIR).deleteRecursively()
    }

    /** Decode with inSampleSize so a 460px GitHub avatar never fills memory. */
    fun decodeSampled(bytes: ByteArray): Bitmap? {
        val boundsStream = java.io.ByteArrayInputStream(bytes)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(boundsStream, null, bounds)
        var sample = 1
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        // inSampleSize 只能取 2 的幂：采样后最长边落在 128px 附近（如 460px -> 115px）。
        while (maxDim / sample > TARGET_PX) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeStream(java.io.ByteArrayInputStream(bytes), null, opts)
    }
}

/** Avatar with letter fallback. Memory cache first, then disk, then network. */
@Composable
fun AvatarImage(url: String?, name: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    // Keyed on url: switching accounts must not keep the previous avatar if the
    // new URL fails to download. Memory + disk are both cheap for the first
    // composition frame, so a cold start no longer flashes the letter.
    val bitmapState = remember(url) {
        mutableStateOf(
            if (url.isNullOrBlank()) null
            else AvatarCache.get(url) ?: AvatarCache.diskGet(context, url).also { bmp ->
                if (bmp != null) AvatarCache.put(url, bmp)
            }
        )
    }

    LaunchedEffect(url) {
        if (url.isNullOrBlank()) return@LaunchedEffect
        // Resolved from memory or disk already — skip the network entirely.
        if (bitmapState.value != null) return@LaunchedEffect
        val bmp = withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url(url).build()
                AVATAR_HTTP_CLIENT.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) null
                    else resp.body?.bytes()?.let { AvatarCache.decodeSampled(it) }
                }
            }.getOrNull()?.also { decoded ->
                // Persist so the next process start is instant, no download.
                AvatarCache.diskPut(context, url, decoded)
            }
        }
        // url 可能在下载期间切换：已取消的协程不能再写回状态。
        if (!isActive) return@LaunchedEffect
        if (bmp != null) {
            AvatarCache.put(url, bmp)
            bitmapState.value = bmp
        }
    }

    Box(
        modifier = modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmapState.value
        val imageBitmap = remember(bmp) { bmp?.asImageBitmap() }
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

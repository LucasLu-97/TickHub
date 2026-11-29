package com.lucas.tickhub.ui

import com.lucas.tickhub.util.t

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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Process-wide bounded LRU cache (50 avatars ≈ a few MB) with sampling.
 *  Avoids the unbounded growth of a plain ConcurrentHashMap on long sessions. */
private object AvatarCache {
    private const val TARGET_PX = 128 // 36dp 显示约 108px，采样到 128px 足够清晰
    private val maxKb = (Runtime.getRuntime().maxMemory() / 1024 / 16).toInt().coerceAtMost(8 * 1024) // ≤8MB or 1/16 heap
    private val lru = object : android.util.LruCache<String, android.graphics.Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int =
            value.byteCount / 1024 // size in KB, matches maxKb
    }

    fun get(url: String): android.graphics.Bitmap? = synchronized(lru) { lru.get(url) }
    fun put(url: String, bmp: android.graphics.Bitmap) = synchronized(lru) { lru.put(url, bmp) }

    /** Decode with inSampleSize so a 460px GitHub avatar never fills memory. */
    fun decodeSampled(bytes: ByteArray): android.graphics.Bitmap? {
        val boundsStream = java.io.ByteArrayInputStream(bytes)
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeStream(boundsStream, null, bounds)
        var sample = 1
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        // inSampleSize 只能取 2 的幂：采样后最长边落在 128px 附近（如 460px -> 115px），
        // 与 TARGET_PX 注释保持一致；原写法会停在 128~256px，偏大。
        while (maxDim / sample > TARGET_PX) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        return android.graphics.BitmapFactory.decodeStream(java.io.ByteArrayInputStream(bytes), null, opts)
    }
}

/** Avatar with letter fallback. Uses cached bitmap first, downloads only once per URL. */
@Composable
fun AvatarImage(url: String?, name: String, modifier: Modifier = Modifier) {
    // Keyed on url: switching accounts must not keep the previous avatar if
    // the new URL fails to download.
    val bitmapState = remember(url) { mutableStateOf<android.graphics.Bitmap?>(url?.let { AvatarCache.get(it) }) }

    LaunchedEffect(url) {
        // Clear immediately so a stale avatar from a previous url can't linger.
        bitmapState.value = url?.let { AvatarCache.get(it) }
        if (url.isNullOrBlank()) return@LaunchedEffect
        val cached = AvatarCache.get(url)
        if (cached != null) {
            bitmapState.value = cached
            return@LaunchedEffect
        }
        val bmp = withContext(Dispatchers.IO) {
            runCatching {
                // Reuse the shared OkHttp client (connection pool + 10s timeouts)
                // instead of URL.openStream() which has no timeout and can hang a
                // thread indefinitely on a slow network.
                val request = okhttp3.Request.Builder().url(url).build()
                com.lucas.tickhub.network.GitHubApi().sharedClient().newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) null
                    else resp.body?.bytes()?.let { AvatarCache.decodeSampled(it) }
                }
            }.getOrNull()
        }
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
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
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

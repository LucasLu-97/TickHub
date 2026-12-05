package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.network.GitHubApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

/** GitHub Releases based update check. No auth required for public releases. */
object UpdateChecker {
    data class Release(val version: String, val notes: String, val url: String)

    private const val LATEST_URL = "https://api.github.com/repos/luxxcas/TickHub/releases/latest"
    const val PROJECT_URL = "https://github.com/luxxcas/TickHub"

    suspend fun latest(): Release? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_URL)
            .header("Accept", "application/vnd.github+json")
            .build()
        GitHubApi.sharedAvatarClient().newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val body = response.body?.string() ?: return@use null
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            if (tag.isEmpty() || json.optBoolean("draft", false)) return@use null
            Release(
                version = tag,
                notes = json.optString("body", "").trim(),
                url = json.optString("html_url", PROJECT_URL),
            )
        }
    }

    /** Compare numeric x.y.z parts; suffixes such as -beta or -local are ignored. */
    fun isNewer(remote: String, local: String): Boolean {
        val a = parts(remote)
        val b = parts(local)
        for (i in 0 until 3) {
            if (a[i] != b[i]) return a[i] > b[i]
        }
        return false
    }

    private fun parts(version: String): List<Int> {
        val numeric = version.trim().trimStart('v', 'V').substringBefore('-').substringBefore('+')
        val split = numeric.split('.')
        return (0 until 3).map { i -> split.getOrNull(i)?.toIntOrNull() ?: 0 }
    }
}

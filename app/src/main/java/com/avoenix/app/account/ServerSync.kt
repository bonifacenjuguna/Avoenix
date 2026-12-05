package com.avoenix.app.account

import android.content.Context
import android.os.Build
import com.avoenix.app.BuildConfig
import com.avoenix.app.core.AppInfo
import com.avoenix.app.core.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Tells the Avoenix website that someone signed in, so the admin dashboard can count users.
 *
 * What is sent, and only after a successful Google sign-in: the Google sign-in token (the server checks it with Google and
 * does not keep it), the profile name, the app's random install ID, the phone model, the Android and app versions.
 * The server answers with a private key; later "still here" pings (at most every 6 hours) use that key.
 * Flows, files, recordings, notifications and app lists are never sent. A failure here never affects signing in.
 */
object ServerSync {
    private const val TAG = "ServerSync"
    private const val PING_EVERY_MS = 6 * 60 * 60 * 1000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("server_sync", Context.MODE_PRIVATE)

    /** Fire and forget: registers this sign-in. [idToken] is Google's proof of who signed in. */
    fun register(context: Context, idToken: String, userId: String, displayName: String) {
        val app = context.applicationContext
        scope.launch {
            val body = JSONObject()
                .put("idToken", idToken).put("localUserId", userId).put("displayName", displayName)
                .put("device", JSONObject().put("manufacturer", Build.MANUFACTURER).put("model", Build.MODEL).put("android", Build.VERSION.RELEASE))
                .put("app", JSONObject().put("version", BuildConfig.VERSION_NAME).put("code", BuildConfig.VERSION_CODE))
            val r = post("/api/app/register", body)
            val key = r?.second?.optString("key").orEmpty()
            if (r?.first == 200 && key.isNotEmpty()) {
                prefs(app).edit().putString("key_$userId", key).putLong("ping_$userId", System.currentTimeMillis()).apply()
                AppLog.i(TAG, "Registered with the Avoenix server (new=${r.second?.optBoolean("isNew")})")
            } else AppLog.w(TAG, "Registration did not go through (${r?.first ?: "no connection"}); sign-in itself is unaffected")
        }
    }

    /** Called when the app opens. Does nothing unless this install is registered and the last ping is old enough. */
    fun pingIfDue(context: Context, userId: String, displayName: String) {
        val p = prefs(context)
        val key = p.getString("key_$userId", null) ?: return
        if (System.currentTimeMillis() - p.getLong("ping_$userId", 0) < PING_EVERY_MS) return
        p.edit().putLong("ping_$userId", System.currentTimeMillis()).apply()   // set first so quick re-opens do not repeat
        scope.launch {
            val body = JSONObject().put("localUserId", userId).put("key", key).put("displayName", displayName)
                .put("app", JSONObject().put("version", BuildConfig.VERSION_NAME).put("code", BuildConfig.VERSION_CODE))
            val r = post("/api/app/ping", body)
            if (r?.first == 401) { p.edit().remove("key_$userId").apply(); AppLog.w(TAG, "Server no longer knows this install; pings stopped") }
        }
    }

    /** Removes this person's record from the server. True when it is gone (or was never there). */
    suspend fun deleteRemote(context: Context, userId: String): Boolean = withContext(Dispatchers.IO) {
        val p = prefs(context)
        val key = p.getString("key_$userId", null) ?: return@withContext true
        val r = post("/api/app/delete", JSONObject().put("localUserId", userId).put("key", key))
        if (r?.first == 200 || r?.first == 401) { p.edit().remove("key_$userId").remove("ping_$userId").apply(); true } else false
    }

    private fun post(path: String, body: JSONObject): Pair<Int, JSONObject?>? = try {
        val c = (URL(AppInfo.SITE + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 10_000; readTimeout = 15_000; doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        c.disconnect()
        code to runCatching { JSONObject(text) }.getOrNull()
    } catch (e: Exception) {
        AppLog.w(TAG, "Request to $path failed: ${e.javaClass.simpleName}")
        null
    }
}

package com.carlink.app.rides

import android.content.Context
import android.net.Uri
import com.carlink.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * MotoPlay Rides' link to its Supabase project: Google sign-in (Supabase's OAuth web flow, back to
 * the app at motoplay://auth-callback) and plain REST (PostgREST tables and RPCs), with no SDK.
 * The URL and public key come from CI (BuildConfig); an empty URL means Rides isn't set up in this
 * build. The data is guarded by row level security in supabase/migrations, not by the app.
 */
object RidesConfig {
    val url: String get() = BuildConfig.SUPABASE_URL.trimEnd('/')
    val key: String get() = BuildConfig.SUPABASE_KEY
    val configured: Boolean get() = url.isNotBlank() && key.isNotBlank()
    const val REDIRECT = "motoplay://auth-callback"

    /** Supabase's Google sign-in page; it returns the tokens in the redirect's fragment. */
    fun signInUri(): Uri = Uri.parse("$url/auth/v1/authorize").buildUpon()
        .appendQueryParameter("provider", "google")
        .appendQueryParameter("redirect_to", REDIRECT)
        .build()
}

/** The signed-in rider's tokens, kept in the app's private preferences. */
data class AuthSession(val accessToken: String, val refreshToken: String, val expiresAtMillis: Long, val userId: String)

class RidesError(message: String, val status: Int = 0) : IOException(message)

internal class AuthStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("motoplay_rides", Context.MODE_PRIVATE)

    fun load(): AuthSession? {
        val access = prefs.getString("access", null) ?: return null
        val refresh = prefs.getString("refresh", null) ?: return null
        val user = prefs.getString("user", null) ?: return null
        return AuthSession(access, refresh, prefs.getLong("expires", 0L), user)
    }

    fun save(session: AuthSession?) {
        prefs.edit().apply {
            if (session == null) clear() else {
                putString("access", session.accessToken)
                putString("refresh", session.refreshToken)
                putLong("expires", session.expiresAtMillis)
                putString("user", session.userId)
            }
        }.apply()
    }

    var lastGroup: String?
        get() = prefs.getString("last_group", null)
        set(value) = prefs.edit().putString("last_group", value).apply()
}

/**
 * HTTP to Supabase. Every call refreshes the access token first when it is within a minute of
 * expiring, and once more after a 401, so a rider stays signed in for weeks.
 */
internal class RidesApi(private val store: AuthStore) {
    private val refreshLock = Mutex()
    @Volatile var session: AuthSession? = store.load()
        private set

    /** Called with the redirect fragment's tokens after Google sign-in. */
    fun adoptRedirect(uri: Uri): AuthSession? {
        val fragment = uri.fragment ?: uri.query ?: return null
        val values = fragment.split('&').mapNotNull { part ->
            val i = part.indexOf('=')
            if (i <= 0) null else part.substring(0, i) to Uri.decode(part.substring(i + 1))
        }.toMap()
        val access = values["access_token"] ?: return null
        val refresh = values["refresh_token"] ?: return null
        val expiresIn = values["expires_in"]?.toLongOrNull() ?: 3600L
        val user = jwtSubject(access) ?: return null
        return AuthSession(access, refresh, System.currentTimeMillis() + expiresIn * 1000, user).also(::setSession)
    }

    fun setSession(value: AuthSession?) {
        session = value
        store.save(value)
    }

    suspend fun signOut() {
        val current = session ?: return
        runCatching { request("POST", "/auth/v1/logout", null, current.accessToken) }
        setSession(null)
    }

    private suspend fun freshToken(force: Boolean = false): String {
        refreshLock.withLock {
            val current = session ?: throw RidesError("Not signed in", 401)
            if (!force && current.expiresAtMillis - System.currentTimeMillis() > 60_000) return current.accessToken
            val body = JSONObject().put("refresh_token", current.refreshToken)
            val (status, text) = request("POST", "/auth/v1/token?grant_type=refresh_token", body.toString(), null)
            if (status == 400 || status == 401) { setSession(null); throw RidesError("Signed out", 401) }
            if (status !in 200..299) throw RidesError(errorMessage(text, status), status)
            val json = JSONObject(text)
            val next = AuthSession(json.getString("access_token"), json.getString("refresh_token"),
                System.currentTimeMillis() + json.optLong("expires_in", 3600) * 1000,
                json.optJSONObject("user")?.optString("id")?.takeIf { it.isNotEmpty() } ?: current.userId)
            setSession(next)
            return next.accessToken
        }
    }

    /** An authenticated call; returns the response text. */
    suspend fun call(method: String, path: String, body: String? = null, prefer: String? = null): String {
        var (status, text) = request(method, path, body, freshToken(), prefer)
        if (status == 401) {
            val retry = request(method, path, body, freshToken(force = true), prefer)
            status = retry.first; text = retry.second
        }
        if (status !in 200..299) throw RidesError(errorMessage(text, status), status)
        return text
    }

    suspend fun rpc(name: String, args: JSONObject = JSONObject()): String = call("POST", "/rest/v1/rpc/$name", args.toString())

    suspend fun select(path: String): JSONArray = JSONArray(call("GET", "/rest/v1/$path").ifBlank { "[]" })

    private suspend fun request(method: String, path: String, body: String?, token: String?, prefer: String? = null): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            val connection = (URL(RidesConfig.url + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("apikey", RidesConfig.key)
                setRequestProperty("Authorization", "Bearer ${token ?: RidesConfig.key}")
                setRequestProperty("Accept", "application/json")
                if (prefer != null) setRequestProperty("Prefer", prefer)
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
            }
            try {
                if (body != null) connection.outputStream.use { it.write(body.toByteArray()) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                status to (stream?.bufferedReader()?.use { it.readText() } ?: "")
            } finally {
                connection.disconnect()
            }
        }

    companion object {
        /** The user id (sub) inside a Supabase access token. */
        fun jwtSubject(token: String): String? = runCatching {
            val payload = token.split('.')[1]
            val json = String(android.util.Base64.decode(payload, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING))
            JSONObject(json).getString("sub")
        }.getOrNull()

        fun errorMessage(text: String, status: Int): String {
            val json = runCatching { JSONObject(text) }.getOrNull()
            val message = json?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json?.optString("msg")?.takeIf { it.isNotBlank() }
                ?: json?.optString("error_description")?.takeIf { it.isNotBlank() }
            return message ?: "Server error ($status)"
        }
    }
}

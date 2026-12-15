package ai.sammybuds.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.layout.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Spotify's official Web API, so Sammy can play exactly what you ask for with Spotify closed or the screen off.
 * Needs Spotify Premium and your own free developer app (Client ID only: it is public, there is no secret).
 * Sign-in is Spotify's own page (PKCE); only the tokens are stored, encrypted by the Android Keystore.
 */
object SpotifyApi {
    const val REDIRECT = "sammybuds://spotify"
    private const val SCOPES = "user-modify-playback-state user-read-playback-state user-read-currently-playing"
    val connected = MutableStateFlow(false)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("spotify", 0)
    fun clientId(ctx: Context) = prefs(ctx).getString("cid", "") ?: ""
    fun setClientId(ctx: Context, id: String) { prefs(ctx).edit().putString("cid", id.trim()).apply() }
    fun refresh(ctx: Context) { connected.value = SecureStore.get(ctx, "spotify_refresh").isNotEmpty() }
    fun disconnect(ctx: Context) { SecureStore.put(ctx, "spotify_refresh", ""); SecureStore.put(ctx, "spotify_access", ""); prefs(ctx).edit().remove("exp").apply(); connected.value = false }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    /** Opens Spotify's sign-in page in the browser. */
    fun startLogin(ctx: Context) {
        val verifier = b64(ByteArray(48).also { SecureRandom().nextBytes(it) })
        prefs(ctx).edit().putString("verifier", verifier).apply()
        val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val u = Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", clientId(ctx)).appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT).appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("code_challenge_method", "S256").appendQueryParameter("code_challenge", challenge).build()
        ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Called when Spotify sends the browser back to sammybuds://spotify?code=... */
    suspend fun finishLogin(ctx: Context, data: Uri): String = withContext(Dispatchers.IO) {
        data.getQueryParameter("error")?.let { return@withContext "Spotify said: $it" }
        val code = data.getQueryParameter("code") ?: return@withContext "No code from Spotify"
        val body = "grant_type=authorization_code&code=${enc(code)}&redirect_uri=${enc(REDIRECT)}&client_id=${enc(clientId(ctx))}&code_verifier=${enc(prefs(ctx).getString("verifier", "") ?: "")}"
        val (c, t) = http("POST", "https://accounts.spotify.com/api/token", null, body, "application/x-www-form-urlencoded")
        if (c != 200) return@withContext "Spotify sign-in failed ($c)"
        store(ctx, JSONObject(t)); refresh(ctx); "Spotify connected"
    }

    private fun store(ctx: Context, j: JSONObject) {
        SecureStore.put(ctx, "spotify_access", j.getString("access_token"))
        j.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { SecureStore.put(ctx, "spotify_refresh", it) }
        prefs(ctx).edit().putLong("exp", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000 - 60_000).apply()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun http(method: String, url: String, token: String?, body: String? = null, type: String = "application/json"): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = 10_000; c.readTimeout = 15_000
        token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", type); c.outputStream.use { it.write(body.toByteArray()) } }
        else if (method != "GET") c.setRequestProperty("Content-Length", "0")
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
        return code to txt
    }

    private fun token(ctx: Context): String? {
        val refresh = SecureStore.get(ctx, "spotify_refresh"); if (refresh.isEmpty()) return null
        if (System.currentTimeMillis() < prefs(ctx).getLong("exp", 0)) SecureStore.get(ctx, "spotify_access").takeIf { it.isNotEmpty() }?.let { return it }
        val (c, t) = http("POST", "https://accounts.spotify.com/api/token", null,
            "grant_type=refresh_token&refresh_token=${enc(refresh)}&client_id=${enc(clientId(ctx))}", "application/x-www-form-urlencoded")
        if (c != 200) { if (c == 400 || c == 401) disconnect(ctx); return null }
        store(ctx, JSONObject(t)); return SecureStore.get(ctx, "spotify_access")
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("""[^\p{L}\p{N} ]"""), " ").replace(Regex("\\s+"), " ").trim()

    /** The phone's own Spotify device id; wakes Spotify in the background if it is not running. */
    private suspend fun device(ctx: Context, tok: String): String? {
        suspend fun find(): String? {
            val (c, t) = http("GET", "https://api.spotify.com/v1/me/player/devices", tok)
            if (c != 200) return null
            val a = JSONObject(t).optJSONArray("devices") ?: return null
            val me = android.os.Build.MODEL.lowercase()
            val list = (0 until a.length()).map { a.getJSONObject(it) }
            return (list.firstOrNull { it.optString("type") == "Smartphone" && norm(it.optString("name")).contains(norm(me)) }
                ?: list.firstOrNull { it.optBoolean("is_active") } ?: list.firstOrNull { it.optString("type") == "Smartphone" })?.optString("id")
        }
        find()?.let { return it }
        Media.wakeSpotifyBg(ctx)
        repeat(12) { delay(1000); find()?.let { return it } }
        return null
    }

    /** Search and play. Returns what Sammy should say; never opens Spotify's screen. */
    suspend fun play(ctx: Context, query: String?): String = withContext(Dispatchers.IO) {
        val tok = token(ctx) ?: return@withContext "Spotify isn't connected. Connect it in Settings."
        val dev = device(ctx, tok) ?: return@withContext "I couldn't reach Spotify on this phone."
        val plural = query?.let { Regex("\\b(songs|music|tracks|all)\\b").containsMatchIn(norm(it)) } == true
        val q = query?.let { norm(it).removeSuffix(" for me").removeSuffix(" songs").removeSuffix(" song").removeSuffix(" music").removePrefix("some ").trim() }.orEmpty()
            .let { if (Regex("^(?:my |some |any |a |the )?(?:music|songs?|tunes?|something|anything)$").matches(it)) "" else it }
        val payload = JSONObject(); var label = "your music"
        if (q.isEmpty()) { /* resume */ } else {
            val (sc, st) = http("GET", "https://api.spotify.com/v1/search?type=track,artist,playlist,album&limit=10&q=${enc(q)}", tok)
            if (sc != 200) return@withContext "Spotify search failed ($sc)."
            val j = JSONObject(st)
            val artists = j.optJSONObject("artists")?.optJSONArray("items") ?: JSONArray()
            val tracks = j.optJSONObject("tracks")?.optJSONArray("items") ?: JSONArray()
            val lists = j.optJSONObject("playlists")?.optJSONArray("items") ?: JSONArray()
            val topArtist = artists.optJSONObject(0)
            val wantsList = Regex("\\bplaylist\\b").containsMatchIn(q)
            when {
                wantsList && lists.optJSONObject(0) != null -> { payload.put("context_uri", lists.getJSONObject(0).getString("uri")); label = lists.getJSONObject(0).optString("name") }
                topArtist != null && norm(topArtist.optString("name")) == q -> { payload.put("context_uri", topArtist.getString("uri")); label = topArtist.optString("name") }
                tracks.length() > 0 -> {
                    // Play the best match, then carry on through its own album, so "next" is a song from the same film/record, not the next search hit.
                    val top = tracks.getJSONObject(0)
                    val albums = j.optJSONObject("albums")?.optJSONArray("items") ?: JSONArray()
                    val alb = albums.optJSONObject(0)
                    val albMatch = alb != null && (norm(alb.optString("name")).contains(q) || q.contains(norm(alb.optString("name"))))
                    if (plural && albMatch) { payload.put("context_uri", alb!!.getString("uri")); label = alb.optString("name") }
                    else {
                        val al = top.optJSONObject("album")?.optString("uri").orEmpty()
                        if (al.isNotEmpty()) { payload.put("context_uri", al); payload.put("offset", JSONObject().put("uri", top.getString("uri"))) } else payload.put("uris", JSONArray().put(top.getString("uri")))
                        label = top.optString("name") + (top.optJSONArray("artists")?.optJSONObject(0)?.optString("name")?.let { " by $it" } ?: "")
                    }
                }
                lists.optJSONObject(0) != null -> { payload.put("context_uri", lists.getJSONObject(0).getString("uri")); label = lists.getJSONObject(0).optString("name") }
                else -> return@withContext "I couldn't find $q on Spotify."
            }
        }
        val (c, t) = http("PUT", "https://api.spotify.com/v1/me/player/play?device_id=${enc(dev)}", tok, payload.toString())
        when {
            c in 200..299 -> if (q.isEmpty()) "Playing." else "Playing $label."
            c == 403 -> "Spotify said no. Playback control needs Premium."
            else -> "Spotify couldn't play that ($c)."
        }
    }

    suspend fun control(ctx: Context, what: String): Boolean = withContext(Dispatchers.IO) {
        val tok = token(ctx) ?: return@withContext false
        val (m, p) = when (what) { "pause" -> "PUT" to "pause"; "next" -> "POST" to "next"; "previous" -> "POST" to "previous"; else -> return@withContext false }
        http(m, "https://api.spotify.com/v1/me/player/$p", tok).first in 200..299
    }
}

@Composable
internal fun SpotifyBlock() {
    val ctx = LocalContext.current
    val on by SpotifyApi.connected.collectAsState()
    var cid by remember { mutableStateOf(SpotifyApi.clientId(ctx)) }
    LaunchedEffect(Unit) { SpotifyApi.refresh(ctx) }
    Block(eyebrow = "Spotify", accent = if (on) Volt else null,
        info = "So Sammy can play exactly what you ask, in the background.\n1. Open developer.spotify.com/dashboard and sign in with your Spotify account.\n2. Create app. Name it anything. Redirect URI: ${SpotifyApi.REDIRECT}  Pick \"Web API\".\n3. Open the app's Settings and copy the Client ID (it's public, not a secret). Paste it here and tap Connect.\nNeeds Spotify Premium (student plan works). Sammy only gets permission to control playback.") {
        if (on) {
            Text("Connected. Say \"Hey Sammy, play …\".", color = Hi, style = Type.body)
            Ghost("Disconnect") { SpotifyApi.disconnect(ctx) }
        } else {
            OutlinedTextField(cid, { cid = it; SpotifyApi.setClientId(ctx, it) }, Modifier.fillMaxWidth(), label = { Text("Spotify Client ID") },
                singleLine = true, colors = fieldColors(), shape = RoundedCornerShape(16.dp))
            Action("Connect Spotify", Modifier.fillMaxWidth(), enabled = cid.trim().length >= 20) { SpotifyApi.setClientId(ctx, cid); SpotifyApi.startLogin(ctx) }
        }
    }
}

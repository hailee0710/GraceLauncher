package com.galaxyrio.gracelauncher.platform

import android.content.Context
import android.webkit.CookieManager
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** reddit.com endpoints and browser identity for the website-session feed. */
internal object RedditWeb {
    const val BASE = "https://www.reddit.com"
    const val LOGIN_URL = "https://www.reddit.com/login"
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0.0.0 Mobile Safari/537.36"
    // The cookie banner's "only essential cookies" answer, so its grey layer
    // does not cover the sign-in page in regions that show the banner.
    const val COOKIE_CONSENT =
        "eu_cookie={%22opted%22:true%2C%22nonessential%22:false}; Domain=.reddit.com; Path=/; Max-Age=31536000; Secure"
}

/**
 * The signed-in reddit.com website session: a cookie header captured from the
 * sign-in WebView. The cookies are the credential, so they live in their own
 * app-private preferences file, are never logged, and are excluded from
 * backups (see res/xml/backup_rules.xml and data_extraction_rules.xml).
 *
 * Adapted from Ilay for Reddit (MIT, github.com/bennybar/LuliReddit).
 */
class RedditSessionStore private constructor(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    private val _cookie = MutableStateFlow(preferences.getString(KEY_COOKIE, null))
    /** The current session cookie header, or null when signed out. */
    val cookie: StateFlow<String?> = _cookie.asStateFlow()

    private val _username = MutableStateFlow(preferences.getString(KEY_USERNAME, null))
    /** The signed-in account name (without u/), once /api/me.json confirmed it. */
    val username: StateFlow<String?> = _username.asStateFlow()

    private val _avatarUrl = MutableStateFlow(preferences.getString(KEY_AVATAR, null))
    /** The signed-in account's avatar URL (from /api/me.json), for the feed header. */
    val avatarUrl: StateFlow<String?> = _avatarUrl.asStateFlow()

    fun saveCookie(header: String) {
        preferences.edit { putString(KEY_COOKIE, header) }
        _cookie.value = header
    }

    fun saveUsername(name: String) {
        preferences.edit { putString(KEY_USERNAME, name) }
        _username.value = name
    }

    fun saveAvatar(url: String) {
        preferences.edit { putString(KEY_AVATAR, url) }
        _avatarUrl.value = url
    }

    fun clear() {
        preferences.edit { clear() }
        _cookie.value = null
        _username.value = null
        _avatarUrl.value = null
    }

    companion object {
        private const val FILE_NAME = "reddit_session"
        private const val KEY_COOKIE = "cookie"
        private const val KEY_USERNAME = "username"
        private const val KEY_AVATAR = "avatar"

        @Volatile private var instance: RedditSessionStore? = null

        fun get(context: Context): RedditSessionStore = instance ?: synchronized(this) {
            instance ?: RedditSessionStore(context).also { instance = it }
        }
    }
}

/**
 * Expires the reddit.com cookies in the shared WebView jar (plain name=value
 * pairs only; Google's cookies in the same jar are left alone).
 */
internal fun expireRedditWebCookies() {
    val jar = CookieManager.getInstance()
    val names = jar.getCookie(RedditWeb.BASE)?.split(';')
        ?.map { it.substringBefore('=').trim() }
        ?.filter { it.isNotEmpty() }
        ?.distinct()
        ?: return
    for (name in names) {
        jar.setCookie(RedditWeb.BASE, "$name=; Domain=.reddit.com; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT")
        jar.setCookie(RedditWeb.BASE, "$name=; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT")
    }
    jar.flush()
}

package dev.stan.yotsuba.data.net

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/** The cookies of the app's WebView, so what the captcha was given also goes along with the post. */
class WebViewCookies : CookieJar {
    // Asked for late: the first one loads the whole WebView.
    private val manager by lazy { CookieManager.getInstance() }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) =
        cookies.forEach { manager.setCookie(url.toString(), it.toString()) }

    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        manager.getCookie(url.toString())?.split(';')?.mapNotNull { Cookie.parse(url, it.trim()) }.orEmpty()
}
